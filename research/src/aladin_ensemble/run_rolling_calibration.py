"""Collect and evaluate worldwide weights in shadow mode. Never writes a serving artifact."""

from __future__ import annotations

import argparse
import hashlib
import json
import sqlite3
import sys
from collections import Counter, defaultdict
from collections.abc import Callable, Iterable, Sequence
from contextlib import closing
from dataclasses import astuple
from datetime import UTC, datetime
from itertools import batched
from pathlib import Path
from time import time
from typing import cast
from urllib.error import HTTPError

from .align import station_distance_km
from .registry import JsonValue
from .rolling_calibration import (
    DAY,
    HORIZONS,
    HOUR,
    KEEP_DAYS,
    VARIABLES,
    Candidate,
    Case,
    Segment,
    evaluate_segment,
    train_segment,
)
from .sources.rolling_weather import (
    COHORT,
    STATION_REGIONS,
    fetch,
    forecast_url,
    model_ids,
    observation_url,
    parse_forecasts,
    parse_observations,
    parse_stations,
    station_url,
)
from .types import ForecastPoint

SCHEMA_VERSION = 2
MAX_STATE_BYTES = 250_000_000
_PREDICTOR_DECODER = json.JSONDecoder()
SCHEMA = """
CREATE TABLE IF NOT EXISTS contract (identity TEXT PRIMARY KEY, stations TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS forecasts (
    station TEXT, valid INTEGER, variable TEXT, horizon INTEGER,
    captured INTEGER NOT NULL, predictors TEXT NOT NULL, source_hash TEXT NOT NULL,
    center_distance INTEGER NOT NULL,
    PRIMARY KEY (station, valid, variable, horizon)
) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS observations (
    station TEXT, valid INTEGER, variable TEXT, value REAL, source_hash TEXT NOT NULL,
    PRIMARY KEY (station, valid, variable)
) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS candidates (
    month TEXT PRIMARY KEY, locked_at INTEGER NOT NULL, segments TEXT NOT NULL, verdict TEXT
);
"""


