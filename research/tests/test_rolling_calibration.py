from __future__ import annotations

import json
import sqlite3
from contextlib import closing
from datetime import UTC, datetime
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

import pytest

from aladin_ensemble.rolling_calibration import (
    DAY,
    HOUR,
    MAX_LEAD_DAYS,
    TEST_DAYS,
    VARIABLES,
    Candidate,
    Case,
    evaluate_segment,
    train_segment,
)
from aladin_ensemble.run_rolling_calibration import SCHEMA, run, update_candidates
from aladin_ensemble.sources.rolling_weather import COHORT, STATION_REGIONS, parse_observations
from aladin_ensemble.types import ForecastPoint

LOCK = int(datetime(2026, 8, 1, tzinfo=UTC).timestamp())
SITES = COHORT["CZECHIA"]
MODELS = {"a": 8.0, "b": 12.0, "c": 18.0}
HOLDOUT_START = MAX_LEAD_DAYS + 1
HOLDOUT_END = HOLDOUT_START + TEST_DAYS
RESULT_AT = LOCK + (HOLDOUT_END + 1) * DAY


def _cases(first: int, last: int, truth: float = 10.0) -> tuple[Case, ...]:
    return tuple(
        Case(site, valid - 6 * HOUR, valid, truth, MODELS)
        for day in range(first, last)
        for valid in (LOCK + day * DAY,)
        for site in SITES
    )


def test_training_uses_recent_complete_days_and_freezes_the_training_sites() -> None:
    recent = _cases(-100, 0)
    candidate = train_segment((*_cases(-220, -120, 17), *recent, *_cases(0, 100, 17)), LOCK)
    assert candidate is not None
    assert candidate == train_segment(recent, LOCK)
    assert candidate.stations == tuple(sorted(SITES))
    changed = train_segment(_cases(-100, 0, 16), LOCK)
    assert changed is not None
    assert changed.weights["c"] > candidate.weights.get("c", 0)
    assert train_segment(_cases(-89, 0), LOCK) is None


def test_training_counts_utc_days_across_midnight() -> None:
    recent = _cases(-89, 0)
    midnight = LOCK - 89 * DAY

    def extra(valid: int) -> tuple[Case, ...]:
        return tuple(Case(site, valid - 6 * HOUR, valid, 10.0, MODELS) for site in SITES)

    assert train_segment((*extra(midnight - 1), *recent), LOCK) is not None
    assert train_segment((*extra(midnight + 1), *recent), LOCK) is None


def test_only_post_lock_forecasts_with_enough_sites_can_pass() -> None:
    candidate = Candidate({"a": 0.5, "b": 0.5}, SITES)
    holdout = _cases(HOLDOUT_START, HOLDOUT_END)
    prelock = tuple(
        Case(case.station, LOCK - 1, case.valid, case.observed, case.models) for case in holdout
    )
    assert evaluate_segment(holdout, candidate, LOCK, RESULT_AT - 1) == {
        "status": "waiting_for_holdout",
    }
    assert evaluate_segment(prelock, candidate, LOCK, RESULT_AT)["samples"] == 0
    missing_station = tuple(row for row in holdout if row.station != SITES[0])
    assert evaluate_segment(
        missing_station, candidate, LOCK, RESULT_AT,
    )["status"] == "insufficient_holdout"
    missing_model = tuple(
        Case(case.station, case.capture, case.valid, case.observed, {"b": 12, "c": 18, "d": 16})
        if case.station == SITES[0] else case for case in holdout
    )
    assert evaluate_segment(
        missing_model, candidate, LOCK, RESULT_AT,
    )["status"] == "insufficient_holdout"
    report = evaluate_segment(holdout, candidate, LOCK, RESULT_AT)
    assert report["status"] == "passed_shadow"
    assert report["improvement_lower"] == pytest.approx(2)
    assert report["observed_lead_min_hours"] == report["observed_lead_max_hours"] == 6


def test_regression_at_one_station_rejects_an_overall_improvement() -> None:
    candidate = Candidate({"a": 0.5, "b": 0.5}, SITES)
    holdout = tuple(
        Case(case.station, case.capture, case.valid, 12, case.models)
        if case.station == SITES[0] else case for case in _cases(HOLDOUT_START, HOLDOUT_END)
    )
    report = evaluate_segment(holdout, candidate, LOCK, RESULT_AT)
    assert report["improvement_lower"] == pytest.approx(1.2)
    assert report["status"] == "rejected"


