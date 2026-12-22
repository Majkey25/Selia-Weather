package cz.majkey.pocasicesko.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.CzechLocation
import cz.majkey.pocasicesko.data.TemperatureOutlookPoint
import cz.majkey.pocasicesko.data.TemperatureOutlookRange
import cz.majkey.pocasicesko.data.TemperatureSpread
import cz.majkey.pocasicesko.units.MeasurementSystem
import cz.majkey.pocasicesko.units.WeatherUnitFormatter
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TemperatureOutlookTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun retryAndHorizonSwitchKeepMissingDaysVisibleWithoutRefetching() {
        val requests = AtomicInteger()
        val start = LocalDate.of(2026, 12, 24)
        val spread = TemperatureSpread(-20.0, -8.0, -3.0, 2.0, 10.0, 51)
        compose.setContent {
            MaterialTheme {
                TemperatureOutlookSheet(
                    location = CzechLocation("Prague", "Prague", 50.0755, 14.4378),
                    month = YearMonth.from(start),
                    units = WeatherUnitFormatter(MeasurementSystem.IMPERIAL, Locale.ENGLISH),
                    loadOutlook = { _, range, month ->
                        if (requests.incrementAndGet() == 1) throw IOException("offline")
                        List(range.count) { index ->
                            val period = if (range.monthly) month.plusMonths(index.toLong()).atDay(1)
                                else start.plusDays(index.toLong())
                            TemperatureOutlookPoint(period, spread.takeUnless { index == 0 })
                        }
                    },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_unavailable)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.retry)).performClick()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_mean, "°F")).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_coverage, 13, 14))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_days, 7)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_coverage, 6, 7))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_show_values))
            .performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_period_unavailable))
            .performScrollTo().assertIsDisplayed()
        val values = context.getString(R.string.temperature_outlook_day_values,
            "26.6°", "17.6°", "35.6°", "-4.0°", "50.0°", 51)
        compose.onAllNodesWithText(values).onFirst().performScrollTo().assertIsDisplayed()
        assertEquals(2, requests.get())
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_days, 28)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_ec46_source))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_six_months)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_season_explanation))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_year)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_climate_explanation))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_days, 14)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.temperature_outlook_coverage, 13, 14))
            .performScrollTo().assertIsDisplayed()
        assertEquals(5, requests.get())
    }
}
