package cz.majkey.pocasicesko.data

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.json.JSONObject

internal data class CurrentStationObservation(
    val stationId: String,
    val latitude: Double,
    val longitude: Double,
    val time: Instant,
    val temperature: Double?,
    val humidity: Int?,
    val precipitation: Double?,
    val windSpeed: Double?,
    val windDirection: Double?,
    val sunshineSeconds: Double?,
    val dewPoint: Double? = null,
    val pressureHpa: Double? = null,
    val visibilityMeters: Double? = null,
    val cloudCoverPercent: Int? = null,
    val weatherCode: Int? = null,
    val cloudCoverRange: IntRange? = null,
    val isMetarReport: Boolean = false,
    val skyObscured: Boolean = false,
    val elevationMeters: Double? = null,
    val windGusts: Double? = null,
) {
    init {
        require(stationId.isNotBlank())
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
        require(temperature == null || temperature.isFinite() && temperature in -100.0..70.0)
        require(humidity == null || humidity in 0..100)
        require(precipitation == null || precipitation.isFinite() && precipitation >= 0)
        require(windSpeed == null || windSpeed.isFinite() && windSpeed >= 0)
        require(windGusts == null || windGusts in 0.0..500.0)
        require(windDirection == null || windDirection.isFinite() && windDirection in 0.0..360.0)
        require(sunshineSeconds == null || sunshineSeconds.isFinite() && sunshineSeconds in 0.0..600.0)
        require(dewPoint == null || dewPoint.isFinite() && dewPoint in -120.0..70.0)
        require(pressureHpa == null || pressureHpa.isFinite() && pressureHpa > 0)
        require(visibilityMeters == null || visibilityMeters.isFinite() && visibilityMeters >= 0)
        require(cloudCoverPercent == null || cloudCoverPercent in 0..100)
        require(weatherCode == null || weatherCode in 0..99)
        require(
            cloudCoverRange == null ||
                !cloudCoverRange.isEmpty() && cloudCoverRange.first >= 0 && cloudCoverRange.last <= 100,
        )
        require(cloudCoverRange == null || cloudCoverPercent != null && cloudCoverPercent in cloudCoverRange)
        require(!skyObscured || cloudCoverPercent == null && cloudCoverRange == null)
        require(
            listOf(
                temperature,
                humidity,
                precipitation,
                windSpeed,
                windDirection,
                sunshineSeconds,
                dewPoint,
                pressureHpa,
                visibilityMeters,
                cloudCoverPercent,
                weatherCode,
            ).any { it != null } || skyObscured,
        )
    }
}

