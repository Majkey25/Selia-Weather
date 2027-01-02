package cz.majkey.pocasicesko.data

import cz.majkey.pocasicesko.ui.ForecastHourRow
import cz.majkey.pocasicesko.ui.hourlyForDay
import cz.majkey.pocasicesko.ui.hourlyForecastRows
import cz.majkey.pocasicesko.ui.snowOutlook
import cz.majkey.pocasicesko.ui.toggleExpandedHour
import cz.majkey.pocasicesko.ui.upcomingHours
import java.time.LocalDateTime
import org.json.JSONException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WeatherParserTest {
    @Test
    fun correctingTheForecastRootKeepsThePublishedModelSnapshotAndUpdatesCacheProvenance() {
        val calculation = ForecastCalculation(
            ForecastRegion.EUROPE, ForecastCalculationMode.DIAGNOSTIC_MEDIAN,
            listOf("a", "b", "c"), listOf("a", "b", "c"), null, currentSkyModelId = "a",
        )
        val root = JSONObject(VALID_FORECAST).putForecastCalculation(calculation)
        root.getJSONObject("current").put("cloud_cover_low", 2)
        root.getJSONObject("hourly").getJSONArray("temperature_2m").put(0, 19.123456789012345)
        root.getJSONObject("hourly").getJSONArray("precipitation_probability").put(1, JSONObject.NULL)
        val original = root.toString()
        val model = WeatherParser.parseForecast(root, 123L)
        val location = CzechLocation("Test", "", 50.0, 14.0, "CZ")
        val now = java.time.Instant.parse("2026-08-24T10:00:00Z")
        val report = CurrentStationObservation("TEST", 50.0, 14.0, now, 22.25, null, null, null, null, null,
            cloudCoverPercent = 100, weatherCode = 3)
        val observed = fuseCurrentConditions(model.current, location, listOf(report), now)
        val updated = calculation.copy(currentSkyModelId = null)
        val saved = root.putForecastCalculation(updated).putCurrentConditions(observed).toString()

        assertEquals(WeatherParser.parseForecast(original, 123L), model)
        assertEquals(null, observed.cloudCoverLow)
        assertEquals(now, observed.skyObservationTime)
        assertEquals(model.copy(current = observed, calculation = updated), WeatherParser.parseForecast(saved, 123L))
    }

    @Test
    fun unblendedProviderNumbersMatchTheCacheEvenForNegativeZero() {
        val json = VALID_FORECAST.replace("[19.0,20.0]", "[-0.0,20.0]")
        val fallback = ModelBlendResult(json, ForecastCalculationMode.BEST_MATCH, emptyList(),
            ForecastFallbackReason.PROVIDER_UNAVAILABLE)
        val root = fallback.forecastRoot(json)
        val model = WeatherParser.parseForecast(root, 123L)
        val saved = root.putCurrentConditions(model.current).toString()

        assertEquals(WeatherParser.parseForecast(JSONObject(json).toString(), 123L), model)
        assertEquals(model, WeatherParser.parseForecast(saved, 123L))
    }

    @Test
    fun rejectsInvalidTemporalFieldsBeforeTheyCanEnterTheCache() {
        for (value in listOf("not-a-zone", "Europe/Unknown", "")) {
            val root = JSONObject(VALID_FORECAST).put("timezone", value)
            assertThrows(JSONException::class.java) { WeatherParser.parseForecast(root, 1L) }
            assertThrows(JSONException::class.java) { WeatherParser.parseForecast(root.toString(), 1L) }
        }
        for ((section, field) in listOf("current" to "time", "hourly" to "time",
            "daily" to "time", "daily" to "sunrise", "daily" to "sunset")) {
            for (value in listOf("not-a-date", "2026-02-30", "2026-02-30T12:00", "")) {
                val root = JSONObject(VALID_FORECAST)
                val target = root.getJSONObject(section)
                if (section == "current") target.put(field, value) else target.getJSONArray(field).put(0, value)
                assertThrows("$section.$field=$value", JSONException::class.java) {
                    WeatherParser.parseForecast(root.toString(), 1L)
                }
            }
        }
    }

    @Test
    fun fusedSkyKeepsItsActualObservationTimeAcrossCacheReload() {
        val root = JSONObject(VALID_FORECAST).put("utc_offset_seconds", 7200)
        root.getJSONObject("current").put("time", "2026-10-07T12:00").put("weather_code", 0).put("cloud_cover", 0)
        val model = WeatherParser.parseForecast(root.toString(), 1L).current
        val location = CzechLocation("Test", "", 50.0, 14.0, "CZ")
        val evidence = HourlyModelAgreement(5, 1.0, 2.0, 10.0, 5, 0, 0.0, 0.0, WeatherKind.CLEAR)
        val hours = (12..23).map { HourlyWeather("2026-10-07T${it}:00", 20.0, 50, 0, 0.0, 0,
            1013.0, 10.0, 180, true, modelAgreement = evidence) }
        val rain = hours.associate { it.time to it }
        val instant = java.time.Instant.parse("2026-10-07T10:08:00Z")
        val now = java.time.LocalDateTime.parse("2026-10-07T12:08")
        for (observationMinute in listOf(0L, 5L)) {
            val observation = CurrentStationObservation("TEST", location.latitude, location.longitude,
                instant.minusSeconds((8 - observationMinute) * 60), null, null, null, null, null, null,
                cloudCoverPercent = 100, weatherCode = 3)
            val fused = fuseCurrentConditions(model, location, listOf(observation), instant)
            val saved = applyCurrentConditionsToForecastJson(root.toString(), fused)
            val reloaded = WeatherParser.parseForecast(saved, 1L).current
            assertEquals(model.time, reloaded.time)
            assertEquals(3, reloaded.weatherCode)
            assertEquals(observation.time, reloaded.skyObservationTime)
            val rating = dailyForecastConfidence("2026-10-07", hours, rain, now, 0, reloaded,
                utcOffsetSeconds = root.getInt("utc_offset_seconds"))
            assertEquals(if (observationMinute == 0L) ConfidenceLevel.MODERATE else ConfidenceLevel.HIGH, rating.level)
            assertEquals(if (observationMinute == 0L) 1 else 0, rating.lowHours.size)
            assertEquals(ConfidenceLevel.MODERATE,
                dailyForecastConfidence("2026-10-07", hours, rain, now, 0, reloaded).level)
            val conflictingHours = hours.mapIndexed { index, hour ->
                if (index == 0) hour.copy(modelAgreement = evidence.copy(cloudRangePercent = 100.0)) else hour
            }
            for (offset in listOf(null, 7200)) {
                val conflict = dailyForecastConfidence("2026-10-07", conflictingHours, rain, now, 0, reloaded,
                    utcOffsetSeconds = offset)
                assertEquals(1, conflict.lowHours.size)
                org.junit.Assert.assertTrue(conflict.lowHours.single().disagreements.contains(ForecastDisagreement.CLOUDS))
            }
        }
    }

    @Test
    fun invalidSkyObservationTimeCannotBeReadAsTheModelTime() {
        for (value in listOf("invalid", 7, true)) {
            val root = JSONObject(VALID_FORECAST)
            root.getJSONObject("current").put(SKY_OBSERVATION_TIME_KEY, value)
            assertThrows(JSONException::class.java) { WeatherParser.parseForecast(root.toString(), 1L) }
        }
    }

    @Test
    fun shuffledHoursKeepTheirWeatherAndExcludeThePastFromTheOutlook() {
        val snapshot = forecastWithHours(
            "2026-08-24T23:45",
            "2026-08-25T01:00", "2026-08-24T22:00", "2026-08-25T00:00", "2026-08-24T23:00",
        )
        val upcoming = upcomingHours(snapshot.hourly, snapshot.current.time.take(13))

        assertEquals(
            listOf("2026-08-24T23:00" to 13.0, "2026-08-25T00:00" to 12.0, "2026-08-25T01:00" to 10.0),
            upcoming.map { it.time to it.temperature },
        )
        assertEquals(20, hourlyPrecipitationByStart(snapshot.hourly)["2026-08-24T23:00"]?.precipitationProbability)
        assertEquals(WidgetHours("23:00|00:00|01:00", "13|12|10", 20), snapshot.widgetHours())
    }

    @Test
    fun sortingPreservesTheSpringGap() {
        val spring = forecastWithHours("2026-03-29T01:30", "2026-03-29T03:00", "2026-03-29T01:00")
        assertEquals(listOf("2026-03-29T01:00", "2026-03-29T03:00"), spring.hourly.map { it.time })
        assertEquals(null, spring.widgetHours().precipitationProbability)
    }

    @Test
    fun sortingPreservesBothAutumnHoursInSourceOrder() {
        val autumn = forecastWithHours(
            "2026-10-25T01:30",
            "2026-10-25T02:00:00", "2026-10-25T03:00", "2026-10-25T01:00", "2026-10-25T02:00",
        )
        assertEquals(WidgetHours("01:00|02:00|02:00", "12|10|13", null), autumn.widgetHours())
        assertEquals(listOf(12.0, 10.0, 13.0, 11.0), autumn.hourly.map { it.temperature })
        assertEquals(autumn.hourly, hourlyForDay(autumn.hourly, "2026-10-25"))
        assertEquals(null, hourlyPrecipitationByStart(autumn.hourly)["2026-10-25T01:00"])
    }

    @Test
    fun widgetDoesNotAssignTheNextProbabilityToBothAutumnHours() {
        val autumn = forecastWithHours(
            "2026-10-25T02:15",
            "2026-10-25T02:00:00", "2026-10-25T03:00", "2026-10-25T02:00",
        )
        assertEquals(WidgetHours("02:00|02:00|03:00", "10|12|11", null), autumn.widgetHours())
    }

    @Test
    fun widgetNeedsACompleteIntervalStartingInTheCurrentHour() {
        val missingStart = forecastWithHours("2026-08-24T11:30", "2026-08-24T10:00", "2026-08-24T12:00")
        assertEquals(null, missingStart.widgetHours().precipitationProbability)
        val full = forecastWithHours("2026-08-24T11:30", "2026-08-24T11:00:00", "2026-08-24T12:00")
        assertEquals(10, full.widgetHours().precipitationProbability)
    }

    @Test
    fun repeatedAutumnHoursKeepTheirOwnSkyAndSelection() {
        val rows = autumnRows("01:45")
        assertEquals(listOf(19.0 to WeatherKind.CLEAR, 20.0 to WeatherKind.FOG),
            rows.map { it.hour.temperature to it.condition.kind })
        assertEquals(2, rows.map { it.key }.distinct().size)
        assertEquals(rows.last().key, toggleExpandedHour(rows.first().key, rows.last().key))
    }

    @Test
    fun repeatedAutumnHoursKeepTheirOwnConfidenceSourcesWithoutGuessingRain() {
        val rows = autumnRows("01:45")
        assertEquals(listOf("icon_seamless", "ecmwf_ifs025"), rows.map { it.confidence.skySourceModelId })
        assertEquals(listOf(ConfidenceLevel.LIMITED, ConfidenceLevel.LIMITED), rows.map { it.confidence.level })
    }

    @Test
    fun ambiguousCurrentHourDoesNotReplaceBothForecastsWithTheSameObservation() {
        val rows = autumnRows("02:15")
        assertEquals(listOf(WeatherKind.CLEAR, WeatherKind.FOG), rows.map { it.condition.kind })
        assertEquals(0, rows.count { it.isCurrent })
    }

    private fun autumnRows(now: String): List<ForecastHourRow> {
        val root = JSONObject(VALID_FORECAST.replace("2026-08-24", "2026-10-25"))
        root.getJSONObject("current").put("time", "2026-10-25T$now").put("weather_code", 3)
        val time = "2026-10-25T02:00"
        root.getJSONObject("hourly")
            .put("time", JSONArray(listOf(time, time)))
            .put("weather_code", JSONArray(listOf(0, 45)))
            .put("is_day", JSONArray(listOf(0, 0)))
            .put(SKY_SOURCE_MODEL_KEY, JSONArray(listOf("icon_seamless", "ecmwf_ifs025")))
        val snapshot = WeatherParser.parseForecast(root.toString(), 123L)
        val hours = upcomingHours(snapshot.hourly, snapshot.current.time.take(13))
        return hourlyForecastRows(hours, hourlyPrecipitationByStart(snapshot.hourly),
            LocalDateTime.parse(snapshot.current.time), 0, snapshot.current, null, snapshot.utcOffsetSeconds)
    }

    private fun forecastWithHours(current: String, vararg times: String): WeatherSnapshot {
        val root = JSONObject(VALID_FORECAST.replace("2026-08-24", current.take(10)))
        root.getJSONObject("current").put("time", current)
        val hourly = root.getJSONObject("hourly")
        for (key in hourly.keys().asSequence().toList()) {
            val original = hourly.getJSONArray(key)
            hourly.put(key, JSONArray(times.indices.map { index ->
                when (key) {
                    "time" -> times[index]
                    "temperature_2m" -> 10 + index
                    "precipitation_probability" -> 10 * index
                    else -> original.get(0)
                }
            }))
        }
        return WeatherParser.parseForecast(root.toString(), 123L)
    }

    @Test
    fun dailyIconShowsSustainedOvernightRainAndKeepsProviderTotals() {
        val root = JSONObject(VALID_FORECAST)
        val hours = root.getJSONObject("hourly")
        for (key in hours.keys().asSequence().toList()) {
            val original = hours.getJSONArray(key)
            hours.put(key, JSONArray((0..23).map { hour -> when (key) {
                "time" -> "2026-08-24T%02d:00".format(hour)
                "weather_code" -> if (hour in 1..5) 61 else 2
                "is_day" -> if (hour in 6..19) 1 else 0
                "precipitation" -> if (hour in 1..5) 0.4 else 0.0
                else -> original.get(0)
            } }))
        }
        root.getJSONObject("daily").getJSONArray("weather_code").put(0, 61)
        root.getJSONObject("daily").getJSONArray("precipitation_sum").put(0, 2.0)
        val day = WeatherParser.parseForecast(root.toString(), 123L).daily.single()
        assertEquals(61, day.displayWeatherCode)
        assertEquals(61, day.weatherCode)
        assertEquals(2.0, day.precipitationSum, 0.0)
        hours.getJSONArray("weather_code").put(12, 95)
        val storm = WeatherParser.parseForecast(root.toString(), 123L).daily.single()
        assertEquals(61, storm.displayWeatherCode)
        assertEquals(listOf(95), storm.displayHazardCodes)
    }

    @Test
    fun incompleteDayRetainsProviderIconInsteadOfGuessingFromTwoHours() {
        val day = WeatherParser.parseForecast(VALID_FORECAST, 123L).daily.single()
        assertEquals(day.weatherCode, day.displayWeatherCode)
    }

    @Test
    fun modelAgreementStaysAlignedWhenIncompleteHoursAreSkipped() {
        val root = JSONObject(VALID_FORECAST)
        val evidence = HourlyModelAgreement(5, 1.0, 2.0, 10.0, 5, 0, 0.0, 0.0, WeatherKind.CLEAR)
        root.getJSONObject("hourly").put(MODEL_AGREEMENT_KEY,
            org.json.JSONArray().put(evidence.toJson()).put(evidence.copy(modelCount = 7).toJson()))
        root.getJSONObject("hourly").getJSONArray("temperature_2m").put(0, JSONObject.NULL)
        val parsed = WeatherParser.parseForecast(root.toString(), 123L)
        assertEquals("2026-08-24T13:00", parsed.hourly.single().time)
        assertEquals(7, parsed.hourly.single().modelAgreement?.modelCount)
    }
    @Test
    fun missingDailyRainChanceDoesNotDiscardCurrentAndHourlyForecasts() {
        val complete = WeatherParser.parseForecast(VALID_FORECAST, 123L)
        val root = JSONObject(VALID_FORECAST)
        root.getJSONObject("daily").getJSONArray("precipitation_probability_max").put(0, JSONObject.NULL)
        val parsed = WeatherParser.parseForecast(root.toString(), 123L)
        assertEquals(complete.current, parsed.current)
        assertEquals(complete.hourly, parsed.hourly)
        assertEquals(1, parsed.daily.size)
        assertEquals(complete.daily.single().precipitationSum, parsed.daily.single().precipitationSum, 0.0)
        assertEquals(null, parsed.daily.single().precipitationProbability)
    }

    @Test
    fun preservesHourlyTotalCloudCoverWithoutInventingMissingValues() {
        val root = JSONObject(VALID_FORECAST)
        root.getJSONObject("hourly").put("cloud_cover", JSONArray().put(85).put(JSONObject.NULL))
        val parsed = WeatherParser.parseForecast(root.toString(), 123L)
        assertEquals(85, parsed.hourly[0].cloudCover)
        assertEquals(null, parsed.hourly[1].cloudCover)
    }

    @Test
    fun totalCloudBoundsUseRawValuesBeforeIntegerConversion() {
        val values = listOf(-1.0, -0.1, 100.1, 255.0, 0.0, 12.8, 100.0, 19.5, 49.5, 79.5)
        val expected = listOf(null, null, null, null, 0, 13, 100, 20, 50, 80)
        values.forEachIndexed { index, value ->
            val root = JSONObject(VALID_FORECAST)
            root.getJSONObject("hourly").put("cloud_cover", JSONArray().put(value).put(JSONObject.NULL))
            val parsed = WeatherParser.parseForecast(root.toString(), 123L)
            assertEquals(expected[index], parsed.hourly[0].cloudCover)
            assertEquals(null, parsed.hourly[1].cloudCover)
            assertEquals(2, parsed.hourly.size)
            root.getJSONObject("current").put("cloud_cover", value)
            if (index < 4) {
                assertThrows(JSONException::class.java) { WeatherParser.parseForecast(root.toString(), 123L) }
            } else {
                assertEquals(expected[index], WeatherParser.parseForecast(root.toString(), 123L).current.cloudCover)
            }
        }
    }

    @Test
    fun invalidCloudLayerPercentagesStayUnknownWithoutLosingTheForecast() {
        val fields = listOf("cloud_cover_low", "cloud_cover_mid", "cloud_cover_high")
        for (value in listOf(-1.0, -0.1, 100.1, 255.0, 0.0, 12.8, 100.0)) {
            val root = JSONObject(VALID_FORECAST)
            fields.forEach { field ->
                root.getJSONObject("current").put(field, value)
                root.getJSONObject("hourly").put(field, JSONArray().put(value).put(JSONObject.NULL))
            }
            val parsed = WeatherParser.parseForecast(root.toString(), 123L)
            val expected = value.takeIf { it in 0.0..100.0 }?.toInt()
            assertEquals(listOf(expected, expected, expected), listOf(
                parsed.current.cloudCoverLow, parsed.current.cloudCoverMid, parsed.current.cloudCoverHigh,
            ))
            assertEquals(listOf(expected, expected, expected), listOf(
                parsed.hourly[0].cloudCoverLow, parsed.hourly[0].cloudCoverMid, parsed.hourly[0].cloudCoverHigh,
            ))
            assertEquals(listOf(null, null, null), listOf(
                parsed.hourly[1].cloudCoverLow, parsed.hourly[1].cloudCoverMid, parsed.hourly[1].cloudCoverHigh,
            ))
            assertEquals(2, parsed.hourly.size)
            assertEquals(WeatherParser.parseForecast(VALID_FORECAST, 123L).daily, parsed.daily)
        }
    }

    @Test
    fun missingHourlyRainChanceKeepsTheHourAndItsAvailableWeather() {
        val complete = WeatherParser.parseForecast(VALID_FORECAST, 123L)
        val root = JSONObject(VALID_FORECAST)
        val probabilities = root.getJSONObject("hourly").getJSONArray("precipitation_probability")
        probabilities.put(1, JSONObject.NULL)
        val parsed = WeatherParser.parseForecast(root.toString(), 123L)
        assertEquals(complete.hourly[0], parsed.hourly[0])
        assertEquals(2, parsed.hourly.size)
        assertEquals(complete.hourly[1].time, parsed.hourly[1].time)
        assertEquals(complete.hourly[1].temperature, parsed.hourly[1].temperature, 0.0)
        assertEquals(complete.hourly[1].precipitation, parsed.hourly[1].precipitation, 0.0)
        assertEquals(null, parsed.hourly[1].precipitationProbability)
        assertEquals(complete.daily, parsed.daily)
        probabilities.put(0, JSONObject.NULL)
        assertEquals(2, WeatherParser.parseForecast(root.toString(), 123L).hourly.size)
    }

    @Test
    fun invalidRainPercentagesStayUnknownButZeroAndHundredRemainValid() {
        for (value in listOf(-1.0, -0.1, 100.1, 101.0, 0.0, 12.8, 100.0)) {
            val root = JSONObject(VALID_FORECAST)
            root.getJSONObject("hourly").getJSONArray("precipitation_probability").put(1, value)
            root.getJSONObject("daily").getJSONArray("precipitation_probability_max").put(0, value)
            val parsed = WeatherParser.parseForecast(root.toString(), 123L)
            assertEquals(2, parsed.hourly.size)
            val expected = value.takeIf { it in 0.0..100.0 }?.toInt()
            assertEquals(expected, parsed.hourly[1].precipitationProbability)
            assertEquals(expected, parsed.daily.single().precipitationProbability)
        }
    }

    @Test
    fun rainChanceArrayMustStillExistAndMatchTheHourlyTimeline() {
        for (value in listOf(JSONArray(), JSONArray().put(0))) {
            val root = JSONObject(VALID_FORECAST)
            root.getJSONObject("hourly").put("precipitation_probability", value)
            assertThrows(JSONException::class.java) { WeatherParser.parseForecast(root.toString(), 123L) }
        }
        val root = JSONObject(VALID_FORECAST)
        root.getJSONObject("hourly").remove("precipitation_probability")
        assertThrows(JSONException::class.java) { WeatherParser.parseForecast(root.toString(), 123L) }
    }

    @Test
    fun optionalPrecipitationSpreadPreservesLegacyForecastsAndRawHourAlignment() {
        val legacy = WeatherParser.parseForecast(VALID_FORECAST, 123L)
        assertEquals(null, legacy.hourly[0].precipitationSpread)
        val root = JSONObject(VALID_FORECAST)
        val spread = JSONObject("""{"model_count":3,"wet_model_count":1,"minimum_mm":0,"maximum_mm":0.03}""")
        root.getJSONObject("hourly").put(PRECIPITATION_SPREAD_KEY, JSONArray().put(JSONObject.NULL).put(spread))
        val parsed = WeatherParser.parseForecast(root.toString(), 123L)
        assertEquals(null, parsed.hourly[0].precipitationSpread)
        assertEquals(PrecipitationModelSpread(3, 1, 0.0, 0.03), parsed.hourly[1].precipitationSpread)
        assertEquals(legacy.hourly[1], parsed.hourly[1].copy(precipitationSpread = null))
        assertEquals(legacy.current, parsed.current)
        assertEquals(legacy.daily, parsed.daily)
        root.getJSONObject("hourly").getJSONArray("temperature_2m").put(0, JSONObject.NULL)
        val skipped = WeatherParser.parseForecast(root.toString(), 123L)
        assertEquals(1, skipped.hourly.size)
        assertEquals(parsed.hourly[1], skipped.hourly.single())
    }

    @Test
    fun malformedOptionalPrecipitationSpreadDoesNotRejectTheForecast() {
        val valid = """{"model_count":3,"wet_model_count":1,"minimum_mm":0,"maximum_mm":0.03}"""
        val malformed = listOf(
            JSONObject.NULL, "not an object", JSONObject(),
            JSONObject(valid).put("model_count", 2), JSONObject(valid).put("model_count", 33),
            JSONObject(valid).put("model_count", 3.5), JSONObject(valid).put("model_count", "3"),
            JSONObject(valid).put("model_count", 4_294_967_299L),
            JSONObject(valid).put("wet_model_count", -1), JSONObject(valid).put("wet_model_count", 4),
            JSONObject(valid).put("wet_model_count", 1.5), JSONObject(valid).put("wet_model_count", true),
            JSONObject(valid).put("minimum_mm", -0.1), JSONObject(valid).put("minimum_mm", 0.04),
            JSONObject(valid).put("minimum_mm", "NaN"), JSONObject(valid).put("maximum_mm", "Infinity"),
            JSONObject(valid).put("wet_model_count", 0), JSONObject(valid).put("wet_model_count", 3),
            JSONObject(valid).put("minimum_mm", 0.01), JSONObject(valid).put("maximum_mm", 0),
        )
        val legacy = WeatherParser.parseForecast(VALID_FORECAST, 123L)
        malformed.forEach { value ->
            val root = JSONObject(VALID_FORECAST)
            root.getJSONObject("hourly").put(PRECIPITATION_SPREAD_KEY, JSONArray().put(value).put(JSONObject.NULL))
            assertEquals(legacy, WeatherParser.parseForecast(root.toString(), 123L))
        }
        listOf(JSONArray(), JSONArray().put(JSONObject(valid)), JSONArray().put(JSONObject(valid)).put(JSONObject.NULL).put(JSONObject.NULL), JSONObject(valid))
            .forEach { wrongLength ->
                val root = JSONObject(VALID_FORECAST)
                root.getJSONObject("hourly").put(PRECIPITATION_SPREAD_KEY, wrongLength)
                assertEquals(legacy, WeatherParser.parseForecast(root.toString(), 123L))
            }
    }

    @Test
    fun preservesResponseOffsetAndAcceptsLegacyCacheWithoutOffset() {
        assertEquals(null, WeatherParser.parseForecast(VALID_FORECAST, 123L).utcOffsetSeconds)
        val forecast = JSONObject(VALID_FORECAST).put("utc_offset_seconds", 19_800).toString()
        assertEquals(19_800, WeatherParser.parseForecast(forecast, 123L).utcOffsetSeconds)
    }

    @Test
    fun rejectsInvalidResponseOffsets() {
        for (offset in listOf(19_800.5, 64_801, -64_801, "3600", 4_294_967_296L)) {
            val forecast = JSONObject(VALID_FORECAST).put("utc_offset_seconds", offset).toString()
            assertThrows(JSONException::class.java) { WeatherParser.parseForecast(forecast, 123L) }
        }
    }

    @Test
    fun snowDepthUsesMetresAtTheGivenInstantAndGustsStaySeparateFromWind() {
        val root = JSONObject(VALID_FORECAST)
        val current = root.getJSONObject("current").put("snow_depth", 0.125)
            .put("wind_speed_10m", 30).put("wind_gusts_10m", 70)
        val hourly = root.getJSONObject("hourly").put("snow_depth", JSONArray("[0.08,0]"))
            .put("snowfall", JSONArray("[3,4]")).put("snow_depth_water_equivalent", JSONArray("[15,9]"))
        val snapshot = WeatherParser.parseForecast(root, 0)
        assertEquals(30.0, snapshot.current.windSpeed, 0.0)
        assertEquals(70.0, snapshot.current.windGusts)
        assertEquals(12.5, snapshot.current.snowDepthCm)
        assertEquals(listOf(8.0, 0.0), snapshot.hourly.map { it.snowDepthCm })
        assertEquals(3.0, snapshot.hourly.first().snowfall)
        assertEquals(15.0, snapshot.hourly.first().snowDepthWaterEquivalent)

        current.put("wind_gusts_10m", JSONObject.NULL).put("snow_depth", -1)
        hourly.put("snow_depth", JSONArray("[null]"))
        val missing = WeatherParser.parseForecast(root, 0)
        assertEquals(null, missing.current.windGusts)
        assertEquals(null, missing.current.snowDepthCm)
        assertEquals(null, missing.snowOutlook(null))
        assertEquals(null, WeatherParser.parseForecast(VALID_FORECAST, 0).snowOutlook(null))
    }

    @Test
    fun snowOutlookKeepsFutureLocalPeaksAndZeroAfterMeltButIgnoresPastSnow() {
        val base = WeatherParser.parseForecast(VALID_FORECAST, 0)
        val now = LocalDateTime.parse(base.current.time)
        fun hour(offset: Long, cm: Double?) = base.hourly.first().copy(
            time = now.plusHours(offset).toString(), snowDepthCm = cm)
        val snapshot = base.copy(current = base.current.copy(snowDepthCm = 0.0),
            hourly = listOf(hour(-1, 50.0), hour(0, 8.0), hour(1, 3.0), hour(11, 12.0),
                hour(12, 4.0), hour(13, null), hour(36, 0.0)))
        val snow = requireNotNull(snapshot.snowOutlook(now.plusMinutes(15)))
        assertEquals(0.0, snow.currentCm)
        assertEquals(listOf(now.plusHours(11) to 12.0, now.plusHours(12) to 4.0,
            now.plusHours(36) to 0.0), snow.peaks)
        assertEquals(4.0, snapshot.snowOutlook(now.plusHours(12).plusMinutes(2))?.currentCm)
        assertEquals(null, snapshot.snowOutlook(now.plusHours(13)))
        assertEquals(null, snapshot.copy(hourly = emptyList()).snowOutlook(now))
    }

    @Test
    fun parsesForecastShape() {
        val snapshot = WeatherParser.parseForecast(VALID_FORECAST, updatedAtEpochMillis = 123L)

        assertEquals("Europe/Prague", snapshot.timezone)
        assertEquals(19.1, snapshot.current.temperature, 0.0)
        assertEquals(2, snapshot.hourly.size)
        assertEquals(1, snapshot.daily.size)
        assertEquals(123L, snapshot.updatedAtEpochMillis)
    }

    @Test
    fun parsesCalculationProvenanceFromCachedForecastJson() {
        val snapshot = WeatherParser.parseForecast(
            VALID_FORECAST.withCalculation(CALCULATION),
            updatedAtEpochMillis = 123L,
        )
        val calculation = requireNotNull(snapshot.calculation)

        assertEquals(ForecastRegion.EUROPE, calculation.region)
        assertEquals(ForecastCalculationMode.DIAGNOSTIC_MEDIAN, calculation.mode)
        assertEquals(listOf("a", "b", "c", "d"), calculation.requestedModelIds)
        assertEquals(listOf("a", "b", "c"), calculation.contributorIds)
        assertEquals(null, calculation.fallbackReason)
    }

    @Test
    fun rejectsCalculationContributorOutsideRequestedModels() {
        val invalid = CALCULATION.replace("[\"a\",\"b\",\"c\"]", "[\"a\",\"b\",\"x\"]")

        assertThrows(JSONException::class.java) {
            WeatherParser.parseForecast(VALID_FORECAST.withCalculation(invalid), 123L)
        }
    }

    @Test
    fun rejectsDiagnosticCalculationBelowThreeContributors() {
        val invalid = CALCULATION.replace("[\"a\",\"b\",\"c\"]", "[\"a\",\"b\"]")

        assertThrows(JSONException::class.java) {
            WeatherParser.parseForecast(VALID_FORECAST.withCalculation(invalid), 123L)
        }
    }

    @Test
    fun rejectsMalformedCalculationModelId() {
        val invalid = CALCULATION.replace("[\"a\",\"b\",\"c\",\"d\"]", "[\"a\",\"bad id\",\"c\",\"d\"]")

        assertThrows(JSONException::class.java) {
            WeatherParser.parseForecast(VALID_FORECAST.withCalculation(invalid), 123L)
        }
    }

    @Test
    fun roundTripsBestMatchCalculationMetadata() {
        val calculation = ForecastCalculation(
            region = ForecastRegion.NORTH_AMERICA,
            mode = ForecastCalculationMode.BEST_MATCH,
            requestedModelIds = listOf("a", "b", "c"),
            contributorIds = emptyList(),
            fallbackReason = ForecastFallbackReason.PROVIDER_UNAVAILABLE,
        )

        assertEquals(
            calculation,
            JSONObject().putForecastCalculation(calculation).forecastCalculationOrNull(),
        )
    }

    @Test
    fun roundTripsCalibratedCalculationMetadata() {
        val calculation = ForecastCalculation(
            region = ForecastRegion.AFRICA,
            mode = ForecastCalculationMode.CALIBRATED,
            requestedModelIds = listOf("a", "b", "c"),
            contributorIds = listOf("a", "b"),
            fallbackReason = null,
            artifactVersion = 2,
            artifactGeneratedAtEpochSeconds = 1_788_000_000L,
            truthClass = CalibrationTruthClass.STATION,
            weights = mapOf("a" to 0.4, "b" to 0.6),
        )

        assertEquals(
            calculation,
            JSONObject().putForecastCalculation(calculation).forecastCalculationOrNull(),
        )
    }

    @Test
    fun rejectsMismatchedHourlyArrays() {
        val broken = VALID_FORECAST.replace(
            "\"temperature_2m\":[19.0,20.0]",
            "\"temperature_2m\":[19.0]",
        )

        assertThrows(JSONException::class.java) {
            WeatherParser.parseForecast(broken, updatedAtEpochMillis = 123L)
        }
    }

    @Test
    fun skipsPartialHourlyRowsWithoutInventingZeroValues() {
        val partial = VALID_FORECAST.replace(
            "\"temperature_2m\":[19.0,20.0]",
            "\"temperature_2m\":[null,20.0]",
        )

        val snapshot = WeatherParser.parseForecast(partial, updatedAtEpochMillis = 123L)

        assertEquals(1, snapshot.hourly.size)
        assertEquals("2026-08-24T13:00", snapshot.hourly.single().time)
        assertEquals(20.0, snapshot.hourly.single().temperature, 0.0)
    }

    @Test
    fun rejectsForecastWhenEveryHourlyRowIsPartial() {
        val partial = VALID_FORECAST.replace(
            "\"temperature_2m\":[19.0,20.0]",
            "\"temperature_2m\":[null,null]",
        )

        assertThrows(JSONException::class.java) {
            WeatherParser.parseForecast(partial, updatedAtEpochMillis = 123L)
        }
    }

    @Test
    fun parsesAdvancedWeatherDetailsAndKeepsLegacyFieldsOptional() {
        val advanced = VALID_FORECAST
            .replace(
                "\"is_day\":1",
                """"is_day":1,"dew_point_2m":8.1,"wet_bulb_temperature_2m":13.2,
                    "rain":0.2,"snowfall":0.0,"snow_depth_water_equivalent":0.0,
                    "cloud_cover_low":10,"cloud_cover_mid":20,"cloud_cover_high":30,
                    "visibility":24000.0,"surface_pressure":985.2,"cape":120.0,
                    "vapour_pressure_deficit":0.7,"surface_temperature":20.4,
                    "uv_index":3.4,"freezing_level_height":2450.0,
                    "boundary_layer_height":820.0,"total_column_integrated_water_vapour":18.2,
                    "lifted_index":-1.5,"convective_inhibition":42.0,
                    "soil_temperature_0cm":21.3,"soil_moisture_0_to_1cm":0.24,
                    "showers":0.7""".replace("\n", ""),
            )
            .replace(
                "\"is_day\":[1,1]",
                """"is_day":[1,1],"dew_point_2m":[8.1,8.2],
                    "apparent_temperature":[18.2,19.0],"wet_bulb_temperature_2m":[13.2,13.5],
                    "rain":[0.2,0.0],"snowfall":[0.0,0.0],
                    "snow_depth_water_equivalent":[0.0,0.0],"cloud_cover_low":[10,11],
                    "cloud_cover_mid":[20,21],"cloud_cover_high":[30,31],
                    "visibility":[24000.0,25000.0],"surface_pressure":[985.2,984.9],
                    "wind_gusts_10m":[16.2,17.0],"cape":[120.0,140.0],
                    "vapour_pressure_deficit":[0.7,0.8],"surface_temperature":[20.4,21.1],
                    "et0_fao_evapotranspiration":[0.1,0.2],"uv_index":[3.4,3.6],
                    "freezing_level_height":[2450.0,2500.0],
                    "boundary_layer_height":[820.0,850.0],
                    "total_column_integrated_water_vapour":[18.2,18.4],
                    "lifted_index":[-1.5,-1.2],"convective_inhibition":[42.0,40.0],
                    "soil_temperature_0cm":[21.3,21.5],
                    "soil_moisture_0_to_1cm":[0.24,0.25],"showers":[0.7,0.0]""".replace("\n", ""),
            )
            .replace(
                "\"wind_speed_10m_max\":[16.6]",
                """"wind_speed_10m_max":[16.6],"apparent_temperature_max":[21.0],
                    "apparent_temperature_min":[9.0],"daylight_duration":[50000.0],
                    "sunshine_duration":[32000.0],"rain_sum":[0.2],"snowfall_sum":[0.0],
                    "precipitation_hours":[1.0],"wind_gusts_10m_max":[24.0],
                    "wind_direction_10m_dominant":[45],"shortwave_radiation_sum":[18.4],
                    "et0_fao_evapotranspiration":[2.8],"uv_index_max":[5.2]""".replace("\n", ""),
            )

        val snapshot = WeatherParser.parseForecast(advanced, updatedAtEpochMillis = 123L)

        assertEquals(8.1, requireNotNull(snapshot.current.dewPoint), 0.0)
        assertEquals(24000.0, requireNotNull(snapshot.current.visibilityMeters), 0.0)
        assertEquals(16.2, requireNotNull(snapshot.hourly.first().windGusts), 0.0)
        assertEquals(0.1, requireNotNull(snapshot.hourly.first().et0), 0.0)
        assertEquals(50000.0, requireNotNull(snapshot.daily.first().daylightDurationSeconds), 0.0)
        assertEquals(24.0, requireNotNull(snapshot.daily.first().windGustsMax), 0.0)
        assertEquals(3.4, requireNotNull(snapshot.current.uvIndex), 0.0)
        assertEquals(2450.0, requireNotNull(snapshot.current.freezingLevelHeightMeters), 0.0)
        assertEquals(820.0, requireNotNull(snapshot.current.boundaryLayerHeightMeters), 0.0)
        assertEquals(18.2, requireNotNull(snapshot.current.integratedWaterVapour), 0.0)
        assertEquals(-1.5, requireNotNull(snapshot.current.liftedIndex), 0.0)
        assertEquals(42.0, requireNotNull(snapshot.current.convectiveInhibition), 0.0)
        assertEquals(21.3, requireNotNull(snapshot.current.soilTemperature0Cm), 0.0)
        assertEquals(0.24, requireNotNull(snapshot.current.soilMoisture0To1Cm), 0.0)
        assertEquals(0.7, requireNotNull(snapshot.current.showers), 0.0)
        assertEquals(3.4, requireNotNull(snapshot.hourly.first().uvIndex), 0.0)
        assertEquals(5.2, requireNotNull(snapshot.daily.first().uvIndexMax), 0.0)
        assertEquals(null, WeatherParser.parseForecast(VALID_FORECAST, 123L).current.dewPoint)
    }

    @Test
    fun rejectsNonFiniteCoreAndOptionalNumbersAcrossAllForecastSections() {
        val fields = listOf(
            "current" to "temperature_2m",
            "current" to "dew_point_2m",
            "hourly" to "temperature_2m",
            "hourly" to "dew_point_2m",
            "daily" to "temperature_2m_max",
            "daily" to "wind_gusts_10m_max",
        )
        fields.forEach { (section, field) ->
            listOf("NaN", "Infinity", "-Infinity").forEach { value ->
                val root = JSONObject(VALID_FORECAST)
                val target = root.getJSONObject(section)
                if (section == "current") {
                    target.put(field, value)
                } else {
                    val values = org.json.JSONArray(List(target.getJSONArray("time").length()) { 20.0 })
                    target.put(field, values.put(0, value))
                }

                assertThrows("$section.$field=$value", JSONException::class.java) {
                    WeatherParser.parseForecast(root.toString(), updatedAtEpochMillis = 123L)
                }
            }
        }
    }

    @Test
    fun keepsMissingDetailNullAndRejectsPresentNonFiniteDetail() {
        assertEquals(null, WeatherParser.parseForecast(VALID_FORECAST, 123L).current.uvIndex)
        val nonFinite = VALID_FORECAST.replace("\"is_day\":1", "\"is_day\":1,\"uv_index\":\"NaN\"")

        assertThrows(JSONException::class.java) {
            WeatherParser.parseForecast(nonFinite, updatedAtEpochMillis = 123L)
        }
    }

    @Test
    fun mapsWeatherCodesToTypedConditions() {
        assertEquals(WeatherConditionKey.CLEAR_DAY, conditionFor(0, true).key)
        assertEquals(WeatherConditionKey.DRIZZLE, conditionFor(51, true).key)
        assertEquals(WeatherConditionKey.SHOWERS, conditionFor(80, true).key)
        assertEquals(WeatherConditionKey.STORM, conditionFor(95, true).key)
        assertEquals(WeatherConditionKey.UNKNOWN, conditionFor(999, true).key)
    }

    companion object {
        private fun String.withCalculation(calculation: String): String =
            JSONObject(this).put("_selia_calculation", JSONObject(calculation)).toString()

        private val CALCULATION = """
            {
              "schema_version":1,
              "region":"EUROPE",
              "mode":"DIAGNOSTIC_MEDIAN",
              "requested_model_ids":["a","b","c","d"],
              "contributor_ids":["a","b","c"],
              "fallback_reason":null
            }
        """.trimIndent()

        private val VALID_FORECAST = """
            {
              "timezone":"Europe/Prague",
              "current":{
                "time":"2026-08-24T12:00",
                "temperature_2m":19.1,
                "apparent_temperature":18.2,
                "relative_humidity_2m":48,
                "precipitation":0.0,
                "weather_code":0,
                "cloud_cover":2,
                "pressure_msl":1023.0,
                "wind_speed_10m":8.3,
                "wind_direction_10m":34,
                "wind_gusts_10m":16.2,
                "is_day":1
              },
              "hourly":{
                "time":["2026-08-24T12:00","2026-08-24T13:00"],
                "temperature_2m":[19.0,20.0],
                "relative_humidity_2m":[48,46],
                "precipitation_probability":[0,5],
                "precipitation":[0.0,0.0],
                "weather_code":[0,1],
                "pressure_msl":[1023.0,1022.5],
                "wind_speed_10m":[8.3,9.0],
                "wind_direction_10m":[34,40],
                "is_day":[1,1]
              },
              "daily":{
                "time":["2026-08-24"],
                "weather_code":[1],
                "temperature_2m_max":[22.2],
                "temperature_2m_min":[10.9],
                "sunrise":["2026-08-24T06:05"],
                "sunset":["2026-08-24T20:03"],
                "precipitation_sum":[0.0],
                "precipitation_probability_max":[5],
                "wind_speed_10m_max":[16.6]
              }
            }
        """.trimIndent()
    }
}
