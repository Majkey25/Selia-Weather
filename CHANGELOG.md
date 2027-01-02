# Changelog

## [0.7.58] - 2027-01-02

- The current forecast shows wind speed and gusts together on Android and the web.
- When there is snow on the ground or the forecast shows snow cover, open Snow depth in the weather details to see the current estimate and the highest remaining hourly estimate for each day.

## [0.7.57] - 2026-12-29

- Radar playback reuses motion estimates on short loops and skips motion detection when two frames are identical. Nearby lightning searches skip empty rows.
- Widget refreshes skip expired forecasts. Weather history and warning checks reuse unchanged data while still checking when warnings take effect and expire.
- Android cancels stalled forecast and search requests sooner and avoids looking up the same place name for small location changes.
- On the web, switching hourly charts and reconnecting reuse the existing forecast display. Dragging the radar timeline skips unnecessary downloads when images load slowly.

## [0.7.56] - 2026-12-29

- Turning off Lightning returns you to the forecast layer, time and range you were viewing. If you started in Observed, you stay there.
- Cloud cover stays beside Lightning. Select it from either mode to open the cloud forecast, even when the playback panel is collapsed.
- The highlight in the bottom bar moves with the page as you tap or swipe between Weather and Radar.
- The forecast scrolls above the bottom bar so the controls no longer cover the hourly chart or its instructions.

## [0.7.55] - 2026-12-27

- Select Live in the radar lightning controls to view individual strikes on the interactive Blitzortung.org map. The map opens only on request. You can reload it or open it in a browser.
- Back returns to the radar. Android pauses playback while the live map is open. The web edition opens over central Europe. Android uses the approximate region in view.
- The satellite layer still shows five-minute areas. Blitzortung.org runs the separate live map. It can miss strikes or show them late and must not be used for warnings.

## [0.7.54] - 2026-12-27

- Android radar shows recent satellite lightning areas in violet and marks the previous interval with rings. The key shows the time, observation age and approximate distance to a visible area.
- Drag the timeline or play the observed radar to review matching five-minute lightning images. Return to the latest observation in one tap.
- Collapse the controls for a larger map. Choose Forecast, Observed or Lightning as the opening view. Add a distance ring from 10 to 100 km around the selected place.
- Radar settings remember layer opacity, lightning history, smooth transitions and touch feedback. The timeline gives feedback during manual changes.

## [0.7.53] - 2026-12-26

- Selia Weather is now RainReel on Android and the web. The update keeps saved places, settings and widgets.
- New exports use the RainReel name. You can still open existing web forecast files.

## [0.7.52] - 2026-12-26

- Turn on Lightning to follow the latest satellite detections on the radar. Android shows recent areas as bolts and the preceding five minutes as orange dots. The Czech web app shows the latest interval.
- Read the observation time separately from the rain radar. Old measurements expire, and moving the timeline hides the layer.
- Open the independent Blitzortung.org live map from the radar.

## [0.7.51] - 2026-12-26

- Speed up motion estimation and rendering between forecast images on supported ARM64 Android devices. Other devices keep the Kotlin implementation.
- Show estimated movement between consecutive hourly GDPS frames during web playback. The map labels each estimate. Pausing or selecting a time shows the original forecast image. Observations and reduced-motion playback use the original images.

## [0.7.49] - 2026-12-26

- Switch between the 24-hour overview, precipitation and wind without losing your place. Compare precipitation amounts and chances, or wind speed and gusts. Tap any hour to open its details.
- Find the current hour and the change of day more easily. Arrows mark today’s low and high beside the feels-like temperature.
- Show peak gusts in the hour they cover. The chart, details and alerts now use the start of that hour. Sustained wind stays at its forecast time.
- Draw only the hourly columns in and near the viewport. The chart keeps the same scale while you scroll.

## [0.7.48] - 2026-12-23

- See rain clearly on the radar. Light rain is now bright blue instead of near-black purple, roads no longer cover it, and ČHMÚ and GDPS maps show a color scale with rain amounts. The dark map has lighter land, borders and place names.
- Get the ČHMÚ radar measured every five minutes in Czechia more reliably. After one slow answer, the past radar showed a coarser substitute for at least five minutes. The app now waits longer and tries ČHMÚ again after 20 seconds.
- See more of the map. The radar controls are a quarter lower, the forecast length and playback speed open as short menus, and cloud cover has its own button on the map.
- Read the wind direction in words, such as "from the west", with an arrow that shows where the wind blows. The arrow in the weather details now points the same way.
- Find Ask AI at the end of the weather page, with a new icon. The bottom bar now holds only Weather and Radar. Weather history opens the history itself.
- See the forecast sooner after an update. On a test phone, a cold start took about 0.3 s instead of 0.6 s. Android now prepares the app's own code during installation, the saved forecast loads while the screen is being built, and confidence ratings no longer hold up drawing.
- Switching tabs or refreshing no longer redraws the whole app. A slow weather station no longer delays a new forecast.

## [0.7.47] - 2026-12-22

- Load the radar again after you choose another place. Since 0.7.43, the map moved to the new place but stayed empty.
- Show a more accurate current temperature in hills and mountains. Stations more than 200 m higher or lower no longer replace the local value.
- Rate forecast confidence without letting one or two outlying models or a single uncertain hour mark the whole day as Low. High keeps its strict conditions.
- Keep the forecast, open details and radar view when your followed location shifts by less than 1 km.
- Save about 1.5 MB on each check for Czech weather warnings, which runs every 15 minutes. The app no longer downloads an unchanged warning file again.
- Open notifications and widgets in the running app instead of stacking another copy of it.
- Check for alerts every 15 minutes again after an outage, and keep widgets current when background location is off.
- Apply the text size setting to sheets and dialogs. Draw the Moon with the correct side lit. Keep the radar view and the search text when you rotate the phone.
- Explain when the forecast source cannot be reached. Stop loading animations that ran on hidden pages.
- Halve the GitHub download to 24 MB. It now supports ARM phones and tablets; devices with Intel or AMD processors can use Google Play.

## [0.7.46] - 2026-12-19

- See strong winds and peak gusts in the daily forecast without opening the day. Rain, snow and storm information stays visible.
- Forecast alerts now show the local time without a date. Alerts for another day include the weekday. Rain and snow alerts name the expected weather when the forecast supports it.
- If a forecast changes for the same hour, a visible precipitation notification updates silently. Dismissed alerts stay closed.

