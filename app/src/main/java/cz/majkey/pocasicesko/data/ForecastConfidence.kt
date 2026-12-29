package cz.majkey.pocasicesko.data

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import org.json.JSONObject
import org.json.JSONArray

data class HourlyModelInput(
    val modelId: String,
    val temperatureCelsius: Double,
    val windSpeedKmh: Double,
    val windDirectionDegrees: Double,
    val cloudCoverPercent: Double,
    val weatherCode: Int,
    val precipitationMm: Double,
) {
    init {
        require(isModelId(modelId))
        require(listOf(temperatureCelsius, windSpeedKmh, windDirectionDegrees, cloudCoverPercent, precipitationMm).all(Double::isFinite))
        require(windSpeedKmh >= 0 && windDirectionDegrees in 0.0..360.0 && cloudCoverPercent in 0.0..100.0 && precipitationMm >= 0)
        require(conditionFor(weatherCode).kind != WeatherKind.UNKNOWN)
    }
    internal val eastWind get() = windSpeedKmh * kotlin.math.sin(Math.toRadians(windDirectionDegrees))
    internal val northWind get() = windSpeedKmh * kotlin.math.cos(Math.toRadians(windDirectionDegrees))
    internal val condition get() = conditionFor(weatherCode).kind
    internal val conditionGroup get() = conditionFor(weatherCode).agreementGroup

    internal fun intervalCondition(end: HourlyModelInput, isDay: Boolean): WeatherCondition =
        conditionFor(intervalWeatherCode(weatherCode, cloudCoverPercent.roundToInt(), end.weatherCode), isDay)
}

private val WeatherCondition.agreementGroup get() =
    Triple(kind, weatherCode in 56..57 || weatherCode in 66..67, weatherCode in 68..69 || weatherCode in 83..84)

internal val SKY_CONDITION_KINDS = listOf(WeatherKind.CLEAR, WeatherKind.MAINLY_CLEAR, WeatherKind.PARTLY_CLOUDY, WeatherKind.CLOUDY)

/** Descriptive agreement between complete model inputs at one validity time. */
data class HourlyModelAgreement(
    val modelCount: Int,
    val temperatureRangeCelsius: Double,
    val windRangeKmh: Double,
    val cloudRangePercent: Double,
    val agreeingConditionCount: Int,
    val wetModelCount: Int,
    val minimumPrecipitationMm: Double,
    val maximumPrecipitationMm: Double,
    val dominantCondition: WeatherKind,
    val allSkyConditions: Boolean? = null,
    val modelInputs: List<HourlyModelInput> = emptyList(),
) {
    init {
        require(modelCount in 3..MAX_FORECAST_MODEL_IDS)
        require(dominantCondition != WeatherKind.UNKNOWN)
        require(allSkyConditions != true || dominantCondition in SKY_CONDITION_KINDS)
        require(agreeingConditionCount in 1..modelCount && wetModelCount in 0..modelCount)
        require(listOf(temperatureRangeCelsius, windRangeKmh, cloudRangePercent, minimumPrecipitationMm, maximumPrecipitationMm)
            .all { it.isFinite() && it >= 0 })
        require(cloudRangePercent <= 100 && maximumPrecipitationMm >= minimumPrecipitationMm)
        require((wetModelCount == 0) == (maximumPrecipitationMm == 0.0))
        require((wetModelCount == modelCount) == (minimumPrecipitationMm > 0.0))
        require(modelInputs.isEmpty() || modelInputs.size == modelCount && modelInputs.map { it.modelId }.distinct().size == modelCount)
    }
}