def run(
    state: Path,
    *,
    get: Callable[[str], bytes] = fetch,
    clock: Callable[[], int] = lambda: int(time()),
) -> dict[str, JsonValue]:
    if state.exists() and state.stat().st_size > MAX_STATE_BYTES:
        raise ValueError("calibration state exceeds byte limit")
    live_points = parse_stations(get(station_url()))
    identity = _digest(_json([
        SCHEMA_VERSION, COHORT, {region: model_ids(region) for region in COHORT},
        HORIZONS, VARIABLES,
    ]).encode())
    state.parent.mkdir(parents=True, exist_ok=True)
    with closing(sqlite3.connect(state)) as connection, connection:
        connection.executescript(SCHEMA)
        contract = cast(tuple[str, str] | None, connection.execute(
            "SELECT identity,stations FROM contract",
        ).fetchone())
        if contract is None:
            points = live_points
            anchors = _json([astuple(points[site]) for site in sorted(points)])
            connection.execute("INSERT INTO contract VALUES (?, ?)", (identity, anchors))
        elif contract[0] != identity:
            raise ValueError("calibration state belongs to a different cohort or source contract")
        else:
            anchors = contract[1]
            points = _station_anchors(anchors, live_points)

        forecast_count = 0
        for region, sites in COHORT.items():
            locations = [points[site] for site in sites]
            models = model_ids(region)
            body = get(forecast_url(locations, models))
            captured = clock()
            checksum = _digest(body)
            for site, rows in parse_forecasts(body, locations, models, captured).items():
                connection.executemany("""
                    INSERT INTO forecasts VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT DO UPDATE SET captured=excluded.captured,
                        predictors=excluded.predictors, source_hash=excluded.source_hash,
                        center_distance=excluded.center_distance
                    WHERE excluded.center_distance < forecasts.center_distance
                        OR (excluded.center_distance = forecasts.center_distance
                            AND excluded.captured > forecasts.captured)
                    """, (
                        (site, valid, variable, horizon, captured, _json(values), checksum,
                         abs(2 * (valid - captured) - (start + end) * HOUR))
                        for (valid, variable), values in rows.items()
                        for horizon, (start, end) in enumerate(HORIZONS)
                        if start * HOUR < valid - captured <= end * HOUR
                    ))
                forecast_count += len(rows)

        observation_count = 0
        observed_sites: set[str] = set()
        unavailable_sites: list[str] = []
        latest_error: OSError | None = None
        for batch in batched(STATION_REGIONS, 4):
            try:
                body = get(observation_url(batch))
            except OSError as error:
                if isinstance(error, HTTPError) and error.code < 500:
                    raise
                unavailable_sites.extend(batch)
                latest_error = error
                continue
            checksum = _digest(body)
            observations = parse_observations(body, {site: points[site] for site in batch}, clock())
            connection.executemany("""
                INSERT INTO observations VALUES (?, ?, ?, ?, ?)
                ON CONFLICT DO UPDATE SET value=NULL, source_hash=excluded.source_hash
                WHERE excluded.value IS NULL OR observations.value != excluded.value
                """, ((site, valid, variable, value, checksum)
                       for (site, valid, variable), value in observations.items()))
            observation_count += sum(value is not None for value in observations.values())
            observed_sites.update(site for (site, _, _), value in observations.items()
                                  if value is not None)
        if not forecast_count or not observation_count:
            if latest_error is not None:
                raise latest_error
            raise ValueError("calibration collection requires usable data from both providers")

        now = clock()
        cutoff = now - KEEP_DAYS * DAY
        connection.execute("DELETE FROM forecasts WHERE valid < ?", (cutoff,))
        connection.execute("DELETE FROM observations WHERE valid < ?", (cutoff,))
        connection.execute("DELETE FROM candidates WHERE locked_at < ?", (cutoff,))
        coverage, results = update_candidates(connection, now)
        report: dict[str, JsonValue] = {
            "mode": "shadow",
            "generated_at": datetime.fromtimestamp(now, UTC).isoformat(),
            "source_contract_sha256": _digest(f"{identity}\n{anchors}".encode()),
            "capture_reference": "provider_response_received",
            "collected_forecast_rows": forecast_count,
            "collected_observation_rows": observation_count,
            "unavailable_observation_stations": cast(list[JsonValue], unavailable_sites),
            "observed_station_counts": {
                region: len(observed_sites.intersection(sites)) for region, sites in COHORT.items()
            },
            "paired_rows": sum(counts.total() for counts in coverage.values()),
            "paired_station_counts": {
                region: len(counts) for region, counts in coverage.items()
            },
            "station_count": len(points),
            "region_count": len(COHORT),
            "candidates": results,
        }
    if state.stat().st_size > MAX_STATE_BYTES:
        raise ValueError("calibration state exceeds byte limit after collection")
    return report