## [0.7.45] - 2026-12-12

- Use the same cloud color for overcast skies, rain, drizzle, and snow. The sun stays yellow in the forecast and widget, even behind a cloud.
- Make the difference between mostly sunny and partly cloudy clearer. Fog and thunderstorms now have their own cloud symbols.

## [0.7.44] - 2026-12-12

- Clear the previous forecast and retry delay when you switch locations. Choose another location or retry if the forecast fails to load.
- Show the last update in the forecast location's time zone. Omit rain chances from the chart and widget when an hour is missing or repeated.
- Skip conflicting hourly readings in weather alerts. Keep a delayed morning briefing separate from the next day's alarm.
- Generate weather history CSV files faster by formatting shared details once per export.

## [0.7.43] - 2026-12-12

- Match daily icons to the precipitation types forecast throughout the day. Keep brief intense showers visible beside the prevailing sky.
- Show daily fresh snowfall in the list and day details. Tap the next rain or snow period above the hourly graph to open its first hour.
- Align hourly precipitation icons, model comparisons and alerts with the same time interval.
- Check radar images against the visible map before switching providers. Handle views across the date line and clear mismatched layers after a failed switch.

## [0.7.42] - 2026-12-10

- Use hourly ČHMÚ ALADIN precipitation and cloud images for Czech forecast maps. Show the available duration when it is shorter than the selected window.
- Recover from slow forecast sources and missing or unreadable images across playback ranges.
- Smooth transitions between hourly images and keep the timeline in step with the map.

## [0.7.41] - 2026-12-10

- Prepare radar frames before their playback step, keep the current image visible during loading, and reduce flashes in the radar map and controls.
- Keep the 24-hour precipitation animation moving when individual model images time out. Flag missing frames and keep their original times on the slider.
- Add ČHMÚ radar observations every five minutes and a separate one-hour nowcast with ten-minute steps for Czech locations.
- Use ČHMÚ ALADIN hourly precipitation images for the 24-hour window in Czechia, with the established forecast sources available as fallbacks.

## [0.7.40] - 2026-12-10

- Add forecast radar windows for 6, 24 and 72 hours with independent playback speeds and a cloud-cover layer.
- Play each available frame in the 6- and 24-hour windows, with smoother movement between model frames and a compact map controller.

## [0.7.39] - 2026-12-08

- Show sustained drizzle, rain and snow in the daily forecast, including overnight periods. Combine precipitation types when several are expected and show when the day is mostly overcast.

## [0.7.38] - 2026-12-04

- Add a temperature outlook under the daily forecast with 7-, 14-, and 28-day scenario ranges, a six-month seasonal outlook, and a 12-month climate reference.

## [0.7.37] - 2026-11-30

- Redraw the forecast sun with a solid center and rounded rays that stay distinct in small icons.
- Explain when the Czech ALADIN series switches to ECMWF IFS HRES and stop requesting retired BOM forecast data.

## [0.7.36] - 2026-11-30

- Show which forecast hours have low confidence and why. Distinguish model agreement from rain chance.
- Use the correct local day for rain, gusts, and thunderstorms near midnight. Preserve newer saved forecasts when refreshes overlap.
- Announce the selected radar time and let screen reader users step between two available frames.

## [0.7.35] - 2026-11-27

- Recenter the radar immediately when Android animations are disabled.

## [0.7.34] - 2026-11-26

- Check automatic location at most every five minutes while the app is open. Reuse recent Android fixes and try the network provider before GPS.

## [0.7.33] - 2026-11-25

- Suppress repeated notifications for continuous forecast conditions. Keep official alerts quiet when previously delivered warnings are removed or return unchanged.

## [0.7.32] - 2026-11-25

- Put past radar on the left and the forecast on the right, with distinct time icons.
- Reuse forecast images on nearby map pans, fit requests to the map area, and prefetch frames during playback.

## [0.7.30] - 2026-11-24

- Show forecast snowfall directly in the hourly and daily outlooks. Small amounts display as less than 0.1 cm in metric mode.

## [0.7.29] - 2026-11-21

- Keep forecast sun icons bright yellow in every theme and add a dark outline for contrast.

## [0.7.28] - 2026-11-21

- Use slate blue for cloud icons in light and dark themes.

## [0.7.25] - 2026-11-01

- Configure transparent system bars, contrast and display-cutout handling through the activity theme instead of deprecated system-bar color setters.
- Preserve edge-to-edge layout in the weather screen and widget editor with runtime window and keyboard checks.
- Add optional Follow current location mode for forecasts and background alerts, with separate permission disclosure and fresh-location checks before delivery.
- Update the research CA bundle to remove a compromised emSign trust root.

## [0.7.24] - 2026-10-31

- Upgrade to Android Gradle Plugin 9 and built-in Kotlin while retaining release code and resource shrinking.
- Verify the Gradle distribution checksum and use the recommended WindowCompat edge-to-edge API in the app and widget editor.
- Remove the unused graphics-path dependency from release builds instead of packaging its stripped native libraries.
- Keep system icons readable when changing themes in an open sheet without resetting its contents.
- Update the research test dependency to fix the reported insecure temporary-directory handling in pytest.

## [0.7.23] - 2026-10-31

- Put location search and results above saved places, keep the sheet height stable, and avoid flashing empty results during debounce.
- Keep widget controls and color dialog buttons reachable with the keyboard open, hide floating navigation while typing, and preserve independent appearance editor scroll positions.
- Keep the last valid color preview while editing incomplete HEX values.
- Use consistent, contrast-checked weather icon colors, including yellow sun and green clouds.
- Prevent blank radar frames when changing model runs or interrupting a crossfade. Keep the provider's real forecast times and normal playback transitions.
- Refresh radar metadata after rejected model images while retaining usable frames and playback. Bound automatic recovery and preserve provider rate-limit protection.
- Fall back to usable global model images after exhausted European image recovery, showing their actual six-hour intervals and preserving provider backoff.
- Enable optimized release resource shrinking alongside existing code shrinking and obfuscation.

## [0.7.22] - 2026-10-26