internal const val MODEL_AGREEMENT_KEY = "_selia_model_agreement"
internal const val SKY_SOURCE_MODEL_KEY = "_selia_sky_source_model"
internal enum class ConfidenceLevel { HIGH, MODERATE, LOW, LIMITED }
internal enum class ConfidenceReason { AGREEMENT, DISAGREEMENT, LONG_RANGE, FETCH_AGE, MISSING_MODELS, PARTIAL_DAY, HISTORICAL, UNKNOWN_CONDITION }
internal enum class ForecastDisagreement {
    TEMPERATURE, WIND, CLOUDS, CONDITIONS, RAIN_OCCURRENCE, RAIN_AMOUNT, DISPLAYED_CONDITION,
    DISPLAYED_PRECIPITATION, DISPLAYED_PRECIPITATION_OCCURRENCE,
}
internal data class LowConfidenceHour(val time: String, val reason: ConfidenceReason, val disagreements: List<ForecastDisagreement>)
internal data class ForecastConfidence(
    val level: ConfidenceLevel,
    val reason: ConfidenceReason,
    val modelCount: Int = 0,
    val evidence: HourlyModelAgreement? = null,
    val coveredHours: Int? = null,
    val expectedHours: Int? = null,
    val validTime: String? = null,
    val precipitationEvidence: HourlyModelAgreement? = null,
    val disagreements: List<ForecastDisagreement> = emptyList(),
    val skySourceModelId: String? = null,
    val shownConditionTime: String? = null,
    val lowHours: List<LowConfidenceHour> = emptyList(),
    val evidenceIsDay: Boolean = true,
)

internal enum class ConfidenceAge { FUTURE, FRESH, OVER_3_HOURS, OVER_12_HOURS }
private const val HOUR_MILLIS = 60 * 60 * 1_000L

private fun confidenceAge(fetchedAgeMillis: Long): ConfidenceAge = when {
    fetchedAgeMillis < 0 -> ConfidenceAge.FUTURE
    fetchedAgeMillis > 12 * HOUR_MILLIS -> ConfidenceAge.OVER_12_HOURS
    fetchedAgeMillis > 3 * HOUR_MILLIS -> ConfidenceAge.OVER_3_HOURS
    else -> ConfidenceAge.FRESH
}

internal data class ConfidenceTimeKey(val hour: LocalDateTime, val onTheHour: Boolean, val age: ConfidenceAge)

internal fun confidenceTimeKey(localNow: LocalDateTime?, fetchedAgeMillis: Long): ConfidenceTimeKey? {
    val hour = localNow?.truncatedTo(ChronoUnit.HOURS) ?: return null
    // At exactly HH:00 the previous hour is still valid and forecast leads are whole hours.
    return ConfidenceTimeKey(hour, localNow == hour, confidenceAge(fetchedAgeMillis))
}

/**
 * The 80% of models closest to the middle, the share the rain check already requires.
 * A full range only widens as models are added, so one outlier among ten would mark almost every hour as uncertain.
 */
private fun <T> List<T>.withoutOutliers(distance: (T) -> Double): List<T> = sortedBy(distance).take(size - size / 5)

private fun List<Double>.centralRange(): ClosedFloatingPointRange<Double> {
    val ordered = sorted()
    val middle = (ordered[(size - 1) / 2] + ordered[size / 2]) / 2
    val kept = withoutOutliers { kotlin.math.abs(it - middle) }
    return kept.min()..kept.max()
}

private val ClosedFloatingPointRange<Double>.width get() = endInclusive - start

private fun List<HourlyModelInput>.centralWindRange(): Double {
    fun middle(value: (HourlyModelInput) -> Double) = map(value).sorted().let { (it[(size - 1) / 2] + it[size / 2]) / 2 }
    val east = middle { it.eastWind }
    val north = middle { it.northWind }
    val kept = withoutOutliers { kotlin.math.hypot(it.eastWind - east, it.northWind - north) }
    return kept.maxOf { first -> kept.maxOf { second ->
        kotlin.math.hypot(first.eastWind - second.eastWind, first.northWind - second.northWind)
    } }
}

