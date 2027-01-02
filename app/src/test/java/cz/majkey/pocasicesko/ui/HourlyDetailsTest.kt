package cz.majkey.pocasicesko.ui

import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.CurrentWeather
import cz.majkey.pocasicesko.data.HourlyWeather
import cz.majkey.pocasicesko.data.hourlyPrecipitationByStart
import cz.majkey.pocasicesko.data.PrecipitationModelSpread
import cz.majkey.pocasicesko.data.WeatherCondition
import cz.majkey.pocasicesko.data.conditionFor
import cz.majkey.pocasicesko.units.MeasurementSystem
import cz.majkey.pocasicesko.units.WeatherUnitFormatter
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HourlyDetailsTest {
    @Test
    fun currentHourUsesTheCurrentConditionAndDaylightAtTheLocationsTime() {
        val now = forecastLocalTime(Instant.parse("2026-08-30T10:45:00Z"), "America/New_York", 7200)
        val hour = hour(null, null)
        val current = current("2026-08-30T12:30")
        assertEquals(conditionFor(3) to true, hourlyDisplayCondition(hour, current, now))
        val night = current.copy(weatherCode = 1, isDay = false)
        assertEquals(conditionFor(1, false) to false, hourlyDisplayCondition(hour, night, now))
        val row = hourlyForecastRows(listOf(hour), emptyMap(), now, 0, night, "chmi_aladin_seamless", 7200).single()
        assertTrue(row.isCurrent)
        assertEquals(conditionFor(1, false), row.condition)
        assertFalse(row.iconIsDay)
        assertEquals("chmi_aladin_seamless", row.confidence.skySourceModelId)
        assertEquals(night.time, row.confidence.shownConditionTime)
    }

    @Test
    fun otherHoursAndUnavailableOrStaleCurrentConditionsKeepTheirForecastCondition() {
        val now = LocalDateTime.parse("2026-08-30T12:45")
        val hour = hour(null, null)
        val current = current("2026-08-30T12:30")
        val forecast = conditionFor(hour.weatherCode, hour.isDay) to hour.isDay
        listOf("2026-08-30T11:00", "2026-08-30T13:00", "2026-08-31T12:00", "invalid").forEach { time ->
            assertEquals(forecast, hourlyDisplayCondition(hour.copy(time = time), current, now))
        }
        listOf("2026-08-30T11:30", "2026-08-30T13:30", "invalid").forEach { time ->
            assertEquals(forecast, hourlyDisplayCondition(hour, current.copy(time = time), now))
        }
        assertEquals(forecast, hourlyDisplayCondition(hour, null, now))
        assertEquals(forecast, hourlyDisplayCondition(hour, current, null))
        assertEquals(forecast, hourlyDisplayCondition(hour, current,
            forecastLocalTime(Instant.EPOCH, "unknown", null)))
        assertEquals(forecast, hourlyDisplayCondition(hour, current, now.withMinute(59).withSecond(59).plusSeconds(1)))
    }

    @Test
    fun startingHourUsesFollowingSourceIntervalWithoutMovingInstantValues() {
        val instant = hour(18.0, 7.0).copy(time = "2026-09-09T11:00", precipitation = 0.1)
        val following = instant.copy(time = "2026-09-09T12:00", temperature = 28.0,
            precipitation = 1.7, precipitationProbability = 80, rain = 1.5, showers = 0.2,
            precipitationSpread = PrecipitationModelSpread(3, 2, 0.0, 2.1))
        val selected = requireNotNull(hourlyPrecipitationByStart(listOf(instant, following))[instant.time])
        assertEquals("11:00–12:00", hourlyPrecipitationInterval(selected.time, Locale.ENGLISH))
        assertEquals(1.7, selected.precipitation, 0.0)
        assertEquals(80, selected.precipitationProbability)
        assertEquals(1.5, requireNotNull(selected.rain), 0.0)
        assertEquals(0.2, requireNotNull(selected.showers), 0.0)
        assertEquals(2, requireNotNull(selected.precipitationSpread).wetModelCount)
        assertEquals(20.0, instant.temperature, 0.0)
        assertEquals(0.1, instant.precipitation, 0.0)
    }

    @Test
    fun startingIntervalsCrossMidnightAndDoNotFillGapsOrDuplicateEndpoints() {
        val midnight = hour(null, null).copy(time = "2027-01-01T00:00")
        val previous = midnight.copy(time = "2026-12-31T23:00")
        val later = midnight.copy(time = "2027-01-01T03:00")
        val sources = hourlyPrecipitationByStart(listOf(later, midnight, previous))
        assertEquals(midnight, sources["2026-12-31T23:00"])
        assertNull(sources["2027-01-01T00:00"])
        assertNull(sources["2027-01-01T03:00"])
        assertNull(hourlyPrecipitationByStart(listOf(previous, midnight, midnight.copy(time = "2027-01-01T00:00:00")))
            ["2026-12-31T23:00"])
        assertNull(hourlyPrecipitationByStart(listOf(previous, previous.copy(time = "2026-12-31T23:00:00"), midnight))
            [previous.time])
        assertTrue(hourlyPrecipitationByStart(listOf(midnight.copy(time = "invalid"),
            midnight.copy(time = "2027-01-01T00:30"))).isEmpty())
    }

    @Test
    fun secondsPrecisionDisplayTimesFindTheSameEndingInterval() {
        val instant = hour(null, null).copy(time = "2026-09-09T11:00:00")
        val next = instant.copy(time = "2026-09-09T12:00:00", precipitation = 1.7)
        assertEquals(next, hourlyPrecipitationByStart(listOf(instant, next))[instant.time])
    }

    @Test
    fun gustsUseTheSameUnambiguousForwardIntervalAsPrecipitation() {
        val start = hour(18.0, null).copy(time = "2026-09-12T23:00", windGusts = 6.0,
            weatherCode = 0, precipitation = 0.0, precipitationProbability = 0)
        val end = start.copy(time = "2026-09-13T00:00", windGusts = 72.0)
        val interval = hourlyPrecipitationByStart(listOf(start, end))[start.time]
        assertEquals(HourlyHighlight.WIND, hourlyHighlight(start, interval))
        assertTrue(summary(start, interval).contains("Gusts may reach 72 km/h."))
        assertTrue(HourMetricKind.WIND_GUSTS in availableHourMetricKinds(start, interval))
        assertFalse(HourMetricKind.WIND_GUSTS in availableHourMetricKinds(end, null))
        assertFalse(summary(end, null).contains("72 km/h"))
        assertFalse(hourlyHighlight(end, start) == HourlyHighlight.WIND)
    }

    @Test
    fun nextWindowSkipsUnconfirmedAmountsAndStopsBeforeAChangeOfTypeOrMissingHour() {
        val now = LocalDateTime.parse("2026-12-21T21:40")
        val hours = listOf(0, 1, 2, 3, 4, 5, 7).map { offset ->
            hour(null, null).copy(time = now.withMinute(0).plusHours(offset.toLong()).toString(),
                weatherCode = when (offset) { 0, 1 -> 3; 2 -> 51; 5 -> 61; else -> 71 },
                precipitation = if (offset == 2) 0.04 else 0.3)
        }
        assertEquals(hours.slice(3..4), nextPrecipitationWindow(hours, hourlyPrecipitationByStart(hours), now))
        val gap = hours.filterNot { it == hours[4] }
        assertEquals(listOf(hours[3]), nextPrecipitationWindow(gap, hourlyPrecipitationByStart(gap), now))
        assertTrue(nextPrecipitationWindow(hours, hourlyPrecipitationByStart(hours), now.plusDays(1)).isEmpty())
    }

    @Test
    fun precipitationCodesFollowTheIntervalWhileCloudsStayAtTheStart() {
        val clear = hour(null, 7.0).copy(weatherCode = 0, precipitation = 0.0, precipitationProbability = 0)
        assertEquals(HourlyHighlight.FREEZING, hourlyHighlight(clear, clear.copy(weatherCode = 66)))
        assertEquals(HourlyHighlight.UV, hourlyHighlight(clear.copy(weatherCode = 51), clear))
        val snow = clear.copy(weatherCode = 71, rain = 0.01, snowfall = 0.5)
        assertEquals(HourlyHighlight.SNOW, hourlyHighlight(clear, snow))
    }

    @Test
    fun snowCoverUsesTheSelectedInstantEvenWithoutTheFollowingInterval() {
        val snow = hour(null, 0.0).copy(snowDepthCm = 8.0)
        assertTrue(HourMetricKind.SNOW_DEPTH in availableHourMetricKinds(snow, null))
        assertFalse(HourMetricKind.SNOW_DEPTH in availableHourMetricKinds(snow.copy(snowDepthCm = 0.0), snow))
    }

    @Test
    fun upcomingRainAndMissingComponentsDoNotBorrowPreviousHourData() {
        val instant = hour(18.0, 7.0).copy(precipitation = 0.0, rain = 1.0, snowfall = 0.2)
        val next = instant.copy(precipitation = 1.0, rain = null, snowfall = null, showers = 1.0)
        assertFalse(HourMetricKind.RAIN in availableHourMetricKinds(instant, next))
        assertFalse(HourMetricKind.SNOWFALL in availableHourMetricKinds(instant, next))
        assertTrue(HourMetricKind.SHOWERS in availableHourMetricKinds(instant, next))
        assertFalse(HourMetricKind.RAIN in availableHourMetricKinds(instant, null))
        assertEquals(HourlyHighlight.RAIN, hourlyHighlight(instant, next))
        val dryNext = next.copy(precipitation = 0.0, showers = 0.0, precipitationProbability = 0)
        assertEquals(HourlyHighlight.UV, hourlyHighlight(instant, dryNext))
    }

    @Test
    fun modelSpreadDoesNotBecomeAProbabilityOrOverrideSourceConditions() {
        val dry = hour(null, 7.0).copy(precipitation = 0.0, precipitationProbability = 0)
        val withSpread = dry.copy(precipitationSpread = PrecipitationModelSpread(3, 1, 0.0, 0.3))
        assertEquals(0, withSpread.precipitationProbability)
        assertEquals(dry.weatherCode, withSpread.weatherCode)
        assertEquals(HourlyRainLevel.NONE, hourlyRainLevel(withSpread))
        assertEquals(HourlyHighlight.UV, hourlyHighlight(withSpread))
        assertEquals(HourlyHighlight.MODEL_DISAGREEMENT, hourlyHighlight(withSpread.copy(uvIndex = 0.0)))
        assertEquals(HourlyHighlight.WIND, hourlyHighlight(withSpread.copy(windGusts = 100.0)))
    }

    @Test
    fun precipitationIntervalEndsAtTheSourceTimestamp() {
        assertEquals("07:00–08:00", hourlyPrecipitationInterval("2026-09-09T08:00", Locale.ENGLISH))
        assertEquals("8 Sep 2026, 23:00 – 9 Sep 2026, 00:00", hourlyPrecipitationInterval("2026-09-09T00:00", Locale.ENGLISH))
        assertEquals("31 Dec 2026, 23:00 – 1 Jan 2027, 00:00", hourlyPrecipitationInterval("2027-01-01T00:00", Locale.ENGLISH))
        assertNull(hourlyPrecipitationInterval("invalid", Locale.ENGLISH))
        assertEquals("11:00–12:00", hourlyStartingPrecipitationInterval("2026-09-09T11:00", Locale.ENGLISH))
        assertEquals("31 Dec 2026, 23:00 – 1 Jan 2027, 00:00", hourlyStartingPrecipitationInterval("2026-12-31T23:00", Locale.ENGLISH))
        assertNull(hourlyStartingPrecipitationInterval("invalid", Locale.ENGLISH))
    }

    @Test
    fun sourceDrizzleAndTraceAmountsNeverBecomeDryOrInventHigherProbability() {
        val dry = hour(null, 7.0).copy(precipitation = 0.0, precipitationProbability = 0)
        val drizzle = dry.copy(weatherCode = 51)
        assertEquals(HourlyHighlight.RAIN, hourlyHighlight(drizzle))
        assertEquals(HourlyRainLevel.FORECAST, hourlyRainLevel(drizzle))
        assertEquals(0, drizzle.precipitationProbability)
        assertEquals(HourlyRainLevel.FORECAST, hourlyRainLevel(dry.copy(precipitation = 0.03)))
        assertEquals(HourlyHighlight.RAIN, hourlyHighlight(dry.copy(rain = 0.03)))
        assertEquals(HourlyHighlight.SNOW, hourlyHighlight(dry.copy(weatherCode = 71)))
        assertEquals(HourlyHighlight.FREEZING, hourlyHighlight(dry.copy(weatherCode = 56)))
        assertEquals(HourlyHighlight.UV, hourlyHighlight(dry))
        assertEquals(HourlyHighlight.UV, hourlyHighlight(dry.copy(precipitation = Double.NaN, snowfall = Double.POSITIVE_INFINITY)))
    }

    @Test
    fun opensClosesAndSwitchesHours() {
        assertEquals("2026-08-30T12:00", toggleExpandedHour(null, "2026-08-30T12:00"))
        assertNull(toggleExpandedHour("2026-08-30T12:00", "2026-08-30T12:00"))
        assertEquals(
            "2026-08-30T13:00",
            toggleExpandedHour("2026-08-30T12:00", "2026-08-30T13:00"),
        )
    }

    @Test
    fun rejectsBlankHourKey() {
        assertThrows(IllegalArgumentException::class.java) {
            toggleExpandedHour(null, " ")
        }
    }

    @Test
    fun optionalMetricsAppearOnlyWhenPresent() {
        val kinds = availableHourMetricKinds(
            hour(apparentTemperature = 18.0, uvIndex = null),
        )

        assertTrue(HourMetricKind.FEELS_LIKE in kinds)
        assertTrue(HourMetricKind.PRECIPITATION in kinds)
        assertTrue(HourMetricKind.PRECIPITATION_PROBABILITY in kinds)
        assertTrue(HourMetricKind.HUMIDITY in kinds)
        assertTrue(HourMetricKind.PRESSURE in kinds)
        assertFalse(HourMetricKind.UV in kinds)
        assertFalse(HourMetricKind.VISIBILITY in kinds)
        assertFalse(HourMetricKind.CLOUD_COVER in kinds)
        assertTrue(HourMetricKind.CLOUD_COVER in availableHourMetricKinds(hour(null, null).copy(cloudCover = 0)))

        assertFalse(HourMetricKind.FEELS_LIKE in availableHourMetricKinds(
            hour(apparentTemperature = null, uvIndex = null),
        ))
    }

    @Test
    fun evaporationUsesTheSameStartingIntervalAsPrecipitation() {
        val instant = hour(18.0, null).copy(et0 = 0.2)
        val next = instant.copy(et0 = null)
        assertFalse(HourMetricKind.ET0 in availableHourMetricKinds(instant, next))
        assertFalse(HourMetricKind.ET0 in availableHourMetricKinds(instant, null))
        assertTrue(HourMetricKind.ET0 in availableHourMetricKinds(next, instant))
    }

    @Test
    fun apparentTemperatureFallsBackToMeasuredTemperature() {
        assertEquals(18.0, hourlyApparentTemperature(hour(18.0, null)), 0.0)
        assertEquals(20.0, hourlyApparentTemperature(hour(null, null)), 0.0)
    }

    @Test
    fun explainsHourlyRainInHumanTerms() {
        val dry = hour(null, null).copy(precipitation = 0.0)

        assertEquals(HourlyRainLevel.NONE, hourlyRainLevel(dry.copy(precipitationProbability = 0)))
        assertEquals(HourlyRainLevel.UNLIKELY, hourlyRainLevel(dry.copy(precipitationProbability = 20)))
        assertEquals(HourlyRainLevel.POSSIBLE, hourlyRainLevel(dry.copy(precipitationProbability = 50)))
        assertEquals(HourlyRainLevel.LIKELY, hourlyRainLevel(dry.copy(precipitationProbability = 80)))
        assertEquals(HourlyRainLevel.HEAVY, hourlyRainLevel(dry.copy(precipitation = 6.0)))
    }

    @Test
    fun missingRainChanceDoesNotHideRainOrInventAProbability() {
        val wet = hour(18.0, null).copy(precipitationProbability = null, rain = 0.2)
        assertEquals(HourlyRainLevel.FORECAST, hourlyRainLevel(wet))
        assertFalse(availableHourMetricKinds(wet).contains(HourMetricKind.PRECIPITATION_PROBABILITY))
        assertTrue(summary(wet).contains("0.2 mm"))
        assertFalse(summary(wet).contains("%"))
        assertEquals(HourlyRainLevel.FORECAST,
            hourlyRainLevel(wet.copy(precipitation = 0.0, rain = 0.0, weatherCode = 51)))
    }

    @Test
    fun exposesEveryAvailableDetailedMetric() {
        val kinds = availableHourMetricKinds(
            hour(18.0, 5.0).copy(
                dewPoint = 12.0,
                wetBulbTemperature = 15.0,
                rain = 0.2,
                showers = 0.1,
                snowfall = 0.3,
                snowDepthCm = 8.0,
                snowDepthWaterEquivalent = 0.0,
                surfacePressure = 990.0,
                cloudCover = 60,
                cloudCoverLow = 10,
                cloudCoverMid = 20,
                cloudCoverHigh = 30,
                visibilityMeters = 10_000.0,
                windGusts = 20.0,
                cape = 400.0,
                vapourPressureDeficit = 0.4,
                surfaceTemperature = 15.0,
                et0 = 0.2,
                freezingLevelHeightMeters = 2_100.0,
                boundaryLayerHeightMeters = 1_000.0,
                integratedWaterVapour = 10.0,
                liftedIndex = 2.0,
                convectiveInhibition = 100.0,
                soilTemperature0Cm = 14.0,
                soilMoisture0To1Cm = 0.2,
            ),
        )

        assertEquals(HourMetricKind.entries.toSet(), kinds.toSet())
    }

    @Test
    fun distinguishesSnowMixedAndFreezingPrecipitationFromRain() {
        val wet = hour(null, null).copy(precipitationProbability = 80, precipitation = 1.0)
        assertEquals(HourlyHighlight.SNOW, hourlyHighlight(wet.copy(weatherCode = 73, snowfall = 0.7, rain = 0.0)))
        assertEquals(HourlyHighlight.MIXED, hourlyHighlight(wet.copy(snowfall = 0.4, rain = 0.5)))
        for (code in listOf(68, 69, 83, 84)) {
            assertEquals(HourlyHighlight.MIXED, hourlyHighlight(wet.copy(weatherCode = code)))
        }
        assertEquals(HourlyHighlight.FREEZING, hourlyHighlight(wet.copy(weatherCode = 66, rain = 1.0)))
        assertEquals(HourlyHighlight.RAIN, hourlyHighlight(wet.copy(weatherCode = 61)))
        assertEquals(HourlyHighlight.PRECIPITATION, hourlyHighlight(wet.copy(weatherCode = 1)))
        assertEquals(HourlyHighlight.SNOW, hourlyHighlight(wet.copy(precipitation = 0.0, precipitationProbability = 0, snowfall = 0.1)))
    }

    @Test
    fun prioritizesUsefulDryHighlightsAndKeepsRainFirst() {
        val dry = hour(null, null).copy(precipitationProbability = 0, precipitation = 0.0)
        assertEquals(HourlyHighlight.WIND, hourlyHighlight(dry.copy(windGusts = 45.0, uvIndex = 7.0)))
        assertEquals(HourlyHighlight.VISIBILITY, hourlyHighlight(dry.copy(visibilityMeters = 500.0)))
        assertEquals(HourlyHighlight.FEELS_LIKE, hourlyHighlight(dry.copy(apparentTemperature = 32.0, uvIndex = 7.0)))
        assertEquals(HourlyHighlight.UV, hourlyHighlight(dry.copy(uvIndex = 5.0)))
        assertEquals(HourlyHighlight.CONDITIONS, hourlyHighlight(dry.copy(isDay = false, uvIndex = 5.0)))
        assertEquals(HourlyHighlight.CONDITIONS, hourlyHighlight(dry))
        assertEquals(HourlyHighlight.RAIN, hourlyHighlight(dry.copy(rain = 2.0, precipitation = 2.0, windGusts = 45.0)))
    }

    @Test
    fun forecastScreenUsesExpandableHourlyRows() {
        val source = File(
            System.getProperty("user.dir"),
            "src/main/java/cz/majkey/pocasicesko/ui/ForecastScreen.kt",
        ).readText()

        assertTrue(source.contains("ExpandedHourDetails("))
        assertTrue(source.contains("hour.apparentTemperature?.takeIf(Double::isFinite)"))
        assertTrue(source.contains("stateDescription"))
        assertTrue(source.contains(".heightIn(min = 78.dp)"))
        assertFalse(source.contains(".height(78.dp)"))
        assertTrue(source.contains("modifier = Modifier.padding(top = 12.dp, bottom = 8.dp)"))
        assertFalse(source.contains("Modifier.padding(start = 81.dp, top = 12.dp"))
        val summary = source.substringAfter("items(rows", "")
            .substringAfter("\"${'$'}{stringResource(R.string.feels_like)} \" +", "")
            .substringBefore("if (expanded)")
        assertFalse(summary.contains("Modifier.padding(start = 81.dp"))
        assertTrue(summary.contains("Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)"))
    }

    @Test
    fun expandedHourHighlightsAReadableWeatherSummary() {
        val source = File(
            System.getProperty("user.dir"),
            "src/main/java/cz/majkey/pocasicesko/ui/HourlyDetails.kt",
        ).readText()

        assertFalse(source.contains("R.string.hourly_model_disagreement"))
        assertFalse(source.contains("R.string.hourly_source_precipitation_summary"))
        assertTrue(source.contains("shape = MaterialTheme.shapes.medium"))
        assertTrue(source.substringAfter("if (showPrecipitationHelp) {")
            .contains("R.string.hourly_precipitation_models"))
    }

    @Test
    fun endingDrizzleRestoresTheInstantSkyAndNeverMovesFogBackwards() {
        val before = hour(null, null).copy(weatherCode = 51, cloudCover = 95)
        val after = before.copy(weatherCode = 0)
        assertEquals(conditionFor(3), hourlyDisplayCondition(before, null, null, after).first)
        assertEquals(conditionFor(51), hourlyDisplayCondition(after, null, null, before).first)
        assertEquals(conditionFor(45), hourlyDisplayCondition(before.copy(weatherCode = 45), null, null, after).first)
        assertEquals(conditionFor(3), hourlyDisplayCondition(before, null, null, null).first)
        assertEquals(conditionFor(0), hourlyDisplayCondition(after, null, null, before.copy(weatherCode = 45)).first)
    }

    @Test
    fun summaryKeepsOneWetModelUncertainWithoutInventingProbability() {
        val dry = hour(18.0, null).copy(precipitation = 0.0, precipitationProbability = 0,
            precipitationSpread = PrecipitationModelSpread(3, 1, 0.0, 0.3))
        assertEquals("Srážky jsou možné, předpovědi se ale liší.", summary(dry, language = "cs"))
        assertEquals("Mohou se objevit srážky. Odhad <0,1 mm.",
            summary(dry.copy(precipitation = 0.03), language = "cs"))
        val cloudyBlend = dry.copy(weatherCode = 3, precipitation = 0.2, rain = 0.15, snowfall = 0.03)
        assertEquals("Mohou se objevit srážky. Odhad 0,2 mm.", summary(cloudyBlend, language = "cs"))
        assertTrue(summary(cloudyBlend.copy(weatherCode = 51), language = "cs").startsWith("Může mrholit."))
        assertTrue(summary(cloudyBlend.copy(weatherCode = 68), language = "cs").startsWith("Může pršet i sněžit."))
        assertEquals(0, dry.precipitationProbability)
    }

    @Test
    fun summaryUsesFollowingIntervalAmountsAndUnmodifiedProviderChance() {
        val instant = hour(18.0, null).copy(precipitation = 0.0, precipitationProbability = 0)
        val following = instant.copy(time = "2026-08-30T13:00", rain = 0.6,
            precipitation = 0.6, precipitationProbability = 60)
        val selected = hourlyPrecipitationByStart(listOf(instant, following))[instant.time]
        assertEquals("Může pršet. Odhad 0,6 mm, šance srážek 60%.", summary(instant, selected, "cs"))
        assertEquals("Rain is possible. Estimate 0.6 mm, precipitation chance 60%.", summary(instant, selected))
    }

    @Test
    fun summariesDistinguishSnowWaterEquivalentFreezingAndStorms() {
        val wet = hour(18.0, null).copy(precipitation = 1.0, precipitationProbability = 80)
        assertEquals("Snow is possible. Estimate 0.7 cm, precipitation chance 80%.",
            summary(wet.copy(weatherCode = 73, snowfall = 0.7)))
        assertEquals("Snow is possible. Estimate 1.0 mm water equivalent, precipitation chance 80%.",
            summary(wet.copy(weatherCode = 73)))
        assertTrue(summary(wet.copy(snowfall = 0.4, rain = 0.5)).startsWith("Rain and snow are possible."))
        assertTrue(summary(wet.copy(weatherCode = 66)).startsWith("Watch for freezing precipitation"))
        assertTrue(summary(wet.copy(weatherCode = 95)).startsWith("Thunderstorms are possible."))
        assertTrue(summary(wet.copy(rain = 6.0, precipitation = 6.0)).startsWith("Heavy rain is possible."))
        assertTrue(summary(wet.copy(precipitation = 6.0)).startsWith("Precipitation is possible."))
        assertTrue(summary(wet.copy(rain = 1.0), system = MeasurementSystem.IMPERIAL).contains("0.04 in"))
    }

    @Test
    fun missingIntervalStillExplainsInstantWeatherWithoutClaimingItIsDry() {
        val dry = hour(null, null).copy(weatherCode = 0, precipitation = 0.0, precipitationProbability = 0)
        assertEquals("Clear. Air temperature 20°.", summary(dry))
        assertEquals("Clear. Feels like 18°.", summary(dry.copy(apparentTemperature = 18.0)))
        assertEquals("Clear. Air temperature 20°. Precipitation data is unavailable for this interval.", summary(dry, null))
        assertFalse(summary(dry.copy(windGusts = 70.0), null).contains("Gusts may reach 70 km/h."))
        assertTrue(summary(dry.copy(uvIndex = 7.0)).startsWith("UV index 7.0."))
        assertTrue(summary(dry.copy(apparentTemperature = -2.0)).startsWith("Feels like -2°"))
        assertTrue(summary(dry.copy(visibilityMeters = 500.0)).contains("0.5 km"))
    }

    @Test
    fun displayedCurrentConditionChangesOnlyTheConditionsSummaryLabel() {
        val dry = hour(18.0, null).copy(precipitation = 0.0, precipitationProbability = 0)
        assertEquals("Cloudy. Feels like 18°.", summary(dry, displayCondition = conditionFor(3)))
        assertEquals("Cloudy. Feels like 18°. Precipitation data is unavailable for this interval.",
            summary(dry, null, displayCondition = conditionFor(3)))

        val wet = dry.copy(precipitation = 1.0, precipitationProbability = 80)
        val forecasts = listOf(wet.copy(weatherCode = 61, rain = 1.0),
            wet.copy(weatherCode = 73, snowfall = 0.7), wet.copy(weatherCode = 66), wet.copy(weatherCode = 95),
            dry.copy(windGusts = 70.0), dry.copy(visibilityMeters = 500.0),
            dry.copy(apparentTemperature = 32.0), dry.copy(uvIndex = 7.0),
            dry.copy(precipitationSpread = PrecipitationModelSpread(3, 1, 0.0, 0.3)))
        forecasts.forEach { forecast ->
            assertEquals(summary(forecast), summary(forecast, displayCondition = conditionFor(0)))
        }
    }

    @Test
    fun summaryResourcesFormatInEverySupportedLanguage() {
        val wet = hour(18.0, null).copy(rain = 0.6, precipitation = 0.6, precipitationProbability = 60)
        listOf("en", "cs", "de", "es", "fr").forEach { language ->
            val summary = summary(wet, language = language)
            assertTrue(summary, summary.contains("60%"))
            assertFalse(summary, summary.contains("%1"))
            assertTrue(summary, summary.length < 140)
        }
    }

    private fun summary(
        hour: HourlyWeather,
        precipitationHour: HourlyWeather? = hour,
        language: String = "en",
        system: MeasurementSystem = MeasurementSystem.METRIC,
        displayCondition: WeatherCondition = conditionFor(hour.weatherCode, hour.isDay),
    ): String {
        val strings = buildMap<Int, String> {
            listOf("values", "values-$language").forEach { directory ->
                listOf("strings.xml", "hourly_summary.xml").forEach { filename ->
                    val file = File(System.getProperty("user.dir"), "src/main/res/$directory/$filename")
                    if (file.exists()) {
                        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                            .getElementsByTagName("string")
                        repeat(nodes.length) { index ->
                            val node = nodes.item(index)
                            val name = node.attributes.getNamedItem("name").nodeValue
                            put(R.string::class.java.getField(name).getInt(null), node.textContent)
                        }
                    }
                }
            }
        }
        val locale = Locale.forLanguageTag(language)
        return hourlyWeatherSummary(hour, WeatherUnitFormatter(system, locale), precipitationHour, locale,
            strings::getValue, displayCondition)
    }

    private fun current(time: String) = CurrentWeather(time, 12.0, 11.0, 80, 0.0, 3, 100,
        1_015.0, 5.0, 180, 10.0, true)

    private fun hour(
        apparentTemperature: Double?,
        uvIndex: Double?,
    ) = HourlyWeather(
        time = "2026-08-30T12:00",
        temperature = 20.0,
        humidity = 50,
        precipitationProbability = 30,
        precipitation = 0.2,
        weatherCode = 1,
        pressure = 1_015.0,
        windSpeed = 10.0,
        windDirection = 225,
        isDay = true,
        apparentTemperature = apparentTemperature,
        uvIndex = uvIndex,
    )
}
