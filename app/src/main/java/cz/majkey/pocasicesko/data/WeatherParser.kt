package cz.majkey.pocasicesko.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt

object WeatherParser {
    fun parseForecast(json: String, updatedAtEpochMillis: Long): WeatherSnapshot =
        parseForecast(JSONObject(json), updatedAtEpochMillis)

    internal fun parseForecast(root: JSONObject, updatedAtEpochMillis: Long): WeatherSnapshot {
        val currentJson = root.getJSONObject("current")
        val hourlyJson = root.getJSONObject("hourly")
        val dailyJson = root.getJSONObject("daily")

        val hourlyTimes = hourlyJson.getJSONArray("time")
        validateLengths(hourlyTimes, hourlyJson, *HOURLY_FIELDS)
        val precipitationSpreads = hourlyJson.optJSONArray(PRECIPITATION_SPREAD_KEY)
            ?.takeIf { it.length() == hourlyTimes.length() }
        val modelAgreements = hourlyJson.optJSONArray(MODEL_AGREEMENT_KEY)
            ?.takeIf { it.length() == hourlyTimes.length() }
        val skyModels = hourlyJson.optJSONArray(SKY_SOURCE_MODEL_KEY)
            ?.takeIf { it.length() == hourlyTimes.length() }

        val dailyTimes = dailyJson.getJSONArray("time")
        validateLengths(
            dailyTimes,
            dailyJson,
            "weather_code",
            "temperature_2m_max",
            "temperature_2m_min",
            "sunrise",
            "sunset",
            "precipitation_sum",
            "precipitation_probability_max",
            "wind_speed_10m_max",
        )

        if (hourlyTimes.length() == 0 || dailyTimes.length() == 0) {
            throw JSONException("Předpověď neobsahuje žádná data.")
        }
        try {
            ZoneId.of(root.getString("timezone"))
            LocalDateTime.parse(currentJson.getString("time"))
            for (index in 0 until hourlyTimes.length()) {
                if (!hourlyTimes.isNull(index)) LocalDateTime.parse(hourlyTimes.requiredString(index, "time"))
            }
            for (index in 0 until dailyTimes.length()) {
                LocalDate.parse(dailyTimes.requiredString(index, "time"))
                LocalDateTime.parse(dailyJson.getJSONArray("sunrise").requiredString(index, "sunrise"))
                LocalDateTime.parse(dailyJson.getJSONArray("sunset").requiredString(index, "sunset"))
            }
        } catch (_: DateTimeException) {
            throw JSONException("Předpověď obsahuje neplatné datum, čas nebo časové pásmo.")
        }

        val hourly = buildList {
            for (index in 0 until hourlyTimes.length()) {
                if (hourlyTimes.isNull(index) || HOURLY_FIELDS.any {
                        it != "precipitation_probability" && hourlyJson.getJSONArray(it).isNull(index)
                    }) {
                    continue
                }
                add(
                    HourlyWeather(
                        time = hourlyTimes.requiredString(index, "time"),
                        temperature = hourlyJson.getJSONArray("temperature_2m")
                            .requiredDouble(index, "temperature_2m"),
                        humidity = hourlyJson.getJSONArray("relative_humidity_2m")
                            .requiredInt(index, "relative_humidity_2m"),
                        precipitationProbability = hourlyJson.probabilityAt("precipitation_probability", index),
                        precipitation = hourlyJson.getJSONArray("precipitation")
                            .requiredDouble(index, "precipitation"),
                        weatherCode = hourlyJson.getJSONArray("weather_code")
                            .requiredInt(index, "weather_code"),
                        pressure = hourlyJson.getJSONArray("pressure_msl")
                            .requiredDouble(index, "pressure_msl"),
                        windSpeed = hourlyJson.getJSONArray("wind_speed_10m")
                            .requiredDouble(index, "wind_speed_10m"),
                        windDirection = hourlyJson.getJSONArray("wind_direction_10m")
                            .requiredInt(index, "wind_direction_10m"),
                        isDay = hourlyJson.getJSONArray("is_day").requiredInt(index, "is_day") == 1,
                        apparentTemperature = hourlyJson.optionalDoubleAt("apparent_temperature", index),
                        dewPoint = hourlyJson.optionalDoubleAt("dew_point_2m", index),
                        wetBulbTemperature = hourlyJson.optionalDoubleAt("wet_bulb_temperature_2m", index),
                        rain = hourlyJson.optionalDoubleAt("rain", index),
                        snowfall = hourlyJson.optionalDoubleAt("snowfall", index),
                        snowDepthCm = hourlyJson.optJSONArray("snow_depth")?.opt(index).snowDepthCm(),
                        snowDepthWaterEquivalent = hourlyJson.optionalDoubleAt(
                            "snow_depth_water_equivalent",
                            index,
                        ),
                        cloudCoverLow = hourlyJson.optionalDoubleAt("cloud_cover_low", index)?.takeIf { it in 0.0..100.0 }?.toInt(),
                        cloudCoverMid = hourlyJson.optionalDoubleAt("cloud_cover_mid", index)?.takeIf { it in 0.0..100.0 }?.toInt(),
                        cloudCoverHigh = hourlyJson.optionalDoubleAt("cloud_cover_high", index)?.takeIf { it in 0.0..100.0 }?.toInt(),
                        cloudCover = hourlyJson.optionalDoubleAt("cloud_cover", index)?.takeIf { it in 0.0..100.0 }?.roundToInt(),
                        visibilityMeters = hourlyJson.optionalDoubleAt("visibility", index),
                        surfacePressure = hourlyJson.optionalDoubleAt("surface_pressure", index),
                        windGusts = hourlyJson.optionalDoubleAt("wind_gusts_10m", index)?.takeIf { it in 0.0..500.0 },
                        cape = hourlyJson.optionalDoubleAt("cape", index),
                        vapourPressureDeficit = hourlyJson.optionalDoubleAt(
                            "vapour_pressure_deficit",
                            index,
                        ),
                        surfaceTemperature = hourlyJson.optionalDoubleAt("surface_temperature", index),
                        et0 = hourlyJson.optionalDoubleAt("et0_fao_evapotranspiration", index),
                        uvIndex = hourlyJson.optionalFiniteDoubleAt("uv_index", index),
                        freezingLevelHeightMeters = hourlyJson.optionalFiniteDoubleAt(
                            "freezing_level_height",
                            index,
                        ),
                        boundaryLayerHeightMeters = hourlyJson.optionalFiniteDoubleAt(
                            "boundary_layer_height",
                            index,
                        ),
                        integratedWaterVapour = hourlyJson.optionalFiniteDoubleAt(
                            "total_column_integrated_water_vapour",
                            index,
                        ),
                        liftedIndex = hourlyJson.optionalFiniteDoubleAt("lifted_index", index),
                        convectiveInhibition = hourlyJson.optionalFiniteDoubleAt(
                            "convective_inhibition",
                            index,
                        ),
                        soilTemperature0Cm = hourlyJson.optionalFiniteDoubleAt(
                            "soil_temperature_0cm",
                            index,
                        ),
                        soilMoisture0To1Cm = hourlyJson.optionalFiniteDoubleAt(
                            "soil_moisture_0_to_1cm",
                            index,
                        ),
                        showers = hourlyJson.optionalFiniteDoubleAt("showers", index),
                        precipitationSpread = precipitationSpreads?.optJSONObject(index)?.precipitationSpreadOrNull(),
                        modelAgreement = modelAgreements?.optJSONObject(index)?.modelAgreementOrNull(),
                        skySourceModelId = (skyModels?.opt(index) as? String)?.takeIf(::isModelId),
                    ),
                )
            }
        }
        if (hourly.isEmpty()) throw JSONException("Předpověď neobsahuje úplná hodinová data.")
        // The chart and widget take the next rows in order. Keep repeated local times in source order.
        val hoursByTime = hourly.groupByTo(sortedMapOf()) { requireNotNull(it.localTime) }

        return WeatherSnapshot(
            timezone = root.getString("timezone"),
            utcOffsetSeconds = if (root.isNull("utc_offset_seconds")) null else {
                val offset = root.get("utc_offset_seconds")
                if (offset !is Number || offset.toDouble() != offset.toInt().toDouble() || offset.toInt() !in -64_800..64_800) {
                    throw JSONException("Invalid forecast UTC offset.")
                }
                offset.toInt()
            },
            current = CurrentWeather(
                time = currentJson.getString("time"),
                temperature = currentJson.requiredDouble("temperature_2m"),
                feelsLike = currentJson.requiredDouble("apparent_temperature"),
                humidity = currentJson.requiredInt("relative_humidity_2m"),
                precipitation = currentJson.requiredDouble("precipitation"),
                weatherCode = currentJson.requiredInt("weather_code"),
                cloudCover = currentJson.requiredDouble("cloud_cover").also {
                    if (it !in 0.0..100.0) throw JSONException("Hodnota cloud_cover je mimo rozsah 0 až 100.")
                }.roundToInt(),
                pressure = currentJson.requiredDouble("pressure_msl"),
                windSpeed = currentJson.requiredDouble("wind_speed_10m"),
                windDirection = currentJson.requiredInt("wind_direction_10m"),
                windGusts = currentJson.optionalDouble("wind_gusts_10m")?.takeIf { it in 0.0..500.0 },
                isDay = currentJson.requiredInt("is_day") == 1,
                dewPoint = currentJson.optionalDouble("dew_point_2m"),
                wetBulbTemperature = currentJson.optionalDouble("wet_bulb_temperature_2m"),
                rain = currentJson.optionalDouble("rain"),
                snowfall = currentJson.optionalDouble("snowfall"),
                snowDepthCm = currentJson.opt("snow_depth").snowDepthCm(),
                snowDepthWaterEquivalent = currentJson.optionalDouble("snow_depth_water_equivalent"),
                cloudCoverLow = currentJson.optionalDouble("cloud_cover_low")?.takeIf { it in 0.0..100.0 }?.toInt(),
                cloudCoverMid = currentJson.optionalDouble("cloud_cover_mid")?.takeIf { it in 0.0..100.0 }?.toInt(),
                cloudCoverHigh = currentJson.optionalDouble("cloud_cover_high")?.takeIf { it in 0.0..100.0 }?.toInt(),
                visibilityMeters = currentJson.optionalDouble("visibility"),
                surfacePressure = currentJson.optionalDouble("surface_pressure"),
                cape = currentJson.optionalDouble("cape"),
                vapourPressureDeficit = currentJson.optionalDouble("vapour_pressure_deficit"),
                surfaceTemperature = currentJson.optionalDouble("surface_temperature"),
                uvIndex = currentJson.optionalFiniteDouble("uv_index"),
                freezingLevelHeightMeters = currentJson.optionalFiniteDouble("freezing_level_height"),
                boundaryLayerHeightMeters = currentJson.optionalFiniteDouble("boundary_layer_height"),
                integratedWaterVapour = currentJson.optionalFiniteDouble(
                    "total_column_integrated_water_vapour",
                ),
                liftedIndex = currentJson.optionalFiniteDouble("lifted_index"),
                convectiveInhibition = currentJson.optionalFiniteDouble("convective_inhibition"),
                soilTemperature0Cm = currentJson.optionalFiniteDouble("soil_temperature_0cm"),
                soilMoisture0To1Cm = currentJson.optionalFiniteDouble("soil_moisture_0_to_1cm"),
                showers = currentJson.optionalFiniteDouble("showers"),
                skyObservationTime = if (currentJson.isNull(SKY_OBSERVATION_TIME_KEY)) null else runCatching {
                    parseWeatherInstant(currentJson.getString(SKY_OBSERVATION_TIME_KEY))
                }.getOrElse { throw JSONException("Invalid current sky observation time.") },
            ),
            hourly = hoursByTime.values.flatten(),
            daily = List(dailyTimes.length()) { index ->
                val date = dailyTimes.requiredString(index, "time")
                val weatherCode = dailyJson.getJSONArray("weather_code").requiredInt(index, "weather_code")
                val providerThunder = dailyJson.optionalIntAt(DAILY_PROVIDER_THUNDER_CODE_KEY, index)
                    ?.takeIf { it == 0 || it in 95..99 }
                val highlight = dailyWeatherHighlight(LocalDate.parse(date), hoursByTime, weatherCode, providerThunder)
                DailyWeather(
                    date = date,
                    weatherCode = weatherCode,
                    temperatureMax = dailyJson.getJSONArray("temperature_2m_max")
                        .requiredDouble(index, "temperature_2m_max"),
                    temperatureMin = dailyJson.getJSONArray("temperature_2m_min")
                        .requiredDouble(index, "temperature_2m_min"),
                    sunrise = dailyJson.getJSONArray("sunrise").requiredString(index, "sunrise"),
                    sunset = dailyJson.getJSONArray("sunset").requiredString(index, "sunset"),
                    precipitationSum = dailyJson.getJSONArray("precipitation_sum")
                        .requiredDouble(index, "precipitation_sum"),
                    precipitationProbability = dailyJson.probabilityAt("precipitation_probability_max", index),
                    windSpeedMax = dailyJson.getJSONArray("wind_speed_10m_max")
                        .requiredDouble(index, "wind_speed_10m_max"),
                    apparentTemperatureMax = dailyJson.optionalDoubleAt("apparent_temperature_max", index),
                    apparentTemperatureMin = dailyJson.optionalDoubleAt("apparent_temperature_min", index),
                    daylightDurationSeconds = dailyJson.optionalDoubleAt("daylight_duration", index),
                    sunshineDurationSeconds = dailyJson.optionalDoubleAt("sunshine_duration", index),
                    rainSum = dailyJson.optionalDoubleAt("rain_sum", index),
                    snowfallSum = dailyJson.optionalDoubleAt("snowfall_sum", index),
                    precipitationHours = dailyJson.optionalDoubleAt("precipitation_hours", index),
                    windGustsMax = dailyJson.optionalDoubleAt("wind_gusts_10m_max", index),
                    dominantWindDirection = dailyJson.optionalIntAt("wind_direction_10m_dominant", index),
                    shortwaveRadiationSum = dailyJson.optionalDoubleAt("shortwave_radiation_sum", index),
                    et0 = dailyJson.optionalDoubleAt("et0_fao_evapotranspiration", index),
                    uvIndexMax = dailyJson.optionalFiniteDoubleAt("uv_index_max", index),
                    displayWeatherCode = highlight.weatherCode,
                    displayPrecipitation = highlight.precipitation,
                    displayMostlyOvercast = highlight.mostlyOvercast,
                    displayHazardCodes = highlight.hazardCodes,
                )
            },
            updatedAtEpochMillis = updatedAtEpochMillis,
            calculation = root.forecastCalculationOrNull(),
        )
    }