internal fun hourlyForecastConfidence(
    hour: HourlyWeather,
    precipitationHour: HourlyWeather?,
    localNow: LocalDateTime?,
    fetchedAgeMillis: Long,
    shownCondition: WeatherCondition = hour.forecastCondition(precipitationHour),
    skySourceModelId: String? = hour.skySourceModelId,
    shownConditionTime: String? = hour.time,
): ForecastConfidence {
    val time = hour.localTime
    val age = confidenceAge(fetchedAgeMillis)
    val shownTime = if (shownConditionTime == hour.time) time else shownConditionTime?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
    if (time == null || shownConditionTime != null && shownTime == null || localNow == null || age == ConfidenceAge.FUTURE || time.minute != 0 || time.second != 0 || time.nano != 0 ||
        !hour.temperature.isFinite() || hour.temperature !in -100.0..70.0 || !hour.windSpeed.isFinite() || hour.windSpeed !in 0.0..500.0) {
        return ForecastConfidence(ConfidenceLevel.LIMITED, ConfidenceReason.MISSING_MODELS)
    }
    val lead = Duration.between(localNow, time).toHours()
    if (time < localNow.minusHours(1)) return ForecastConfidence(ConfidenceLevel.LIMITED, ConfidenceReason.HISTORICAL,
        modelCount = hour.modelAgreement?.modelCount ?: 0, evidence = hour.modelAgreement,
        precipitationEvidence = precipitationHour?.modelAgreement, validTime = hour.time,
        skySourceModelId = skySourceModelId, shownConditionTime = shownConditionTime, evidenceIsDay = hour.isDay)
    val evidence = hour.modelAgreement ?: return ForecastConfidence(ConfidenceLevel.LIMITED, ConfidenceReason.MISSING_MODELS,
        validTime = hour.time, skySourceModelId = skySourceModelId, shownConditionTime = shownConditionTime)
    val rain = precipitationHour?.modelAgreement ?: return ForecastConfidence(ConfidenceLevel.LIMITED, ConfidenceReason.MISSING_MODELS,
        modelCount = evidence.modelCount, evidence = evidence, validTime = hour.time,
        skySourceModelId = skySourceModelId, shownConditionTime = shownConditionTime, evidenceIsDay = hour.isDay)
    if (!precipitationHour.precipitation.isFinite() || precipitationHour.precipitation < 0) {
        return ForecastConfidence(ConfidenceLevel.LIMITED, ConfidenceReason.MISSING_MODELS)
    }
    // Both timestamps must belong to the same model to describe an hour. Older caches only have aggregates.
    val paired = if (evidence.modelInputs.isEmpty() || rain.modelInputs.isEmpty()) null else {
        evidence.modelInputs.mapNotNull { start ->
            val end = rain.modelInputs.firstOrNull { it.modelId == start.modelId } ?: return@mapNotNull null
            start.intervalCondition(end, hour.isDay).agreementGroup
        }
    }
    val count = paired?.size ?: minOf(evidence.modelCount, rain.modelCount)
    // Few common members limit condition agreement, but the separate cloud and rain ranges remain valid.
    val compareConditions = count >= 3
    val wetShare = rain.wetModelCount.toDouble() / rain.modelCount
    val wetConsensus = wetShare >= 0.8
    val dryConsensus = wetShare <= 0.2
    val displayedWet = precipitationHour.precipitation > 0
    val occurrenceMismatch = (displayedWet && dryConsensus) || (!displayedWet && wetConsensus)
    val dominantGroup = paired?.groupingBy { it }?.eachCount()?.entries
        ?.sortedBy { it.key.first.ordinal }?.maxByOrNull { it.value }
    val dominantKind = dominantGroup?.key?.first ?: evidence.dominantCondition
    val conditionCount = dominantGroup?.value ?: evidence.agreeingConditionCount
    val conditionShare = if (compareConditions) conditionCount.toDouble() / (paired?.size ?: evidence.modelCount) else 0.0
    // Current conditions can describe a later quarter-hour than the forecast evidence.
    val conditionMismatch = compareConditions && shownCondition.kind != WeatherKind.UNKNOWN && shownTime == time && (shownCondition.kind != dominantKind ||
        dominantGroup != null && shownCondition.agreementGroup != dominantGroup.key)
    val strongMismatch = conditionMismatch && (shownCondition.kind !in SKY_CONDITION_KINDS || dominantKind !in SKY_CONDITION_KINDS ||
        kotlin.math.abs(SKY_CONDITION_KINDS.indexOf(shownCondition.kind) - SKY_CONDITION_KINDS.indexOf(dominantKind)) > 1)
    val wetMismatch = precipitationHour.precipitation < rain.minimumPrecipitationMm - 1e-6 ||
        precipitationHour.precipitation > rain.maximumPrecipitationMm + 1e-6
    // Older caches hold only the full ranges.
    val inputs = evidence.modelInputs.takeIf { it.isNotEmpty() }
    val temperatureRange = inputs?.map { it.temperatureCelsius }?.centralRange()?.width ?: evidence.temperatureRangeCelsius
    val windRange = inputs?.centralWindRange() ?: evidence.windRangeKmh
    val cloudRange = inputs?.map { it.cloudCoverPercent }?.centralRange()?.width ?: evidence.cloudRangePercent
    fun amountsConflict(range: ClosedFloatingPointRange<Double>) = range.width > maxOf(1.0, range.endInclusive * 0.5)
    val fullRainfall = rain.minimumPrecipitationMm..rain.maximumPrecipitationMm
    val rainfall = rain.modelInputs.takeIf { it.isNotEmpty() }?.map { it.precipitationMm }?.centralRange() ?: fullRainfall
    // Adjacent sky codes can split at a cloud threshold despite a tight continuous spread.
    val skyAgreement = paired?.all { it.first in SKY_CONDITION_KINDS } ?: (evidence.allSkyConditions == true)
    val disagreements = buildList {
        if (temperatureRange > 5) add(ForecastDisagreement.TEMPERATURE)
        if (windRange > 25) add(ForecastDisagreement.WIND)
        if (cloudRange > 60) add(ForecastDisagreement.CLOUDS)
        if (compareConditions && conditionShare < 0.6 && !skyAgreement) add(ForecastDisagreement.CONDITIONS)
        if (!wetConsensus && !dryConsensus) add(ForecastDisagreement.RAIN_OCCURRENCE)
        if (amountsConflict(rainfall)) add(ForecastDisagreement.RAIN_AMOUNT)
        if (strongMismatch) add(ForecastDisagreement.DISPLAYED_CONDITION)
        if (occurrenceMismatch) add(ForecastDisagreement.DISPLAYED_PRECIPITATION_OCCURRENCE)
        else if (wetMismatch) add(ForecastDisagreement.DISPLAYED_PRECIPITATION)
    }
    val conflicting = disagreements.isNotEmpty()
    // High still needs every model: the wider rule did not make High hours more accurate than Medium ones.
    val agreeing = count >= 5 && evidence.temperatureRangeCelsius <= 2 && evidence.windRangeKmh <= 10 &&
        evidence.cloudRangePercent <= 25 && (conditionShare >= 0.8 || skyAgreement) && (wetConsensus || dryConsensus) &&
        !amountsConflict(fullRainfall)
    val (level, reason) = when {
        age == ConfidenceAge.OVER_12_HOURS -> ConfidenceLevel.LOW to ConfidenceReason.FETCH_AGE
        lead > 168 -> ConfidenceLevel.LOW to ConfidenceReason.LONG_RANGE
        conflicting -> ConfidenceLevel.LOW to ConfidenceReason.DISAGREEMENT
        shownCondition.kind == WeatherKind.UNKNOWN -> ConfidenceLevel.LIMITED to ConfidenceReason.UNKNOWN_CONDITION
        lead > 48 -> ConfidenceLevel.MODERATE to ConfidenceReason.LONG_RANGE
        age == ConfidenceAge.OVER_3_HOURS -> ConfidenceLevel.MODERATE to ConfidenceReason.FETCH_AGE
        shownTime == null || !compareConditions -> ConfidenceLevel.MODERATE to ConfidenceReason.MISSING_MODELS
        conditionMismatch -> ConfidenceLevel.MODERATE to ConfidenceReason.DISAGREEMENT
        agreeing -> ConfidenceLevel.HIGH to ConfidenceReason.AGREEMENT
        else -> ConfidenceLevel.MODERATE to ConfidenceReason.AGREEMENT
    }
    return ForecastConfidence(level, reason, count, evidence, validTime = hour.time, precipitationEvidence = rain,
        disagreements = disagreements, skySourceModelId = skySourceModelId, shownConditionTime = shownConditionTime,
        evidenceIsDay = hour.isDay)
}