- Load independent forecast and observation sources concurrently, and show an initial provider forecast while enrichment finishes when no saved forecast exists.
- Keep fresh saved weather on activity recreation; manual refresh and stale forecasts still fetch new data.
- Move the forecast payload out of settings, preserving existing saved data and keeping cache parsing outside the location lock.
- Run notification receiver work off the main thread, finish asynchronous broadcasts on failure, and remove duplicate startup scheduling.
- Preserve forecast calculations, observation checks and confidence thresholds.

## [0.7.21] - 2026-10-24

- Remove external donation actions from Google Play builds while keeping optional support in GitHub APKs.
- Keep privacy, terms, refunds and cookie information available through a separate payment-free legal page in the Google Play edition.
- Remove donation advertising from Google Play descriptions and test both distribution channels in CI.

## [0.7.20] - 2026-10-23

- Use the Android system chooser for weather archive sharing, without assigning AI identities from package names or app labels.
- Preserve the archive disclosure, CSV attachment and temporary read-only permission for the selected app.

## [0.7.19] - 2026-10-22

- Reject invalid forecast dates, times and time zones before caching, including malformed older cache entries.
- Keep widget updates available when a custom-image provider stalls, using the configured background after a bounded wait.
- Show installed Android app labels in the AI chooser instead of assigning trusted brand names from package names. Labels do not verify the app publisher.
- Bound research HTTP responses and reject station identifiers that could escape cache paths.

## [0.7.18] - 2026-10-22

- Distinguish light rain with two diagonal streaks while keeping three small droplets for drizzle. Verify app and widget rendering at small sizes in both light and dark themes.
- Preserve documented mixed rain/snow shower reports, including separate rain and snow shower groups. Keep both phases through current observations, cached conditions, localized labels and confidence comparisons without inferring rainfall amounts or probabilities.
- Preserve stronger rain and snow intensities in daily aggregates regardless of hourly ordering. Keep the existing representative daytime icon selection unchanged.
- Keep mixed-shower widget labels readable in all five supported languages.
- Include the merged device-location timeout fix so a failed lookup is reported without swallowing parent cancellation.
- Keep numerical forecast weights and confidence thresholds unchanged. These fixes correct source interpretation and aggregation; they do not establish a new independent forecast-skill gain.

## [0.7.17] - 2026-10-15

- Preserve observed sky obscuration (OVX/VV) instead of displaying clear sky or inventing 100% cloud cover. Keep explicit rain, snow, fog and modeled storm safeguards; retain observation time through cache and widget labels.
- Recognize mixed rain and snow in nearby METAR reports, with a distinct icon and localized intensity labels. Do not infer precipitation amounts or probabilities from present-weather codes.
- Compare observed and modeled conditions only at matching times. Keep mixed and freezing precipitation distinct in confidence checks; explain unobservable sky without claiming high confidence or a false model disagreement.
- Validate precipitation probabilities before integer conversion. Reject out-of-range values rather than displaying them as valid percentages.
- Keep model sky attribution when a partial METAR cloud bound does not constrain it. Do not present an unchanged model sky as a new station measurement.
- Retain the available model count when the following precipitation interval is missing; confidence remains limited. Include the signed binning residual in research Brier diagnostics without changing raw scores or acceptance gates.
- Keep learned cloud/rain corrections disabled: the independent November confirmation still fails acceptance gates. No new global accuracy or calibrated-confidence gain is claimed; see the [results and limitations](docs/research/2026-10-15-cloud-rain-confirmation.md).

## [0.7.16] - 2026-10-15

- Promote the tested current-sky fallback fix from 0.7.16-beta.1 to the production release. Application behavior is unchanged from the beta; rainfall amounts, probabilities, model weights and confidence thresholds remain unchanged.

## [0.7.16-beta.1] - 2026-10-14

- Recover a complete, exactly time-matched regional sky sample when the preferred current response has missing or invalid required fields. Keep valid rain, fog, snow and storm reports as vetoes against a dry fallback.
- Keep rainfall amounts, probabilities, model weights and confidence thresholds unchanged. The newly tested rain alternatives increased missed rain or false alarms and were rejected; this beta does not claim a new measured forecast-accuracy gain.
- Publish this iteration as a prerelease for testing only. Do not replace the pending production release or configure automatic production promotion.

## [0.7.15] - 2026-10-14

- Stop letting one Czech regional member replace the multi-model hourly sky estimate. Keep ALADIN among the contributors, with existing current-observation, precipitation and hazard safeguards.
- Verify the smaller hourly-cloud error on an independently frozen July 2026 six-station comparison. This is not proof of worldwide or next-hour superiority; the separate current-condition path is unchanged. See the [study and limitations](docs/research/2026-10-14-hourly-sky-override.md).
- Reject the tested rainfall-preservation change because it increased false alarms and amount error. Rainfall amounts, probabilities, confidence thresholds and learned-weight export gates remain unchanged.

## [0.7.14] - 2026-10-14

- Distinguish drizzle droplets, light/moderate/heavy rain and light/moderate/heavy snow in the app and widget. Add snowfall and snow-shower intensity names in all five languages, using source weather codes rather than guessing from hourly totals.
- Make the partly cloudy and mainly clear cloud opaque so it covers the sun or moon behind it.
- Keep available per-model inputs visible for past hours and days. Historical model values are not a verified score of the originally issued forecast; confidence thresholds remain unchanged.
- Evaluate frozen probabilistic cloud/rain pools against independent Czech station observations. Keep these research candidates out of Android: cloud coverage and rain validation gates still fail.

## [0.7.13] - 2026-10-14

- Recognize observed drizzle mixed with rain and additional rain/hail thunderstorm METAR groups instead of dropping their present-weather report. Keep combined precipitation labels in all five languages; do not infer rainfall amounts or probabilities from these codes.
- Preserve freshness, distance, unknown-token and mixed freezing/snow safeguards. Forecast confidence thresholds and learned cloud/rain weights are unchanged.
- An external October 2025 cloud-map check did not establish superiority over the raw mean/median and worsened one station's day2 error. Reject that candidate; this release fixes observation ingestion, not worldwide forecast skill.

## [0.7.12] - 2026-10-14

- Recover an incomplete radar forecast run by trying one previous, still-fresh advertised run after the existing uncached image retry fails. Keep the selected forecast time and horizon, report the actual run, and retain the last valid raster if recovery fails. Never substitute observed radar for a future forecast.

## [0.7.11] - 2026-10-14

