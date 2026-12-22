package cz.majkey.pocasicesko.data

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class WeatherModelsTest {
    @Test
    fun cloudWeatherCodeMatchesProviderBoundaries() {
        for ((cloudCover, expectedCode) in listOf(0 to 0, 19 to 0, 20 to 1, 49 to 1, 50 to 2, 79 to 2, 80 to 3, 100 to 3)) {
            assertEquals("cloudCover=$cloudCover", expectedCode, cloudWeatherCode(cloudCover))
        }
    }

    @Test
    fun precipitationSpreadRejectsIncoherentCountsAndAmounts() {
        assertEquals(0, PrecipitationModelSpread(3, 0, 0.0, 0.0).wetModelCount)
        assertEquals(32, PrecipitationModelSpread(32, 32, 0.01, 1.0).modelCount)
        listOf(
            { PrecipitationModelSpread(2, 1, 0.0, 1.0) },
            { PrecipitationModelSpread(33, 1, 0.0, 1.0) },
            { PrecipitationModelSpread(3, -1, 0.0, 1.0) },
            { PrecipitationModelSpread(3, 4, 0.0, 1.0) },
            { PrecipitationModelSpread(3, 0, 0.0, 1.0) },
            { PrecipitationModelSpread(3, 1, 0.0, 0.0) },
            { PrecipitationModelSpread(3, 1, 0.1, 1.0) },
            { PrecipitationModelSpread(3, 3, 0.0, 1.0) },
            { PrecipitationModelSpread(3, 3, -0.1, 1.0) },
            { PrecipitationModelSpread(3, 3, 1.0, 0.1) },
            { PrecipitationModelSpread(3, 3, Double.NaN, 1.0) },
            { PrecipitationModelSpread(3, 3, 0.1, Double.POSITIVE_INFINITY) },
        ).forEach { invalid -> assertThrows(IllegalArgumentException::class.java) { invalid() } }
    }

    @Test
    fun precipitationEvidencePreservesSourceCodesAndFiniteTraceAmounts() {
        listOf(51, 53, 55, 56, 57, 58, 59, 61, 66, 71, 85, 95).forEach {
            assertTrue(hasPrecipitationEvidence(it, 0.0))
        }
        assertTrue(hasPrecipitationEvidence(0, 0.03))
        assertTrue(hasPrecipitationEvidence(0, 0.0, null, 0.01))
        assertFalse(hasPrecipitationEvidence(0, 0.0, null, Double.NaN, Double.POSITIVE_INFINITY, -0.03))
        assertFalse(hasPrecipitationEvidence(45, 0.0))
        assertFalse(hasPrecipitationEvidence(-1))
    }

    @Test
    fun selectsCurrentDayInsidePastAndFutureDays() {
        val past = day("2026-08-27")
        val today = day("2026-08-28")
        val future = day("2026-08-29")
        val snapshot = snapshot(listOf(past, today, future), "2026-08-28T12:00")

        assertEquals(today, snapshot.currentDay())
    }

    @Test
    fun fallsBackToFirstDayWhenProviderOmitsCurrentDate() {
        val first = day("2026-08-29")
        val snapshot = snapshot(listOf(first), "2026-08-28T12:00")

        assertEquals(first, snapshot.currentDay())
    }

    @Test
    fun distinguishesMainlyClearFromPartlyCloudy() {
        assertEquals(WeatherConditionKey.MAINLY_CLEAR_DAY, conditionFor(1, true).key)
        assertEquals(WeatherConditionKey.MAINLY_CLEAR_NIGHT, conditionFor(1, false).key)
        assertEquals(WeatherKind.MAINLY_CLEAR, conditionFor(1, true).kind)
        assertEquals(WeatherConditionKey.PARTLY_CLOUDY, conditionFor(2, true).key)
        assertEquals(WeatherKind.PARTLY_CLOUDY, conditionFor(2, true).kind)
    }

    @Test
    fun dailyHighlightShowsSustainedEveningPrecipitationAlongsideOvercastSky() {
        val hours = List(25) { hour(it, 3) }.toMutableList()
        listOf(51, 51, 80, 61, 73, 71).forEachIndexed { index, code -> hours[18 + index] = hour(18 + index, code) }
        val summary = highlight(hours)
        assertEquals(DailyPrecipitation.DRIZZLE_RAIN_AND_SNOW, summary.precipitation)
        assertTrue(summary.mostlyOvercast)
        assertEquals(summary, highlight(hours.map { it.copy(isDay = !it.isDay) }))
    }

    @Test
    fun dailyHighlightRejectsBriefTraceAndUnconfirmedSecondaryTypes() {
        val hours = List(25) { hour(it, 3) }.toMutableList()
        hours[18] = hour(18, 51)
        hours[19] = hour(19, 51)
        hours[20] = hour(20, 71).copy(precipitation = 0.07)
        assertEquals(DailyWeatherHighlight(3), highlight(hours))
        val weak = hours.map { it.copy(precipitation = minOf(it.precipitation, 0.1)) }.toMutableList()
        weak[21] = hour(21, 51).copy(precipitation = 0.1)
        assertEquals(DailyWeatherHighlight(3), highlight(weak))
        hours[21] = hour(21, 51).copy(snowfall = 0.315)
        hours[22] = hour(22, 51).copy(snowfall = 0.245)
        assertEquals(DailyWeatherHighlight(51, mostlyOvercast = true), highlight(hours))
        hours[18] = hour(18, 61)
        hours[19] = hour(19, 84)
        hours[21] = hour(21, 61)
        hours[22] = hour(22, 3)
        assertEquals(DailyWeatherHighlight(61, mostlyOvercast = true), highlight(hours))
    }

    @Test
    fun dailyHighlightUsesTheFollowingMidnightAndDoesNotCountAnAmbiguousSlotTwice() {
        val hours = List(25) { hour(it, 3) }.toMutableList()
        hours[0] = hour(0, 95)
        hours[20] = hour(20, 51)
        hours[21] = hour(21, 51)
        hours[22] = hour(22, 71)
        hours[24] = hour(24, 71)
        assertEquals(DailyPrecipitation.DRIZZLE_AND_SNOW, highlight(hours).precipitation)
        assertTrue(highlight(hours, fallback = 95).hazardCodes.isEmpty())
        assertEquals(DailyWeatherHighlight(3), highlight(hours.take(16), fallback = 95))
        hours[0] = hour(0, 3)
        assertEquals(DailyWeatherHighlight(3), highlight(hours.take(16), fallback = 95, providerThunder = 0))
        assertEquals(listOf(95), highlight(hours, fallback = 95, providerThunder = 95).hazardCodes)
        assertEquals(DailyWeatherHighlight(51, mostlyOvercast = true), highlight(hours + hours[24].copy(
            time = "2026-12-10T00:00:00",
        )))
        hours[23] = hour(23, 66)
        assertEquals(listOf(66), highlight(hours).hazardCodes)
        assertEquals(DailyWeatherHighlight(7), highlight(hours.take(6), fallback = 7))
    }

    @Test
    fun unclassifiedAmountsCannotSelectAPrecipitationHeadline() {
        val hours = List(25) { hour(it, 3) }.mapIndexed { index, hour ->
            if (index in 6..10) hour.copy(precipitation = 0.25) else hour
        }.toMutableList()
        assertEquals(DailyWeatherHighlight(3), highlight(hours))
        hours[11] = hour(11, 51)
        hours[12] = hour(12, 51)
        assertEquals(DailyWeatherHighlight(3), highlight(hours))
    }

    @Test
    fun overcastDayWithTraceDrizzleAndUnclassifiedAmountsKeepsTheCloudIcon() {
        val hours = List(25) { index ->
            when (index) {
                0 -> hour(index, 51).copy(precipitation = 0.06, precipitationProbability = 20)
                1 -> hour(index, 51).copy(precipitation = 0.01, precipitationProbability = 21)
                in 17..24 -> hour(index, 3).copy(
                    precipitation = 0.2,
                    precipitationProbability = 25,
                    snowfall = 0.03,
                )
                else -> hour(index, 3).copy(precipitationProbability = 30)
            }
        }
        assertEquals(DailyWeatherHighlight(3), highlight(hours))
    }

    @Test
    fun persistentLightDrizzleAndTwoHeavyRainHoursBothShowPrecipitation() {
        val sky = List(25) { hour(it, 3) }
        val drizzle = sky.mapIndexed { index, hour ->
            if (index in 15..22) hour.copy(weatherCode = 51, precipitation = 0.08) else hour
        }
        assertEquals(DailyWeatherHighlight(51, mostlyOvercast = true), highlight(drizzle))
        val rain = sky.mapIndexed { index, hour ->
            if (index in 17..18) hour.copy(weatherCode = 82, precipitation = 6.0) else hour
        }
        assertEquals(DailyWeatherHighlight(82, mostlyOvercast = true), highlight(rain))
        val brief = rain.toMutableList()
        brief[17] = sky[17]
        assertEquals(DailyWeatherHighlight(3, hazardCodes = listOf(82)), highlight(brief))
        brief[18] = brief[18].copy(precipitation = 0.3)
        assertEquals(DailyWeatherHighlight(3), highlight(brief))
    }

    @Test
    fun persistentFreezingRainLeadsWhileShortStormsRemainVisibleBesideTheSky() {
        val hours = List(25) { hour(it, 0).copy(cloudCover = 0) }.toMutableList()
        hours[23] = hour(23, 95)
        assertEquals(DailyWeatherHighlight(0, hazardCodes = listOf(95)), highlight(hours))
        for (index in 1..5) hours[index] = hour(index, 66)
        for (index in 6..7) hours[index] = hour(index, 61)
        val summary = highlight(hours)
        assertEquals(66, summary.weatherCode)
        assertEquals(listOf(66, 95), summary.hazardCodes)
    }

    @Test
    fun commonClearHoursAreGroupedAndBriefFogDoesNotDescribeTheWholeDay() {
        val codes = List(7) { 0 } + List(6) { 1 } + List(3) { 2 } + List(8) { 3 }
        val hours = codes.mapIndexed { index, code -> hour(index, code).copy(cloudCover = null) }
        assertEquals(DailyWeatherHighlight(1), highlight(hours))
        val fog = (List(9) { 45 } + List(8) { 0 } + List(7) { 1 })
            .mapIndexed { index, code -> hour(index, code).copy(cloudCover = null) }
        assertEquals(DailyWeatherHighlight(0), highlight(fog))
    }

    private fun highlight(hours: List<HourlyWeather>, fallback: Int = 3, providerThunder: Int? = null) = dailyWeatherHighlight(
        LocalDate.parse("2026-12-09"),
        hours.groupBy { LocalDateTime.parse(it.time) },
        fallback,
        providerThunder,
    )

    private fun hour(index: Int, code: Int) = HourlyWeather(
        time = LocalDateTime.parse("2026-12-09T00:00").plusHours(index.toLong()).toString(),
        temperature = 1.0,
        humidity = 95,
        precipitationProbability = 100,
        precipitation = if (code >= 51) 0.2 else 0.0,
        weatherCode = code,
        pressure = 1_010.0,
        windSpeed = 10.0,
        windDirection = 270,
        isDay = index in 8..15,
        cloudCover = 100,
    )

    private fun snapshot(days: List<DailyWeather>, currentTime: String) = WeatherSnapshot(
        timezone = "Europe/Prague",
        current = CurrentWeather(
            time = currentTime,
            temperature = 20.0,
            feelsLike = 20.0,
            humidity = 50,
            precipitation = 0.0,
            weatherCode = 0,
            cloudCover = 0,
            pressure = 1_015.0,
            windSpeed = 5.0,
            windDirection = 0,
            windGusts = 8.0,
            isDay = true,
        ),
        hourly = emptyList(),
        daily = days,
        updatedAtEpochMillis = 0L,
    )

    private fun day(date: String) = DailyWeather(
        date = date,
        weatherCode = 0,
        temperatureMax = 22.0,
        temperatureMin = 12.0,
        sunrise = "${date}T06:00",
        sunset = "${date}T20:00",
        precipitationSum = 0.0,
        precipitationProbability = 0,
        windSpeedMax = 10.0,
    )
}
