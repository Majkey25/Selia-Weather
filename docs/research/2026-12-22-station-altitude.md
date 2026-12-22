# Current temperature: station altitude

## Decision

Use station temperature, humidity and dew point only when the station is within 200 m of the altitude of the
selected place. Otherwise keep the model value, which Open-Meteo already adjusts for altitude.
Without a known altitude, the previous behavior applies. Wind, pressure, visibility and sky rules are unchanged.

## Defect

The app averaged up to three stations within 50 km and ignored altitude. A place at 1,900 m could show the
temperature of an airport in the valley.

## Test

- Ten-minute measurements from 244 ČHMÚ stations on 21 and 22 December 2026, sampled at whole hours.
- Each station was predicted from its three nearest neighbors, as in the app, and compared with its own
  measurement. Total: 9,725 cases.
- Model: Open-Meteo Best Match at the station coordinates and altitude.

| Method | Mean absolute error | Errors above 3 °C | Station more than 500 m higher or lower |
| --- | ---: | ---: | ---: |
| Previous app | 0.83 °C | 2.6% | 1.62 °C |
| Model only | 0.63 °C | 0.6% | 0.66 °C |
| Skip stations beyond 200 m | 0.63 °C | 0.7% | 0.73 °C |
| Skip stations beyond 100 m | 0.60 °C | 0.8% | 0.68 °C |
| Fixed 6.5 °C/km correction | 0.62 °C | 1.4% | 1.06 °C |

Stations at a similar altitude still help: within 100 m the error was 0.45 °C, against 0.59 °C for the model.
The 200 m limit keeps more measurements than 100 m for a similar error.

## Limits

The test covers two winter days in Czechia. Hourly model values for past hours can include newer runs than the
app had at that moment, which favors the model. The result does not cover other countries or seasons.