- Show widget rain probability for the interval containing the current time, not the hour that already ended. Missing or duplicate interval boundaries remain unknown instead of borrowing a later forecast.
- Schedule rain and drizzle codes at their actual valid time. Keep preceding-hour rainfall amounts and probabilities at their interval start; preserve the configured notification lead time.
- Decode forecast alert times using the provider's response offset across daylight-saving changes. Continue displaying notification times in the location's civil time zone.
- Round total cloud percentages consistently with the fallback sky calculation instead of truncating them below category boundaries. This is a small numerical consistency correction, not a new meteorological estimator. Confidence thresholds and learned-weight validation gates are unchanged.

## [0.7.10] - 2026-10-14

- Show the source's light, moderate or heavy rain, drizzle, freezing precipitation and shower descriptions throughout the app and widgets, in all five supported languages. Do not equate a small hourly total with drizzle.
- Preserve exact precipitation codes supported by a strict model majority. When intensities differ within a family, retain the strongest intensity supported by a strict majority instead of always falling back to light rain.
- Stop counting ordinary and freezing precipitation as full condition agreement. Keep confidence thresholds and precipitation probabilities unchanged.
- Measure pending radar loading time from the last successful tile progress. Retry a pending forecast image-decoding failure once without HTTP cache; retain the last valid raster and timestamp if recovery fails. Keep normal tile caching, source limits and observation/forecast separation.
- The frozen August/September kernel replay changes intensity codes, not cloud percentages or rainfall amounts. Learned forecast weights remain disabled; this release does not establish a new cloud/rain accuracy gain.

## [0.7.9] - 2026-10-14

- Check the original provider's wet or missing precipitation before selecting regional dry-sky conditions. A small positive multi-model rainfall blend must not erase that safeguard and incorrectly replace a cloudy forecast with clear sky.
- Preserve rainfall amounts, hazard safeguards and confidence thresholds. This fixes an order-dependent sky-selection defect; it does not enable learned weights or establish worldwide forecast superiority.

## [0.7.8] - 2026-10-13

- Validate total cloud cover before integer conversion, matching the cloud-layer checks. Invalid optional hourly totals remain unknown; an invalid mandatory current total is rejected explicitly. Valid fractional values retain their existing display conversion.
- Forecast weights and confidence thresholds are unchanged. This boundary fix does not establish a meteorological accuracy gain.

## [0.7.7] - 2026-10-13

- Reject cloud-layer percentages outside 0–100 before integer conversion. Invalid layer readings remain unknown without discarding valid forecast hours or days.
- Correct regional metadata for European Russia and Iran. Keep the available API model list unchanged, including Russian locations across the date line.
- Keep the radar playback button's localized accessible name constant while its pressed state identifies active playback.
- Allow applying automatic widget text colours after an invalid manual HEX draft is replaced by valid rendered colours. Keep validation for accents, backgrounds and manual colours.
- Show the actual morning-briefing enablement state when background-coordinate consent is absent, without changing that consent.
- Keep a successfully downloaded weather archive available when optional local cache storage fails. Preserve response limits and the offline fallback for failed downloads.
- Reject mismatched forecast units before comparison with station observations in the research pipeline. The frozen September cloud replay remains unchanged; this release does not enable learned forecast weights or claim a measured cloud/rain accuracy gain.

## [0.7.6] - 2026-10-13

- Compare current conditions with hourly model agreement only when their valid times match. Show both times in the model comparison when a newer quarter-hour condition is displayed. Genuine model disagreement and confidence thresholds are unchanged.
- Stop treating a nearby station's ten-minute rainfall total as proof that rain is falling now. Preserve its measured amount and timestamp; explicit METAR rain and drizzle reports still correct current conditions.
- Exclude negative model wind speeds from agreement metadata as well as the calculated speed. An invalid extra source no longer hides the comparison of valid models.
- Average nearby stations' scalar wind speeds without cancelling opposing directions into false calm. Preserve the existing station selection, distance weights and circular direction calculation.
- Skip only the malformed METAR report when its timestamp is outside the supported range, retaining other stations and an earlier valid report instead of failing the forecast refresh.
- Apply regional radar metadata as soon as it arrives instead of waiting for an unrelated global request. Keep valid forecast playback running when an inactive observations cache expires, and retain a still-valid raster while a replacement model run loads.
- Preserve pasted RGB/ARGB widget colours with surrounding whitespace. Refresh cached widget displays after the device time or timezone changes without fetching weather again.
- Keep a delayed morning forecast preparation from rescheduling today's notification to tomorrow. Preparation refreshes data without replacing the independently scheduled delivery alarm.

## [0.7.5] - 2026-10-13

- Keep instantaneous weather conditions separate from preceding-hour rainfall totals. Preserve a strict liquid-precipitation majority when models disagree between drizzle, rain and showers instead of turning it into dry sky.
- Reject model-response time joins with incompatible UTC offsets. Keep the provider forecast when the timestamps cannot be safely matched.
- Show uncertainty in the next-rain outlook when a minority model predicts trace precipitation, rather than promising a rain-free next 24 hours. Preserve the provider's precipitation probability; model vote counts are not calibrated rain probabilities.
- Calculate hourly wind speed from the median of valid model speeds instead of cancelling opposing model directions. Keep circular direction handling, minimum-source safeguards and confidence thresholds unchanged. On the September six-station comparison, wind-speed MAE fell by 5.4% at nominal 24 hours and 7.1% at 48 hours. This is not a worldwide or all-weather accuracy claim.
- Recognize documented modern NOAA station sources in the independent observation validation pipeline. Keep unknown sources and failed quality checks excluded.
- Use the trained linear estimator for research precipitation amounts instead of applying linear weights to a different, weighted-median estimator. No learned production weights are enabled by this correction.
- Remove numerical-zero optimizer weights before counting fitted sources. Floating-point residue must not pass the research minimum-source gate as another model.

## [0.7.3] - 2026-10-12

- Explain hourly confidence with named model predictions, cloud cover, wind, temperature and rainfall for the displayed forecast interval. Keep confidence thresholds unchanged and include the condition actually shown for the current hour.
- Use an explicit Czech ALADIN seamless source for eligible short-range sky conditions instead of an unvalidated global dry-sky vote. Preserve wet forecasts, fog and hazards, reject incomplete intervals, and retain sky-source information through the cache. This is a regional baseline, not a demonstrated accuracy improvement.
- Compact radar controls on small screens and put secondary controls in the details drawer. Preserve the last valid raster on loading failures and avoid healthy-frame status messages shifting the map.

