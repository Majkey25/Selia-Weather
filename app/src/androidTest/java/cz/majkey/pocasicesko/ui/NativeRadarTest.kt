package cz.majkey.pocasicesko.ui

import android.graphics.Bitmap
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
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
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
import cz.majkey.pocasicesko.data.NativeRadarData
import cz.majkey.pocasicesko.data.NativeRadarFrame
import cz.majkey.pocasicesko.data.NativeRadarMode
import cz.majkey.pocasicesko.data.NativeRadarSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.maplibre.android.maps.MapView

class NativeRadarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun dayPlaybackContinuesPastAnUnavailableImageAndCanSeekToItAfterRecovery() {
        val now = Instant.now()
        val run = Instant.ofEpochSecond(now.epochSecond / 43_200 * 43_200)
        val start = now.truncatedTo(ChronoUnit.HOURS).plusSeconds(3600)
        val missing = start.plusSeconds(7200)
        val source = NativeRadarSource.GDPS_HOURLY
        val times = (1..72).joinToString(",") { run.plusSeconds(it * 3600L).toString() }
        val metadata = """
            <WMS_Capabilities xmlns="http://www.opengis.net/wms" version="1.3.0">
              <Capability><Layer>
                <BoundingBox CRS="EPSG:4326" minx="-90" miny="-180" maxx="90" maxy="180"/>
                <Layer><Name>${source.layer}</Name><Title>GDPS - Precipitation - 1-hour accumulation [mm]</Title>
                  <Style><Name>${source.style}</Name></Style>
                  <Dimension name="time" units="ISO8601" nearestValue="0">$times</Dimension>
                  <Dimension name="reference_time" units="ISO8601" default="$run">$run/$run/PT12H</Dimension>
                </Layer>
              </Layer></Capability>
            </WMS_Capabilities>
        """.trimIndent().encodeToByteArray()
        fun png(size: Int) = ByteArrayOutputStream().use { output ->
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.BLUE)
                compress(Bitmap.CompressFormat.PNG, 100, output)
            }
            output.toByteArray()
        }
        val probe = png(1)
        val image = png(16)
        val available = AtomicBoolean(false)
        val provider = NativeRadarData { url, _ ->
            val query = URLDecoder.decode(url, "UTF-8")
            when {
                "request=GetCapabilities" in query -> metadata
                "width=1&height=1&" in query -> probe
                "time=$missing&" in query && !available.get() -> throw IOException("Test image unavailable.")
                else -> image
            }
        }
        val context = compose.activity
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) {
                NativeRadarScreen(CzechLocation("Berlin", "", 52.52, 13.405, "DE"), provider = provider)
            }
        }
        fun shownTime() = compose.onNodeWithTag("radar-frame-time").fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString { it.text }
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_window_hours_a11y, 24)).performClick()
        val timeline = compose.onNodeWithTag("radar-timeline")
        compose.waitUntil(20_000) {
            val slider = compose.onAllNodesWithTag("radar-timeline").fetchSemanticsNodes().singleOrNull()
            slider?.config?.get(SemanticsProperties.ProgressBarRangeInfo)?.range?.endInclusive == 24f &&
                shownTime().contains("·")
        }
        compose.onNodeWithTag("radar-play").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(context.getString(R.string.native_radar_pause))
                .fetchSemanticsNodes().isNotEmpty() &&
                timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current > 2f
        }
        compose.onNodeWithText(context.getString(R.string.native_radar_some_frames_missing)).assertIsDisplayed()
        compose.onNodeWithTag("radar-play").performClick()
        available.set(true)
        timeline.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(2f)) }
        val recovered = timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        compose.waitUntil(10_000) { shownTime() == recovered }
    }

    @Test fun czechRadarSwitchesBetweenMeasuredFramesAndTheOneHourNowcast() {
        val context = compose.activity
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) {
                MapHubScreen(CzechLocation("Prague", "", 50.0755, 14.4378, "CZ"), PaddingValues(), true,
                    "Europe/Prague", {})
            }
        }
        fun hasLabel(label: String) = compose.onAllNodes(hasText(label, substring = true))
            .fetchSemanticsNodes().isNotEmpty()
        fun shownTime() = compose.onNodeWithTag("radar-frame-time").fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString { it.text }
        compose.onNodeWithText(context.getString(R.string.native_radar_observed)).performClick()
        val observed = context.getString(R.string.native_radar_chmi_measured_step)
        compose.waitUntil(30_000) { hasLabel(observed) && shownTime().contains("·") }
        val lastMeasured = shownTime()
        compose.onNodeWithTag("radar-play").performClick()
        compose.waitUntil(20_000) { shownTime() != lastMeasured && hasLabel(observed) }
        compose.onNodeWithTag("radar-play").performClick()
        compose.onNodeWithText(context.getString(R.string.native_radar_forecast)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_chmi_nowcast_a11y)).performClick()
        val prediction = context.getString(R.string.native_radar_chmi_forecast_step)
        compose.waitUntil(30_000) { hasLabel(prediction) && shownTime().contains("·") }
        val firstPrediction = shownTime()
        val timeline = compose.onNodeWithTag("radar-timeline")
        val progress = timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertTrue(progress.range.endInclusive in 3f..5f)
        timeline.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(progress.range.endInclusive)) }
        compose.waitUntil(20_000) { shownTime() != firstPrediction && hasLabel(prediction) }
    }

    @Test fun czechForecastRangesLoadAndPlayRealSourceTimes() {
        val context = compose.activity
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) {
                NativeRadarScreen(CzechLocation("Prague", "", 50.0755, 14.4378, "CZ"))
            }
        }
        val timeline = compose.onNodeWithTag("radar-timeline")
        val play = compose.onNodeWithTag("radar-play")
        fun shownTime() = compose.onNodeWithTag("radar-frame-time").fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString { it.text }
        fun progress() = compose.onAllNodesWithTag("radar-timeline").fetchSemanticsNodes()
            .singleOrNull()?.config?.get(SemanticsProperties.ProgressBarRangeInfo)
        fun verifyRange(label: String, minimumSteps: Int, maximumSteps: Int) {
            val start = android.os.SystemClock.elapsedRealtime()
            compose.onNodeWithContentDescription(label).performClick()
            compose.waitUntil(30_000) {
                progress()?.let { it.range.endInclusive in minimumSteps.toFloat()..maximumSteps.toFloat() } == true &&
                    shownTime() == timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            }
            val steps = progress()!!.range.endInclusive
            val loaded = android.os.SystemClock.elapsedRealtime()
            val first = shownTime()
            play.performClick()
            compose.waitUntil(15_000) { shownTime() != first && progress()?.current != 0f }
            val advanced = android.os.SystemClock.elapsedRealtime()
            play.performClick()
            timeline.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(steps)) }
            compose.waitUntil(15_000) {
                shownTime() == timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            }
            android.util.Log.i("SeliaRadarRanges", "$label steps=$steps loadMs=${loaded - start} advanceMs=${advanced - loaded}")
        }
        verifyRange(context.getString(R.string.native_radar_window_hours_a11y, 6), 6, 6)
        verifyRange(context.getString(R.string.native_radar_window_hours_a11y, 72), 10, 72)
        verifyRange(context.getString(R.string.native_radar_full_range), 7, 100)
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_clouds)).performClick()
        verifyRange(context.getString(R.string.native_radar_window_hours_a11y, 6), 6, 6)
    }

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
        val progress = timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        val otherEnd = if (progress.current == progress.range.endInclusive) progress.range.start else progress.range.endInclusive
        val beforeSeek = shownTime()
        timeline.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(otherEnd)) }
        val selectedTime = timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        compose.waitUntil(60_000) { shownTime() != beforeSeek && shownTime() == selectedTime }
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

    @Test fun loadingKeepsThePanelStillAndShortWaitsNeverFlashTheSpinner() {
        val context = compose.activity
        val start = Instant.parse("2026-12-10T12:00:00Z")
        val loaded = List(3) { NativeRadarFrame(start.plusSeconds((it + 1) * 3_600L), start, NativeRadarSource.GDPS_HOURLY) }
        val frames = mutableStateOf(emptyList<NativeRadarFrame>())
        val shown = mutableStateOf<Instant?>(null)
        val loading = mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) {
                RadarPlaybackPanel(NativeRadarMode.FORECAST, RadarForecastRange.SIX_HOURS, 60, false, frames.value, 0,
                    shown.value, NativeRadarSource.GDPS_HOURLY, ZoneOffset.UTC, playing = false, ready = true,
                    loading = loading.value, failed = false, onPlayPause = {}, onSeek = {}, onMode = {}, onRange = {},
                    onSpeed = {}, onClouds = {}, onRetry = {}, onShowKey = {})
            }
        }
        val loadingLabel = context.getString(R.string.native_radar_loading)
        fun spinners() = compose.onAllNodesWithContentDescription(loadingLabel).fetchSemanticsNodes().size
        fun modeBounds() = compose.onNodeWithText(context.getString(R.string.native_radar_forecast))
            .fetchSemanticsNode().boundsInRoot
        compose.mainClock.advanceTimeByFrame()
        assertEquals("An empty map reports loading at once", 1, spinners())
        val bounds = modeBounds()
        // The frame list arrives before the first image, and the caller's loading flag drops in between.
        compose.runOnIdle { frames.value = loaded; loading.value = false }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("radar-frame-time").assertTextEquals(loadingLabel)
        assertEquals(1, spinners())
        assertEquals("The timeline must take the place reserved for it", bounds, modeBounds())
        compose.runOnIdle { shown.value = loaded[0].validTime }
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(0, spinners())
        assertEquals(bounds, modeBounds())
        // Over a drawn frame, a cached frame or a quick refresh is not worth a spinner; a real wait is.
        compose.runOnIdle { loading.value = true }
        compose.mainClock.advanceTimeBy(200)
        assertEquals(0, spinners())
        compose.runOnIdle { loading.value = false }
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(0, spinners())
        compose.runOnIdle { loading.value = true }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(1, spinners())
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