def update_candidates(
    connection: sqlite3.Connection, now: int,
) -> tuple[dict[str, Counter[str]], list[JsonValue]]:
    grouped: dict[tuple[str, str, int, int], list[Case]] = defaultdict(list)
    # Stream the join so raw predictor JSON and decoded cases don't both fill memory.
    cases = cast(Iterable[tuple[str, int, str, int, int, str, float]], connection.execute("""
        SELECT f.station, f.valid, f.variable, f.horizon, f.captured, f.predictors, o.value
        FROM forecasts AS f JOIN observations AS o USING (station, valid, variable)
        WHERE o.value IS NOT NULL AND f.captured < f.valid AND f.valid <= ?
        ORDER BY f.station, f.valid, f.variable, f.horizon
        """, (now,)))
    coverage: dict[str, Counter[str]] = {region: Counter() for region in COHORT}
    for site, valid, variable, horizon, captured, predictors, observed in cases:
        site = sys.intern(site)
        region = STATION_REGIONS[site]
        coverage[region][site] += 1
        first, last = HORIZONS[horizon]
        grouped[region, variable, first, last].append(
            Case(site, captured, valid, observed, _weights(predictors))
        )

    month = datetime.fromtimestamp(now, UTC).strftime("%Y-%m")
    existing = connection.execute("SELECT 1 FROM candidates WHERE month=?", (month,)).fetchone()
    if existing is None:
        segments: list[JsonValue] = []
        for segment, rows in sorted(grouped.items()):
            candidate = train_segment(rows, now)
            if candidate is not None:
                region, variable, first, last = segment
                segments.append({
                    "region": region, "variable": variable, "lead_start_hours": first,
                    "lead_end_hours": last,
                    "weights": cast(dict[str, JsonValue], candidate.weights),
                    "station_ids": list(candidate.stations),
                })
        if segments:
            connection.execute("INSERT INTO candidates VALUES (?, ?, ?, NULL)", (
                month, now, _json(segments),
            ))

    results: list[JsonValue] = []
    records = cast(Sequence[tuple[str, int, str, str | None]], connection.execute(
        "SELECT month,locked_at,segments,verdict FROM candidates ORDER BY month DESC"
    ).fetchall())
    for month, start, frozen, previous in records:
        frozen_segments = cast(list[dict[str, JsonValue]], json.loads(frozen))
        if previous is None:
            verdicts: list[JsonValue] = []
            pending = False
            for segment_data in frozen_segments:
                key = Segment(
                    cast(str, segment_data["region"]), cast(str, segment_data["variable"]),
                    cast(int, segment_data["lead_start_hours"]),
                    cast(int, segment_data["lead_end_hours"]),
                )
                candidate = Candidate(
                    cast(dict[str, float], segment_data["weights"]),
                    tuple(cast(list[str], segment_data["station_ids"])),
                )
                verdict = evaluate_segment(grouped.get(key, ()), candidate, start, now)
                pending |= verdict["status"] == "waiting_for_holdout"
                verdicts.append({**segment_data, **verdict})
            previous = _json(verdicts)
            if not pending:
                connection.execute(
                    "UPDATE candidates SET verdict=? WHERE month=?", (previous, month),
                )
        results.append({
            "training_month_utc": month,
            "locked_at": datetime.fromtimestamp(start, UTC).isoformat(),
            "candidate_count": len(frozen_segments),
            "segments": cast(JsonValue, json.loads(previous)),
        })
    return coverage, results


def _station_anchors(
    data: str, live: dict[str, ForecastPoint],
) -> dict[str, ForecastPoint]:
    records = cast(list[tuple[str, float, float]], json.loads(data))
    anchors = {site: ForecastPoint(site, lat, lon) for site, lat, lon in records}
    if anchors.keys() != live.keys() or any(
        station_distance_km(
            anchor.latitude, anchor.longitude, live[site].latitude, live[site].longitude,
        ) > 1 for site, anchor in anchors.items()
    ):
        raise ValueError("AWC station coordinates changed by more than 1 km")
    return anchors


def _weights(value: str | bytes) -> dict[str, float]:
    # _json writes compact objects. Fall back to loads for whitespace or trailing data.
    if isinstance(value, str) and value.startswith("{"):
        weights, end = _PREDICTOR_DECODER.raw_decode(value)
        if end != len(value):
            weights = json.loads(value)
    else:
        weights = json.loads(value)
    # Each JSON row repeats the same handful of provider model names.
    return {sys.intern(name): weight for name, weight in weights.items()}


def _digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _json(value: object) -> str:
    return json.dumps(value, sort_keys=True, separators=(",", ":"), allow_nan=False)


def main(argv: Sequence[str] | None = None) -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--state", type=Path, required=True)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args(argv)
    state, report_path = cast(Path, args.state), cast(Path, args.report)
    if state.resolve() == report_path.resolve():
        parser.error("--report must differ from --state")
    report = run(state)
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(_json(report) + "\n", encoding="utf-8")
    print(
        "Shadow calibration collected "
        f"{report['collected_forecast_rows']} forecasts and "
        f"{report['collected_observation_rows']} observations "
        f"across {report['station_count']} stations."
    )


if __name__ == "__main__":
    main()
