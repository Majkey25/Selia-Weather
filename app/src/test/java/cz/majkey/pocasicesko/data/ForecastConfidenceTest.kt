package cz.majkey.pocasicesko.data

import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForecastConfidenceTest {
    private val now = LocalDateTime.parse("2026-10-07T12:00")
    private val evidence = HourlyModelAgreement(5, 1.0, 2.0, 10.0, 5, 0, 0.0, 0.0, WeatherKind.CLEAR)
    private fun hour(time: String = "2026-10-07T13:00") = HourlyWeather(time, 20.0, 50, 0, 0.0, 0, 1013.0, 10.0, 180, true,
        modelAgreement = evidence)

    @Test
    fun confidenceKeySeparatesTheExactHourFromTheRestOfTheHourAcrossTheFullHorizon() {
        val offsets = -7L * 24 until 14L * 24
        val hours = offsets.associateWith { hour(now.plusHours(it).toString()) }
        val rain = hourlyPrecipitationByStart(hours.values.toList())
        fun ratings(at: LocalDateTime) = hours.mapValues { (_, row) -> hourlyForecastConfidence(row, rain[row.time], at, 0) }

        val justAfter = now.plusNanos(1)
        val justBeforeNext = now.plusHours(1).minusNanos(1)
        val exact = ratings(now)
        val after = ratings(justAfter)
        // The previous hour becomes historical and the two long-range cutoffs move by one hour.
        assertEquals(listOf(-1L, 49L, 169L), offsets.filter { exact[it] != after[it] })
        assertNotEquals(confidenceTimeKey(now, 0), confidenceTimeKey(justAfter, 0))
        assertEquals(after, ratings(justBeforeNext))
        assertEquals(confidenceTimeKey(justAfter, 0), confidenceTimeKey(justBeforeNext, 0))
        assertNotEquals(confidenceTimeKey(now, 0), confidenceTimeKey(now.plusHours(1), 0))
        assertNotEquals(confidenceTimeKey(now, 0), confidenceTimeKey(now.plusDays(1), 0))
        assertNull(confidenceTimeKey(null, 0))
    }

    @Test
    fun confidenceKeyTracksTheSameInclusiveAgeLimitsAsTheRating() {
        val hourMillis = 3_600_000L
        val ages = listOf(-1L, 0L, 3 * hourMillis, 3 * hourMillis + 1, 12 * hourMillis, 12 * hourMillis + 1)
        val keys = ages.map { confidenceTimeKey(now, it) }
        val levels = ages.map { hourlyForecastConfidence(hour(), hour(), now, it).level }
        assertEquals(listOf(ConfidenceLevel.LIMITED, ConfidenceLevel.HIGH, ConfidenceLevel.HIGH,
            ConfidenceLevel.MODERATE, ConfidenceLevel.MODERATE, ConfidenceLevel.LOW), levels)
        assertEquals(4, keys.distinct().size)
        assertEquals(levels.zipWithNext { a, b -> a == b }, keys.zipWithNext { a, b -> a == b })
    }

    @Test
    fun copiedTimesAreRegroupedAndRepeatedOrInvalidSlotsDoNotIncreaseCoverage() {
        val original = hour()
        val midnight = original.copy(time = "2026-10-08T00:00")
        val invalid = original.copy(time = "bad")
        val grouped = forecastHoursByDate(listOf(original, midnight, invalid))
        assertEquals(listOf(midnight), grouped["2026-10-08"])
        assertEquals(2, grouped.size)
        assertNull(invalid.localTime)
        val rows = (12..23).map { hour("2026-10-07T${it}:00") }
        val added = listOf(original, original.copy(time = "2026-10-07T13:00:00"),
            original.copy(time = "2026-10-07T14:00:01"), invalid, midnight)
        val day = dailyForecastConfidence("2026-10-07", rows + added, rows.associateBy { it.time }, now, 0)
        assertEquals(11, day.coveredHours)
    }

    @Test
    fun missingFollowingIntervalKeepsTheAvailableModelCountWithoutRaisingConfidence() {
        for (following in listOf(null, hour("2026-10-07T14:00").copy(modelAgreement = null))) {
            val rating = hourlyForecastConfidence(hour(), following, now, 0)
            assertEquals(ConfidenceLevel.LIMITED, rating.level)
            assertEquals(ConfidenceReason.MISSING_MODELS, rating.reason)
            assertEquals(evidence.modelCount, rating.modelCount)
            assertEquals(evidence, rating.evidence)
            assertNull(rating.precipitationEvidence)
        }
    }

    @Test
    fun unobservableSkyIsNotAConditionConflictOrHighConfidence() {
        for (code in listOf(-1, SKY_OBSCURED_WEATHER_CODE)) {
            for (shownTime in listOf(hour().time, "2026-10-07T13:05", null)) {
                val result = hourlyForecastConfidence(hour(), hour(), now, 0,
                    conditionFor(code), shownConditionTime = shownTime)
                assertEquals(ConfidenceLevel.LIMITED, result.level)
                assertEquals(ConfidenceReason.UNKNOWN_CONDITION, result.reason)
                assertEquals(emptyList<ForecastDisagreement>(), result.disagreements)
                assertEquals(5, result.modelCount)
                assertEquals(evidence, result.evidence)
                val conflict = hourlyForecastConfidence(hour().copy(modelAgreement =
                    evidence.copy(cloudRangePercent = 90.0)), hour(), now, 0,
                    conditionFor(code), shownConditionTime = shownTime)
                assertEquals(ConfidenceLevel.LOW, conflict.level)
                assertEquals(listOf(ForecastDisagreement.CLOUDS), conflict.disagreements)
            }
        }
        val hours = (12..23).map { hour("2026-10-07T${it}:00") }
        val current = CurrentWeather("2026-10-07T12:00", 20.0, 20.0, 50, 0.0,
            SKY_OBSCURED_WEATHER_CODE, 0, 1013.0, 10.0, 180, 10.0, true)
        val day = dailyForecastConfidence("2026-10-07", hours,
            hours.associate { it.time to it }, now, 0, current)
        assertEquals(ConfidenceLevel.MODERATE, day.level)
        assertEquals(ConfidenceReason.PARTIAL_DAY, day.reason)
        assertEquals(11, day.coveredHours)
    }

    @Test
    fun historicalHoursKeepAvailableModelsWithoutClaimingVerifiedAccuracy() {
        val inputs = List(5) { index -> HourlyModelInput("model_$index", 20.0, 10.0, 180.0, 0.0, 0, 0.0) }
        val agreement = evidence.copy(modelInputs = inputs)
        val past = hour("2026-10-06T13:00").copy(modelAgreement = agreement, skySourceModelId = "chmi_aladin_seamless")
        val rain = past.copy(time = "2026-10-06T14:00")
        val result = hourlyForecastConfidence(past, rain, now, 0)
        assertEquals(ConfidenceLevel.LIMITED, result.level)
        assertEquals(ConfidenceReason.HISTORICAL, result.reason)
        assertEquals(agreement, result.evidence)
        assertEquals(agreement, result.precipitationEvidence)
        assertEquals(5, result.modelCount)
        assertEquals(past.time, result.validTime)
        assertEquals(past.skySourceModelId, result.skySourceModelId)
        val later = past.copy(time = "2026-10-06T15:00", modelAgreement = evidence.copy(cloudRangePercent = 90.0))
        val unavailableHour = past.copy(time = "2026-10-06T00:00", modelAgreement = null)
        val day = dailyForecastConfidence("2026-10-06", listOf(later, unavailableHour, past), mapOf(past.time to rain), now, 0)
        assertEquals(ConfidenceLevel.LIMITED, day.level)
        assertEquals(ConfidenceReason.HISTORICAL, day.reason)
        assertEquals(agreement, day.evidence)
        assertEquals(past.time, day.validTime)
        val unavailable = hourlyForecastConfidence(past.copy(modelAgreement = null), null, now, 0)
        assertNull(unavailable.evidence)
        assertEquals(0, unavailable.modelCount)
    }

    @Test
    fun confidenceExplainsCloudConflictAndChecksTheActuallyDisplayedCondition() {
        val cloudy = hour().copy(modelAgreement = evidence.copy(cloudRangePercent = 100.0))
        assertEquals(listOf(ForecastDisagreement.CLOUDS), hourlyForecastConfidence(cloudy, hour(), now, 0).disagreements)
        val displayed = hourlyForecastConfidence(hour(), hour(), now, 0, conditionFor(3))
        assertEquals(ConfidenceLevel.LOW, displayed.level)
        assertEquals(listOf(ForecastDisagreement.DISPLAYED_CONDITION), displayed.disagreements)
        val missing = hourlyForecastConfidence(hour().copy(modelAgreement = null, skySourceModelId = "chmi_aladin_seamless"), hour(), now, 0)
        assertEquals("chmi_aladin_seamless", missing.skySourceModelId)
        assertNull(hourlyForecastConfidence(hour().copy(skySourceModelId = "chmi_aladin_seamless"), hour(), now, 0,
            conditionFor(3), skySourceModelId = null).skySourceModelId)
    }

    @Test
    fun dayConfidenceIncludesTheCurrentConditionActuallyShown() {
        val hours = (12..23).map { hour("2026-10-07T${it}:00") }
        val rain = hours.associate { it.time to hour() }
        val observed = CurrentWeather("2026-10-07T12:00", 20.0, 20.0, 50, 0.0, 3, 100,
            1013.0, 10.0, 180, 10.0, true)
        assertEquals(ConfidenceLevel.HIGH, dailyForecastConfidence("2026-10-07", hours, rain, now, 0).level)
        val displayed = dailyForecastConfidence("2026-10-07", hours, rain, now, 0, observed)
        assertEquals(ConfidenceLevel.MODERATE, displayed.level)
        assertEquals(listOf(ForecastDisagreement.DISPLAYED_CONDITION), displayed.disagreements)
        assertEquals(listOf("2026-10-07T12:00"), displayed.lowHours.map { it.time })
        assertEquals("chmi_aladin_seamless",
            dailyForecastConfidence("2026-10-07", hours, rain, now, 0, observed, "chmi_aladin_seamless").skySourceModelId)
    }

    @Test
    fun laterCurrentSkyDoesNotCreateAnHourlyConditionConflict() {
        val hours = (12..23).map { hour("2026-10-07T${it}:00") }
        val rain = hours.associate { it.time to hour() }
        val observed = CurrentWeather("2026-10-07T12:45", 20.0, 20.0, 50, 0.0, 3, 100,
            1013.0, 10.0, 180, 10.0, true)
        val result = dailyForecastConfidence("2026-10-07", hours, rain, now.plusMinutes(45), 0, observed)
        assertEquals(ConfidenceLevel.HIGH, result.level)
        assertEquals(emptyList<ForecastDisagreement>(), result.disagreements)
        assertEquals("2026-10-07T12:00", result.validTime)
        assertEquals(observed.time, result.shownConditionTime)
        val aligned = hourlyForecastConfidence(hours.first(), hour(), now.plusMinutes(45), 0,
            conditionFor(3), shownConditionTime = "2026-10-07T12:00:00")
        assertEquals(listOf(ForecastDisagreement.DISPLAYED_CONDITION), aligned.disagreements)
        assertEquals(ConfidenceLevel.LIMITED, hourlyForecastConfidence(hours.first(), hour(), now, 0,
            conditionFor(3), shownConditionTime = "invalid").level)
    }

    @Test
    fun laterCurrentSkyDoesNotHideRealModelConflicts() {
        val hours = (12..23).map { hour("2026-10-07T${it}:00") }
        val observed = CurrentWeather("2026-10-07T12:45", 20.0, 20.0, 50, 0.0, 3, 100,
            1013.0, 10.0, 180, 10.0, true)
        val cases = listOf(
            evidence.copy(cloudRangePercent = 76.0) to ForecastDisagreement.CLOUDS,
            evidence.copy(windRangeKmh = 26.0) to ForecastDisagreement.WIND,
            evidence.copy(temperatureRangeCelsius = 6.0) to ForecastDisagreement.TEMPERATURE,
            evidence.copy(wetModelCount = 2, maximumPrecipitationMm = 1.0) to ForecastDisagreement.RAIN_OCCURRENCE,
        )
        for ((conflict, reason) in cases) {
            val conflictingHours = hours.map { it.copy(modelAgreement = conflict) }
            val rain = conflictingHours.associate { it.time to it }
            val result = dailyForecastConfidence("2026-10-07", conflictingHours, rain, now.plusMinutes(45), 0, observed)
            assertEquals(ConfidenceLevel.LOW, result.level)
            assertEquals(listOf(reason), result.disagreements)
        }
    }

    @Test
    fun legacyMetadataLoadsButInvalidOrDuplicateModelRowsDoNot() {
        val legacy = evidence.toJson().put("schema_version", 1).also { it.remove("model_inputs") }
        assertEquals(evidence, legacy.modelAgreementOrNull())
        val rows = evidence.copy(modelInputs = List(5) { index ->
            HourlyModelInput("model_$index", 20.0, 10.0, 180.0, 0.0, 0, 0.0)
        }).toJson()
        assertEquals(5, requireNotNull(rows.modelAgreementOrNull()).modelInputs.size)
        val duplicate = JSONObject(rows.toString())
        duplicate.getJSONArray("model_inputs").getJSONObject(1).put("model_id", "model_0")
        assertNull(duplicate.modelAgreementOrNull())
        val invalid = JSONObject(rows.toString())
        invalid.getJSONArray("model_inputs").getJSONObject(0).put("cloud_cover_percent", "0")
        assertNull(invalid.modelAgreementOrNull())
        assertNull(rows.put("model_count", 4).modelAgreementOrNull())
    }

    @Test
    fun agreementIsCappedForDistanceAndOlderDownloads() {
        assertEquals(ConfidenceLevel.HIGH, hourlyForecastConfidence(hour(), hour(), now, 0).level)
        assertEquals(ConfidenceLevel.MODERATE, hourlyForecastConfidence(hour("2026-10-10T13:00"), hour(), now, 0).level)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(hour("2026-10-16T13:00"), hour(), now, 0).level)
        assertEquals(ConfidenceLevel.MODERATE, hourlyForecastConfidence(hour(), hour(), now, 4 * 60 * 60_000L).level)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(hour(), hour(), now, 13 * 60 * 60_000L).level)
    }

    @Test
    fun disagreementOrMissingRainInputsCannotBecomeHigh() {
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(hour().copy(modelAgreement = evidence.copy(temperatureRangeCelsius = 8.0)), hour(), now, 0).level)
        val mixed = evidence.copy(wetModelCount = 2, maximumPrecipitationMm = 1.0)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(hour(), hour().copy(modelAgreement = mixed), now, 0).level)
        assertEquals(ConfidenceLevel.LIMITED, hourlyForecastConfidence(hour(), null, now, 0).level)
        assertEquals(ConfidenceLevel.LIMITED, hourlyForecastConfidence(hour().copy(modelAgreement = null), hour(), now, 0).level)
        assertEquals(ConfidenceLevel.LIMITED, hourlyForecastConfidence(hour(), hour(), now, -1).level)
    }

    @Test
    fun verifiedSkyAgreementKeepsAllOtherDisagreementLimits() {
        val sky = requireNotNull(evidence.copy(modelCount = 11, agreeingConditionCount = 6, cloudRangePercent = 2.0,
            dominantCondition = WeatherKind.MAINLY_CLEAR).toJson().put("all_sky_conditions", true).modelAgreementOrNull())
        val forecast = hour().copy(weatherCode = 1, modelAgreement = sky)
        assertEquals(ConfidenceLevel.HIGH, hourlyForecastConfidence(forecast, hour(), now, 0).level)
        listOf(sky.copy(temperatureRangeCelsius = 8.0), sky.copy(windRangeKmh = 26.0),
            sky.copy(cloudRangePercent = 75.0)).forEach { conflicting ->
            assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast.copy(modelAgreement = conflicting), hour(), now, 0).level)
        }
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast.copy(weatherCode = 3), hour(), now, 0).level)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast.copy(weatherCode = 45), hour(), now, 0).level)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast, hour().copy(weatherCode = 61), now, 0).level)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast, hour().copy(weatherCode = 95), now, 0).level)
        val mixedRain = evidence.copy(wetModelCount = 2, maximumPrecipitationMm = 1.0)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast, hour().copy(modelAgreement = mixedRain), now, 0).level)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast, hour().copy(precipitation = 0.3), now, 0).level)
        val varyingRain = evidence.copy(wetModelCount = 5, minimumPrecipitationMm = 0.01, maximumPrecipitationMm = 50.0,
            dominantCondition = WeatherKind.RAIN)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast,
            hour().copy(precipitation = 1.0, modelAgreement = varyingRain), now, 0).level)
        assertEquals(ConfidenceLevel.MODERATE, hourlyForecastConfidence(forecast, hour(), now, 4 * 60 * 60_000L).level)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast, hour(), now, 13 * 60 * 60_000L).level)
        assertEquals(ConfidenceLevel.MODERATE, hourlyForecastConfidence(forecast.copy(time = "2026-10-10T13:00"), hour(), now, 0).level)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast.copy(time = "2026-10-16T13:00"), hour(), now, 0).level)
    }

    @Test
    fun unknownOrMixedSkyEvidenceKeepsTheCategoricalDisagreement() {
        val partialAgreement = evidence.copy(modelCount = 11, agreeingConditionCount = 6, cloudRangePercent = 2.0,
            dominantCondition = WeatherKind.MAINLY_CLEAR)
        val forecast = hour().copy(weatherCode = 1)
        val legacy = requireNotNull(partialAgreement.toJson().modelAgreementOrNull())
        assertNull(legacy.allSkyConditions)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast.copy(modelAgreement = legacy), hour(), now, 0).level)
        val mixed = requireNotNull(partialAgreement.toJson().put("all_sky_conditions", false).modelAgreementOrNull())
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(forecast.copy(modelAgreement = mixed), hour(), now, 0).level)
    }

    @Test
    fun preservedWetForecastDoesNotInheritUnanimousDryConfidence() {
        val rating = hourlyForecastConfidence(hour().copy(weatherCode = 51), hour().copy(precipitation = 0.3), now, 0)
        assertEquals(ConfidenceLevel.LOW, rating.level)
        assertEquals(ConfidenceReason.DISAGREEMENT, rating.reason)
    }

    @Test
    fun displayedPrecipitationCanDisagreeWithOccurrenceInsideTheModelRange() {
        for ((shownAmount, wetModels) in listOf(0.8 to 1, 0.0 to 9, 0.0 to 8, 0.8 to 2)) {
            val rain = evidence.copy(modelCount = 10, agreeingConditionCount = 10, wetModelCount = wetModels,
                maximumPrecipitationMm = 1.0)
            val nextHour = hour("2026-10-07T14:00").copy(precipitation = shownAmount, modelAgreement = rain)
            val result = hourlyForecastConfidence(hour(), nextHour, now, 0)
            assertEquals(ConfidenceLevel.LOW, result.level)
            assertEquals(ConfidenceReason.DISAGREEMENT, result.reason)
            assertEquals(listOf(ForecastDisagreement.DISPLAYED_PRECIPITATION_OCCURRENCE), result.disagreements)
        }
        val mostlyDry = evidence.copy(modelCount = 10, agreeingConditionCount = 10, wetModelCount = 1,
            maximumPrecipitationMm = 1.0)
        val nextHour = hour("2026-10-07T14:00").copy(modelAgreement = mostlyDry)
        assertEquals(ConfidenceLevel.HIGH, hourlyForecastConfidence(hour(), nextHour, now, 0).level)
        for (amount in listOf(0.04, 1.2)) {
            val conflict = hourlyForecastConfidence(hour(), nextHour.copy(precipitation = amount), now, 0)
            assertEquals(listOf(ForecastDisagreement.DISPLAYED_PRECIPITATION_OCCURRENCE), conflict.disagreements)
        }
    }

    @Test
    fun unanimousRainOccurrenceDoesNotHideDifferentAmounts() {
        val rain = evidence.copy(wetModelCount = 5, minimumPrecipitationMm = 0.01, maximumPrecipitationMm = 50.0,
            dominantCondition = WeatherKind.RAIN)
        val wet = hour().copy(weatherCode = 61, precipitation = 1.0, modelAgreement = rain)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(wet, wet, now, 0).level)
        val outside = hour().copy(precipitation = 0.03)
        assertEquals(ConfidenceLevel.LOW, hourlyForecastConfidence(hour(), outside, now, 0).level)
    }

    @Test
    fun rainOnsetUsesTheSameIntervalAndModelsForDisplayedAndComparedConditions() {
        val sky = List(5) { HourlyModelInput("model_$it", 20.0, 10.0, 180.0, 0.0, 0, 0.0) }
        val start = hour().copy(modelAgreement = evidence.copy(modelInputs = sky, allSkyConditions = true))
        val rainy = sky.map { it.copy(weatherCode = 61, precipitationMm = 1.0) }
        val rain = evidence.copy(modelInputs = rainy, dominantCondition = WeatherKind.RAIN,
            wetModelCount = 5, minimumPrecipitationMm = 1.0, maximumPrecipitationMm = 1.0)
        val end = hour("2026-10-07T14:00").copy(precipitation = 1.0, weatherCode = 61, modelAgreement = rain)
        val rating = hourlyForecastConfidence(start, end, now, 0, conditionFor(61))
        assertEquals(ConfidenceLevel.HIGH, rating.level)
        val changedModels = rainy.drop(1) + rainy.first().copy(modelId = "model_5")
        val partial = hourlyForecastConfidence(start, end.copy(modelAgreement = rain.copy(modelInputs = changedModels)), now, 0)
        assertEquals(4, partial.modelCount)
        assertEquals(ConfidenceLevel.MODERATE, partial.level)
        val twoShared = rainy.take(2) + rainy.drop(2).mapIndexed { i, model -> model.copy(modelId = "other_$i") }
        val sparse = end.copy(modelAgreement = rain.copy(modelInputs = twoShared))
        assertEquals(ConfidenceLevel.MODERATE, hourlyForecastConfidence(start, sparse, now, 0).level)
        val cloudier = sky.mapIndexed { index, model -> if (index < 2) model.copy(cloudCoverPercent = 80.0) else model }
        val wide = start.copy(modelAgreement = start.modelAgreement!!.copy(cloudRangePercent = 80.0, modelInputs = cloudier))
        assertEquals(listOf(ForecastDisagreement.CLOUDS), hourlyForecastConfidence(wide, sparse, now, 0).disagreements)
        val difference = hourlyForecastConfidence(start, end.copy(weatherCode = 71), now, 0)
        assertEquals(listOf(ForecastDisagreement.DISPLAYED_CONDITION), difference.disagreements)
    }

    @Test
    fun ordinaryAndFreezingRainAreNotUnanimousConditionAgreement() {
        val inputs = listOf(61, 61, 67, 67, 67).mapIndexed { index, code ->
            HourlyModelInput("model_$index", 0.0, 10.0, 180.0, 100.0, code, 0.3)
        }
        val rain = evidence.copy(dominantCondition = WeatherKind.RAIN, wetModelCount = 5,
            minimumPrecipitationMm = 0.3, maximumPrecipitationMm = 0.3, modelInputs = inputs)
        val wet = hour().copy(weatherCode = 67, precipitation = 0.3, modelAgreement = rain)
        assertEquals(ConfidenceLevel.MODERATE, hourlyForecastConfidence(wet, wet, now, 0).level)
        val unanimous = wet.copy(modelAgreement = rain.copy(modelInputs = inputs.map { it.copy(weatherCode = 67) }))
        assertEquals(ConfidenceLevel.HIGH, hourlyForecastConfidence(unanimous, unanimous, now, 0).level)
    }

    @Test
    fun observedFreezingPrecipitationDoesNotInheritOrdinaryRainConfidence() {
        val location = CzechLocation("Test", "", 49.23, 17.63, "CZ")
        for ((forecastCode, observedCode) in listOf(61 to 66, 66 to 61, 51 to 56, 56 to 51,
            71 to 68, 68 to 71, 85 to 83, 83 to 85, 86 to 84, 84 to 86)) {
            val inputs = List(5) { index ->
                HourlyModelInput("model_$index", 1.0, 10.0, 180.0, 100.0, forecastCode, 0.3)
            }
            val rain = evidence.copy(temperatureRangeCelsius = 0.0, windRangeKmh = 0.0, cloudRangePercent = 0.0,
                dominantCondition = conditionFor(forecastCode).kind, wetModelCount = 5, minimumPrecipitationMm = 0.3,
                maximumPrecipitationMm = 0.3, modelInputs = inputs)
            val hours = (12..23).map { hour("2026-10-07T${it}:00").copy(
                temperature = 1.0, weatherCode = forecastCode, precipitation = 0.3, modelAgreement = rain) }
            val precipitation = hours.associate { it.time to it }
            val instant = java.time.Instant.parse("2026-10-07T12:00:00Z")
            val model = CurrentWeather("2026-10-07T12:00", 1.0, 0.0, 90, 0.3, forecastCode, 100,
                1013.0, 10.0, 180, 10.0, true)
            val observation = CurrentStationObservation("TEST", location.latitude, location.longitude, instant,
                null, null, null, null, null, null, weatherCode = observedCode)
            val observed = fuseCurrentConditions(model, location, listOf(observation), instant)
            assertEquals(observedCode, observed.weatherCode)
            assertEquals(ConfidenceLevel.HIGH, dailyForecastConfidence("2026-10-07", hours, precipitation, now, 0, model).level)
            val result = dailyForecastConfidence("2026-10-07", hours, precipitation, now, 0, observed, utcOffsetSeconds = 0)
            assertEquals(ConfidenceLevel.MODERATE, result.level)
            assertEquals(listOf(ForecastDisagreement.DISPLAYED_CONDITION), result.disagreements)
            assertEquals(1, result.lowHours.size)
        }
    }

    @Test
    fun sparseDayCannotInheritAHighRatingFromOneHour() {
        val hours = listOf(hour())
        val result = dailyForecastConfidence("2026-10-07", hours, mapOf(hours.single().time to hour()), now, 0)
        assertEquals(ConfidenceLevel.LIMITED, result.level)
        assertEquals(1, result.coveredHours)
        assertEquals(12, result.expectedHours)
        assertEquals(ConfidenceReason.HISTORICAL,
            dailyForecastConfidence("2026-10-06", hours, emptyMap(), now, 0).reason)
    }

    @Test
    fun dayReportsAnIsolatedLowHourAndDoesNotCountAnAmbiguousFixedOffsetSlot() {
        val start = LocalDateTime.parse("2026-10-25T00:00")
        val lowTime = start.plusHours(15).toString()
        val hours = (0L..23L).map { offset ->
            val time = start.plusHours(offset).toString()
            hour(time).let { if (time == lowTime) it.copy(modelAgreement = evidence.copy(cloudRangePercent = 70.0)) else it }
        }
        val rain = hours.associate { it.time to hour(LocalDateTime.parse(it.time).plusHours(1).toString()) }
        val day = dailyForecastConfidence("2026-10-25", hours, rain, start, 0)
        assertEquals(ConfidenceLevel.MODERATE, day.level)
        assertEquals(24, day.coveredHours)
        assertEquals(listOf(LowConfidenceHour(lowTime, ConfidenceReason.DISAGREEMENT, listOf(ForecastDisagreement.CLOUDS))), day.lowHours)

        val duplicate = hour("2026-10-25T03:00:00")
        val ambiguous = dailyForecastConfidence("2026-10-25", hours + duplicate, rain, start, 0)
        assertEquals(23, ambiguous.coveredHours)
        assertEquals(24, ambiguous.expectedHours)
        assertEquals(day.lowHours, ambiguous.lowHours)
    }

    @Test
    fun oneOutlierAmongTenModelsIsNotAConflictButThreeAre() {
        fun rating(outliers: Int, change: (HourlyModelInput) -> HourlyModelInput): ForecastConfidence {
            val inputs = List(10) { HourlyModelInput("model_$it", 20.0, 10.0, 180.0, 50.0, 2, 0.0) }
                .mapIndexed { index, model -> if (index < outliers) change(model) else model }
            val agreement = HourlyModelAgreement(10, inputs.maxOf { it.temperatureCelsius } - 20.0,
                inputs.maxOf { it.windSpeedKmh } - 10.0, 0.0, 10, 0, 0.0, 0.0, WeatherKind.PARTLY_CLOUDY, true, inputs)
            val sky = hour().copy(weatherCode = 2, modelAgreement = agreement)
            return hourlyForecastConfidence(sky, sky.copy(time = "2026-10-07T14:00"), now, 0)
        }
        val warmer = { model: HourlyModelInput -> model.copy(temperatureCelsius = 27.0) }
        val windier = { model: HourlyModelInput -> model.copy(windSpeedKmh = 70.0) }
        for ((change, conflict) in listOf(warmer to ForecastDisagreement.TEMPERATURE, windier to ForecastDisagreement.WIND)) {
            // The full range still rules out High.
            assertEquals(ConfidenceLevel.MODERATE, rating(1, change).level)
            assertEquals(emptyList<ForecastDisagreement>(), rating(2, change).disagreements)
            assertEquals(listOf(conflict), rating(3, change).disagreements)
            assertEquals(ConfidenceLevel.LOW, rating(3, change).level)
        }
    }

    @Test
    fun oneVeryWetModelStillRulesOutHigh() {
        fun rating(wettest: Double): ConfidenceLevel {
            val inputs = List(10) { HourlyModelInput("model_$it", 20.0, 10.0, 180.0, 0.0, 0, if (it == 0) wettest else 0.0) }
            val rain = HourlyModelAgreement(10, 0.0, 0.0, 0.0, 10, if (wettest > 0) 1 else 0, 0.0, wettest, WeatherKind.CLEAR, true, inputs)
            val sky = hour().copy(modelAgreement = rain)
            return hourlyForecastConfidence(sky, sky.copy(time = "2026-10-07T14:00"), now, 0).level
        }
        assertEquals(ConfidenceLevel.HIGH, rating(0.0))
        assertEquals(ConfidenceLevel.MODERATE, rating(5.0))
    }

    @Test
    fun mostlyUncertainDayIsLowAndAnyUncertainHourRulesOutHigh() {
        val start = LocalDateTime.parse("2026-10-08T00:00")
        fun day(lowCount: Int): ForecastConfidence {
            val hours = (0L..23L).map { offset -> hour(start.plusHours(offset).toString()).let {
                if (offset < lowCount) it.copy(modelAgreement = evidence.copy(temperatureRangeCelsius = 9.0)) else it
            } }
            return dailyForecastConfidence("2026-10-08", hours, hours.associate { it.time to hour() }, start, 0)
        }
        assertEquals(ConfidenceLevel.HIGH, day(0).level)
        assertEquals(ConfidenceLevel.MODERATE, day(1).level)
        assertEquals(ConfidenceLevel.MODERATE, day(11).level)
        assertEquals(ConfidenceLevel.LOW, day(12).level)
        assertEquals(11, day(11).lowHours.size)
    }

    @Test
    fun invalidMetadataIsIgnoredRatherThanReinterpreted() {
        assertNull(evidence.toJson().put("model_count", 3.5).modelAgreementOrNull())
        assertNull(evidence.toJson().put("schema_version", 1.5).modelAgreementOrNull())
        assertNull(evidence.toJson().put("model_count", 99).modelAgreementOrNull())
        assertNull(evidence.toJson().put("dominant_condition", "unknown").modelAgreementOrNull())
        listOf("true", 1, JSONObject.NULL).forEach { invalid ->
            assertNull(evidence.toJson().put("all_sky_conditions", invalid).modelAgreementOrNull())
        }
        assertNull(evidence.toJson().put("dominant_condition", "RAIN").put("all_sky_conditions", true).modelAgreementOrNull())
    }
}