internal fun fuseCurrentConditions(
    model: CurrentWeather,
    location: CzechLocation,
    observations: List<CurrentStationObservation>,
    now: Instant,
    elevationMeters: Double? = null,
): CurrentWeather {
    val nearby = observations
        .map { observation -> observation to distanceKm(location, observation) }
        .filter { (observation, distance) ->
            val ageSeconds = Duration.between(observation.time, now).seconds
            distance <= MAX_STATION_DISTANCE_KM && ageSeconds in -MAX_CLOCK_SKEW_SECONDS..MAX_OBSERVATION_AGE_SECONDS
        }
        .sortedBy { (_, distance) -> distance }
    if (nearby.isEmpty()) return model

    // A valley station cannot describe a mountain, while the model already accounts for altitude.
    fun CurrentStationObservation.atSimilarAltitude() = elevationMeters == null || this.elevationMeters == null ||
        abs(this.elevationMeters - elevationMeters) <= MAX_ALTITUDE_DIFFERENCE_METERS

    fun weighted(value: (CurrentStationObservation) -> Double?): Double? {
        val pairs = nearby.mapNotNull { (observation, distance) ->
            value(observation)?.let { observed -> observed to stationWeight(distance) }
        }.take(MAX_STATION_COUNT)
        if (pairs.isEmpty()) return null
        return pairs.sumOf { (observed, weight) -> observed * weight } / pairs.sumOf { it.second }
    }

    // Filter all three. A valley dew point could otherwise exceed the mountain temperature.
    val temperature = weighted { station -> station.temperature?.takeIf { station.atSimilarAltitude() } }
    val humidity = weighted { station -> station.humidity?.takeIf { station.atSimilarAltitude() }?.toDouble() }
        ?.roundToInt()?.coerceIn(0, 100)
    val dewPoint = weighted { station -> station.dewPoint?.takeIf { station.atSimilarAltitude() } }
    val pressure = weighted(CurrentStationObservation::pressureHpa)
    val visibility = weighted(CurrentStationObservation::visibilityMeters)
    // Point weather changes faster and over shorter distances than temperature.
    // These are conservative support limits, not fitted accuracy weights.
    val localWeather = nearby.filter { (observation, distance) ->
        distance <= MAX_WEATHER_DISTANCE_KM &&
            Duration.between(observation.time, now).seconds <= MAX_WEATHER_AGE_SECONDS
    }
    val weatherReport = localWeather.firstOrNull {
        it.first.isMetarReport || it.first.weatherCode != null || it.first.cloudCoverPercent != null || it.first.skyObscured
    }?.first
    // Keep the phenomenon and cloud cover from one report, even when its cloud cover is missing.
    val reportedCloudCover = weatherReport?.cloudCoverRange?.let { model.cloudCover.coerceIn(it) }
        ?: weatherReport?.cloudCoverPercent
    val constrainsSky = weatherReport?.cloudCoverRange?.let {
        it.first == it.last || model.cloudCover !in it
    } ?: (reportedCloudCover != null)
    val reportedWeatherCode = weatherReport?.weatherCode
    val wind = nearby.mapNotNull { (observation, distance) ->
        val speed = observation.windSpeed ?: return@mapNotNull null
        val direction = observation.windDirection ?: return@mapNotNull null
        Triple(speed, Math.toRadians(direction), stationWeight(distance))
    }.take(MAX_STATION_COUNT)
    val windVector = wind.takeIf { it.isNotEmpty() }?.let { values ->
        val totalWeight = values.sumOf { it.third }
        val east = values.sumOf { (speed, angle, weight) -> speed * sin(angle) * weight } / totalWeight
        val north = values.sumOf { (speed, angle, weight) -> speed * cos(angle) * weight } / totalWeight
        val speed = values.sumOf { (speed, _, weight) -> speed * weight } / totalWeight
        speed to (Math.toDegrees(kotlin.math.atan2(east, north)) + 360.0) % 360.0
    }
    // A peak belongs to one report. Do not average it across stations.
    val windSpeed = windVector?.first ?: model.windSpeed
    val gusts = localWeather.firstNotNullOfOrNull { (station, _) ->
        station.windGusts?.takeIf { station.atSimilarAltitude() && it >= windSpeed }
    } ?: model.windGusts
    val (weatherCode, cloudCover, skyObservationTime) = when {
        // A nearby airport cannot disprove a localized storm or its hail intensity.
        reportedWeatherCode != null && (model.weatherCode !in 95..99 || reportedWeatherCode >= model.weatherCode) ->
            Triple(reportedWeatherCode, reportedCloudCover ?: model.cloudCover, weatherReport.time)
        weatherReport?.skyObscured == true && model.weatherCode in 0..3 ->
            Triple(SKY_OBSCURED_WEATHER_CODE, model.cloudCover, weatherReport.time)
        reportedCloudCover != null && constrainsSky && (model.weatherCode in 0..3 || model.weatherCode == SKY_OBSCURED_WEATHER_CODE) -> {
            Triple(cloudWeatherCode(reportedCloudCover), reportedCloudCover, weatherReport?.time)
        }
        else -> Triple(model.weatherCode, reportedCloudCover ?: model.cloudCover, model.skyObservationTime)
    }
    // Apparent temperature remains model-derived; station reports lack matching solar radiation.
    return model.copy(
        temperature = temperature ?: model.temperature,
        humidity = humidity ?: model.humidity,
        // Ten-minute gauge totals cannot replace fifteen-minute model amounts.
        // Sunshine duration also does not measure total or layered cloud cover.
        weatherCode = weatherCode,
        cloudCover = cloudCover,
        skyObservationTime = skyObservationTime,
        cloudCoverLow = if (cloudCover == model.cloudCover) model.cloudCoverLow else null,
        cloudCoverMid = if (cloudCover == model.cloudCover) model.cloudCoverMid else null,
        cloudCoverHigh = if (cloudCover == model.cloudCover) model.cloudCoverHigh else null,
        windSpeed = windSpeed,
        windGusts = gusts,
        windDirection = windVector?.second?.roundToInt() ?: model.windDirection,
        dewPoint = dewPoint ?: model.dewPoint,
        pressure = pressure ?: model.pressure,
        visibilityMeters = visibility ?: model.visibilityMeters,
    )
}