internal fun forecastHoursByDate(hourly: List<HourlyWeather>): Map<String, List<HourlyWeather>> = hourly
    .mapNotNull { hour -> hour.localTime?.let { it.toLocalDate().toString() to hour } }
    .groupBy({ it.first }, { it.second })

internal fun dailyForecastConfidence(
    date: String,
    hourly: List<HourlyWeather>,
    precipitationByStart: Map<String, HourlyWeather?>,
    localNow: LocalDateTime?,
    fetchedAgeMillis: Long,
    current: CurrentWeather? = null,
    currentSkyModelId: String? = null,
    utcOffsetSeconds: Int? = null,
): ForecastConfidence {
    val day = runCatching { LocalDate.parse(date) }.getOrNull()
    if (day == null || localNow == null) return ForecastConfidence(ConfidenceLevel.LIMITED, ConfidenceReason.MISSING_MODELS)
    val historical = day < localNow.toLocalDate()
    val firstHour = if (day == localNow.toLocalDate()) localNow.hour else 0
    val expected = 24 - firstHour
    val currentHour = current?.takeIf {
        val time = runCatching { LocalDateTime.parse(it.time) }.getOrNull()
        time != null && time.toLocalDate() == localNow.toLocalDate() && time.hour == localNow.hour
    }
    val hoursBySlot = arrayOfNulls<HourlyWeather>(24)
    val repeated = BooleanArray(24)
    for (hour in hourly) {
        val time = hour.localTime ?: continue
        if (time.toLocalDate() != day || time.hour < firstHour || time.minute != 0 || time.second != 0 || time.nano != 0) continue
        // A repeated local hour cannot identify a unique interval on a clock change.
        if (hoursBySlot[time.hour] != null) repeated[time.hour] = true
        hoursBySlot[time.hour] = hour
    }
    val ratings = (firstHour..23).mapNotNull { slot ->
        if (repeated[slot]) return@mapNotNull null
        val hour = hoursBySlot[slot] ?: return@mapNotNull null
        val shownCurrent = currentHour?.takeIf { day == localNow.toLocalDate() && slot == localNow.hour }
        val end = precipitationByStart[hour.time]
        hourlyForecastConfidence(hour, end, localNow, fetchedAgeMillis,
            shownCurrent?.let { conditionFor(it.weatherCode, it.isDay) } ?: hour.forecastCondition(end),
            if (shownCurrent != null) currentSkyModelId else hour.skySourceModelId,
            shownConditionTime = if (shownCurrent != null) shownCurrent.skyConditionTime(utcOffsetSeconds) else hour.time)
    }
    val covered = ratings.filter { it.level != ConfidenceLevel.LIMITED }
    if (historical) return ratings.filter { it.evidence != null }.minByOrNull { it.validTime.orEmpty() }
        ?: ForecastConfidence(ConfidenceLevel.LIMITED, ConfidenceReason.HISTORICAL)
    val lowHours = covered.mapNotNull { rating ->
        rating.validTime?.takeIf { rating.level == ConfidenceLevel.LOW }
            ?.let { LowConfidenceHour(it, rating.reason, rating.disagreements) }
    }
    if (covered.size * 4 < expected * 3) return ForecastConfidence(ConfidenceLevel.LIMITED, ConfidenceReason.PARTIAL_DAY,
        coveredHours = covered.size, expectedHours = expected, lowHours = lowHours)
    if (covered.isEmpty()) return ForecastConfidence(ConfidenceLevel.LIMITED, ConfidenceReason.MISSING_MODELS)
    val leastCertain = covered.maxBy { it.level.ordinal }
    // One uncertain hour does not describe a whole day, but it rules out High. The low hours stay listed.
    val level = if (leastCertain.level == ConfidenceLevel.HIGH) ConfidenceLevel.HIGH
        else maxOf(ConfidenceLevel.MODERATE, covered.map { it.level }.sorted()[covered.size / 2])
    val typical = (covered.firstOrNull { it.level == level } ?: leastCertain).copy(level = level)
    return if (covered.size < expected && typical.level == ConfidenceLevel.HIGH) {
        typical.copy(level = ConfidenceLevel.MODERATE, reason = ConfidenceReason.PARTIAL_DAY, coveredHours = covered.size, expectedHours = expected, lowHours = lowHours)
    } else typical.copy(coveredHours = covered.size, expectedHours = expected, lowHours = lowHours)
}