def _metar(rows: list[tuple[str, int, float]]) -> bytes:
    reports = "".join(
        f"<METAR><station_id>{site}</station_id>"
        f"<observation_time>{datetime.fromtimestamp(valid, UTC).isoformat()}</observation_time>"
        f"<latitude>50</latitude><longitude>14</longitude><metar_type>METAR</metar_type>"
        f"<temp_c>{value}</temp_c><dewpoint_c>{value - 1}</dewpoint_c></METAR>"
        for site, valid, value in rows
    )
    return f'<response><data num_results="{len(rows)}">{reports}</data></response>'.encode()


def test_observations_never_round_off_hour_or_choose_conflicting_reports() -> None:
    site = SITES[0]
    points = {site: ForecastPoint(site, 50.0, 14.0)}
    raw = _metar([(site, LOCK, 10), (site, LOCK, 11), (site, LOCK + 60, 12)])
    assert parse_observations(raw, points, LOCK + HOUR) == {
        (site, LOCK, "temperature_2m"): None, (site, LOCK, "dew_point_2m"): None,
    }
    with pytest.raises(ValueError, match="entity declarations"):
        parse_observations(b'<!DOCTYPE response [<!ENTITY x "test">]><response/>', points, LOCK)


class FixtureWeather:
    def __init__(self) -> None:
        self.now = LOCK
        self.fail_observations = False
        self.fail_site: str | None = None

    def fetch(self, url: str) -> bytes:
        request = urlsplit(url)
        query = parse_qs(request.query)
        if request.path.endswith("stationinfo"):
            return json.dumps([
                {"icaoId": site, "lat": 50.0, "lon": 14.0} for site in STATION_REGIONS
            ]).encode()
        if request.path.endswith("metar"):
            sites = query["ids"][0].split(",")
            if self.fail_observations or self.fail_site in sites:
                raise OSError("provider unavailable")
            return _metar([
                (site, self.now - self.now % (6 * HOUR), 10)
                for site in sites
            ])
        times = list(range(LOCK, LOCK + 25 * HOUR, HOUR))
        names = [f"{variable}_{model}" for variable in VARIABLES
                 for model in query["models"][0].split(",")]
        return json.dumps([
            {
                "location_id": index,
                "latitude": 50.0,
                "longitude": 14.0,
                "utc_offset_seconds": 0,
                "hourly": {"time": times, **{name: [10] * len(times) for name in names}},
                "hourly_units": {"time": "unixtime", **dict.fromkeys(names, "°C")},
            }
            for index in range(len(query["latitude"][0].split(",")))
        ]).encode()


def test_workflow_state_resumes_and_preserves_a_failed_update(tmp_path: Path) -> None:
    provider = FixtureWeather()
    state = tmp_path / "state.sqlite"

    def run_fixture() -> dict[str, object]:
        return dict(run(state, get=provider.fetch, clock=lambda: provider.now))

    initial = run_fixture()
    assert initial["mode"] == "shadow"
    assert initial["station_count"] == len(STATION_REGIONS)
    assert initial["paired_rows"] == 0
    provider.now += 3 * HOUR
    run_fixture()
    with closing(sqlite3.connect(state)) as connection:
        rows = connection.execute(
            "SELECT valid,captured FROM forecasts "
            "WHERE station=? AND variable=? AND valid IN (?,?) ORDER BY valid",
            (SITES[0], VARIABLES[0], LOCK + 12 * HOUR, LOCK + 18 * HOUR),
        ).fetchall()
    assert rows == [(LOCK + 12 * HOUR, LOCK), (LOCK + 18 * HOUR, LOCK + 3 * HOUR)]
    provider.now += 4 * HOUR
    after = run_fixture()
    assert after["paired_rows"] == 2 * len(STATION_REGIONS)
    assert after["candidates"] == []
    provider.now += HOUR
    provider.fail_site = SITES[0]
    partial = run_fixture()
    assert partial["unavailable_observation_stations"] == list(SITES[:4])
    assert partial["paired_rows"] == after["paired_rows"]
    provider.fail_observations = True
    before_call = state.read_bytes()
    with pytest.raises(OSError, match="provider unavailable"):
        run_fixture()
    assert state.read_bytes() == before_call


