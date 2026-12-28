"""Fit and evaluate prospective, capture-relative temperature and dew-point candidates."""

from __future__ import annotations

from collections import Counter, defaultdict
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import UTC, date, datetime, timedelta
from functools import lru_cache
from statistics import fmean, median
from typing import NamedTuple

from .metrics import block_bootstrap_mean_interval
from .registry import JsonValue
from .train import WeightFit, fit_scalar_weights

HOUR = 3600
DAY = 24 * HOUR
HORIZONS = ((0, 24), (36, 60), (108, 132), (288, 312))
TRAIN_DAYS = 120
MIN_TRAIN_DAYS = 90
MIN_TEST_DAYS = 30
MIN_STATIONS = 5
MIN_HOLDOUT_COVERAGE = 0.8
TEST_DAYS = 45
MAX_LEAD_DAYS = HORIZONS[-1][1] // 24
KEEP_DAYS = TRAIN_DAYS + TEST_DAYS + 2 * MAX_LEAD_DAYS + 7
VARIABLES = ("temperature_2m", "dew_point_2m")


class Segment(NamedTuple):
    region: str
    variable: str
    lead_start: int
    lead_end: int


# All stations and segments share four six-hourly timestamps per UTC day.
@lru_cache(maxsize=KEEP_DAYS * 4)
def _utc_day(valid: int) -> date:
    return datetime.fromtimestamp(valid, UTC).date()


@dataclass(frozen=True, slots=True)
class Case:
    station: str
    capture: int
    valid: int
    observed: float
    models: Mapping[str, float]

    @property
    def day(self) -> date:
        return _utc_day(self.valid)


@dataclass(frozen=True, slots=True)
class Candidate:
    weights: Mapping[str, float]
    stations: tuple[str, ...]


def _coverage(cases: Sequence[Case], minimum_days: int) -> bool:
    days_by_site: dict[str, set[date]] = defaultdict(set)
    for case in cases:
        days_by_site[case.station].add(case.day)
    return (
        len(days_by_site) >= MIN_STATIONS
        and all(len(days) >= minimum_days for days in days_by_site.values())
        and max(Counter(case.station for case in cases).values()) <= 0.4 * len(cases)
    )


def _verified_sites(cases: Sequence[Case], minimum_days: int) -> tuple[Case, ...]:
    days: dict[str, set[date]] = defaultdict(set)
    for case in cases:
        days[case.station].add(case.day)
    return tuple(case for case in cases if len(days[case.station]) >= minimum_days)


def train_segment(cases: Sequence[Case], locked_at: int) -> Candidate | None:
    """Use only the 120 UTC days before freezing and a common predictor sample."""
    end = locked_at - locked_at % DAY
    eligible = tuple(
        case for case in cases if end - TRAIN_DAYS * DAY <= case.valid < end
        and case.capture < case.valid
    )
    training = _verified_sites(eligible, MIN_TRAIN_DAYS)
    if not _coverage(training, MIN_TRAIN_DAYS):
        return None
    models = sorted({model for case in training for model in case.models})
    models = [
        model for model in models
        if sum(model in case.models for case in training) >= 0.9 * len(training)
    ]
    if len(models) < 3:
        return None
    selected = frozenset(models)
    complete = tuple(case for case in training if case.models.keys() >= selected)
    complete = _verified_sites(complete, MIN_TRAIN_DAYS)
    if not _coverage(complete, MIN_TRAIN_DAYS):
        return None
    fit = fit_scalar_weights(
        models,
        tuple(tuple(case.models[model] for model in models) for case in complete),
        tuple(case.observed for case in complete),
        eligible_models=selected,
    )
    if not isinstance(fit, WeightFit):
        return None
    weights = {model: weight for model, weight in fit.weights.items() if weight > 1e-8}
    if len(weights) < 2:
        return None
    total = sum(weights.values())
    return Candidate(
        {model: weight / total for model, weight in weights.items()},
        tuple(sorted({case.station for case in complete})),
    )


def evaluate_segment(
    cases: Sequence[Case], candidate: Candidate, locked_at: int, now: int,
) -> dict[str, JsonValue]:
    # Give even the longest lead a full opportunity to come from a post-lock capture.
    start = locked_at - locked_at % DAY + (MAX_LEAD_DAYS + 1) * DAY
    end = start + TEST_DAYS * DAY
    if now < end + DAY:
        return {"status": "waiting_for_holdout"}
    stations = set(candidate.stations)
    weights = candidate.weights
    holdout = tuple(
        case for case in cases
        if locked_at < case.capture < case.valid and start <= case.valid < end
        and case.station in stations
    )
    usable = tuple(case for case in holdout if case.models.keys() >= weights.keys())
    coverage = len(usable) / len(holdout) if holdout else 0.0
    if (
        coverage < MIN_HOLDOUT_COVERAGE
        or {case.station for case in usable} != stations
        or not _coverage(usable, MIN_TEST_DAYS)
    ):
        return {"status": "insufficient_holdout", "samples": len(usable), "coverage": coverage}

    # Average within station/day first. Busy stations and special reports cannot dominate.
    hourly: dict[tuple[str, date], list[tuple[float, float]]] = defaultdict(list)
    for case in holdout:
        baseline = median(case.models.values())
        prediction = (
            sum(case.models[model] * weight for model, weight in weights.items())
            if case.models.keys() >= weights.keys() else baseline
        )
        hourly[case.station, case.day].append(
            (abs(case.observed - prediction), abs(case.observed - baseline))
        )
    losses: dict[str, list[tuple[float, float]]] = defaultdict(list)
    improvements: dict[date, list[float]] = defaultdict(list)
    for (station, day), pairs in sorted(hourly.items()):
        candidate_loss, baseline = (fmean(column) for column in zip(*pairs, strict=True))
        losses[station].append((candidate_loss, baseline))
        improvements[day].append(baseline - candidate_loss)
    # Neighboring days share weather systems. Keep each consecutive seven-day block intact.
    first_day = datetime.fromtimestamp(start, UTC).date()
    interval = block_bootstrap_mean_interval(tuple(
        (day - timedelta(days=(day - first_day).days % 7), fmean(differences))
        for day, differences in sorted(improvements.items())
    ))
    site_losses: dict[str, JsonValue] = {}
    no_site_degrades = True
    for station, pairs in sorted(losses.items()):
        candidate_loss, baseline = (fmean(column) for column in zip(*pairs, strict=True))
        site_losses[station] = {"candidate_mae": candidate_loss, "median_mae": baseline}
        no_site_degrades &= candidate_loss <= baseline * 1.05
    midpoint = first_day + timedelta(days=TEST_DAYS // 2)
    first = [fmean(values) for day, values in improvements.items() if day < midpoint]
    second = [fmean(values) for day, values in improvements.items() if day >= midpoint]
    stable = bool(first and second and fmean(first) > 0 and fmean(second) > 0)
    return {
        "status": (
            "passed_shadow" if interval.lower > 0 and no_site_degrades and stable else "rejected"
        ),
        "samples": len(usable),
        "coverage": coverage,
        "observed_lead_min_hours": min(case.valid - case.capture for case in usable) / HOUR,
        "observed_lead_max_hours": max(case.valid - case.capture for case in usable) / HOUR,
        "improvement": interval.estimate,
        "improvement_lower": interval.lower,
        "improvement_upper": interval.upper,
        "stations": site_losses,
    }