## [0.7.2] - 2026-10-12

- Preserve a strict majority of the models' dry-sky weather categories instead of replacing their classification with generic cloud-percentage thresholds. Keep precipitation and hazard safeguards.
- Include the provider's documented heavy-thunderstorm code in model comparisons instead of excluding those reports.
- Calculate wind disagreement from actual model pairs, not artificial corners formed by combining unrelated extremes. Keep confidence thresholds unchanged.
- Restore weather-coloured hourly icons while retaining the light/dark gradients, bordered panels and saved appearance settings. Drizzle uses dotted drops; rain uses streaks.
- Capture cloud cover and weather categories for future forecast validation. Replay legacy captures unchanged and keep categorical codes out of scalar error scores. No new learned forecast weights are enabled without validation.

## [0.6.2] - 2026-10-12

- Keep daily wind summaries valid when model inputs are incomplete. Do not display a provider's wet duration for a daily rainfall total recalculated from different model inputs.

## [0.6.1] - 2026-10-12

- Preserve unsaved custom appearance colours, text size and corner settings when Android restores the screen.

## [0.6.0] - 2026-10-11

- Join observed radar and DWD precipitation forecasts in one timeline. Use actual snapshots and accumulation intervals, retain the last valid frame on failures, and stop hidden-map requests. Improve fullscreen controls, keyboard navigation, timezone updates and short-screen layout.
- Simplify the weather overview and navigation. Keep four forecast days initially, basic hourly metrics visible, and technical fields under Advanced details. Clarify daily confidence and next-rain summaries.
- Offer installed, compatible ChatGPT, Gemini, Claude and Grok apps after archive-sharing consent. Share a CSV and an app-language question through Android; the recipient controls attachment support. Keep missing archive days distinct from zero rainfall.
- Improve widget contrast across gradients and light backgrounds, resized clock/date headers and bounded custom-image decoding. Match Material theme previews to rendered colors and label the full-row automatic-text switch.
- Reject outdated morning-briefing deliveries after the configured time changes. Show Android-blocked notification categories without changing saved preferences.
- Keep location hardware optional so devices using manually selected places are not excluded by Google Play hardware filtering.
- Keep cloud observations from the same report and invalidate incompatible model cloud layers. Preserve the provider's apparent-temperature estimate instead of shifting it by a station temperature difference.
- Avoid unnecessary forecast parsing on resume and defer Czech station metadata until needed. Reuse the parsed forecast after current-condition correction, defer collapsed moon details, and bound retained radar layers during scrubbing.
- Correct daily precipitation aggregation, station/time identity in wind backtests and exact-hour NOAA rain alignment. Purge observations dated at or after forecast issuance and refit validation folds using past-only coverage. The corrected diagnostic replay accepts 15 of 28 evaluations; no unvalidated forecast weights are enabled.

## [0.5.1] - 2026-10-11

- Refine the gradient forecast layout with a compact location picker, hourly graph, navigation and model-agreement indicators for every day and hour. Keep current-condition icons and accessibility descriptions consistent.
- Use predominant daytime conditions for the daily icon. Retain whole-day precipitation and storm warnings; distinguish drizzle from rain in the app and widgets.
- Extend the DWD precipitation map to a 48-hour target, with an honest available-horizon label, hourly European and six-hour global totals. Keep the map full-canvas with floating controls, including a visible fullscreen timeline and font-scaled header spacing.
- Combine rainy-day clothing and umbrella advice into one sentence in English, Czech, German, Spanish and French.
- Confidence remains a model-agreement estimate, not a validated accuracy probability. Forecast values and learned-weight validation gates are unchanged.

## [0.5.0] - 2026-10-07

- Redesign the forecast with softer light/dark weather gradients, outlined weather icons and a compact hourly chart. Keep radar controls, details and app-style widgets consistent with the selected theme.
- Add System, Light and Dark appearance modes, independent light/dark presets, AMOLED, custom hex colours, font styles, text size and corner controls. Block custom palettes with unreadable text.
- Show confidence for each forecast day and hour. Tap an hour for details; tap its confidence chip for the compared model ranges and limitations.
- Base confidence on complete hourly model inputs, temperature/wind/cloud/rain disagreement, forecast lead time and download age. Missing or partial inputs remain explicit. This is an agreement estimate, not a validated accuracy probability; forecast values and calibration gates are unchanged.

## [0.4.4] - 2026-10-05

- Fetch the three nearest ČHMÚ station observations concurrently, retaining their selected order, per-source fallback and timeouts.

## [0.4.3] - 2026-10-05

- Ask before background alerts and morning briefings reuse saved coordinates, including after an update on Android 10. Keep previous alert settings and provide an off switch in Notifications.
- Explain location recipients before GPS permission and clarify local data deletion in the privacy policy.

## [0.4.2] - 2026-10-04

- Choose a daily briefing time in Notifications → Morning briefing. Prepare its forecast beforehand and deliver from the cache at the chosen time.
- Expire missed briefings after 30 minutes and suppress duplicate delivery for the same day.
- Set a separate rain lead time and probability threshold. Default to the next hour and avoid alerts from a single weak model signal alone.
- Schedule cached rain checks through Android alarms alongside background forecast refresh. Add the Android Alarms & reminders shortcut for timely delivery on Android 12+.

## [0.4.1] - 2026-10-01

- Restore rain and official-warning background checks after reboot or app updates even when morning briefing is off.
- Keep the valid forecast when a daily rain probability is missing. Show the missing probability as unavailable instead of zero, and avoid unsupported no-umbrella advice.
- Add Background delivery guidance and a shortcut to Android app settings, including Huawei/Honor launch restrictions.

## [0.4.0] - 2026-09-24

- Group settings into Notifications, Official warnings, Appearance, Units, Language, Widgets, and About. Keep thresholds in focused notification submenus and return to the parent menu with Back.
- Swipe between Weather, Radar, and Ask AI. Keep scroll positions and the radar WebView, cancel superseded tab animations, and leave map drags and fullscreen gestures to the radar.
- Add weather-reactive colours, Ocean/Sunset/Forest gradients, and Material/Minimal styles. App-style widgets follow the choice; explicit widget backgrounds remain unchanged.
- Revalidate the retained AI archive on return and app resume without clearing the question or date range. Clear keyboard focus when leaving the tab.

