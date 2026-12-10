package cz.majkey.pocasicesko.ui

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.CzechLocation
import cz.majkey.pocasicesko.data.NativeRadarFrame
import cz.majkey.pocasicesko.data.NativeRadarMode
import cz.majkey.pocasicesko.data.NativeRadarSource
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.maplibre.android.maps.MapView

class NativeRadarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun nativeMapLoadsForecastAndObservedPlaybackWithoutAWebView() {
        val context = compose.activity
        val appearance = mutableStateOf(AppearanceConfig(mode = AppearanceMode.LIGHT))
        compose.setContent { WeatherTheme(config = appearance.value) {
            MapHubScreen(CzechLocation("Prague", "", 50.0755, 14.4378, "CZ"), PaddingValues(), true,
                "Europe/Prague", {})
        } }
        compose.waitUntil(60_000) {
            compose.onAllNodesWithTag("radar-timeline").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("radar-play").assertIsDisplayed().assertIsEnabled()
        val past = compose.onNodeWithText(context.getString(R.string.native_radar_observed))
        val forecast = compose.onNodeWithText(context.getString(R.string.native_radar_forecast))
        assertTrue(past.fetchSemanticsNode().boundsInRoot.center.x < forecast.fetchSemanticsNode().boundsInRoot.center.x)
        compose.runOnIdle {
            assertTrue(descendants(context.window.decorView).any { it is MapView })
            assertFalse(descendants(context.window.decorView).any { it is WebView })
        }
        fun shownTime(): String = compose.onNodeWithTag("radar-frame-time").fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString { it.text }
        compose.waitUntil(60_000) { shownTime().contains("·") }
        val first = shownTime()
        compose.onNodeWithText(context.getString(R.string.native_radar_forecast)).performClick()
        assertTrue("Selecting the active mode must keep its frame", shownTime() == first)
        compose.onNodeWithTag("radar-play").performClick()
        compose.waitUntil(60_000) { shownTime() != first && !shownTime().contains("…") }
        compose.onNodeWithTag("radar-play").performClick()
        assertNotEquals(first, shownTime())
        val timeline = compose.onNodeWithTag("radar-timeline")
        val last = timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive
        val beforeTail = shownTime()
        timeline.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(last)) }
        val selectedTime = timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        compose.waitUntil(60_000) { shownTime() != beforeTail && shownTime() == selectedTime }
        assertEquals(listOf(context.getString(R.string.native_radar_select_time)),
            timeline.fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
        // The live provider can switch between regional coverage and the global fallback.
        compose.onNode(hasText("GDPS · mm / 1 h") or hasText("ICON-EU · mm / 1 h") or
            hasText("GDPS · mm / 6 h") or hasText("ICON · mm / 6 h")).assertIsDisplayed()
        compose.runOnIdle { appearance.value = AppearanceConfig(mode = AppearanceMode.DARK) }
        compose.waitUntil(60_000) { shownTime().contains("·") }
        compose.onNodeWithTag("radar-play").assertIsEnabled()
        compose.onNodeWithText(context.getString(R.string.native_radar_observed)).performClick()
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("radar-timeline").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(60_000) { shownTime().contains("·") }
        val observed = shownTime()
        compose.onNodeWithTag("radar-play").performClick()
        compose.waitUntil(60_000) { shownTime() != observed && !shownTime().contains("…") }
        compose.onNodeWithTag("radar-play").performClick()
        compose.waitForIdle()
    }

    @Test fun compactMapKeepsPlaybackAndTimelineReachableWithLargeText() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                WeatherTheme(config = AppearanceConfig()) {
                    Box(Modifier.height(360.dp)) {
                        NativeRadarScreen(CzechLocation("Prague", "", 50.0755, 14.4378, "CZ"), topInsetDp = 64)
                    }
                }
            }
        }
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("radar-timeline").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("radar-play").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("radar-timeline").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("radar-range-end").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("radar-range-start").assertIsDisplayed()
        val start = compose.onNodeWithTag("radar-range-start").fetchSemanticsNode().boundsInRoot
        val end = compose.onNodeWithTag("radar-range-end").fetchSemanticsNode().boundsInRoot
        assertTrue("Timeline endpoints must not overlap: $start / $end", start.width > 0 && end.width > 0 && start.right < end.left)
    }

    @Test fun accessibilityCanStepBothWaysWithExactlyTwoFrames() {
        val selected = mutableStateOf(0)
        val smoothed = mutableStateOf(false)
        val start = Instant.parse("2026-12-10T12:00:00Z")
        val frames = listOf(start, start.plusSeconds(21_600)).map {
            NativeRadarFrame(it, start.minusSeconds(21_600), NativeRadarSource.GDPS)
        }
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) {
                RadarPlaybackPanel(NativeRadarMode.FORECAST, RadarForecastRange.SIX_HOURS, 60, false,
                    frames, selected.value, frames[selected.value].validTime, NativeRadarSource.GDPS_CLOUDS, ZoneOffset.UTC,
                    playing = false, ready = true, loading = false, failed = false,
                    onPlayPause = {}, onSeek = { selected.value = it }, onMode = {}, onRange = {},
                    onSpeed = {}, onClouds = {}, onRetry = {}, onShowKey = {}, smoothed = smoothed.value)
            }
        }
        val timeline = compose.onNodeWithTag("radar-timeline")
        timeline.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0.05f)) }
        assertTrue(timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription].contains("18:00"))
        timeline.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0.95f)) }
        assertTrue(timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription].contains("12:00"))
        val timelineBounds = timeline.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { smoothed.value = true }
        assertEquals(timelineBounds, timeline.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun rangeSpeedAndCloudLayerCanBeChangedWithLargeText() {
        val context = compose.activity
        val range = mutableStateOf(RadarForecastRange.DAY)
        val speed = mutableStateOf(180)
        val clouds = mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                WeatherTheme(config = AppearanceConfig()) {
                    RadarPlaybackPanel(NativeRadarMode.FORECAST, range.value, speed.value, clouds.value,
                        emptyList(), 0, null, null, ZoneOffset.UTC, playing = false, ready = true,
                        loading = false, failed = false, onPlayPause = {}, onSeek = {}, onMode = {},
                        onRange = { range.value = it }, onSpeed = { speed.value = it },
                        onClouds = { clouds.value = it }, onRetry = {}, onShowKey = {})
                }
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_window_hours_a11y, 6))
            .assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_speed)).assertIsDisplayed().performClick()
        compose.onNodeWithText(context.getString(R.string.native_radar_speed_minutes, 10)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_clouds)).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(RadarForecastRange.SIX_HOURS, range.value)
            assertEquals(10, speed.value)
            assertTrue(clouds.value)
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
