package cz.majkey.pocasicesko.ui

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.webkit.CookieManager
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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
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
import androidx.test.platform.app.InstrumentationRegistry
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
import cz.majkey.pocasicesko.data.requestNativeRadarBytes
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.ImageSource

class NativeRadarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // Opt in with -e liveMap true. This checks the hosted page and needs a network connection.
    @Test fun liveMapReloadsInANewViewAndReleasesItOnBack() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveMap") == "true")
        val url = cz.majkey.pocasicesko.data.liveLightningMap(
            cz.majkey.pocasicesko.data.NativeRadarBounds(49.0, 13.0, 51.0, 16.0))
        val open = mutableStateOf(true)
        compose.setContent {
            WeatherTheme(config = AppearanceConfig(mode = AppearanceMode.DARK, textScale = 1.25f)) {
                if (open.value) LiveLightningMap(url) { open.value = false }
            }
        }
        fun maps() = WindowInspector.getGlobalWindowViews().asSequence()
            .flatMap { descendants(it) }.filterIsInstance<WebView>()
        fun loadedMap(previous: WebView? = null): WebView {
            compose.waitUntil(30_000) {
                compose.runOnUiThread {
                    val map = maps().singleOrNull()
                    map != null && map !== previous && map.progress == 100 &&
                        map.url?.substringBefore('#') == url.substringBefore('#')
                } && compose.onAllNodesWithTag("live-loading").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("live-error").assertDoesNotExist()
            return compose.runOnIdle {
                assertFalse(CookieManager.getInstance().acceptCookie())
                maps().single()
            }
        }
        val first = loadedMap()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.live_reload)).performClick()
        loadedMap(first)
        compose.onNodeWithTag("live-back").performClick()
        compose.onNodeWithTag("live-map").assertDoesNotExist()
        compose.runOnIdle { assertFalse(maps().any()) }
    }

    @Test fun radarSettingsRememberTheChosenLayerRingOpacityAndFeedback() {
        val context = compose.activity
        val prefs = context.getSharedPreferences("radar-test-options", android.content.Context.MODE_PRIVATE)
        val current = mutableStateOf(RadarOptions())
        try {
            compose.setContent {
                WeatherTheme(config = AppearanceConfig()) {
                    RadarOptionsSheet(current.value, onChange = {
                        current.value = it
                        it.save(prefs)
                    }, onReset = {
                        current.value = RadarOptions()
                        current.value.save(prefs)
                    }, onClose = {})
                }
            }
            compose.onNodeWithText("25").performScrollTo().performClick()
            compose.onNodeWithText(context.getString(R.string.lightning)).performScrollTo().performClick()
            compose.onNodeWithTag("radar-haptics").performScrollTo().performClick()
            compose.onNodeWithTag("radar-opacity").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(55f) }
            compose.runOnIdle {
                assertEquals(RadarOptions(opacity = 55, ringKm = 25, start = RadarStart.LIGHTNING,
                    haptics = false), RadarOptions.read(prefs))
            }
            compose.onNodeWithTag("radar-reset").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(RadarOptions(), RadarOptions.read(prefs)) }
        } finally {
            context.deleteSharedPreferences("radar-test-options")
        }
    }

    @Test fun lightningReturnsToTheChosenLayerAndKeepsControlsReachable() {
        val context = compose.activity
        val provider = NativeRadarData { _, _ -> throw IOException("Offline") }
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) {
                NativeRadarScreen(CzechLocation("Prague", "", 50.0755, 14.4378, "CZ"), provider = provider)
            }
        }
        val forecast = compose.onNodeWithText(context.getString(R.string.native_radar_forecast))
        val observed = compose.onNodeWithText(context.getString(R.string.native_radar_observed))
        val clouds = compose.onNodeWithContentDescription(context.getString(R.string.native_radar_clouds))
        val bolt = compose.onNodeWithTag("radar-lightning")
        val window = compose.onNodeWithTag("radar-window")
        forecast.performClick()
        window.performClick()
        compose.onNodeWithText(context.getString(R.string.native_radar_window_hours_a11y, 24)).performClick()
        val duration = window.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        clouds.performClick().assertIsOn()
        bolt.performClick().assertIsOn()
        observed.assertIsSelected()
        window.assertDoesNotExist()
        bolt.performClick().assertIsOff()
        forecast.assertIsSelected()
        clouds.assertIsDisplayed().assertIsOn()
        assertEquals(duration, window.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        observed.performClick()
        bolt.performClick().performClick()
        observed.assertIsSelected()
        clouds.assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        forecast.assertIsSelected()
        compose.onNodeWithTag("radar-collapse").performClick()
        bolt.performClick().assertIsOn()
        clouds.assertIsDisplayed().assertIsOff().performTouchInput { click() }
        bolt.assertIsOff()
        clouds.assertIsOn()
        compose.onNodeWithTag("radar-collapse").performClick()
        forecast.assertIsSelected()
        bolt.performClick()
        observed.performClick()
        bolt.assertIsOff()
        observed.assertIsSelected()
    }

    @Test fun lightningTracksObservedTimeAndNeverLeaksIntoForecast() {
        val radarTime = Instant.now().let { Instant.ofEpochSecond(it.epochSecond / 300L * 300L) }
        val start = radarTime.minusSeconds(600)
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd.HHmm").withZone(ZoneOffset.UTC)
        val index = (0L..24L).joinToString("\n") { "<a href=\"pacz2gmaps3.z_cappi020.${fmt.format(radarTime.minusSeconds(it * 300))}.0.png\">" }
        val metadata = """
            <WMS_Capabilities xmlns="http://www.opengis.net/wms" version="1.3.0">
              <Capability><Layer>
                <Name>li_afa</Name>
                <Dimension name="time" units="ISO8601" default="$start">${start.minusSeconds(10800)}/$start/PT5M</Dimension>
              </Layer></Capability>
            </WMS_Capabilities>
        """.trimIndent()
        fun png(bitmap: Bitmap) = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        val empty = png(Bitmap.createBitmap(680, 460, Bitmap.Config.ARGB_8888))
        val indexRequests = AtomicInteger()
        val slow = AtomicBoolean()
        val completedSlowImages = AtomicInteger()
        val fail = AtomicBoolean()
        val provider = NativeRadarData { url, _ -> when {
            url.endsWith("pseudocappi2km/png/") -> index.toByteArray()
            url.endsWith(".0.png") -> empty
            url == cz.majkey.pocasicesko.data.LIGHTNING_INDEX -> {
                indexRequests.incrementAndGet()
                if (fail.get()) throw IOException("Lightning feed offline")
                metadata.toByteArray()
            }
            url.startsWith("https://view.eumetsat.int/") -> {
                if (slow.get()) {
                    kotlinx.coroutines.delay(750)
                    completedSlowImages.incrementAndGet()
                }
                val (west, south, east, north) = url.substringAfter("bbox=").substringBefore('&').split(',').map(String::toDouble)
                val size = cz.majkey.pocasicesko.data.LIGHTNING_SIZE
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bitmap)
                val paint = android.graphics.Paint().apply { color = 0xffffe253.toInt() }
                for ((lat, lon) in listOf(50.36 to 14.11, 50.29 to 14.0, 50.23 to 13.91, 49.88 to 14.72)) {
                    val prior = !url.contains(start.toString().removeSuffix("Z"))
                    val x = (cz.majkey.pocasicesko.data.radarMercatorX(if (prior) lon - 0.13 else lon) - west) / (east - west)
                    val y = (north - cz.majkey.pocasicesko.data.radarMercatorY(lat)) / (north - south)
                    canvas.drawCircle((x * size).toFloat(), (y * size).toFloat(), 5f, paint)
                }
                png(bitmap)
            }
            else -> throw IOException("No forecast in fixture")
        } }
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                    NativeRadarScreen(CzechLocation("Prague", "", 50.0755, 14.4378, "CZ"), timezone = "Europe/Prague", provider = provider)
                }
            }
        }
        val context = compose.activity
        val observed = context.getString(R.string.native_radar_chmi_measured_step)
        fun hasLabel(label: String) = compose.onAllNodes(hasText(label, substring = true)).fetchSemanticsNodes().isNotEmpty()
        compose.onNodeWithText(context.getString(R.string.native_radar_observed)).performClick()
        compose.waitUntil(30_000) { hasLabel(observed) && hasLabel("·") }
        assertEquals(0, indexRequests.get())
        compose.onNodeWithTag("radar-lightning").performClick()
        compose.waitUntil(20_000) { hasLabel(context.getString(R.string.lightning_areas)) }
        val priorLabel = context.getString(R.string.lightning_previous)
        compose.waitUntil(7_000) {
            compose.onAllNodesWithContentDescription(priorLabel, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("radar-lightning").assertIsOn()
        val map = CompletableFuture<MapLibreMap>()
        compose.runOnIdle {
            descendants(context.window.decorView).filterIsInstance<MapView>().single().getMapAsync { map.complete(it) }
        }
        fun checkLayerOrder() {
            compose.waitUntil(10_000) {
                map.isDone && compose.runOnIdle {
                    val layers = map.join().style?.layers?.map { it.id } ?: return@runOnIdle false
                    val rain = layers.indexOfLast { it.startsWith("weather-") }
                    val area = layers.indexOf(LIGHTNING_AREA_LAYER)
                    rain >= 0 && area > rain && layers.indexOf("lightning-bolts") > area
                }
            }
        }
        checkLayerOrder()
        fun cameraTarget() = compose.runOnIdle { map.join().cameraPosition.target }
        SystemClock.sleep(350)
        val stable = cameraTarget()
        repeat(4) {
            SystemClock.sleep(150)
            assertEquals(stable, cameraTarget())
        }
        compose.onNodeWithTag("radar-timeline").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.waitUntil(20_000) {
            hasLabel(context.getString(R.string.radar_archive)) && hasLabel(context.getString(R.string.lightning_areas))
        }
        checkLayerOrder()
        compose.onNodeWithTag("radar-latest").performClick()
        compose.waitUntil(20_000) {
            !hasLabel(context.getString(R.string.radar_archive)) && hasLabel(context.getString(R.string.lightning_areas))
        }
        checkLayerOrder()
        assertEquals(1, indexRequests.get())
        compose.onNodeWithTag("radar-collapse").performClick()
        compose.onNodeWithTag("radar-timeline").assertDoesNotExist()
        compose.onNodeWithTag("radar-collapse").performClick()
        slow.set(true)
        compose.onNodeWithTag("radar-play").performClick()
        compose.waitUntil(15_000) {
            // The archive must begin with a past frame, not the still-unpublished newest window.
            assertFalse(hasLabel(context.getString(R.string.radar_archive_pending)))
            completedSlowImages.get() >= 2 && hasLabel(context.getString(R.string.radar_archive)) &&
                hasLabel(context.getString(R.string.lightning_areas))
        }
        checkLayerOrder()
        slow.set(false)
        compose.onNodeWithTag("radar-lightning").assertIsOn().performClick()
        compose.onNodeWithTag("lightning-status").assertDoesNotExist()
        fail.set(true)
        compose.onNodeWithTag("radar-lightning").performClick()
        compose.waitUntil(20_000) { hasLabel(context.getString(R.string.lightning_failed)) }
        assertTrue(hasLabel(observed))
        compose.onNodeWithText(context.getString(R.string.native_radar_forecast)).performClick()
        compose.onNodeWithTag("lightning-status").assertDoesNotExist()
    }

    /** Serves an hourly worldwide forecast without a network. [onImage] sees every full image request. */
    private fun hourlyForecast(now: Instant, onImage: (String) -> Unit): NativeRadarData {
        val run = Instant.ofEpochSecond(now.epochSecond / 43_200 * 43_200)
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
        return NativeRadarData { url, _ ->
            val query = URLDecoder.decode(url, "UTF-8")
            when {
                "request=GetCapabilities" in query -> metadata
                "width=1&height=1&" in query -> probe
                else -> image.also { onImage(query) }
            }
        }
    }

    @Test fun choosingAnotherPlaceLoadsItsRadar() {
        val requests = ConcurrentLinkedQueue<String>()
        val provider = hourlyForecast(Instant.now()) { requests += it }
        val place = mutableStateOf(CzechLocation("Berlin", "", 52.52, 13.405, "DE"))
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) { NativeRadarScreen(place.value, provider = provider) }
        }
        val map = CompletableFuture<MapLibreMap>()
        compose.runOnIdle {
            descendants(compose.activity.window.decorView).filterIsInstance<MapView>().single().getMapAsync { map.complete(it) }
        }
        // The panel can keep the previous time while the map is empty, so check the layer itself.
        fun rainIsDrawn() = map.isDone && compose.runOnIdle {
            val style = map.join().style ?: return@runOnIdle false
            style.sources.any { it is ImageSource && it.id.startsWith("weather-") &&
                style.getLayerAs<RasterLayer>(it.id)?.visibility?.value == Property.VISIBLE }
        }
        compose.waitUntil(20_000) { rainIsDrawn() }
        for (next in listOf(CzechLocation("Madrid", "", 40.4168, -3.7038, "ES"),
            CzechLocation("New York", "", 40.7128, -74.006, "US"))) {
            requests.clear()
            compose.runOnIdle { place.value = next }
            compose.waitUntil(20_000) { requests.isNotEmpty() && rainIsDrawn() }
            compose.onNodeWithTag("radar-play").assertIsEnabled()
        }
    }

    @Test fun dayPlaybackContinuesPastAnUnavailableImageAndCanSeekToItAfterRecovery() {
        val now = Instant.now()
        val start = now.truncatedTo(ChronoUnit.HOURS).plusSeconds(3600)
        val missing = start.plusSeconds(7200)
        val available = AtomicBoolean(false)
        val provider = hourlyForecast(now) { query ->
            if ("time=$missing&" in query && !available.get()) throw IOException("Test image unavailable.")
        }
        val context = compose.activity
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) {
                NativeRadarScreen(CzechLocation("Berlin", "", 52.52, 13.405, "DE"), provider = provider)
            }
        }
        fun shownTime() = compose.onNodeWithTag("radar-frame-time", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString { it.text }
        compose.onNodeWithTag("radar-window").performClick()
        compose.onNodeWithText(context.getString(R.string.native_radar_window_hours_a11y, 24)).performClick()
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

        // The observed timeline must never replace a manual forecast selection.
        compose.onNodeWithTag("radar-lightning").performClick().assertIsOn().performClick()
        compose.onNodeWithText(context.getString(R.string.native_radar_forecast)).assertIsSelected()
        compose.waitUntil(10_000) { shownTime() == recovered }
        assertEquals(2f, timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)

        // The fixture only provides rain. A failed cloud request must not relabel an old rain frame.
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_clouds)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("radar-retry").fetchSemanticsNodes().isNotEmpty() &&
                shownTime() == context.getString(R.string.radar_unavailable)
        }
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_clouds)).performClick()
        compose.waitUntil(10_000) { shownTime().contains("·") }
        compose.onNodeWithTag("radar-play").assertIsEnabled()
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
        fun shownTime() = compose.onNodeWithTag("radar-frame-time", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString { it.text }
        compose.onNodeWithText(context.getString(R.string.native_radar_observed)).performClick()
        val observed = context.getString(R.string.native_radar_chmi_measured_step)
        compose.waitUntil(30_000) { hasLabel(observed) && shownTime().contains("·") }
        val lastMeasured = shownTime()
        compose.onNodeWithTag("radar-play").performClick()
        compose.waitUntil(20_000) { shownTime() != lastMeasured && hasLabel(observed) }
        compose.onNodeWithTag("radar-play").performClick()
        compose.onNodeWithText(context.getString(R.string.native_radar_forecast)).performClick()
        compose.onNodeWithTag("radar-window").performClick()
        compose.onNodeWithText(context.getString(R.string.native_radar_chmi_nowcast_a11y)).performClick()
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
        fun shownTime() = compose.onNodeWithTag("radar-frame-time", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString { it.text }
        fun progress() = compose.onAllNodesWithTag("radar-timeline").fetchSemanticsNodes()
            .singleOrNull()?.config?.get(SemanticsProperties.ProgressBarRangeInfo)
        fun verifyRange(label: String, minimumSteps: Int, maximumSteps: Int) {
            val start = android.os.SystemClock.elapsedRealtime()
            compose.onNodeWithTag("radar-window").performClick()
            compose.onNodeWithText(label).performClick()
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

    @Test fun forecastFollowsTheWholeViewportFromCzechiaAcrossTheDateLineAndBack() {
        val context = compose.activity
        val prague = LatLng(50.0755, 14.4378)
        val allowWideImage = CompletableDeferred<Unit>()
        val holdPacific = AtomicBoolean(false)
        val pacificRequested = CompletableDeferred<Unit>()
        val allowPacific = CompletableDeferred<Unit>()
        val provider = NativeRadarData { url, limit ->
            if ("request=GetMap&" in url && "width=1&height=1" !in url) {
                allowWideImage.await()
                if (holdPacific.get()) {
                    pacificRequested.complete(Unit)
                    allowPacific.await()
                }
            }
            requestNativeRadarBytes(url, limit)
        }
        compose.setContent {
            WeatherTheme(config = AppearanceConfig()) {
                NativeRadarScreen(CzechLocation("Prague", "", prague.latitude, prague.longitude, "CZ"), provider = provider)
            }
        }
        val local = hasText("ČHMÚ ALADIN · mm / 1 h")
        val worldwide = hasText("GDPS · mm / 1 h") or hasText("GDPS · mm / 6 h") or hasText("ICON · mm / 6 h")
        compose.waitUntil(30_000) { compose.onAllNodes(local).fetchSemanticsNodes().isNotEmpty() }
        val map = CompletableFuture<MapLibreMap>()
        compose.runOnIdle {
            descendants(context.window.decorView).filterIsInstance<MapView>().single()
                .getMapAsync { map.complete(it) }
        }
        compose.waitUntil(5_000) { map.isDone }
        val controller = map.join()
        fun move(target: LatLng, zoom: Double) = compose.runOnIdle {
            controller.moveCamera(CameraUpdateFactory.newLatLngZoom(target, zoom))
        }
        val zoomedOut = SystemClock.elapsedRealtime()
        val localImages = compose.runOnIdle {
            controller.style!!.sources.filterIsInstance<ImageSource>().map { it.id }
        }
        assertTrue(localImages.isNotEmpty())
        move(prague, 2.0)
        try {
            compose.waitUntil(5_000) {
                compose.runOnIdle {
                    localImages.all { id ->
                        controller.style?.getLayerAs<RasterLayer>(id)?.visibility?.value == Property.NONE
                    }
                }
            }
        } finally {
            allowWideImage.complete(Unit)
        }
        compose.waitUntil(30_000) { compose.onAllNodes(worldwide).fetchSemanticsNodes().isNotEmpty() }
        Log.i("SeliaRadarCoverage", "Wide Prague viewport shown after ${SystemClock.elapsedRealtime() - zoomedOut} ms")
        compose.onNodeWithTag("radar-play").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription(context.getString(R.string.native_radar_pause))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val movedToPacific = SystemClock.elapsedRealtime()
        holdPacific.set(true)
        move(LatLng(35.0, 179.0), 2.0)
        try {
            compose.waitUntil(10_000) {
                pacificRequested.isCompleted && compose.runOnIdle {
                    val style = controller.style ?: return@runOnIdle false
                    style.sources.filterIsInstance<ImageSource>().filter { it.id.startsWith("weather-") }
                        .all { style.getLayerAs<RasterLayer>(it.id)?.visibility?.value == Property.NONE }
                }
            }
        } finally {
            allowPacific.complete(Unit)
        }
        compose.waitUntil(30_000) {
            compose.runOnIdle {
                val style = controller.style ?: return@runOnIdle false
                style.sources.count { it is ImageSource && it.id.startsWith("weather-") &&
                    style.getLayerAs<RasterLayer>(it.id)?.visibility?.value == Property.VISIBLE } == 2
            }
        }
        Log.i("SeliaRadarCoverage", "Both date-line images shown after ${SystemClock.elapsedRealtime() - movedToPacific} ms")
        compose.onNode(worldwide).assertIsDisplayed()
        compose.onNodeWithTag("radar-play").assertIsEnabled()
        move(prague, 7.5)
        compose.waitUntil(30_000) { compose.onAllNodes(local).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("radar-play").assertIsEnabled()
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
        fun shownTime(): String = compose.onNodeWithTag("radar-frame-time", useUnmergedTree = true).fetchSemanticsNode()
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
        // The live provider can switch between Czech, European and global coverage.
        compose.onNode(hasText("ČHMÚ ALADIN · mm / 1 h") or hasText("GDPS · mm / 1 h") or hasText("ICON-EU · mm / 1 h") or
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
        val clouds = compose.onNodeWithContentDescription(compose.activity.getString(R.string.native_radar_clouds))
        clouds.assertIsDisplayed().performTouchInput { click() }
        clouds.assertIsOn()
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
                    onSpeed = {}, onRetry = {}, onShowKey = {}, smoothed = smoothed.value)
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
                    onSpeed = {}, onRetry = {}, onShowKey = {})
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
        compose.onNodeWithTag("radar-frame-time", useUnmergedTree = true).assertTextEquals(loadingLabel)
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

    @Test fun rangeAndSpeedCanBeChangedWithLargeText() {
        val context = compose.activity
        val range = mutableStateOf(RadarForecastRange.DAY)
        val speed = mutableStateOf(180)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                WeatherTheme(config = AppearanceConfig()) {
                    RadarPlaybackPanel(NativeRadarMode.FORECAST, range.value, speed.value, false,
                        emptyList(), 0, null, null, ZoneOffset.UTC, playing = false, ready = true,
                        loading = false, failed = false, onPlayPause = {}, onSeek = {}, onMode = {},
                        onRange = { range.value = it }, onSpeed = { speed.value = it },
                        onRetry = {}, onShowKey = {}, scale = radarScale(NativeRadarSource.CHMI_ALADIN))
                }
            }
        }
        compose.onNodeWithTag("radar-window").assertIsDisplayed().performClick()
        compose.onNodeWithText(context.getString(R.string.native_radar_window_hours_a11y, 6)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_speed)).assertIsDisplayed().performClick()
        compose.onNodeWithText(context.getString(R.string.native_radar_speed_minutes, 10)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.native_radar_scale_a11y)).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(RadarForecastRange.SIX_HOURS, range.value)
            assertEquals(10, speed.value)
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
