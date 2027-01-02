package cz.majkey.pocasicesko.data

import java.time.DateTimeException
import java.time.LocalDateTime

data class CzechLocation(
    val name: String,
    val region: String,
    val latitude: Double,
    val longitude: Double,
    val countryCode: String? = null,
)

data class CurrentWeather(
    val time: String,
    val temperature: Double,
    val feelsLike: Double,
    val humidity: Int,
    val precipitation: Double,
    val weatherCode: Int,
    val cloudCover: Int,
    val pressure: Double,
    val windSpeed: Double,
    val windDirection: Int,
    val windGusts: Double?,
    val isDay: Boolean,
    val dewPoint: Double? = null,
    val wetBulbTemperature: Double? = null,
    val rain: Double? = null,
    val snowfall: Double? = null,
    val snowDepthWaterEquivalent: Double? = null,
    val cloudCoverLow: Int? = null,
    val cloudCoverMid: Int? = null,
    val cloudCoverHigh: Int? = null,
    val visibilityMeters: Double? = null,
    val surfacePressure: Double? = null,
    val cape: Double? = null,
    val vapourPressureDeficit: Double? = null,
    val surfaceTemperature: Double? = null,
    val uvIndex: Double? = null,
    val freezingLevelHeightMeters: Double? = null,
    val boundaryLayerHeightMeters: Double? = null,
    val integratedWaterVapour: Double? = null,
    val liftedIndex: Double? = null,
    val convectiveInhibition: Double? = null,
    val soilTemperature0Cm: Double? = null,
    val soilMoisture0To1Cm: Double? = null,
    val showers: Double? = null,
    val skyObservationTime: java.time.Instant? = null,
    val snowDepthCm: Double? = null,
) {
    // Station corrections can raise sustained wind above the model gust, also in older caches.
    val displayWindGusts: Double? get() = windGusts?.takeIf { it >= windSpeed }
}

/** Descriptive spread of contributing hourly totals, not a precipitation probability. */
data class PrecipitationModelSpread(
    val modelCount: Int,
    val wetModelCount: Int,
    val minimumMm: Double,
    val maximumMm: Double,
) {
    init {
        require(modelCount in 3..MAX_FORECAST_MODEL_IDS)
        require(wetModelCount in 0..modelCount)
        require(minimumMm.isFinite() && maximumMm.isFinite() && minimumMm >= 0.0 && maximumMm >= minimumMm)
        require((wetModelCount == 0) == (maximumMm == 0.0))
        require((wetModelCount == modelCount) == (minimumMm > 0.0))
    }
}

internal const val PRECIPITATION_SPREAD_KEY = "_selia_precipitation_spread"

data class HourlyWeather(
    val time: String,
    val temperature: Double,
    val humidity: Int,
    val precipitationProbability: Int?,
    val precipitation: Double,
    val weatherCode: Int,
    val pressure: Double,
    val windSpeed: Double,
    val windDirection: Int,
    val isDay: Boolean,
    val apparentTemperature: Double? = null,
    val dewPoint: Double? = null,
    val wetBulbTemperature: Double? = null,
    val rain: Double? = null,
    val snowfall: Double? = null,
    val snowDepthWaterEquivalent: Double? = null,
    val cloudCoverLow: Int? = null,
    val cloudCoverMid: Int? = null,
    val cloudCoverHigh: Int? = null,
    val visibilityMeters: Double? = null,
    val surfacePressure: Double? = null,
    val windGusts: Double? = null,
    val cape: Double? = null,
    val vapourPressureDeficit: Double? = null,
    val surfaceTemperature: Double? = null,
    val et0: Double? = null,
    val uvIndex: Double? = null,
    val freezingLevelHeightMeters: Double? = null,
    val boundaryLayerHeightMeters: Double? = null,
    val integratedWaterVapour: Double? = null,
    val liftedIndex: Double? = null,
    val convectiveInhibition: Double? = null,
    val soilTemperature0Cm: Double? = null,
    val soilMoisture0To1Cm: Double? = null,
    val showers: Double? = null,
    val precipitationSpread: PrecipitationModelSpread? = null,
    val cloudCover: Int? = null,
    val modelAgreement: HourlyModelAgreement? = null,
    val skySourceModelId: String? = null,
    val snowDepthCm: Double? = null,
) {
    // All consumers use the same local forecast time. A copy with a new time parses it again.
    internal val localTime: LocalDateTime? = try {
        LocalDateTime.parse(time)
    } catch (_: DateTimeException) {
        null
    }
}

data class DailyWeather(
    val date: String,
    val weatherCode: Int,
    val temperatureMax: Double,
    val temperatureMin: Double,
    val sunrise: String,
    val sunset: String,
    val precipitationSum: Double,
    val precipitationProbability: Int?,
    val windSpeedMax: Double,
    val apparentTemperatureMax: Double? = null,
    val apparentTemperatureMin: Double? = null,
    val daylightDurationSeconds: Double? = null,
    val sunshineDurationSeconds: Double? = null,
    val rainSum: Double? = null,
    val snowfallSum: Double? = null,
    val precipitationHours: Double? = null,
    val windGustsMax: Double? = null,
    val dominantWindDirection: Int? = null,
    val shortwaveRadiationSum: Double? = null,
    val et0: Double? = null,
    val uvIndexMax: Double? = null,
    val displayWeatherCode: Int = weatherCode,
    val displayPrecipitation: DailyPrecipitation? = null,
    val displayMostlyOvercast: Boolean = false,
    val displayHazardCodes: List<Int> = emptyList(),
)

enum class DailyPrecipitation {
    DRIZZLE_AND_RAIN,
    DRIZZLE_AND_SNOW,
    RAIN_AND_SNOW,
    DRIZZLE_RAIN_AND_SNOW,
}

