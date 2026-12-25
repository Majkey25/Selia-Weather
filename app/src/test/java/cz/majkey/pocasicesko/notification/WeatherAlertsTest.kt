package cz.majkey.pocasicesko.notification

import cz.majkey.pocasicesko.data.CurrentWeather
import cz.majkey.pocasicesko.data.HourlyWeather
import cz.majkey.pocasicesko.data.PrecipitationModelSpread
import cz.majkey.pocasicesko.data.WeatherSnapshot
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherAlertsTest {
    private val now = Instant.parse("2026-09-22T08:30:00Z").toEpochMilli()
    private val allEnabled = WeatherAlertSettings(
        coldEnabled = true,
        dropEnabled = true,
        heatEnabled = true,
        windEnabled = true,
        uvEnabled = true,
    )

    @Test
    fun defaultRainAdviceWaitsUntilAboutAnHourBeforeRain() {
        val later = hour("2026-09-22T14:00").copy(precipitation = 1.0)
        assertTrue(forecastAlerts(WeatherAlertSettings(), snapshot(listOf(later)), now).isEmpty())
        val soon = later.copy(time = "2026-09-22T12:00")
        assertEquals(WeatherAlertCategory.RAIN,
            forecastAlerts(WeatherAlertSettings(), snapshot(listOf(soon)), now).single().category)
    }

    @Test
    fun oneWetModelAloneDoesNotTriggerAnUmbrellaNotification() {
        val weak = hour().copy(precipitationSpread = PrecipitationModelSpread(9, 1, 0.0, 0.2))
        assertTrue(forecastAlerts(WeatherAlertSettings(), snapshot(listOf(weak)), now).isEmpty())
    }

    @Test
    fun schedulesRainCheckAtChosenLeadTimeAndUsesConfiguredProbability() {
        val later = hour("2026-09-22T14:00").copy(precipitationProbability = 50)
        assertEquals(Instant.parse("2026-09-22T10:00:00Z").toEpochMilli(),
            nextRainAlertTime(WeatherAlertSettings(), snapshot(listOf(later)), now))
        assertEquals(null, nextRainAlertTime(WeatherAlertSettings(rainProbabilityPercent = 60), snapshot(listOf(later)), now))
        assertEquals(null, nextRainAlertTime(WeatherAlertSettings(rainEnabled = false), snapshot(listOf(later)), now))
        assertEquals(WeatherAlertCategory.RAIN, forecastAlerts(WeatherAlertSettings(), snapshot(listOf(later)),
            Instant.parse("2026-09-22T10:00:00Z").toEpochMilli()).single().category)
        assertTrue(forecastAlerts(WeatherAlertSettings(rainProbabilityPercent = 60), snapshot(listOf(later)),
            Instant.parse("2026-09-22T10:00:00Z").toEpochMilli()).isEmpty())
    }

    @Test
    fun defaultsEnableOnlyRainAndOfficialWarningsAndBoundThresholds() {
        val settings = WeatherAlertSettings()
        assertEquals(setOf(WeatherAlertCategory.RAIN, WeatherAlertCategory.OFFICIAL),
            WeatherAlertCategory.entries.filter(settings::isEnabled).toSet())
        assertTrue(settings.anyEnabled)
        assertFalse(settings.copy(rainEnabled = false, officialWarningsEnabled = false).anyEnabled)
        val normalized = settings.copy(coldCelsius = Double.NaN, heatCelsius = 500.0,
            dropCelsius = -1.0, windKmh = Double.POSITIVE_INFINITY, uvIndex = -5.0,
            lookAheadHours = 99).normalized()
        assertEquals(settings.coldCelsius, normalized.coldCelsius, 0.0)
        assertEquals(45.0, normalized.heatCelsius, 0.0)
        assertEquals(3.0, normalized.dropCelsius, 0.0)
        assertEquals(settings.windKmh, normalized.windKmh, 0.0)
        assertEquals(3.0, normalized.uvIndex, 0.0)
        assertEquals(12, normalized.lookAheadHours)
    }

    @Test
    fun rainUsesFutureAccumulationAndModelAgreementWithoutInventedProbability() {
        val wet = hour("2026-09-22T12:00").copy(
            precipitationSpread = PrecipitationModelSpread(5, 3, 0.0, 0.2),
        )
        val decision = forecastAlerts(WeatherAlertSettings(), snapshot(listOf(wet)), now).single()
        assertEquals(WeatherAlertCategory.RAIN, decision.category)
        assertEquals(Instant.parse("2026-09-22T09:00:00Z").toEpochMilli(), decision.validAtEpochMillis)
        assertEquals(null, decision.value)
        assertTrue(forecastAlerts(WeatherAlertSettings(), snapshot(listOf(
            wet.copy(time = "2026-09-22T11:00"),
            wet.copy(time = "2026-09-22T10:00"),
        )), now).isEmpty())
    }

    @Test
    fun traceRainNeedsUmbrellaButDryAndMissingDataDoNot() {
        listOf(hour().copy(precipitation = 0.03),
            hour().copy(precipitationProbability = 40),
            hour().copy(precipitationProbability = null, precipitation = 0.03)).forEach { wet ->
            assertEquals(WeatherAlertCategory.RAIN,
                forecastAlerts(WeatherAlertSettings(), snapshot(listOf(wet)), now).single().category)
        }
        assertTrue(forecastAlerts(WeatherAlertSettings(), snapshot(listOf(
            hour().copy(precipitationProbability = null))), now).isEmpty())
        assertTrue(forecastAlerts(allEnabled, snapshot(listOf(hour().copy(
            temperature = Double.NaN, windSpeed = Double.NaN, precipitation = Double.NaN,
            precipitationProbability = -1, weatherCode = -1,
        ))), now).isEmpty())
    }

    @Test
    fun codeOnlyRainUsesTheStartOfItsIntervalAndWaitsForTheConfiguredLead() {
        val settings = WeatherAlertSettings()
        val notifyAt = Instant.parse("2026-09-22T09:00:00Z").toEpochMilli()
        val validAt = Instant.parse("2026-09-22T10:00:00Z").toEpochMilli()
        for (probability in listOf(0, null)) {
            val forecast = snapshot(listOf(hour("2026-09-22T13:00").copy(weatherCode = 51, precipitationProbability = probability)))
            assertTrue(forecastAlerts(settings, forecast, now).isEmpty())
            assertEquals(notifyAt, nextRainAlertTime(settings, forecast, now))
            assertTrue(forecastAlerts(settings, forecast, notifyAt - 1).isEmpty())
            assertEquals(ForecastAlert(WeatherAlertCategory.RAIN, validAt, precipitationHour = forecast.hourly.single()),
                forecastAlerts(settings, forecast, notifyAt).single())
            assertEquals(validAt, forecastAlerts(settings, forecast, validAt).single().validAtEpochMillis)
            assertTrue(forecastAlerts(settings, forecast, validAt + 1).isEmpty())
        }
    }

    @Test
    fun rainAmountAndCodeForOneHourNeverScheduleASecondAlertWhenItEnds() {
        val settings = WeatherAlertSettings()
        val wet = hour().copy(precipitation = 0.2, weatherCode = 51)
        val forecast = snapshot(listOf(wet))
        assertEquals(Instant.parse("2026-09-22T09:00:00Z").toEpochMilli(),
            forecastAlerts(settings, forecast, now).single().validAtEpochMillis)
        assertEquals(null, nextRainAlertTime(settings, forecast, now))
        val duringInterval = Instant.parse("2026-09-22T09:30:00Z").toEpochMilli()
        assertTrue(forecastAlerts(settings, forecast, duringInterval).isEmpty())
        assertTrue(forecastAlerts(settings, snapshot(listOf(wet.copy(weatherCode = 0))), duringInterval).isEmpty())
        assertEquals(Instant.parse("2026-09-22T10:00:00Z").toEpochMilli(),
            nextRainAlertTime(settings, snapshot(listOf(wet.copy(time = "2026-09-22T14:00"))), now))
    }

    @Test
    fun rainAndColdTrackOnlyTheFirstContinuousPeriod() {
        val wet = hour().copy(precipitation = 1.0, temperature = 2.0)
        val clear = hour("2026-09-22T14:00")
        val hours = listOf(wet, wet.copy(time = "2026-09-22T13:00"), clear, wet.copy(time = "2026-09-22T15:00"))
        val decisions = forecastAlerts(WeatherAlertSettings(coldEnabled = true), snapshot(hours), now)
        val rain = decisions.single { it.category == WeatherAlertCategory.RAIN }
        val cold = decisions.single { it.category == WeatherAlertCategory.COLD }
        assertEquals(Instant.parse("2026-09-22T10:00:00Z").toEpochMilli(), rain.lastValidAtEpochMillis)
        assertEquals(Instant.parse("2026-09-22T11:00:00Z").toEpochMilli(), cold.lastValidAtEpochMillis)
    }

    @Test
    fun rejectsStaleFutureFetchedAndInvalidClockSnapshots() {
        val wet = listOf(hour().copy(precipitation = 1.0))
        assertTrue(forecastAlerts(allEnabled, snapshot(wet).copy(
            updatedAtEpochMillis = now - 7 * 60 * 60 * 1_000L), now).isEmpty())
        assertTrue(forecastAlerts(allEnabled, snapshot(wet).copy(updatedAtEpochMillis = now + 1), now).isEmpty())
        assertTrue(forecastAlerts(allEnabled, snapshot(wet).copy(timezone = "missing", utcOffsetSeconds = null), now).isEmpty())
        assertTrue(forecastAlerts(allEnabled, snapshot(listOf(hour("bad"))), now).isEmpty())
    }

    @Test
    fun usesOffsetFallbackWhenTimezoneIsUnavailableAndOnlyConfiguredFutureHorizon() {
        val settings = WeatherAlertSettings(heatEnabled = true, lookAheadHours = 2)
        val hot = hour("2026-09-22T12:00").copy(temperature = 34.0)
        val fallback = snapshot(listOf(hot)).copy(timezone = "missing")
        assertEquals(WeatherAlertCategory.HEAT,
            forecastAlerts(settings, fallback, now).single().category)
        assertTrue(forecastAlerts(settings, fallback.copy(utcOffsetSeconds = 0), now).isEmpty())
        assertTrue(forecastAlerts(settings, snapshot(listOf(hot.copy(time = "2026-09-22T10:00"))), now).isEmpty())
    }

    @Test
    fun providerOffsetKeepsForecastHoursUnambiguousAcrossFallDst() {
        val beforeTransition = Instant.parse("2026-10-24T23:30:00Z").toEpochMilli()
        val settings = WeatherAlertSettings(heatEnabled = true)
        val forecast = snapshot(listOf(
            hour("2026-10-25T02:00").copy(temperature = 33.0),
            hour("2026-10-25T03:00").copy(temperature = 34.0),
        )).copy(updatedAtEpochMillis = beforeTransition)

        val alert = forecastAlerts(settings, forecast, beforeTransition).single()
        assertEquals(WeatherAlertCategory.HEAT, alert.category)
        assertEquals(Instant.parse("2026-10-25T00:00:00Z").toEpochMilli(), alert.validAtEpochMillis)
        assertEquals(33.0, alert.value!!, 0.0)
        assertEquals(Instant.parse("2026-10-25T01:00:00Z").toEpochMilli(),
            forecastAlerts(settings, forecast.copy(hourly = forecast.hourly.drop(1)), beforeTransition).single().validAtEpochMillis)
        val legacy = forecast.copy(utcOffsetSeconds = null)
        assertEquals(Instant.parse("2026-10-25T02:00:00Z").toEpochMilli(),
            forecastAlerts(settings, legacy, beforeTransition).single().validAtEpochMillis)
        assertTrue(forecastAlerts(settings, legacy.copy(hourly = legacy.hourly.take(1)), beforeTransition).isEmpty())
    }

    @Test
    fun rainScheduleUsesTheProviderOffsetAcrossFallDst() {
        val beforeTransition = Instant.parse("2026-10-24T23:30:00Z").toEpochMilli()
        val notifyAt = Instant.parse("2026-10-25T00:00:00Z").toEpochMilli()
        val settings = WeatherAlertSettings()
        val forecast = snapshot(listOf(hour("2026-10-25T04:00").copy(precipitation = 0.2)))
            .copy(updatedAtEpochMillis = beforeTransition)
        assertEquals(notifyAt, nextRainAlertTime(settings, forecast, beforeTransition))
        assertTrue(forecastAlerts(settings, forecast, notifyAt - 1).isEmpty())
        assertEquals(Instant.parse("2026-10-25T01:00:00Z").toEpochMilli(),
            forecastAlerts(settings, forecast, notifyAt).single().validAtEpochMillis)
    }

    @Test
    fun repeatedAutumnHourCannotTriggerAdviceBasedOnRowOrder() {
        val due = Instant.parse("2026-10-24T22:00:00Z").toEpochMilli()
        val wet = hour("2026-10-25T02:00").copy(precipitation = 1.0, windGusts = 75.0)
        val dry = hour("2026-10-25T02:00:00")
        for (rows in listOf(listOf(wet, dry), listOf(dry, wet))) {
            val forecast = snapshot(rows).copy(updatedAtEpochMillis = due - 1)
            assertEquals(emptyList<ForecastAlert>(), forecastAlerts(allEnabled, forecast, due))
            assertEquals(null, nextRainAlertTime(allEnabled, forecast, due - 1))
        }
    }

    @Test
    fun rainAlarmSkipsRepeatedIntervalBoundariesButKeepsTheNextUnambiguousHour() {
        val fetched = Instant.parse("2026-10-24T21:30:00Z").toEpochMilli()
        val forecast = snapshot(listOf(
            hour("2026-10-25T02:00"),
            hour("2026-10-25T02:00:00").copy(precipitation = 1.0),
            hour("2026-10-25T03:00").copy(precipitation = 1.0, windSpeed = 60.0),
            hour("2026-10-25T04:00").copy(precipitation = 1.0),
        )).copy(updatedAtEpochMillis = fetched)
        for ((offset, trigger) in listOf(7200 to "2026-10-25T00:00:00Z", null to "2026-10-25T01:00:00Z")) {
            val data = forecast.copy(utcOffsetSeconds = offset)
            val notifyAt = Instant.parse(trigger).toEpochMilli()
            val validAt = Instant.parse(trigger).plusSeconds(3600).toEpochMilli()
            val wind = ForecastAlert(WeatherAlertCategory.WIND, validAt, 60.0)
            assertEquals(notifyAt, nextRainAlertTime(allEnabled, data, fetched))
            assertEquals(listOf(wind), forecastAlerts(allEnabled, data, notifyAt - 1))
            assertEquals(listOf(wind, ForecastAlert(WeatherAlertCategory.RAIN, validAt, precipitationHour = data.hourly.last())),
                forecastAlerts(allEnabled, data, notifyAt))
        }
    }

    @Test
    fun gustsStartOneHourBeforeTheirTimestampButSustainedWindDoesNot() {
        val settings = WeatherAlertSettings(windEnabled = true, lookAheadHours = 1)
        val start = hour("2026-09-22T11:00")
        val end = hour("2026-09-22T12:00")
        val gust = end.copy(windGusts = 85.0)
        val expected = Instant.parse("2026-09-22T09:00:00Z").toEpochMilli()
        val alert = forecastAlerts(settings, snapshot(listOf(start.copy(windSpeed = 70.0), gust)), now).single()
        assertEquals(expected, alert.validAtEpochMillis)
        assertEquals(85.0, requireNotNull(alert.value), 0.0)
        assertEquals(expected, forecastAlerts(settings, snapshot(listOf(start, gust)), now).single().validAtEpochMillis)
        assertTrue(forecastAlerts(settings, snapshot(listOf(start, end.copy(windSpeed = 85.0))), now).isEmpty())
        assertTrue(forecastAlerts(settings, snapshot(listOf(start.copy(windGusts = 85.0), end)), now).isEmpty())
        assertTrue(forecastAlerts(settings, snapshot(listOf(start, start, gust)), now).isEmpty())
    }

    @Test
    fun independentCategoriesUseRealValuesAndThresholds() {
        val hours = listOf(
            hour("2026-09-22T11:00").copy(temperature = 32.0, uvIndex = 8.0),
            hour("2026-09-22T12:00").copy(temperature = 3.0, windGusts = 65.0),
        )
        val decisions = forecastAlerts(allEnabled, snapshot(hours), now)
        assertEquals(setOf(WeatherAlertCategory.COLD, WeatherAlertCategory.DROP, WeatherAlertCategory.HEAT,
            WeatherAlertCategory.WIND, WeatherAlertCategory.UV), decisions.map { it.category }.toSet())
        assertEquals(29.0, decisions.single { it.category == WeatherAlertCategory.DROP }.value!!, 0.0)
        assertEquals(65.0, decisions.single { it.category == WeatherAlertCategory.WIND }.value!!, 0.0)
        assertTrue(forecastAlerts(WeatherAlertSettings(), snapshot(hours), now).isEmpty())
    }

    @Test
    fun temperatureDropNeedsTwoFutureTemperaturesWithinSixHours() {
        val settings = WeatherAlertSettings(dropEnabled = true, lookAheadHours = 12)
        val cold = hour("2026-09-22T12:00").copy(temperature = 5.0)
        val hot = hour("2026-09-22T11:00").copy(temperature = 25.0)
        assertTrue(forecastAlerts(settings, snapshot(listOf(cold)), now).isEmpty())
        assertTrue(forecastAlerts(settings, snapshot(listOf(hot, cold.copy(time = "2026-09-22T18:00"))), now).isEmpty())
        assertEquals(WeatherAlertCategory.DROP,
            forecastAlerts(settings, snapshot(listOf(cold, hot)), now).single().category)
    }

    @Test
    fun dedupSuppressesSameEventAndCooldownEvenWhenLocationOrForecastChanges() {
        assertTrue(shouldPostWeatherAlert(null, 0, "50.1,14.4|123", now))
        assertFalse(shouldPostWeatherAlert("50.1,14.4|123", now - 9 * 60 * 60 * 1_000L,
            "50.1,14.4|123", now))
        assertFalse(shouldPostWeatherAlert("50.1,14.4|123", now - 60 * 60 * 1_000L,
            "50.2,14.5|456", now))
        assertTrue(shouldPostWeatherAlert("50.1,14.4|123", now - 7 * 60 * 60 * 1_000L,
            "50.2,14.5|456", now))
        assertTrue(shouldPostWeatherAlert("50.1,14.4|123", now + 1, "50.2,14.5|456", now))
    }

    @Test
    fun temperatureDropUnitConversionDoesNotAddFreezingOffset() {
        assertEquals("8°C", temperatureDropText(8.0, cz.majkey.pocasicesko.units.MeasurementSystem.METRIC))
        assertEquals("14°F", temperatureDropText(8.0, cz.majkey.pocasicesko.units.MeasurementSystem.IMPERIAL))
    }

    @Test
    fun rainWindowUsesIntervalStartAtShortLookAheadWithoutExtendingTemperatureHorizon() {
        val settings = WeatherAlertSettings(lookAheadHours = 1, heatEnabled = true)
        val wet = hour("2026-09-22T12:00").copy(precipitation = 1.0, temperature = 34.0)
        assertEquals(listOf(WeatherAlertCategory.RAIN),
            forecastAlerts(settings, snapshot(listOf(wet)), now).map { it.category })
    }

    private fun hour(time: String = "2026-09-22T12:00") = HourlyWeather(
        time = time, temperature = 20.0, humidity = 50, precipitationProbability = 0,
        precipitation = 0.0, weatherCode = 0, pressure = 1013.0, windSpeed = 10.0,
        windDirection = 180, isDay = true,
    )

    private fun snapshot(hourly: List<HourlyWeather>) = WeatherSnapshot(
        timezone = "Europe/Prague", utcOffsetSeconds = 7200,
        current = CurrentWeather("2026-09-22T10:30", 20.0, 20.0, 50, 0.0, 0, 0,
            1013.0, 10.0, 180, 20.0, true),
        hourly = hourly, daily = emptyList(), updatedAtEpochMillis = now,
    )
}