## [0.3.1] - 2026-09-24

- Coalesce rapid radar timeline changes instead of starting tile loads for every crossed position. Keep the selected frame through background/resume and prevent superseded frames from moving the slider.
- Move Weather warnings directly below View all weather details, before Weather history.
- Give the widget temperature more room, use accurate preview sizes, and render the editor preview through the same native RemoteViews as the widget. New widgets start with the app-style gradient; saved customizations remain unchanged.
- Refresh Play screenshot artwork using real app screens and public Prague history data.
- Quarantine invalid cumulative rainfall from an affected model/run without discarding valid fields from other sources. Keep missing rainfall distinct from zero and retain all production calibration gates.
- Add a research-only forward-validation comparison of location-specific and regional model weights. It is not a new untouched accuracy validation and does not activate runtime weights.

## [0.3.0] - 2026-09-23

- Replace sampled future-map interpolation with official DWD precipitation grids: hourly ICON-EU in Europe and six-hour ICON elsewhere. Keep observed radar separate, preload animation frames, refresh expired runs, and show explicit tile failures.
- Show four days initially, with an option to expand the full forecast. Move weather details and history below the daily overview.
- Use shorter hourly summaries for rain, snow, wind, visibility and UV. Keep technical model disagreement inside the precipitation explanation. Add total cloud cover and preserve unavailable feels-like values.
- Add configurable rain, cold, temperature-drop, heat, wind and UV advice with separate Android notification channels. Keep morning briefing optional.
- Add official ČHMÚ warnings matched through ČÚZK administrative areas and NWS point warnings in the US. Unsupported sources remain explicit; the app is not an emergency-alert service.
- Fix offset timestamp parsing on Android 10 for station observations, warning feeds and calibration data. Preserve forecast validation gates; no new accuracy claim or unvalidated model weights.

## [0.2.0-beta.24] - 2026-09-12

- Add inner spacing and wrapping to highlighted hourly rows, keeping text away from rounded edges and allowing the time column to grow with text size.
- Show precipitation for the hour beginning at each displayed timestamp in daily details and the 24-hour chart. Read amounts, probability, components and model spread from the matching interval-ending source record; do not shift instantaneous temperature or conditions.
- Keep missing, duplicate or invalid interval endpoints unavailable. Preserve source timestamps and cached forecast data.

## [0.2.0-beta.23] - 2026-09-08

- Preserve a strict majority of valid model weather codes when cloud or precipitation amounts are missing. Reject fractional and unsupported codes before counting; do not change precipitation amounts or probabilities.
- Keep explicit local METAR weather alongside recognized vicinity or recent-weather groups. Nonlocal groups alone never become local rain, and unknown or mixed-phase groups still fail closed.
- Keep fresh ČHMÚ temperature and rain-gauge observations when humidity is unavailable. Retain the gauge's original timestamp and do not substitute ten-minute totals into the forecast's fifteen-minute interval.

## [0.2.0-beta.22] - 2026-09-08

- Add per-widget system, numeric, padded, ISO, readable and custom date formats, plus system, 12-hour and 24-hour clock formats. Validate custom patterns before saving and preserve existing widget defaults.
- Keep hourly cloud layers with the model contributors that determine the total-cloud median. Do not mix independent layer medians or unrelated Best Match fallback values.
- Preserve missing layers as unknown and retain the complete provider cloud group when there are too few valid total-cloud contributors.
- Preserve provider-specific cloud-layer definitions, current sky observations, precipitation and probabilities. No additional data requests or newly learned weights.

## [0.2.0-beta.21] - 2026-09-08

- Show how many contributing models predict a nonzero precipitation amount and their amount range in expanded hourly details, including trace amounts.
- Compute this optional information from the already downloaded model data. Keep forecasts, provider probabilities, component blending and advice unchanged.
- Preserve old caches and ignore malformed or misaligned optional spread metadata. Model agreement is descriptive, not a calibrated probability or accuracy guarantee.

## [0.2.0-beta.20] - 2026-09-08

- Keep the model precipitation map usable across an hour boundary by retaining one additional forecast sample. The ten-minute cache limit and minimum twelve-hour horizon remain enforced.
- Explain that precipitation amounts and probabilities use separate model guidance and can disagree.
- Record bounded, coordinate-free fetch diagnostics to investigate source timeouts. Check station freshness again after network requests finish.

## [0.2.0-beta.19] - 2026-09-08

- Keep drizzle, trace rainfall and snowfall visible in hourly summaries, the next-precipitation summary and optional morning advice. Do not derive a higher rain probability from an amount or condition code.
- Blend rain, showers and snowfall from the same model contributors as the total precipitation. Preserve unavailable components instead of borrowing another model's zero.
- Label hourly precipitation intervals explicitly and explain the 0.1 mm probability threshold. Restrict the next-precipitation summary to the following 24 hours.
- Reject suspect, missing, estimated and malformed ČHMÚ current measurements; retain usable provisional readings and their original timestamps. Variable wind reports are not fixed directions.
- Require checked ČHMÚ observations for calibration and exclude censored trace amounts from numeric rainfall truth. Keep provisional replay separate from validated evidence.

## [0.2.0-beta.18] - 2026-09-08

- Keep current conditions separate from the hourly forecast and daily summary. Remove sunshine-to-clear-sky guesses and prevent ten-minute station amounts from replacing fifteen-minute model totals.
- Preserve a strict majority of model drizzle reports even below 0.1 mm. Keep sky labels consistent with supported cloud-only blends and show trace precipitation as less than 0.1 mm (or 0.01 in), not zero. Provider rain probabilities are not inflated.
- Read explicit nearby METAR drizzle/rain reports, distinguish sea-level pressure from altimeter pressure, and stop treating partial-height CLR/CAVOK reports as zero total cloud. Reject invalid station humidity instead of converting it to zero.
- Add a 12-hour sampled model precipitation map alongside observed radar, load-before-swap animation, missing/stale-area warnings, controls below the map, and fullscreen mode.
- Share the full five-year archive with a custom question and selected UTC focus period. Confirm the disclosure before Android recipient selection; request answers in the app language. Preserve missing data and per-variable coverage across 15 archive metrics.
- Keep Ask AI compact, pin sheet back controls, group detailed statistics, and mark the actual current day/hour in the selected location's time.
- Add in-app links to privacy, terms, refunds and cookie pages, with accessible navigation and verified developer contact details. Include the complete Leaflet licence in the app.