data class WeatherSnapshot(
    val timezone: String,
    val current: CurrentWeather,
    val hourly: List<HourlyWeather>,
    val daily: List<DailyWeather>,
    val updatedAtEpochMillis: Long,
    val calculation: ForecastCalculation? = null,
    val utcOffsetSeconds: Int? = null,
) {
    internal val precipitationByStart by lazy { hourlyPrecipitationByStart(hourly) }
}

// Source accumulations end at their timestamp. Keep the source object unchanged.
internal fun hourlyPrecipitationByStart(hours: List<HourlyWeather>): Map<String, HourlyWeather?> {
    val byTime = hours.mapNotNull { hour ->
        val time = hour.localTime ?: return@mapNotNull null
        if (time.minute != 0 || time.second != 0 || time.nano != 0) return@mapNotNull null
        time to hour
    }.groupBy({ it.first }, { it.second })
    return buildMap {
        byTime.forEach { (start, rows) ->
            val end = runCatching { start.plusHours(1) }.getOrNull()
            val source = if (rows.size == 1) byTime[end]?.singleOrNull() else null
            rows.forEach { put(it.time, source) }
        }
    }
}

internal fun WeatherSnapshot.currentDay(): DailyWeather =
    daily.firstOrNull { it.date == current.time.take(10) } ?: daily.first()

enum class WeatherKind {
    CLEAR,
    MAINLY_CLEAR,
    PARTLY_CLOUDY,
    CLOUDY,
    FOG,
    RAIN,
    STORM,
    SNOW,
    UNKNOWN,
}

enum class WeatherConditionKey {
    CLEAR_DAY,
    CLEAR_NIGHT,
    MAINLY_CLEAR_DAY,
    MAINLY_CLEAR_NIGHT,
    PARTLY_CLOUDY,
    CLOUDY,
    FOG,
    DRIZZLE,
    RAIN,
    SNOW,
    SHOWERS,
    SNOW_SHOWERS,
    STORM,
    SKY_OBSCURED,
    UNKNOWN,
}

data class WeatherCondition(
    val key: WeatherConditionKey,
    val kind: WeatherKind,
    val weatherCode: Int? = null,
)

// Internal display state, not a WMO present-weather code or a measured cloud amount.
internal const val SKY_OBSCURED_WEATHER_CODE = -2

internal fun cloudWeatherCode(cloudCover: Int): Int = when {
    cloudCover < 20 -> 0
    cloudCover < 50 -> 1
    cloudCover < 80 -> 2
    else -> 3
}

internal fun isPrecipitationCode(code: Int): Boolean = when (conditionFor(code).kind) {
    WeatherKind.RAIN, WeatherKind.SNOW, WeatherKind.STORM -> true
    else -> false
}

internal fun hasPrecipitationEvidence(weatherCode: Int, vararg amounts: Double?): Boolean =
    isPrecipitationCode(weatherCode) ||
        amounts.any { it != null && it.isFinite() && it > 0.0 }

// Open-Meteo timestamps sky and fog at the instant, but precipitation at the end of the hour.
internal fun intervalWeatherCode(startCode: Int, cloudCover: Int?, endCode: Int?): Int = when {
    endCode != null && isPrecipitationCode(endCode) -> endCode
    !isPrecipitationCode(startCode) -> startCode
    else -> cloudCover?.let(::cloudWeatherCode) ?: -1
}

internal fun HourlyWeather.forecastCondition(end: HourlyWeather?): WeatherCondition =
    conditionFor(intervalWeatherCode(weatherCode, cloudCover, end?.weatherCode), isDay)

fun conditionFor(code: Int, isDay: Boolean = true): WeatherCondition = when (code) {
    SKY_OBSCURED_WEATHER_CODE -> WeatherCondition(WeatherConditionKey.SKY_OBSCURED, WeatherKind.UNKNOWN, code)
    0 -> WeatherCondition(if (isDay) WeatherConditionKey.CLEAR_DAY else WeatherConditionKey.CLEAR_NIGHT, WeatherKind.CLEAR, code)
    1 -> WeatherCondition(
        if (isDay) WeatherConditionKey.MAINLY_CLEAR_DAY else WeatherConditionKey.MAINLY_CLEAR_NIGHT,
        WeatherKind.MAINLY_CLEAR,
        code,
    )
    2 -> WeatherCondition(WeatherConditionKey.PARTLY_CLOUDY, WeatherKind.PARTLY_CLOUDY, code)
    3 -> WeatherCondition(WeatherConditionKey.CLOUDY, WeatherKind.CLOUDY, code)
    45, 48 -> WeatherCondition(WeatherConditionKey.FOG, WeatherKind.FOG, code)
    in 51..57 -> WeatherCondition(WeatherConditionKey.DRIZZLE, WeatherKind.RAIN, code)
    58, 59 -> WeatherCondition(WeatherConditionKey.RAIN, WeatherKind.RAIN, code)
    in 61..67 -> WeatherCondition(WeatherConditionKey.RAIN, WeatherKind.RAIN, code)
    68, 69 -> WeatherCondition(WeatherConditionKey.SNOW, WeatherKind.SNOW, code)
    in 71..77 -> WeatherCondition(WeatherConditionKey.SNOW, WeatherKind.SNOW, code)
    in 80..82 -> WeatherCondition(WeatherConditionKey.SHOWERS, WeatherKind.RAIN, code)
    in 83..86 -> WeatherCondition(WeatherConditionKey.SNOW_SHOWERS, WeatherKind.SNOW, code)
    in 95..99 -> WeatherCondition(WeatherConditionKey.STORM, WeatherKind.STORM, code)
    else -> WeatherCondition(WeatherConditionKey.UNKNOWN, WeatherKind.UNKNOWN, code)
}