    private fun validateLengths(reference: JSONArray, source: JSONObject, vararg names: String) {
        names.forEach { name ->
            val length = source.getJSONArray(name).length()
            if (length != reference.length()) {
                throw JSONException("Pole $name má délku $length místo ${reference.length()}.")
            }
        }
    }

    private fun JSONObject.requiredDouble(name: String): Double {
        if (isNull(name)) throw JSONException("Hodnota $name chybí.")
        return getDouble(name).also { value ->
            if (!value.isFinite()) throw JSONException("Hodnota $name není konečná.")
        }
    }

    private fun JSONObject.requiredInt(name: String): Int {
        if (isNull(name)) throw JSONException("Hodnota $name chybí.")
        return getInt(name)
    }

    private fun JSONArray.requiredDouble(index: Int, name: String): Double {
        if (isNull(index)) throw JSONException("Hodnota $name[$index] chybí.")
        return getDouble(index).also { value ->
            if (!value.isFinite()) throw JSONException("Hodnota $name[$index] není konečná.")
        }
    }

    private fun JSONArray.requiredInt(index: Int, name: String): Int {
        if (isNull(index)) throw JSONException("Hodnota $name[$index] chybí.")
        return getInt(index)
    }

    private fun JSONArray.requiredString(index: Int, name: String): String {
        if (isNull(index)) throw JSONException("Hodnota $name[$index] chybí.")
        return getString(index)
    }