- Connect validated, location-scoped learned weights to hourly forecasts through the checksum-linked Pages feed. Use actual model run times and response UTC offsets; reject stale, mismatched, or unvalidated inputs.
- Show the first calibrated hourly sample and its weights separately from current conditions. Keep live multi-model forecasts available when calibration is unavailable.
- Require nonoverlapping calibration selectors and sufficient holdout samples. Keep rainfall intervals and wind outside scalar calibration until their contracts are validated.
- Add NOAA GHCNh temperature observations and a frozen, reproducible East Asia comparison. Preserve the rejected candidate and per-station results; do not activate weights from pooled scores alone.

## [0.2.0-beta.17] - 2026-09-06

- Add a widget color picker with HEX input, swatches, RGB channels, and opacity. HEX input accepts values with or without a leading hash.
- Keep text readable on Light and opaque custom backgrounds with automatic contrast. Preserve manual colors, saved preferences, and unfinished HEX edits across recreation.
- Preserve current sky conditions and prevent older hourly values from replacing newer current readings. Independent station corrections remain active.
- Require sufficient source coverage and a strict majority for hazard consensus, retain freezing-rain/drizzle types, and classify hourly rain from its blended amount. Provider rain probabilities remain unchanged.
- Recalculate daily rain and snowfall totals from complete hourly data, retaining provider totals when coverage is incomplete. These are consistency fixes, not a validated forecast-accuracy claim.

## [0.2.0-beta.16] - 2026-09-05

- Open the five-year archive directly from the forecast screen. Select the last 30 days, 365 days, all data, or a custom inclusive date range to calculate rainfall totals and coverage.
- Share the full archive through the new Ask AI action with any installed app that accepts CSV attachments. Daily archive periods explicitly use UTC.
- Keep typed coordinates, map pins, and saved location drafts synchronized across rotation.
- Reject stale sunshine samples and invalid numeric forecast values. Validate device-location age with a monotonic clock.
- Read forecast/cache metadata consistently during concurrent updates. Replace archive caches atomically and preserve the previous archive when refresh is cancelled or cannot be saved.
- Match widget previews to selected fonts, alignment, and size. Improve selected-option accessibility and hourly data wrapping.
- Add an App style widget preset with the forecast's weather-aware gradient, adjustable corners, and content spacing.
- Fit widget temperatures to the available space at large text sizes and use matching portrait or landscape dimensions.
- Publish a reproducible 313-case temperature comparison with regional limitations. No new calibration weights or worldwide accuracy guarantee.
- Capture future model forecasts for research and compare them with independently sourced station observations. Missing observations remain unscored. WeatherNext 3 access and usage constraints are documented; it is not an active provider.

## [0.2.0-beta.15] - 2026-09-05

- Restore native downward dismissal of day details while preserving list scrolling and sideways day navigation.
- Use one continuous background for the 24-hour forecast and temperature graph.
- Show archive data coverage for daily totals, solar energy, humidity, and wind. Include missing-data guidance with ChatGPT exports.
- Keep shared CSV files independent so exporting another location never overwrites an earlier share. Retain up to 12 exports, pruning files older than seven days when a new export is created.

## [0.2.0-beta.14] - 2026-09-05

- Preserve provider rain probabilities and current precipitation intervals; incomplete hourly data no longer becomes a zero daily total.
- Prevent cancelled or superseded location requests from overwriting the forecast cache.
- Refresh stale forecasts when returning to the app and retain navigation and hourly detail across recreation.
- Add radar retry, request timeout, stale-frame validation, localized controls, and background playback pause. Keep tile failures visible.
- Release replaced WebViews and handle missing browsers safely.
- Explain snow, mixed precipitation, freezing rain, wind, visibility, feels-like temperature, and UV in hourly highlights. Allow long statistics to wrap.
- Preserve configured widget statistics when widening a tall widget and use correct night and partly-cloudy icons.
- Fix Android 10 widget loading by applying font and alignment in XML instead of unsupported RemoteViews methods. Make content toggle labels clickable and accessible.
- Let users customize existing widgets from Settings, including on launchers without a reconfiguration action.
- Run widget and morning-briefing network refresh through a bounded Android job with offline retry.
- Reject calibration exports outside explicitly evaluated regions, seasons, and lead times. Keep live calibration disabled until source run timestamps are available.
- Extend CI to release lint, R8, APK, AAB, and radar recovery checks. Release builds remain free of ads and Premium.

## [0.2.0-beta.13] - 2026-09-04

- Renamed the product to Selia Weather with the short Weather launcher label while preserving the existing package and app data.
- Replaced the spatial target views with one worldwide observed RainViewer radar with zoom, pan, animation, timeline, and coverage controls.
- Added a full-width highlighted plain-language summary to every expanded hour while retaining all available detailed metrics.
- Added accessible labels to both floating navigation buttons.
- Kept release Ads, UMP, Billing, Premium, and `AD_ID` payloads disabled and absent.

## [0.2.0-beta.12] - 2026-09-01

- Removed precipitation target and bullseye visuals from daily and hourly weather UI.
- Kept feels-like temperature visible in every hourly row and daily summary.
- Expanded each opened hour with a plain-language rain explanation and every available temperature, precipitation, wind, cloud, atmosphere, visibility, and ground metric.
- Added an opt-in 07:00 local morning briefing with clothing, umbrella, and sun-protection advice.
- Fixed a zero-height Leaflet map on older Android WebView versions while retaining live OSM and RainViewer tiles.
- Kept release Ads, UMP, Billing, Premium, and `AD_ID` payloads disabled and absent.

## [0.2.0-beta.11] - 2026-09-01

- Fixed current-condition fusion so each metric uses the nearest stations that actually report it.
- Combined fresh ČHMÚ and METAR observations in Czechia while retaining METAR coverage worldwide.
- Expanded the worldwide research cohort to three stations per region and added separate locked regional evaluations. No new calibration weights are published while the source corpus remains incomplete.
- Kept release Ads, UMP, Billing, Premium, and `AD_ID` payloads disabled and absent.

## [0.2.0-beta.10] - 2026-08-31