internal fun applyCurrentConditionsToForecastJson(json: String, current: CurrentWeather): String =
    JSONObject(json).putCurrentConditions(current).toString()

internal fun JSONObject.putCurrentConditions(current: CurrentWeather): JSONObject {
    val currentJson = getJSONObject("current")
    currentJson.put(SKY_OBSERVATION_TIME_KEY, current.skyObservationTime?.toString() ?: JSONObject.NULL)
    val values = mapOf(
        "temperature_2m" to current.temperature,
        "apparent_temperature" to current.feelsLike,
        "relative_humidity_2m" to current.humidity,
        "dew_point_2m" to current.dewPoint,
        "precipitation" to current.precipitation,
        "rain" to current.rain,
        "weather_code" to current.weatherCode,
        "cloud_cover" to current.cloudCover,
        "cloud_cover_low" to current.cloudCoverLow,
        "cloud_cover_mid" to current.cloudCoverMid,
        "cloud_cover_high" to current.cloudCoverHigh,
        "pressure_msl" to current.pressure,
        "visibility" to current.visibilityMeters,
        "wind_speed_10m" to current.windSpeed,
        "wind_gusts_10m" to current.windGusts,
        "wind_direction_10m" to current.windDirection,
    )
    values.forEach { (name, value) -> if (value != null) currentJson.put(name, value) }
    listOf("cloud_cover_low", "cloud_cover_mid", "cloud_cover_high").forEach { name ->
        if (values[name] == null) currentJson.remove(name)
    }

    // Current conditions and the hourly forecast have different time support.
    // Copying current values into an hour also invalidates its daily summary.
    return this
}

private fun stationWeight(distanceKm: Double): Double =
    1.0 / max(distanceKm, 1.0).let { it * it }

private fun distanceKm(location: CzechLocation, observation: CurrentStationObservation): Double {
    val latitudeDelta = Math.toRadians(observation.latitude - location.latitude)
    val longitudeDelta = Math.toRadians(observation.longitude - location.longitude)
    val value = sin(latitudeDelta / 2) * sin(latitudeDelta / 2) +
        cos(Math.toRadians(location.latitude)) * cos(Math.toRadians(observation.latitude)) *
        sin(longitudeDelta / 2) * sin(longitudeDelta / 2)
    return EARTH_RADIUS_KM * 2 * asin(sqrt(value))
}

private const val MAX_STATION_COUNT = 3
private const val MAX_STATION_DISTANCE_KM = 50.0
// See docs/research/2026-12-22-station-altitude.md.
private const val MAX_ALTITUDE_DIFFERENCE_METERS = 200.0
private const val MAX_OBSERVATION_AGE_SECONDS = 90 * 60L
private const val MAX_CLOCK_SKEW_SECONDS = 5 * 60L
private const val MAX_WEATHER_DISTANCE_KM = 10.0
private const val MAX_WEATHER_AGE_SECONDS = 30 * 60L
private const val EARTH_RADIUS_KM = 6_371.0088