    // Open-Meteo supplies instantaneous snow depth in metres. Snowfall is already in centimetres.
    private fun Any?.snowDepthCm(): Double? =
        (this as? Number)?.toDouble()?.times(100.0)?.takeIf { it.isFinite() && it >= 0.0 }

    private fun JSONObject.optionalDouble(name: String): Double? =
        if (!has(name) || isNull(name)) null else requiredDouble(name)

    private fun JSONObject.optionalFiniteDouble(name: String): Double? =
        optionalDouble(name)?.also { value ->
            if (!value.isFinite()) throw JSONException("Hodnota $name není konečná.")
        }

    private fun JSONObject.optionalInt(name: String): Int? =
        if (!has(name) || isNull(name)) null else getInt(name)

    private fun JSONObject.optionalDoubleAt(name: String, index: Int): Double? {
        val values = optJSONArray(name) ?: return null
        return if (index >= values.length() || values.isNull(index)) null else values.requiredDouble(index, name)
    }

    private fun JSONObject.optionalFiniteDoubleAt(name: String, index: Int): Double? =
        optionalDoubleAt(name, index)?.also { value ->
            if (!value.isFinite()) throw JSONException("Hodnota $name[$index] není konečná.")
        }

    private fun JSONObject.precipitationSpreadOrNull(): PrecipitationModelSpread? {
        val count = opt("model_count") as? Number ?: return null
        val wet = opt("wet_model_count") as? Number ?: return null
        if (count.toDouble() != count.toInt().toDouble() || wet.toDouble() != wet.toInt().toDouble()) return null
        val minimum = opt("minimum_mm") as? Number ?: return null
        val maximum = opt("maximum_mm") as? Number ?: return null
        return try {
            PrecipitationModelSpread(count.toInt(), wet.toInt(), minimum.toDouble(), maximum.toDouble())
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun JSONObject.optionalIntAt(name: String, index: Int): Int? {
        val values = optJSONArray(name) ?: return null
        return if (index >= values.length() || values.isNull(index)) null else values.getInt(index)
    }

    private fun JSONObject.probabilityAt(name: String, index: Int): Int? =
        (optJSONArray(name)?.opt(index) as? Number)?.toDouble()
            ?.takeIf { it.isFinite() && it in 0.0..100.0 }?.toInt()

    private val HOURLY_FIELDS = arrayOf(
        "temperature_2m",
        "relative_humidity_2m",
        "precipitation_probability",
        "precipitation",
        "weather_code",
        "pressure_msl",
        "wind_speed_10m",
        "wind_direction_10m",
        "is_day",
    )
}
