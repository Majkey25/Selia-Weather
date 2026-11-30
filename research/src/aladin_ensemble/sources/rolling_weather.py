"""Bounded public inputs for the rolling calibration experiment."""

from __future__ import annotations

import json
from collections.abc import Mapping, Sequence
from datetime import UTC, datetime
from math import isfinite
from typing import cast
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from xml.etree import ElementTree

from ..align import station_distance_km
from ..registry import JsonValue
from ..rolling_calibration import HORIZONS, HOUR, MAX_LEAD_DAYS, VARIABLES
from ..types import ForecastPoint
from .official_runs import HttpResponse, download_http_with_retry
from .probe import FORECAST_URL

AWC_URL = "https://aviationweather.gov/api/data/"
SYNOPTIC_SECONDS = 6 * HOUR
TEMPERATURE_FIELDS = ("temp_c", "dewpoint_c")
GLOBAL_MODELS = (
    "icon_seamless", "ecmwf_ifs025", "ecmwf_aifs025_single", "gfs_seamless",
    "gem_seamless", "meteofrance_seamless", "ukmo_seamless", "cma_grapes_global", "jma_seamless",
)
COHORT = {
    "CZECHIA": ("LKPR", "LKMT", "LKTB", "LKPD", "LKKV"),
    "EUROPE": ("EPWA", "LFPG", "LEMD", "EIDW", "LZIB", "LHBP", "LROP", "LFMN", "LPPT"),
    "NORTH_AMERICA": ("CYYZ", "CYVR", "CYUL", "CYYC", "CYWG", "MGGT", "MROC", "MYNN"),
    "SOUTH_AMERICA": ("SBGR", "SAEZ", "SCEL", "SEQM", "SPJC"),
    "AFRICA_NORTH": ("HECA", "DNMM", "GMMN", "GOBD", "DAAG"),
    "AFRICA_SOUTH": ("FAOR", "FACT", "HTDA", "FIMP", "FQMA"),
    "SOUTH_CENTRAL_ASIA": ("VIDP", "OPKC", "UAAA", "VABB", "VNKT"),
    "EAST_ASIA": ("RJTT", "RKSI", "ZSPD", "VHHH", "RCTP"),
    "NORTHERN_ASIA": ("UIII", "UNNT", "UHWW", "USSS", "UEEE"),
    "OCEANIA": ("YSSY", "YMML", "NZAA", "YBBN", "YPPH"),
}
STATION_REGIONS = {site: region for region, sites in COHORT.items() for site in sites}
MAX_BYTES = 2_000_000
ForecastRows = dict[tuple[int, str], dict[str, float]]
ObservationRows = dict[tuple[str, int, str], float | None]


def fetch(url: str) -> bytes:
    return download_http_with_retry(
        url, timeout=20, max_bytes=MAX_BYTES, open_url=_open_url, attempts=2,
    )


def _open_url(url: str, timeout: float) -> HttpResponse:
    request = Request(url, headers={
        "User-Agent": "SeliaWeatherCalibration/1.0 (https://github.com/Majkey25/Selia-Weather)",
    })
    return cast(HttpResponse, urlopen(request, timeout=timeout))


def station_url() -> str:
    return f"{AWC_URL}stationinfo?" + urlencode({
        "ids": ",".join(STATION_REGIONS), "format": "json",
    })


def observation_url(stations: Sequence[str]) -> str:
    return f"{AWC_URL}metar?" + urlencode({
        "ids": ",".join(stations), "format": "xml", "hours": "24",
    })


def model_ids(region: str) -> tuple[str, ...]:
    if region == "CZECHIA":
        return "chmi_aladin_seamless", *GLOBAL_MODELS
    return GLOBAL_MODELS


def forecast_url(points: Sequence[ForecastPoint], models: tuple[str, ...]) -> str:
    return f"{FORECAST_URL}?" + urlencode({
        "latitude": ",".join(str(point.latitude) for point in points),
        "longitude": ",".join(str(point.longitude) for point in points),
        "models": ",".join(models), "hourly": ",".join(VARIABLES),
        "forecast_days": str(MAX_LEAD_DAYS + 1), "timezone": "GMT", "timeformat": "unixtime",
    })


def parse_stations(raw: bytes) -> dict[str, ForecastPoint]:
    parsed: JsonValue = json.loads(raw)
    if not isinstance(parsed, list):
        raise ValueError("AWC station response must be an array")
    stations: dict[str, ForecastPoint] = {}
    for row in parsed:
        if not isinstance(row, dict):
            raise ValueError("AWC station row must be an object")
        site = row.get("icaoId")
        if not isinstance(site, str) or site not in STATION_REGIONS or site in stations:
            raise ValueError("AWC station response has an unexpected or duplicate station")
        stations[site] = ForecastPoint(site, _number(row.get("lat")), _number(row.get("lon")))
    if stations.keys() != STATION_REGIONS.keys():
        raise ValueError("AWC station response is missing configured stations")
    return stations


