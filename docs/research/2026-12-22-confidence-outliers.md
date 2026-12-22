# Confidence rating: outlying models and whole days

## Decision

Compare the 80% of models closest to the median when checking for conflicts in temperature, wind,
cloud cover and precipitation amount. The rain-occurrence check already used an 80% share.
Rate a day by its typical (median) hour instead of its least certain hour. A day is
High only when every compared hour is High. The conditions for High, the numeric limits and the rain-occurrence check are unchanged.

## Defect

The rating compared the highest and lowest model. That range can only widen as models are added.
With nine or ten models, one outlier marked an hour as Low. One Low hour then marked the whole day as Low.
On live data for Prague, Berlin, London, Madrid and New York on 22 December 2026, 39 of 40 days were Low
and one was not rated. After the change, 26 are Low, 13 are Medium and one is not rated.

## Test

- Forecasts: Open-Meteo Previous Runs API, archived 24 and 48 hours before the valid time, nine models
  (ten in Prague).
- Observations: airport reports from the Iowa Environmental Mesonet for LKPR, EDDB, EGLL, LEMD, ESSA, LOWW,
  KJFK and KORD.
- Periods in 2026: 20 March to 9 April, 20 June to 10 July, 20 September to 10 October, and
  20 November to 10 December. Total: 20,150 station-hours.
- An hour counts as wrong when the median forecast misses temperature by more than 3 °C, precipitation
  occurrence, wind speed by more than 15 km/h, or cloud cover by more than 60 percentage points.
- The 80% share was fixed before the first comparison. Intervals resample whole station-days.

| Rating | Share of hours | Wrong hours |
| --- | ---: | ---: |
| High | 0.2% | 20.9% |
| Medium | 31.4% | 21.8% |
| Low | 68.4% | 31.1% |

Hours that left Low were wrong 7.4 points less often than hours that stayed Low (95% interval 4.1 to 10.6).
Medium days had 19.4% wrong hours and Low days had 30.1%.

| Period | Medium | Low | Hours that left Low minus hours still Low |
| --- | ---: | ---: | ---: |
| Winter | 22.8% | 26.8% | -2.7 points (-8.4 to +2.9) |
| Spring | 23.5% | 32.5% | -8.0 points (-14.8 to -0.9) |
| Summer | 18.4% | 35.4% | -14.8 points (-21.3 to -7.4) |
| Autumn | 21.5% | 31.4% | -6.5 points (-12.9 to +0.1) |

## Rejected parts

- Using the 80% share for High as well. In spring and autumn those High hours were wrong more often than
  Medium hours, so High keeps the full range.
- Ignoring a minority of models that predict fog, rain or a thunderstorm among dry skies. An existing test
  protects that warning.

## Limits

The winter difference alone is not conclusive. Airports do not represent mountains or the southern hemisphere.
Automated cloud reports miss high clouds. Two models had no archived weather code, so the test derived it from
cloud cover and precipitation. The rating describes model agreement. It is not a probability of accuracy, and
it does not make the forecast itself more accurate.