def test_join_shares_names_but_keeps_each_forecast(monkeypatch: pytest.MonkeyPatch) -> None:
    collected: list[Case] = []

    def collect(cases: list[Case], locked_at: int) -> None:
        collected.extend(cases)

    monkeypatch.setattr("aladin_ensemble.run_rolling_calibration.train_segment", collect)
    with closing(sqlite3.connect(":memory:")) as connection, connection:
        connection.executescript(SCHEMA)
        for day in (2, 1):
            valid = LOCK - day * DAY
            key = (SITES[0], valid, VARIABLES[0])
            models = {"icon_seamless": day, "gfs_seamless": 5, "ecmwf_ifs025": 10}
            connection.execute(
                "INSERT INTO forecasts VALUES (?, ?, ?, 0, ?, ?, 'test', 0)",
                (*key, valid - 6 * HOUR, json.dumps(models)),
            )
            connection.execute("INSERT INTO observations VALUES (?, ?, ?, 10, 'test')", key)
        update_candidates(connection, LOCK)

    first, second = collected
    assert first.station is second.station
    assert all(a is b for a, b in zip(first.models, second.models, strict=True))
    assert [row.models["icon_seamless"] for row in collected] == [2, 1]


def test_join_accepts_whitespace_but_rejects_trailing_predictor_data() -> None:
    with closing(sqlite3.connect(":memory:")) as connection, connection:
        connection.executescript(SCHEMA)
        key = (SITES[0], LOCK, VARIABLES[0])
        connection.execute("INSERT INTO observations VALUES (?, ?, ?, 10, 'test')", key)
        connection.execute(
            "INSERT INTO forecasts VALUES (?, ?, ?, 0, ?, ?, 'test', 0)",
            (*key, LOCK - 6 * HOUR, json.dumps(MODELS) + "\n"),
        )
        coverage, _ = update_candidates(connection, LOCK)
        assert coverage["CZECHIA"][SITES[0]] == 1
        connection.execute("UPDATE forecasts SET predictors = predictors || '{}'")
        with pytest.raises(json.JSONDecodeError, match="Extra data"):
            update_candidates(connection, LOCK)


def test_monthly_lock_and_mature_verdict_are_persisted(tmp_path: Path) -> None:
    provider = FixtureWeather()
    state = tmp_path / "state.sqlite"
    run(state, get=provider.fetch, clock=lambda: provider.now)
    rows = (*_cases(-100, 0), *_cases(HOLDOUT_START, HOLDOUT_END))
    with closing(sqlite3.connect(state)) as connection, connection:
        connection.executemany("INSERT INTO forecasts VALUES (?, ?, ?, ?, ?, ?, ?, ?)", (
            (row.station, row.valid, VARIABLES[0], 0, row.capture,
             json.dumps(row.models), "test", 0)
            for row in rows
        ))
        connection.executemany("INSERT OR REPLACE INTO observations VALUES (?, ?, ?, ?, ?)", (
            (row.station, row.valid, VARIABLES[0], row.observed, "test") for row in rows
        ))
        _, before = update_candidates(connection, LOCK)
        assert len(before) == 1
        frozen = connection.execute(
            "SELECT locked_at,segments FROM candidates WHERE month='2026-08'"
        ).fetchone()
        update_candidates(connection, LOCK + DAY)
        assert connection.execute(
            "SELECT locked_at,segments FROM candidates WHERE month='2026-08'"
        ).fetchone() == frozen
        update_candidates(connection, RESULT_AT)
        verdict = connection.execute(
            "SELECT verdict FROM candidates WHERE month='2026-08'"
        ).fetchone()
        assert json.loads(verdict[0])[0]["status"] == "passed_shadow"
        connection.execute("DELETE FROM observations")
        update_candidates(connection, RESULT_AT + DAY)
        assert connection.execute(
            "SELECT verdict FROM candidates WHERE month='2026-08'"
        ).fetchone() == verdict
