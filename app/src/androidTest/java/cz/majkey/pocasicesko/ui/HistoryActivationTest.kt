package cz.majkey.pocasicesko.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.CurrentWeather
import cz.majkey.pocasicesko.data.CzechLocation
import cz.majkey.pocasicesko.data.HistoricalDay
import cz.majkey.pocasicesko.data.HistoryArchive
import cz.majkey.pocasicesko.data.WeatherSnapshot
import cz.majkey.pocasicesko.units.MeasurementSystem
import cz.majkey.pocasicesko.units.WeatherUnitFormatter
import java.time.LocalDate
import java.util.Locale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HistoryActivationTest {
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val location = CzechLocation("Prague", "", 50.0755, 14.4378, "CZ")
    private val screen = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle get() = registry
    }
    private var loads = 0

    private fun open(detail: WeatherDetail) {
        val current = CurrentWeather("2026-09-24T12:00", 20.0, 20.0, 60, 0.0, 0, 0, 1010.0, 8.0, 90, 12.0, true)
        val snapshot = WeatherSnapshot("Europe/Prague", current, emptyList(), emptyList(), 0)
        compose.runOnUiThread { screen.registry.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            WeatherTheme {
                CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                    WeatherDetailSheet(snapshot, location, WeatherUnitFormatter(MeasurementSystem.METRIC, Locale.ENGLISH),
                        loadHistory = {
                            loads++
                            HistoryArchive(location, listOf(HistoricalDay(LocalDate.of(2026, 9, 22),
                                18.0, 21.0, 10.0, loads.toDouble(), 60.0, 2.0, 14.0)), "test", loads.toLong())
                        }, detail = detail, onDismiss = {})
                }
            }
        }
    }

    private fun leaveAndReturn() {
        compose.runOnUiThread { screen.registry.currentState = Lifecycle.State.CREATED }
        compose.runOnIdle { assertEquals(1, loads) }
        compose.runOnUiThread { screen.registry.currentState = Lifecycle.State.RESUMED }
        compose.waitUntil(5_000) { loads == 2 }
    }

    @Test
    fun returningToHistoryRevalidatesTheArchiveAndOffersNoAiForm() {
        open(WeatherDetail.HISTORY)
        compose.onNodeWithText("1.0 mm").assertExists()
        compose.onNodeWithText(context.getString(R.string.history_question)).assertDoesNotExist()
        leaveAndReturn()
        compose.onNodeWithText("2.0 mm").assertExists()
    }

    @Test
    fun returningToAiKeepsTheQuestion() {
        open(WeatherDetail.ASK_AI)
        val question = compose.onNodeWithText(context.getString(R.string.history_question))
        question.performScrollTo().performTextInput("Rain last month?")
        leaveAndReturn()
        question.assertTextContains("Rain last month?")
        compose.onNodeWithText("2.0 mm").assertDoesNotExist()
    }
}
