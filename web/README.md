# Selia Weather · web
Standalone Czech-language installable web edition. No dependency installation, backend, key, analytics, Android build changes, deployment workflow or hosting changes. Serve this directory on HTTPS (or localhost); do not open it as a file.

```sh
cd web
python3 -m http.server 8000 --bind 127.0.0.1
# open http://localhost:8000/
node --test core.test.mjs
```

Search worldwide, manually permit device geolocation, save up to 20 favourites, view model-derived current conditions, 24-hour and daily forecasts. Best Match spans seven days. Known Czech cities can switch to ČHMÚ ALADIN CZ 1 km (two-day view); provider failure falls back to explicitly labeled Best Match. Search for the city to enable Czech routing: GPS alone is not treated as proof of country. Times use the selected location's timezone. A missing measurement is not displayed as zero. Precipitation in daily rows is the provider's daily total. No station-observed readings, radar, long-range ensembles, widgets, alarms or emergency warnings in this edition.

**Installation.** Open the served URL in iOS Safari → Share → Add to Home Screen → Open as Web App; Chromium can also install from its browser menu. Visit once online for offline support. Static files are precached under this directory only; bump the version in sw.js when changing the shell. The service worker never caches third-party API responses. The most recent valid forecast is kept separately on device; the place and preferred model must match, older values are labelled, expired current conditions are hidden and finished days/hours are excluded. Offline without a matching cache shows an empty state. A browser may evict local storage. Settings in this edition do not affect Android data.

**Privacy/licensing.** A search query goes to the Open-Meteo geocoder. Forecast requests contain the selected coordinate rounded to three decimal places. No automatic device geolocation. No data leaves the browser except when retrieving forecast/places and normal requests to the chosen static host. The server sees IP and request metadata. Attribution: [Open-Meteo](https://open-meteo.com/en/docs), [ČHMÚ ALADIN via Open-Meteo](https://open-meteo.com/en/docs/chmi-api), [GeoNames via geocoding API](https://open-meteo.com/en/docs/geocoding-api). Data under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/); Czech labels, formatting and date filtering by this application. The hosted [free API](https://open-meteo.com/en/terms) is only for noncommercial use and subject to rate limits. No ads or paid features. Commercial operators must secure appropriate terms and must not put a commercial key into the browser bundle.

**Release check:** Test search, model fallback and timezone display on iPhone, refresh while offline and verify no new dates/values are invented. The web edition is a separate preview, not a fully identical Android port.