internal fun HourlyModelAgreement.toJson(): JSONObject = JSONObject().put("schema_version", 2)
    .put("model_count", modelCount).put("temperature_range_celsius", temperatureRangeCelsius)
    .put("wind_range_kmh", windRangeKmh).put("cloud_range_percent", cloudRangePercent)
    .put("agreeing_condition_count", agreeingConditionCount).put("wet_model_count", wetModelCount)
    .put("minimum_precipitation_mm", minimumPrecipitationMm).put("maximum_precipitation_mm", maximumPrecipitationMm)
    .put("dominant_condition", dominantCondition.name)
    .apply { allSkyConditions?.let { put("all_sky_conditions", it) } }
    .put("model_inputs", JSONArray(modelInputs.map { input -> JSONObject()
        .put("model_id", input.modelId).put("temperature_celsius", input.temperatureCelsius)
        .put("wind_speed_kmh", input.windSpeedKmh).put("wind_direction_degrees", input.windDirectionDegrees)
        .put("cloud_cover_percent", input.cloudCoverPercent).put("weather_code", input.weatherCode)
        .put("precipitation_mm", input.precipitationMm) }))

internal fun JSONObject.modelAgreementOrNull(): HourlyModelAgreement? = runCatching {
    fun number(key: String): Double {
        val value = get(key)
        require(value is Number && value.toDouble().isFinite())
        return value.toDouble()
    }
    fun count(key: String): Int = number(key).let { value -> require(value == value.toInt().toDouble()); value.toInt() }
    require(count("schema_version") in 1..2)
    val allSkyConditions = if (has("all_sky_conditions")) {
        val value = get("all_sky_conditions")
        require(value is Boolean)
        value
    } else null
    val inputs = if (has("model_inputs")) {
        val array = getJSONArray("model_inputs")
        require(array.length() <= MAX_FORECAST_MODEL_IDS)
        List(array.length()) { index ->
            val input = array.getJSONObject(index)
            fun value(key: String): Double {
                val value = input.get(key)
                require(value is Number && value.toDouble().isFinite())
                return value.toDouble()
            }
            val code = value("weather_code")
            require(code == code.toInt().toDouble())
            HourlyModelInput(input.getString("model_id"), value("temperature_celsius"), value("wind_speed_kmh"),
                value("wind_direction_degrees"), value("cloud_cover_percent"), code.toInt(), value("precipitation_mm"))
        }
    } else emptyList()
    HourlyModelAgreement(count("model_count"), number("temperature_range_celsius"), number("wind_range_kmh"),
        number("cloud_range_percent"), count("agreeing_condition_count"), count("wet_model_count"),
        number("minimum_precipitation_mm"), number("maximum_precipitation_mm"), enumValueOf(getString("dominant_condition")), allSkyConditions, inputs)
}.getOrNull()