- Replaced the Czech-only radar page with a worldwide RainViewer map centred on the selected coordinate, a coverage mask, and the available two-hour observed timeline.
- Kept the 24-hour local precipitation field clearly labelled as a model forecast rather than radar.
- Added worldwide METAR correction for fresh temperature, humidity, dew point, pressure, visibility, cloud cover, and wind observations without inventing precipitation totals.
- Added worldwide forecast domains for Africa, South America, South and Central Asia, Russia and northern Asia, polar locations, and open ocean.
- Added checksum-verified schema-2 regional calibration support with local weighted calculation and fail-closed Best Match or diagnostic-median fallback.
- Added strict NOAA ISD and NASA GPM IMERG research parsers and production gates. No worldwide calibration weights are published until a matching seamless-model holdout passes.
- Kept release Ads, UMP, Billing, Premium, and `AD_ID` payloads disabled and absent.

## [0.2.0-beta.9] - 2026-08-31

- Added worldwide place search, current location, exact coordinates, local timezone handling, and an interactive world map picker.
- Kept ČHMÚ station correction and radar scoped to Czechia while routing other locations to models that cover them.
- Clarified mainly-clear and partly-cloudy icons with a visible sun or Moon behind the cloud.
- Added a verified six-model operational diagnostic feed pipeline with compressed, checksummed tiles.
- Added an unreleased on-device model-consensus prototype. It uses a robust median only when at least three model values are present, derives rain probability and sky condition locally, and falls back to Best Match. It is not a production calibration or an accuracy claim.
- Fixed the radar card aspect ratio so rain and cloud imagery stays undistorted without large letterbox gaps.
- Added an on-demand 24-hour Local rain field with 25 surrounding forecast points, model agreement, precipitation type, and Metric or Imperial details.
- Added a five-year NASA POWER archive with local summaries, daily rows, and CSV sharing through Android to ChatGPT or another selected app.
- Split Maps into observed Czech radar and a worldwide 24-hour multi-model precipitation forecast around the selected location.
- Added UV, freezing-level, boundary-layer, integrated-water-vapour, instability, showers, and ground values to Weather details.
- Replaced the temperature-only hourly strip with a 24-hour meteogram for temperature, precipitation, day or night, wind direction, and wind speed.
- Kept the smaller mainly-clear cloud blue and rebuilt the adaptive launcher foreground with a centred padded canvas for OEM icon masks.
- Added expandable hourly rows with precipitation amount, feels-like temperature, humidity, gusts, pressure, cloud layers, UV, and visibility.
- Forced release ads and purchases off while forecasts use the non-commercial Open-Meteo Free API. Debug builds retain test monetisation for QA.
- Added a native Settings action that asks the launcher to pin and configure the weather widget.
- Added worldwide calibration regions, kept verified global-capable provider families at every coordinate, limited CHMI ALADIN to Czechia, and excluded suspended KMA output.
- Added cached calculation provenance to Weather details: region, diagnostic or fallback mode, contributor count and IDs, and fallback reason.
- Added a reproducible Czech backtest preflight that validates dates, station/model cohorts, request budgets, and the immutable-month gate before downloading or locking a holdout.

## [0.2.0-beta.8] - 2026-08-29

- Renamed the app to Selia Vetra and shortened the launcher label to Vetra.
- Corrected current conditions with fresh observations from nearby ČHMÚ stations.
- Added recent-day navigation and updated the daily detail presentation.
- Reduced the launcher mark size and removed its background on launchers that support transparency.
- Added typed static-feed research tools with bounded cache and freshness checks.

## [0.2.0-beta.7] - 2026-08-28

- Enabled the production AdMob interstitial while keeping banner ads removed.
- Activated both one-time and monthly Google Play Premium products.

## [0.2.0-beta.6] - 2026-08-28

- Expanded the home forecast to the next 24 hours across midnight.
- Added bounded left/right paging between full-day hourly forecasts.
- Fixed Settings scrolling so every language, Premium, privacy, and support control stays reachable.
- Removed banner ads and retained only the fourth-return Maps interstitial for free users.

## [0.2.0-beta.5] - 2026-08-26

- Makes the Lightning radar toggle visibly active while strikes remain layered over rain or clouds.
- Adds accessible pressed-state semantics to the Lightning control.

## [0.2.0-beta.4] - 2026-08-26

- Renamed the Play listing to Selia Weather and shortened the launcher label to Selia Wx.
- Always show separate one-time and monthly Premium buttons, even while Google Play pricing is loading.
- Decoupled Play Billing from AdMob configuration while keeping advertising disabled without production IDs.

## [0.2.0-beta.3] - 2026-08-26

- Kept the complete launcher artwork inside the Android adaptive-icon safe zone on OEM launchers.
- Fixed approximate and precise location fallback across enabled network and GPS providers.
- Fixed widget host resizing and added Minimal, Material, Pixel, and Cupertino presets with selectable font styles.
- Completed a locked 90-day training and 30-day holdout model backtest; rejected every unsafe precipitation blend and kept production weights disabled until nationwide truth coverage passes.

## [0.2.0-beta.2] - 2026-08-25

- Rebranded the app as ALADIN weather with public package `com.majkeylab.weatheraladin`.
- Added system-aware English, Czech, German, Spanish, and French UI support.
- Kept lightning available as an independent overlay on rain and cloud radar layers.
- Added a horizontal 20-hour forecast, expanded 14-day rows, and preserved full-day hourly details.
- Rebuilt the widget around one resize-safe layout and added per-widget colours, opacity, gradient or image backgrounds, text scale, alignment, label, and data visibility.
- Added an optional Buy Me a Coffee link that grants no entitlement.
- Added exact saved map points, Metric and Imperial display units, full weather and Moon details, and advanced forecast variables.
- Added consent-gated Google test ads in debug plus Google Play lifetime and monthly ad-removal products. Production ads stay disabled until real AdMob IDs are supplied.

## [0.2.0-beta.1] - 2026-08-24

- Introduced the weather-reactive minimal interface, favourites, place search, optional current location, radar, satellite imagery, and a resizable widget.
- Added Android 10 and later support.

## [0.1.0-beta.1] - 2026-08-24

- Added ALADIN forecasts for Czech places with a 14-day continuation, current conditions, hourly and daily forecasts, search, offline cache, ČHMÚ radar, and a configurable widget.