def parse_forecasts(
    raw: bytes, points: Sequence[ForecastPoint], models: tuple[str, ...], captured: int,
) -> dict[str, ForecastRows]:
    parsed: JsonValue = json.loads(raw)
    rows = parsed if isinstance(parsed, list) else [parsed]
    if len(rows) != len(points):
        raise ValueError("Open-Meteo forecast does not match the requested station count")
    result: dict[str, ForecastRows] = {}
    for index, (point, row) in enumerate(zip(points, rows, strict=True)):
        if not isinstance(row, dict) or row.get("location_id", 0) != index:
            raise ValueError("Open-Meteo forecast response order differs from request")
        if row.get("utc_offset_seconds") != 0:
            raise ValueError("Open-Meteo forecast time axis must be UTC")
        if station_distance_km(
            point.latitude, point.longitude, _number(row.get("latitude")),
            _number(row.get("longitude")),
        ) > 60:
            raise ValueError("Open-Meteo grid coordinates do not match the requested station")
        hourly = row.get("hourly")
        units = row.get("hourly_units")
        if not isinstance(hourly, dict) or not isinstance(units, dict):
            raise ValueError("Open-Meteo response has no hourly data or units")
        times = hourly.get("time")
        if (
            not isinstance(times, list) or not 1 <= len(times) <= (MAX_LEAD_DAYS + 1) * 24
            or units.get("time") != "unixtime"
        ):
            raise ValueError("Open-Meteo response has an invalid time axis")
        indices = _synoptic_indices(times, captured)
        station: ForecastRows = {}
        for variable in VARIABLES:
            for model in models:
                field = f"{variable}_{model}"
                field_values = hourly.get(field)
                if (
                    not isinstance(field_values, list) or len(field_values) != len(times)
                    or units.get(field) != "°C"
                ):
                    raise ValueError(f"Open-Meteo response is incomplete for {field}")
                for position, valid in indices:
                    if field_values[position] is not None:
                        value = _celsius(_number(field_values[position]))
                        station.setdefault((valid, variable), {})[model] = value
        result[point.point_id] = {
            key: values for key, values in station.items() if len(values) >= 3
        }
    return result


def _synoptic_indices(times: list[JsonValue], captured: int) -> list[tuple[int, int]]:
    previous: int | None = None
    indices: list[tuple[int, int]] = []
    for position, valid in enumerate(times):
        if (
            not isinstance(valid, int) or isinstance(valid, bool) or valid % HOUR
            or previous is not None and previous + HOUR != valid
        ):
            raise ValueError("Open-Meteo forecast timestamps must be consecutive hours")
        if not valid % SYNOPTIC_SECONDS and captured < valid <= captured + HORIZONS[-1][1] * HOUR:
            indices.append((position, valid))
        previous = valid
    return indices


def parse_observations(
    raw: bytes, stations: Mapping[str, ForecastPoint], captured: int,
) -> ObservationRows:
    if not raw:
        return {}  # Valid HTTP 204 from AWC.
    text = raw.decode("utf-8-sig")
    if "<!DOCTYPE" in text or "<!ENTITY" in text:
        raise ValueError("AWC response must not contain XML entity declarations")
    root = ElementTree.fromstring(text)
    data = root.find("data")
    if root.tag != "response" or len(root.findall("errors/*")) or data is None:
        raise ValueError("AWC response has no usable METAR data")
    reports = data.findall("METAR")
    if data.get("num_results") != str(len(reports)) or len(reports) >= 400:
        raise ValueError("AWC response count is inconsistent or reached the endpoint limit")
    observations: ObservationRows = {}
    for report in reports:
        site = report.findtext("station_id", "")
        if site not in stations:
            raise ValueError("AWC response includes a station outside the request")
        point = stations[site]
        when = datetime.fromisoformat(report.findtext("observation_time", ""))
        if when.tzinfo is None or when.utcoffset() != UTC.utcoffset(when):
            raise ValueError("AWC observation time must be UTC")
        seconds = when.timestamp()
        latitude = float(report.findtext("latitude", "nan"))
        longitude = float(report.findtext("longitude", "nan"))
        if (
            seconds % SYNOPTIC_SECONDS
            or not captured - 25 * HOUR <= seconds <= captured
            or report.findtext("metar_type") != "METAR"
            or report.findtext("quality_control_flags/maintenance_indicator_on") == "TRUE"
            or not isfinite(latitude) or not isfinite(longitude)
            or station_distance_km(
                point.latitude, point.longitude, latitude, longitude,
            ) > 1
        ):
            continue
        for variable, field in zip(VARIABLES, TEMPERATURE_FIELDS, strict=True):
            measurement = report.findtext(field)
            if not measurement:
                continue
            key = site, int(seconds), variable
            value = _celsius(float(measurement))
            conflict = key in observations and observations[key] != value
            observations[key] = None if conflict else value
    return observations


def _number(value: JsonValue) -> float:
    if isinstance(value, bool) or not isinstance(value, int | float) or not isfinite(value):
        raise ValueError("weather response contains an invalid number")
    return float(value)


def _celsius(value: float) -> float:
    if not -100 <= value <= 70:
        raise ValueError("temperature is outside the supported physical range")
    return value
