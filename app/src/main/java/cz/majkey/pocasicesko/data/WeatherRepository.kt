package cz.majkey.pocasicesko.data

import android.content.Context
import android.content.SharedPreferences
import android.location.Location
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import cz.majkey.pocasicesko.astro.MoonCalculator
import androidx.core.content.edit
import cz.majkey.pocasicesko.BuildConfig
import cz.majkey.pocasicesko.locale.AppLocale
import cz.majkey.pocasicesko.widget.WeatherWidgetProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject

class WeatherRepository(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val forecastPreferences by lazy {
        appContext.getSharedPreferences("weather_forecast", Context.MODE_PRIVATE)
    }
    private val currentConditions by lazy { ChmiCurrentConditionsRepository(appContext) }
    private val metarCurrentConditions = MetarCurrentConditionsRepository()
    private val historyRepository = HistoryRepository(File(appContext.cacheDir, "history"))
    private val calibratedForecasts = StaticForecastRepository()
    private val savedForecastAhead = AtomicReference<Pair<CzechLocation, Deferred<WeatherSnapshot?>>?>()

    fun lastLocation(): CzechLocation = synchronized(PERSISTENCE_LOCK) {
        val location = CzechLocation(
            name = preferences.getString(KEY_LOCATION_NAME, null) ?: DEFAULT_LOCATION.name,
            region = preferences.getString(KEY_LOCATION_REGION, null) ?: DEFAULT_LOCATION.region,
            latitude = preferences.getString(KEY_LOCATION_LATITUDE, null)?.toDoubleOrNull() ?: DEFAULT_LOCATION.latitude,
            longitude = preferences.getString(KEY_LOCATION_LONGITUDE, null)?.toDoubleOrNull() ?: DEFAULT_LOCATION.longitude,
            countryCode = preferences.getString(KEY_LOCATION_COUNTRY_CODE, null),
        )
        normalizeLocationRegion(location).also { normalized ->
            if (normalized != location) preferences.edit { putLocation(normalized) }
        }
    }

    fun locationMode(): LocationMode =
        if (preferences.getString(KEY_LOCATION_MODE, null) == LocationMode.FOLLOW_DEVICE.name) LocationMode.FOLLOW_DEVICE
        else LocationMode.FIXED

    internal fun locationSelectionRevision(): Long = synchronized(PERSISTENCE_LOCK) {
        preferences.getLong(KEY_LOCATION_REVISION, 0)
    }

    internal fun beginFollowingLocation(): Long = synchronized(PERSISTENCE_LOCK) {
        val revision = preferences.getLong(KEY_LOCATION_REVISION, 0) + 1
        preferences.edit {
            putString(KEY_LOCATION_MODE, LocationMode.FOLLOW_DEVICE.name)
            putLong(KEY_LOCATION_REVISION, revision)
            remove(KEY_DEVICE_LOCATION_TIME)
            remove(KEY_DEVICE_LOCATION_ELAPSED_NANOS)
            remove(KEY_DEVICE_LOCATION_BOOT_COUNT)
        }
        revision
    }

    fun selectLocation(location: CzechLocation) {
        synchronized(PERSISTENCE_LOCK) {
            preferences.edit {
                putLocation(location)
                putString(KEY_LOCATION_MODE, LocationMode.FIXED.name)
                putLong(KEY_LOCATION_REVISION, preferences.getLong(KEY_LOCATION_REVISION, 0) + 1)
                remove(KEY_DEVICE_LOCATION_TIME)
                remove(KEY_DEVICE_LOCATION_ELAPSED_NANOS)
                remove(KEY_DEVICE_LOCATION_BOOT_COUNT)
            }
        }
    }

    fun selectCurrentFix(fix: DeviceLocationFix, followDevice: Boolean, expectedSelectionRevision: Long? = null) {
        synchronized(PERSISTENCE_LOCK) {
            if (expectedSelectionRevision != null && preferences.getLong(KEY_LOCATION_REVISION, 0) != expectedSelectionRevision) {
                throw CancellationException("Selected location changed during device lookup")
            }
            if (!fix.isFresh()) throw LocationTimeoutException()
            val language = AppLocale.languageTag(appContext)
            if (followDevice && fix.nameLanguage != null && fix.nameLanguage != language) {
                throw CancellationException("Location language changed during device lookup")
            }
            val stayed = followDevice && locationMode() == LocationMode.FOLLOW_DEVICE &&
                preferences.getString(KEY_DEVICE_LOCATION_LANGUAGE, language) == language &&
                lastDeviceLocationTimeMillis() != null && lastLocation().stillDescribes(fix.location)
            preferences.edit {
                // Position drift must not discard the forecast, an open day or the radar view.
                if (!stayed) putLocation(fix.location)
                putString(KEY_LOCATION_MODE, if (followDevice) LocationMode.FOLLOW_DEVICE.name else LocationMode.FIXED.name)
                putLong(KEY_LOCATION_REVISION, preferences.getLong(KEY_LOCATION_REVISION, 0) + 1)
                putString(KEY_DEVICE_LOCATION_LANGUAGE, language)
                putLong(KEY_DEVICE_LOCATION_TIME, fix.updatedAtEpochMillis)
                putLong(KEY_DEVICE_LOCATION_ELAPSED_NANOS, fix.elapsedRealtimeNanos)
                putInt(KEY_DEVICE_LOCATION_BOOT_COUNT, bootCount())
            }
        }
    }

    fun lastDeviceLocationTimeMillis(): Long? =
        preferences.getLong(KEY_DEVICE_LOCATION_TIME, 0).takeIf { it > 0 }

    suspend fun refreshFollowedLocation(requireBackgroundPermission: Boolean = false): CzechLocation =
        refreshFollowedLocation {
            DeviceLocationRepository(appContext).currentFix(
                requireBackgroundPermission, preferNetwork = true, knownPlace = ::knownFollowedPlace,
            )
        }

    internal fun knownFollowedPlace(latitude: Double, longitude: Double, language: String): CzechLocation? =
        synchronized(PERSISTENCE_LOCK) {
            if (locationMode() != LocationMode.FOLLOW_DEVICE || lastDeviceLocationTimeMillis() == null ||
                preferences.getString(KEY_DEVICE_LOCATION_LANGUAGE, null) != language
            ) return null
            val saved = lastLocation()
            // Only a known country makes stillDescribes independent of the geocoder's answer.
            if (saved.countryCode.isNullOrBlank()) return null
            val fix = saved.copy(latitude = latitude, longitude = longitude)
            fix.takeIf { saved.stillDescribes(it) }
        }

    internal suspend fun refreshFollowedLocation(resolveFix: suspend () -> DeviceLocationFix): CzechLocation {
        val coroutine = currentCoroutineContext()
        val revision = synchronized(PERSISTENCE_LOCK) {
            coroutine.ensureActive()
            if (locationMode() == LocationMode.FIXED) return lastLocation()
            // A failed lookup must not leave an earlier fix eligible for notifications.
            preferences.edit { remove(KEY_DEVICE_LOCATION_BOOT_COUNT) }
            preferences.getLong(KEY_LOCATION_REVISION, 0)
        }
        val fix = resolveFix()
        return synchronized(PERSISTENCE_LOCK) {
            coroutine.ensureActive()
            if (locationMode() != LocationMode.FOLLOW_DEVICE || preferences.getLong(KEY_LOCATION_REVISION, 0) != revision) {
                throw CancellationException("Selected location changed during device lookup")
            }
            selectCurrentFix(fix, followDevice = true)
            lastLocation()
        }
    }

    internal fun publishForCurrentLocation(
        location: CzechLocation,
        requireBackgroundPermission: Boolean = false,
        publish: () -> Unit,
    ): Boolean = synchronized(PERSISTENCE_LOCK) {
        if (Thread.currentThread().isInterrupted || !location.matches(lastLocation())) return false
        if (locationMode() == LocationMode.FOLLOW_DEVICE) {
            val device = DeviceLocationRepository(appContext)
            val boot = bootCount()
            if (!device.hasLocationPermission(requireBackgroundPermission) || !device.isLocationEnabled() || boot < 0 ||
                preferences.getInt(KEY_DEVICE_LOCATION_BOOT_COUNT, -1) != boot ||
                !DeviceLocationFix(location, preferences.getLong(KEY_DEVICE_LOCATION_TIME, 0),
                    preferences.getLong(KEY_DEVICE_LOCATION_ELAPSED_NANOS, 0)).isFresh()) return false
        }
        publish()
        true
    }

    private fun DeviceLocationFix.isFresh(): Boolean =
        System.currentTimeMillis() - updatedAtEpochMillis in 0..MAX_FOLLOW_LOCATION_AGE_MILLIS &&
            isUsableDeviceLocation(location.latitude, location.longitude, elapsedRealtimeNanos,
                SystemClock.elapsedRealtimeNanos(), MAX_FOLLOW_LOCATION_AGE_MILLIS * 1_000_000)

    private fun bootCount(): Int = runCatching {
        Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)

    private fun SharedPreferences.Editor.putLocation(location: CzechLocation) {
        val normalized = normalizeLocationRegion(location)
        putString(KEY_LOCATION_NAME, normalized.name)
        putString(KEY_LOCATION_REGION, normalized.region)
        putString(KEY_LOCATION_LATITUDE, normalized.latitude.toString())
        putString(KEY_LOCATION_LONGITUDE, normalized.longitude.toString())
        normalized.countryCode?.let { putString(KEY_LOCATION_COUNTRY_CODE, it) } ?: remove(KEY_LOCATION_COUNTRY_CODE)
    }

    fun favoriteLocations(): List<CzechLocation> {
        val json = preferences.getString(KEY_FAVORITE_LOCATIONS, null) ?: return emptyList()
        val locations = runCatching { LocationFavoritesCodec.decode(json) }.getOrElse { return emptyList() }
        preferences.edit { putString(KEY_FAVORITE_LOCATIONS, LocationFavoritesCodec.encode(locations)) }
        return locations
    }

    fun isFavorite(location: CzechLocation): Boolean = favoriteLocations().any { it.matches(location) }

    fun toggleFavorite(location: CzechLocation): Boolean {
        val favorites = favoriteLocations().toMutableList()
        val existingIndex = favorites.indexOfFirst { it.matches(location) }
        val added = existingIndex < 0
        if (added) {
            if (favorites.size >= MAX_FAVORITE_LOCATIONS) {
                throw IllegalStateException("Lze uložit nejvýše $MAX_FAVORITE_LOCATIONS lokalit.")
            }
            favorites.add(location)
        } else {
            favorites.removeAt(existingIndex)
        }
        preferences.edit { putString(KEY_FAVORITE_LOCATIONS, LocationFavoritesCodec.encode(favorites)) }
        return added
    }

    fun cachedForecast(location: CzechLocation): WeatherSnapshot? = cachedForecast(location) { true }

    internal fun cachedForecastForRefresh(
        location: CzechLocation,
        allowReuse: Boolean,
        now: () -> Long = System::currentTimeMillis,
    ): WeatherSnapshot? {
        // A forced refresh only needs to read the cache if a legacy payload needs migration.
        if (!allowReuse && !preferences.contains(KEY_CACHE_JSON)) return null
        val maxAge = TimeUnit.HOURS.toMillis(1)
        val cached = cachedForecast(location) { updatedAt -> allowReuse && now() - updatedAt < maxAge }
        // A forecast can expire or a future timestamp can become current while parsing.
        return cached?.takeIf { now() - it.updatedAtEpochMillis in 0 until maxAge }
    }

    private fun cachedForecast(location: CzechLocation, shouldParse: (Long) -> Boolean): WeatherSnapshot? {
        val cached = forecastPreferences.all
        val values = if (cached.containsKey(KEY_CACHE_JSON)) cached else preferences.all
        val latitude = (values[KEY_CACHE_LATITUDE] as? String)?.toDoubleOrNull() ?: return null
        val longitude = (values[KEY_CACHE_LONGITUDE] as? String)?.toDoubleOrNull() ?: return null
        if (kotlin.math.abs(latitude - location.latitude) > COORDINATE_EPSILON ||
            kotlin.math.abs(longitude - location.longitude) > COORDINATE_EPSILON
        ) {
            return null
        }

        val json = values[KEY_CACHE_JSON] as? String ?: return null
        val updatedAt = values[KEY_CACHE_UPDATED_AT] as? Long ?: 0L
        if (values !== cached) synchronized(PERSISTENCE_LOCK) {
            // Remove the legacy payload only after its separate copy reaches disk.
            if (!forecastPreferences.contains(KEY_CACHE_JSON) && forecastPreferences.edit()
                    .putString(KEY_CACHE_JSON, json).putString(KEY_CACHE_LATITUDE, latitude.toString())
                    .putString(KEY_CACHE_LONGITUDE, longitude.toString()).putLong(KEY_CACHE_UPDATED_AT, updatedAt).commit()) {
                preferences.edit {
                    remove(KEY_CACHE_JSON)
                    remove(KEY_CACHE_LATITUDE)
                    remove(KEY_CACHE_LONGITUDE)
                    remove(KEY_CACHE_UPDATED_AT)
                }
            }
        }
        if (!shouldParse(updatedAt)) return null
        return runCatching { WeatherParser.parseForecast(json, updatedAt) }.getOrNull()
    }

    /** Starts reading the saved forecast while the first screen is still being built. */
    fun readSavedForecastAhead(scope: CoroutineScope) {
        val location = lastLocation()
        savedForecastAhead.set(location to scope.async(Dispatchers.IO) { cachedForecast(location) })
    }

    suspend fun savedForecast(location: CzechLocation): WeatherSnapshot? {
        val ahead = savedForecastAhead.getAndSet(null)
        return if (ahead?.first == location) ahead.second.await()
            else withContext(Dispatchers.IO) { cachedForecast(location) }
    }

    suspend fun fetchForecast(
        location: CzechLocation,
        onProgress: (suspend (WeatherSnapshot, ForecastProgress) -> Unit)? = null,
    ): WeatherSnapshot {
        val requestSequence = beginForecastRequest()
        return withContext(Dispatchers.IO) {
            fetchForecastAndPersist(location, onProgress, requestSequence) {
                ensureActive()
                ensureForecastThreadActive()
            }
        }
    }

    internal suspend fun fetchHistory(location: CzechLocation): HistoryArchive =
        historyRepository.fetch(location)

    internal suspend fun fetchTemperatureOutlook(
        location: CzechLocation,
        range: TemperatureOutlookRange,
        month: YearMonth,
    ): List<TemperatureOutlookPoint> = withContext(Dispatchers.IO) {
        runInterruptible {
            parseTemperatureOutlook(request(temperatureOutlookUrl(location, range, month)), range, month)
        }
    }

    fun fetchForecastBlocking(location: CzechLocation): WeatherSnapshot = runBlocking { fetchForecast(location) }

    private suspend fun fetchForecastAndPersist(
        location: CzechLocation,
        onProgress: (suspend (WeatherSnapshot, ForecastProgress) -> Unit)?,
        requestSequence: Long,
        checkActive: () -> Unit,
    ): WeatherSnapshot = coroutineScope {
        checkActive()
        val regionalSky = async {
            if (location.isInCzechia()) try {
                runInterruptible {
                    loggedForecastStage(ForecastFetchStage.REGIONAL_SKY) {
                        request(regionalCurrentUrl(location), REGIONAL_SKY_TIMEOUT_MILLIS)
                    }
                }
            } catch (_: IOException) { null } else null
        }
        val models = async {
            try {
                runInterruptible {
                    loggedForecastStage(ForecastFetchStage.MODELS) { request(modelForecastUrl(location)) }
                }
            } catch (_: IOException) { null } catch (_: JSONException) { null }
        }
        val calibration = async {
            runInterruptible {
                loggedForecastStage(ForecastFetchStage.CALIBRATION) {
                    calibratedForecasts.fetchForLocation(location, Instant.now())
                }
            }
        }
        val metar = async {
            runInterruptible {
                stationObservations {
                    loggedForecastStage(ForecastFetchStage.METAR) { metarCurrentConditions.fetch(location) }
                }
            }
        }
        val chmi = async {
            if (location.isInCzechia()) runInterruptible {
                stationObservations {
                    loggedForecastStage(ForecastFetchStage.CHMI) { currentConditions.fetch(location, Instant.now()) }
                }
            } else emptyList()
        }
        val bestMatchJson = runInterruptible {
            loggedForecastStage(ForecastFetchStage.BEST_MATCH) { request(forecastUri(location).toString()) }
        }
        checkActive()
        onProgress?.invoke(WeatherParser.parseForecast(bestMatchJson, System.currentTimeMillis()), ForecastProgress.BEST_MATCH)
        val modelsJson = models.await()
        val calibrated = if (modelsJson != null) calibration.await() else {
            calibration.cancel()
            null
        }
        checkActive()
        val requestedModels = forecastApiModelsFor(location)
        val modelBlend = try {
            if (modelsJson == null) throw IOException("Model forecast unavailable")
            loggedForecastStage(ForecastFetchStage.BLEND) {
                blendModelForecast(
                    bestMatchJson,
                    modelsJson,
                    location,
                    calibration = calibrated?.artifact,
                    calibratedValues = calibrated?.values.orEmpty(),
                )
            }
        } catch (_: IOException) {
            ModelBlendResult(
                bestMatchJson,
                ForecastCalculationMode.BEST_MATCH,
                emptyList(),
                ForecastFallbackReason.PROVIDER_UNAVAILABLE,
            )
        } catch (_: JSONException) {
            ModelBlendResult(
                bestMatchJson,
                ForecastCalculationMode.BEST_MATCH,
                emptyList(),
                ForecastFallbackReason.PROVIDER_UNAVAILABLE,
            )
        }
        checkActive()
        // A usable current source does not depend on the separate hourly blend succeeding.
        val blend = applyRegionalCurrentSky(modelBlend, location, regionalSky.await())
        val calculation = ForecastCalculation(
            region = forecastRegionFor(location),
            mode = blend.mode,
            requestedModelIds = (requestedModels + blend.contributorIds).distinct(),
            contributorIds = blend.contributorIds,
            fallbackReason = blend.fallbackReason,
            artifactVersion = blend.artifactVersion,
            artifactGeneratedAtEpochSeconds = blend.artifactGeneratedAtEpochSeconds,
            truthClass = blend.truthClass,
            weights = blend.appliedWeights,
            calibrationAppliedAt = blend.calibrationAppliedAt,
            calibrationVariable = blend.calibrationVariable,
            calibratedValueCount = blend.calibratedValueCount,
            currentSkyModelId = blend.currentSkyModelId,
        )
        val forecastRoot = blend.forecastRoot(bestMatchJson).putForecastCalculation(calculation)
        val updatedAt = System.currentTimeMillis()
        val modelSnapshot = WeatherParser.parseForecast(forecastRoot, updatedAt)
        val stations = async { metar.await() + chmi.await() }
        // Stations only correct the current conditions. A slow one must not hold back the whole forecast.
        val observations = withTimeoutOrNull(STATION_HEAD_START_MILLIS) { stations.await() } ?: run {
            onProgress?.invoke(modelSnapshot, ForecastProgress.ALL_MODELS)
            stations.await()
        }
        checkActive()
        val observedCurrent = fuseCurrentConditions(
            model = modelSnapshot.current,
            location = location,
            observations = observations,
            // Count station network time toward observation age; keep updatedAt unchanged.
            now = Instant.now(),
            elevationMeters = forecastRoot.optDouble("elevation").takeIf(Double::isFinite),
        )
        val observedCalculation = if (observedCurrent.skyObservationTime == null &&
            observedCurrent.weatherCode == modelSnapshot.current.weatherCode &&
            observedCurrent.cloudCover == modelSnapshot.current.cloudCover) calculation else calculation.copy(currentSkyModelId = null)
        val correctedJson = forecastRoot.putForecastCalculation(observedCalculation)
            .putCurrentConditions(observedCurrent).toString()
        val snapshot = modelSnapshot.copy(current = observedCurrent, calculation = observedCalculation)
        publishForecast(requestSequence, location, correctedJson, snapshot, checkActive)
    }

    internal fun beginForecastRequest(): Long = FORECAST_SEQUENCE.incrementAndGet()

    internal fun publishForecast(
        requestSequence: Long,
        location: CzechLocation,
        json: String,
        snapshot: WeatherSnapshot,
        checkActive: () -> Unit,
    ): WeatherSnapshot = synchronized(PERSISTENCE_LOCK) {
        checkActive()
        if (!location.matches(lastLocation())) return@synchronized snapshot
        // A newer same-place forecast already supplied the cache and widgets. Return it to UI and alert callers too.
        if (requestSequence < persistedForecastSequence) {
            cachedForecast(location)?.let { return@synchronized it }
        }
        persist(location, json, snapshot)
        persistedForecastSequence = requestSequence
        WeatherWidgetProvider.updateAll(appContext)
        snapshot
    }

    private inline fun stationObservations(
        fetch: () -> List<CurrentStationObservation>,
    ): List<CurrentStationObservation> = try {
        fetch()
    } catch (_: IOException) {
        emptyList()
    } catch (_: JSONException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    suspend fun searchLocations(query: String): List<CzechLocation> = withContext(Dispatchers.IO) {
        val cleanedQuery = query.trim()
        if (cleanedQuery.length < MINIMUM_SEARCH_LENGTH) return@withContext emptyList()

        runInterruptible {
            parseLocationSearchResults(request(geocodingUrl(cleanedQuery, AppLocale.languageTag(appContext))))
        }
    }

    private fun persist(location: CzechLocation, json: String, snapshot: WeatherSnapshot) {
        val today = snapshot.currentDay()
        val condition = conditionFor(snapshot.current.weatherCode, snapshot.current.isDay)
        val nextHours = snapshot.widgetHours()
        val moon = runCatching {
            MoonCalculator.calculate(
                LocalDateTime.parse(snapshot.current.time).atZone(ZoneId.of(snapshot.timezone)),
                location.latitude,
                location.longitude,
            )
        }.getOrNull()
        forecastPreferences.edit {
            putString(KEY_CACHE_JSON, json)
            putString(KEY_CACHE_LATITUDE, location.latitude.toString())
            putString(KEY_CACHE_LONGITUDE, location.longitude.toString())
            putLong(KEY_CACHE_UPDATED_AT, snapshot.updatedAtEpochMillis)
        }
        preferences.edit {
            remove(KEY_CACHE_JSON)
            remove(KEY_CACHE_LATITUDE)
            remove(KEY_CACHE_LONGITUDE)
            remove(KEY_CACHE_UPDATED_AT)
            putString(KEY_WIDGET_CITY, location.name)
            putFloat(KEY_WIDGET_TEMPERATURE, snapshot.current.temperature.toFloat())
            putString(KEY_WIDGET_CONDITION_KEY, condition.key.name)
            putInt(KEY_WIDGET_WEATHER_CODE, snapshot.current.weatherCode)
            putString(KEY_WIDGET_KIND, condition.kind.name)
            putBoolean(KEY_WIDGET_IS_DAY, snapshot.current.isDay)
            putFloat(KEY_WIDGET_HIGH, today.temperatureMax.toFloat())
            putFloat(KEY_WIDGET_LOW, today.temperatureMin.toFloat())
            putInt(
                KEY_WIDGET_PRECIPITATION_PROBABILITY,
                nextHours.precipitationProbability ?: -1,
            )
            putFloat(KEY_WIDGET_WIND_SPEED, snapshot.current.windSpeed.toFloat())
            putInt(KEY_WIDGET_HUMIDITY, snapshot.current.humidity)
            putFloat(KEY_WIDGET_DEW_POINT, snapshot.current.dewPoint?.toFloat() ?: Float.NaN)
            putFloat(KEY_WIDGET_PRESSURE, snapshot.current.pressure.toFloat())
            putFloat(KEY_WIDGET_VISIBILITY, snapshot.current.visibilityMeters?.toFloat() ?: Float.NaN)
            putFloat(KEY_WIDGET_WIND_GUSTS, snapshot.current.displayWindGusts?.toFloat() ?: Float.NaN)
            putString(KEY_WIDGET_MOON_PHASE, moon?.phase?.name.orEmpty())
            putFloat(KEY_WIDGET_MOON_ILLUMINATION, moon?.illuminatedFraction?.toFloat() ?: Float.NaN)
            putLong(KEY_WIDGET_UPDATED_AT, snapshot.updatedAtEpochMillis)
            putString(KEY_WIDGET_HOURLY_TIMES, nextHours.times)
            putString(KEY_WIDGET_HOURLY_TEMPERATURES, nextHours.temperatures)
        }
    }

    private fun CzechLocation.matches(other: CzechLocation): Boolean =
        kotlin.math.abs(latitude - other.latitude) <= COORDINATE_EPSILON &&
            kotlin.math.abs(longitude - other.longitude) <= COORDINATE_EPSILON

    /** A place saved while the geocoder was unavailable has no country and takes the next named fix. */
    private fun CzechLocation.stillDescribes(fix: CzechLocation): Boolean {
        val metres = FloatArray(1)
        Location.distanceBetween(latitude, longitude, fix.latitude, fix.longitude, metres)
        return metres[0] <= SAME_PLACE_METRES && (countryCode != null || fix.countryCode == null)
    }

    private fun CoroutineScope.request(url: String, readTimeoutMillis: Int = READ_TIMEOUT_MILLIS): String {
        ensureActive()
        ensureForecastThreadActive()
        val connection = URL(url).openConnection() as HttpURLConnection
        return requestWeatherJson(connection, coroutineContext.job, readTimeoutMillis)
    }

    companion object {
        private val PERSISTENCE_LOCK = Any()
        private val FORECAST_SEQUENCE = AtomicLong()
        private var persistedForecastSequence = 0L

        internal fun requestWeatherJson(connection: HttpURLConnection, parent: Job, readTimeoutMillis: Int): String {
            // A child job sees cancellation while the parent is still blocked waiting for HTTP headers.
            val cancellation = Job(parent)
            val closeLock = Any()
            fun disconnect() = synchronized(closeLock) {
                try {
                    connection.disconnect()
                } catch (_: Exception) {
                    // Closing a socket must not replace the request's failure or cancellation.
                }
            }
            cancellation.invokeOnCompletion { cause ->
                if (cause != null) Dispatchers.IO.dispatch(EmptyCoroutineContext) { disconnect() }
            }
            try {
                connection.connectTimeout = minOf(CONNECT_TIMEOUT_MILLIS, readTimeoutMillis)
                connection.readTimeout = readTimeoutMillis
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("User-Agent", USER_AGENT)
                parent.ensureActive()
                connection.connect()
                parent.ensureActive()
                val responseCode = connection.responseCode
                parent.ensureActive()
                if (responseCode !in 200..299) throw WeatherHttpException(responseCode)
                val bytes = connection.inputStream.use { readLimited(it, MAX_JSON_BYTES) }
                parent.ensureActive()
                return bytes.toString(Charsets.UTF_8)
            } catch (error: Exception) {
                parent.ensureActive()
                throw error
            } finally {
                cancellation.complete()
                // Cancellation can race with connect() before there is a socket to release.
                disconnect()
            }
        }

        internal fun forecastUri(location: CzechLocation): Uri = Uri.parse(forecastUrl(location))

        internal fun modelForecastUrl(location: CzechLocation): String =
            "https://api.open-meteo.com/v1/forecast?latitude=${location.latitude}" +
                "&longitude=${location.longitude}&forecast_days=14&past_days=7" +
                "&timezone=auto&hourly=$MODEL_VARIABLES" +
                "&models=${forecastApiModelsFor(location).joinToString(",")}"

        internal fun regionalCurrentUrl(location: CzechLocation): String =
            "https://api.open-meteo.com/v1/forecast?latitude=${location.latitude}&longitude=${location.longitude}" +
                "&timezone=auto&models=chmi_aladin_seamless" +
                "&current=weather_code,cloud_cover,cloud_cover_low,cloud_cover_mid,cloud_cover_high" +
                "&minutely_15=weather_code,cloud_cover,cloud_cover_low,cloud_cover_mid,cloud_cover_high" +
                "&past_minutely_15=4&forecast_minutely_15=4"

        internal fun forecastUrl(location: CzechLocation): String =
            "https://api.open-meteo.com/v1/forecast?latitude=${location.latitude}" +
                "&longitude=${location.longitude}&forecast_days=14&past_days=7" +
                "&timezone=auto&current=$CURRENT_VARIABLES&hourly=$HOURLY_VARIABLES" +
                "&daily=$DAILY_VARIABLES"

        internal fun geocodingUrl(query: String, languageTag: String): String =
            "https://geocoding-api.open-meteo.com/v1/search" +
                "?name=${query.urlEncoded()}&count=8&language=${languageTag.urlEncoded()}&format=json"

        const val PREFERENCES_NAME = "weather"
        const val KEY_WIDGET_CITY = "widget_city"
        const val KEY_WIDGET_TEMPERATURE = "widget_temperature"
        const val KEY_WIDGET_CONDITION_KEY = "widget_condition_key"
        const val KEY_WIDGET_WEATHER_CODE = "widget_weather_code"
        const val KEY_WIDGET_KIND = "widget_kind"
        const val KEY_WIDGET_IS_DAY = "widget_is_day"
        const val KEY_WIDGET_HIGH = "widget_high"
        const val KEY_WIDGET_LOW = "widget_low"
        const val KEY_WIDGET_PRECIPITATION_PROBABILITY = "widget_precipitation_probability"
        const val KEY_WIDGET_WIND_SPEED = "widget_wind_speed"
        const val KEY_WIDGET_HUMIDITY = "widget_humidity"
        const val KEY_WIDGET_DEW_POINT = "widget_dew_point"
        const val KEY_WIDGET_PRESSURE = "widget_pressure"
        const val KEY_WIDGET_VISIBILITY = "widget_visibility"
        const val KEY_WIDGET_WIND_GUSTS = "widget_wind_gusts"
        const val KEY_WIDGET_MOON_PHASE = "widget_moon_phase"
        const val KEY_WIDGET_MOON_ILLUMINATION = "widget_moon_illumination"
        const val KEY_WIDGET_UPDATED_AT = "widget_updated_at"
        const val KEY_WIDGET_HOURLY_TIMES = "widget_hourly_times"
        const val KEY_WIDGET_HOURLY_TEMPERATURES = "widget_hourly_temperatures"

        private const val KEY_LOCATION_NAME = "location_name"
        private const val KEY_LOCATION_REGION = "location_region"
        private const val KEY_LOCATION_LATITUDE = "location_latitude"
        private const val KEY_LOCATION_LONGITUDE = "location_longitude"
        private const val KEY_LOCATION_COUNTRY_CODE = "location_country_code"
        private const val KEY_LOCATION_MODE = "location_mode"
        private const val KEY_LOCATION_REVISION = "location_revision"
        private const val KEY_DEVICE_LOCATION_TIME = "device_location_time"
        private const val KEY_DEVICE_LOCATION_LANGUAGE = "device_location_language"
        private const val KEY_DEVICE_LOCATION_ELAPSED_NANOS = "device_location_elapsed_nanos"
        private const val KEY_DEVICE_LOCATION_BOOT_COUNT = "device_location_boot_count"
        private const val KEY_CACHE_JSON = "cache_json"
        private const val KEY_CACHE_LATITUDE = "cache_latitude"
        private const val KEY_CACHE_LONGITUDE = "cache_longitude"
        private const val KEY_CACHE_UPDATED_AT = "cache_updated_at"
        private const val KEY_FAVORITE_LOCATIONS = "favorite_locations"
        private const val COORDINATE_EPSILON = 0.000_001
        private const val SAME_PLACE_METRES = 1_000f
        private const val MAX_FAVORITE_LOCATIONS = 12
        private const val MINIMUM_SEARCH_LENGTH = 2
        private const val CONNECT_TIMEOUT_MILLIS = 10_000
        private const val READ_TIMEOUT_MILLIS = 15_000
        private const val REGIONAL_SKY_TIMEOUT_MILLIS = 5_000
        private const val STATION_HEAD_START_MILLIS = 700L
        private const val MAX_JSON_BYTES = 5_000_000
        private val USER_AGENT = "Selia-Weather/${BuildConfig.VERSION_NAME} (Android; https://github.com/Majkey25/Selia-Weather)"

        private const val CURRENT_VARIABLES =
            "temperature_2m,relative_humidity_2m,dew_point_2m,apparent_temperature," +
                "wet_bulb_temperature_2m,is_day,precipitation,rain,snowfall," +
                "snow_depth,snow_depth_water_equivalent,weather_code,cloud_cover,cloud_cover_low," +
                "cloud_cover_mid,cloud_cover_high,visibility,pressure_msl,surface_pressure," +
                "wind_speed_10m,wind_direction_10m,wind_gusts_10m,cape," +
                "vapour_pressure_deficit,surface_temperature,uv_index,freezing_level_height," +
                "boundary_layer_height,total_column_integrated_water_vapour,lifted_index," +
                "convective_inhibition,soil_temperature_0cm,soil_moisture_0_to_1cm,showers"
        private const val HOURLY_VARIABLES =
            "$CURRENT_VARIABLES,precipitation_probability,et0_fao_evapotranspiration"
        private const val DAILY_VARIABLES =
            "weather_code,temperature_2m_max,temperature_2m_min,apparent_temperature_max," +
                "apparent_temperature_min,sunrise,sunset,daylight_duration,sunshine_duration," +
                "precipitation_sum,rain_sum,snowfall_sum,precipitation_hours," +
                "precipitation_probability_max,wind_speed_10m_max,wind_gusts_10m_max," +
                "wind_direction_10m_dominant,shortwave_radiation_sum," +
                "et0_fao_evapotranspiration,uv_index_max"

        private const val MODEL_VARIABLES =
            "temperature_2m,relative_humidity_2m,dew_point_2m,apparent_temperature," +
                "precipitation,rain,showers,snowfall,weather_code,cloud_cover,cloud_cover_low," +
                "cloud_cover_mid,cloud_cover_high,visibility,pressure_msl,surface_pressure," +
                "wind_speed_10m,wind_direction_10m,wind_gusts_10m"

        val DEFAULT_LOCATION = CzechLocation(
            name = "Praha",
            region = REGION_PRAGUE,
            latitude = 50.0755,
            longitude = 14.4378,
            countryCode = "CZ",
        )
    }
}

internal fun ModelBlendResult.forecastRoot(bestMatchJson: String): JSONObject {
    val root = JSONObject(json)
    // Only an untouched provider fallback has not passed through the JSON writer.
    // Android reads its serialized -0.0 as 0, so normalize it before showing or caching it.
    return if (json == bestMatchJson) JSONObject(root.toString()) else root
}

internal data class WidgetHours(val times: String, val temperatures: String, val precipitationProbability: Int?)

internal fun WeatherSnapshot.widgetHours(): WidgetHours {
    val currentHour = current.time.take(13)
    val nextHours = hourly.asSequence().dropWhile { it.time.take(13) < currentHour }.take(3).toList()
    val precipitationHour = nextHours.firstOrNull()?.takeIf { it.time.startsWith(currentHour) }
        ?.let { precipitationByStart[it.time] }
    return WidgetHours(
        times = nextHours.joinToString("|") { it.time.substringAfter('T').take(5) },
        temperatures = nextHours.joinToString("|") { it.temperature.roundToInt().toString() },
        precipitationProbability = precipitationHour?.precipitationProbability,
    )
}

/** Keeps recently measured current conditions until the stations answer again, so they do not jump to the model and back. */
internal fun WeatherSnapshot.withRecentCurrent(saved: WeatherSnapshot?): WeatherSnapshot =
    if (saved == null || updatedAtEpochMillis - saved.updatedAtEpochMillis !in 0..RECENT_CURRENT_MILLIS) this
    else copy(current = saved.current, calculation = calculation?.copy(currentSkyModelId = saved.calculation?.currentSkyModelId))

private const val RECENT_CURRENT_MILLIS = 60 * 60_000L

/** What an unfinished download can already show: one combined model, then the blend of all of them. */
enum class ForecastProgress { BEST_MATCH, ALL_MODELS }

internal enum class ForecastFetchStage { BEST_MATCH, MODELS, REGIONAL_SKY, CALIBRATION, BLEND, METAR, CHMI }

internal class WeatherHttpException(val statusCode: Int) : IOException("Server odpověděl kódem $statusCode.")

internal fun <T> loggedForecastStage(
    stage: ForecastFetchStage,
    monotonicMillis: () -> Long = SystemClock::elapsedRealtime,
    writeLog: (String) -> Unit = { Log.i("WeatherFetch", it) },
    operation: () -> T,
): T {
    val started = monotonicMillis()
    var outcome = "failed"
    var failure: Exception? = null
    try {
        return operation().also { result ->
            outcome = if (result == null || result is Collection<*> && result.isEmpty()) "unavailable" else "ok"
        }
    } catch (error: Exception) {
        failure = error
        outcome = if (error is CancellationException) "cancelled" else "failed"
        throw error
    } finally {
        val elapsed = (monotonicMillis() - started).coerceAtLeast(0L)
        val errorType = if (failure is WeatherHttpException) "WeatherHttpException" else failure?.javaClass?.simpleName ?: "-"
        val status = (failure as? WeatherHttpException)?.statusCode?.takeIf { it in 100..599 }?.toString() ?: "-"
        // Log only fixed stage names, duration, exception type and a numeric HTTP status.
        // Diagnostics must not replace the operation's result or cancellation with a logging failure.
        runCatching {
            writeLog("stage=${stage.name} elapsed_ms=$elapsed outcome=$outcome error=$errorType http_status=$status")
        }
    }
}

internal fun ensureForecastThreadActive() {
    if (Thread.currentThread().isInterrupted) throw CancellationException("Weather refresh interrupted.")
}

private fun String.urlEncoded(): String = URLEncoder.encode(this, StandardCharsets.UTF_8.toString())

internal fun parseLocationSearchResults(json: String): List<CzechLocation> {
    val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
    return buildList {
        for (index in 0 until results.length()) {
            val result = results.optJSONObject(index) ?: continue
            val name = result.optString("name").trim()
            val countryCode = result.optString("country_code")
                .trim()
                .uppercase(Locale.ROOT)
                .takeIf { it.length == 2 && it.all(Char::isLetter) }
            val latitude = result.optDouble("latitude", Double.NaN)
            val longitude = result.optDouble("longitude", Double.NaN)
            if (name.isEmpty() || countryCode == null || !latitude.isFinite() || !longitude.isFinite() ||
                latitude !in -90.0..90.0 || longitude !in -180.0..180.0
            ) {
                continue
            }
            val region = if (countryCode == "CZ") {
                regionKeyForAdmin1Id(result.optInt("admin1_id"))
            } else {
                result.optString("admin1").trim()
                    .ifEmpty { result.optString("country").trim() }
                    .ifEmpty { REGION_WORLD }
            }
            add(CzechLocation(name, region, latitude, longitude, countryCode))
        }
    }
}
