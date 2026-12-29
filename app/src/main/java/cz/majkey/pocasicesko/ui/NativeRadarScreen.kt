package cz.majkey.pocasicesko.ui

import android.animation.ValueAnimator
import android.util.Log
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import android.content.Context
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.content.edit
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.BuildConfig
import cz.majkey.pocasicesko.data.*
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.tile.TileOperation
import org.maplibre.geojson.Point
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NativeRadarScreen(
    location: CzechLocation,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    topInsetDp: Int = 0,
    bottomInsetDp: Int = 0,
    timezone: String? = null,
    provider: NativeRadarData = remember { NativeRadarData() },
) {
    var opened by rememberSaveable { mutableStateOf(active) }
    LaunchedEffect(active) { if (active) opened = true }
    if (!opened) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    var liveUrl by rememberSaveable(active, location.latitude, location.longitude) { mutableStateOf<String?>(null) }
    val radarActive = active && liveUrl == null
    val visible = radarActive && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val dark = LocalWeatherAppearance.current.dark
    val styleUrl = "https://tiles.openfreemap.org/styles/" + if (dark) "dark" else "positron"
    val zone = remember(timezone) { runCatching { ZoneId.of(timezone ?: "UTC") }.getOrDefault(ZoneId.of("UTC")) }
    val prefs = remember(context) { context.getSharedPreferences("radar_options", Context.MODE_PRIVATE) }
    var options by remember(prefs) { mutableStateOf(RadarOptions.read(prefs)) }
    var collapsed by rememberSaveable { mutableStateOf(false) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var applyStartOnReturn by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    val touch = remember(view) { RadarTouch(view) }
    fun feedback() = touch.click(options.haptics)
    // Lightning temporarily needs observed frames. Keep the user's choice underneath it.
    var selectedMode by rememberSaveable {
        mutableStateOf(if (options.start == RadarStart.FORECAST) NativeRadarMode.FORECAST else NativeRadarMode.OBSERVED)
    }
    var range by rememberSaveable { mutableStateOf(RadarForecastRange.SIX_HOURS) }
    var lightning by rememberSaveable { mutableStateOf(options.start == RadarStart.LIGHTNING) }
    val mode = if (lightning) NativeRadarMode.OBSERVED else selectedMode
    var settledLightning by remember { mutableStateOf<Instant?>(null) }
    var showClouds by rememberSaveable { mutableStateOf(false) }
    val defaultSpeeds = remember { (RadarForecastRange.entries.dropLast(1).map { it.defaultSpeed } +
        10 + RadarForecastRange.NOWCAST.defaultSpeed).toIntArray() }
    var speeds by rememberSaveable {
        mutableStateOf(IntArray(defaultSpeeds.size) { index ->
            prefs.getInt("speed_$index", defaultSpeeds[index]).takeIf { it in 5..720 } ?: defaultSpeeds[index]
        })
    }
    // The key keeps a saved view with its own place.
    var camera by key(location.latitude, location.longitude) {
        rememberSaveable {
            mutableStateOf(CameraPosition.Builder().target(LatLng(location.latitude, location.longitude))
                .zoom(location.radarHomeZoom()).build())
        }
    }
    var viewport by remember(location.latitude, location.longitude) {
        val latitude = location.latitude.coerceIn(-82.0, 82.0)
        val span = if (location.chmiRadarCandidate()) 1.0 else 2.0
        mutableStateOf(NativeRadarBounds(latitude - span, location.longitude - span * 1.5,
            latitude + span, location.longitude + span * 1.5))
    }
    var forecastBounds by remember(location.latitude, location.longitude) {
        mutableStateOf(radarForecastBounds(viewport))
    }
    var viewportMeasured by remember(location.latitude, location.longitude) { mutableStateOf(false) }
    var uncoveredViewport by remember(location.latitude, location.longitude) { mutableStateOf<NativeRadarBounds?>(null) }
    var czechViewport by remember(location.latitude, location.longitude) { mutableStateOf<NativeRadarBounds?>(null) }
    val czechRadar = czechViewport != null
    val effectiveRange = if (range == RadarForecastRange.NOWCAST && (!czechRadar || showClouds)) {
        RadarForecastRange.SIX_HOURS
    } else range
    val speedIndex = when {
        mode == NativeRadarMode.OBSERVED -> RadarForecastRange.NOWCAST.ordinal
        effectiveRange == RadarForecastRange.NOWCAST -> defaultSpeeds.lastIndex
        else -> effectiveRange.ordinal
    }
    val speed = speeds.getOrElse(speedIndex) { defaultSpeeds[speedIndex] }
    val forecastSource = when {
        czechRadar && showClouds && effectiveRange != RadarForecastRange.FULL -> NativeRadarSource.CHMI_ALADIN_CLOUDS
        showClouds -> NativeRadarSource.GDPS_CLOUDS
        effectiveRange == RadarForecastRange.NOWCAST -> NativeRadarSource.CHMI_NOWCAST
        effectiveRange == RadarForecastRange.FULL -> NativeRadarSource.GDPS
        czechRadar -> NativeRadarSource.CHMI_ALADIN
        else -> NativeRadarSource.GDPS_HOURLY
    }
    val czechObservations = mode == NativeRadarMode.OBSERVED && czechRadar
    var snapshot by remember(mode, forecastSource, czechObservations) { mutableStateOf<NativeRadarSnapshot?>(null) }
    var checkedForecastBounds by remember(mode, forecastSource) { mutableStateOf<NativeRadarBounds?>(null) }
    val forecastTime = rememberSaveable { mutableStateOf<Long?>(null) }
    val observedTime = rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedTime by if (mode == NativeRadarMode.FORECAST) forecastTime else observedTime
    var displayedFrame by remember(mode, showClouds) { mutableStateOf<NativeRadarFrame?>(null) }
    var displayedBounds by remember(mode, showClouds) { mutableStateOf<NativeRadarBounds?>(null) }
    var loading by remember { mutableStateOf(true) }
    var frameLoading by remember { mutableStateOf(false) }
    var estimating by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var styleAttempt by remember { mutableIntStateOf(0) }
    var showDetails by remember { mutableStateOf(false) }
    var legend by remember { mutableStateOf<Bitmap?>(null) }
    var legendFailed by remember { mutableStateOf(false) }
    var ready by remember(styleUrl, styleAttempt) { mutableStateOf(false) }
    var controlsHeight by remember { mutableIntStateOf(0) }
    val renderer = remember(styleUrl, styleAttempt, provider) {
        NativeRadarRenderer(MapView(context.also { MapLibre.getInstance(it) }).also { it.onCreate(null) }, provider) {
            failed = true; playing = false
        }
    }
    LaunchedEffect(renderer, options.opacity) { renderer.setWeatherOpacity(options.opacity / 100f) }
    val currentViewport by rememberUpdatedState(viewport)
    val currentForecastBounds by rememberUpdatedState(forecastBounds)
    val currentCzechViewport by rememberUpdatedState(czechViewport)
    val currentLocation by rememberUpdatedState(location)
    val currentCamera by rememberUpdatedState(camera)
    val topPadding = with(LocalDensity.current) { topInsetDp.dp.roundToPx() }
    // Without the navigation bar, the gap leaves the map attribution readable.
    val controlsGapDp = bottomInsetDp + if (bottomInsetDp == 0) 28 else 12
    val bottomPadding = controlsHeight + with(LocalDensity.current) { controlsGapDp.dp.roundToPx() }
    fun selectView(choice: NativeRadarMode, withLightning: Boolean = false, clouds: Boolean = showClouds) {
        val next = if (withLightning) NativeRadarMode.OBSERVED else choice
        if (next != mode || clouds != showClouds) {
            val returningToForecast = lightning && selectedMode == NativeRadarMode.FORECAST && clouds == showClouds
            if (next == NativeRadarMode.OBSERVED) observedTime.value = null
            else if (!returningToForecast) forecastTime.value = null
            playing = false
            loading = true
            if (ready) failed = false
        } else if (withLightning) {
            if (playing) observedTime.value = null
            playing = false
        }
        selectedMode = choice
        lightning = withLightning
        showClouds = clouds
    }

    // The pager retains Maps when Weather is visible. Apply a new opening choice once,
    // leaving a user's manual time and layer selection alone on other tab switches.
    var wasActive by rememberSaveable { mutableStateOf(active) }
    LaunchedEffect(active) {
        val returning = active && !wasActive
        wasActive = active
        if (returning && applyStartOnReturn) {
            applyStartOnReturn = false
            forecastTime.value = null
            observedTime.value = null
            selectView(if (options.start == RadarStart.FORECAST) NativeRadarMode.FORECAST else NativeRadarMode.OBSERVED,
                withLightning = options.start == RadarStart.LIGHTNING)
        }
    }

    DisposableEffect(renderer) {
        val styleError = MapView.OnDidFailLoadingMapListener { if (!renderer.closed) failed = true }
        renderer.view.addOnDidFailLoadingMapListener(styleError)
        onDispose { renderer.close() }
    }
    LaunchedEffect(renderer) { displayedFrame = null; playing = false }
    // Effects leave composition in reverse order. Cancel the old frame and playback jobs
    // below before removing their layers, including a frame that finished after the tap.
    DisposableEffect(renderer, mode, showClouds) {
        onDispose { renderer.clearFrame() }
    }
    LaunchedEffect(renderer, radarActive, lifecycleState) {
        renderer.synchronize(lifecycleState, radarActive)
        if (!visible) playing = false
    }
    LaunchedEffect(renderer, visible) {
        if (!visible || renderer.map != null) return@LaunchedEffect
        ready = false
        renderer.view.getMapAsync { map ->
            if (renderer.closed) return@getMapAsync
            renderer.map = map
            map.uiSettings.apply {
                isRotateGesturesEnabled = false
                isTiltGesturesEnabled = false
                isCompassEnabled = false
                isLogoEnabled = false
                setAttributionMargins(8, 0, 0, 8)
            }
            map.setStyle(Style.Builder().fromUri(styleUrl)) { style ->
                if (!renderer.closed) {
                    if (dark) style.brightenDarkMap()
                    renderer.anchorLayer = radarAnchorLayer(style.layers.map { it.id })
                    map.moveCamera(CameraUpdateFactory.newCameraPosition(currentCamera))
                    style.addSource(GeoJsonSource("selected-place", Point.fromLngLat(currentLocation.longitude, currentLocation.latitude)))
                    style.addLayer(CircleLayer("selected-place", "selected-place").withProperties(
                        circleColor("#17222B"), circleRadius(6f), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f)))
                    ready = true
                }
            }
        }
        delay(15_000)
        if (!ready && !renderer.closed) failed = true
    }
    // A new place gets new view state, so the listener must be registered again to write into it.
    DisposableEffect(renderer, ready, location.latitude, location.longitude) {
        val map = renderer.map
        if (ready && map != null) {
            val target = CameraPosition.Builder(map.cameraPosition).target(camera.target).zoom(camera.zoom).build()
            map.moveCamera(CameraUpdateFactory.newCameraPosition(target))
        }
        val coordinates = DoubleArray(4)
        val idle = MapLibreMap.OnCameraIdleListener {
            if (!renderer.closed && map != null && renderer.view.width > 0 && renderer.view.height > 0) {
                camera = map.cameraPosition
                val projection = map.projection
                projection.getVisibleCoordinateBounds(coordinates)
                // Native bounds can fold longitudes back toward the center on a view wider than the world.
                val widthDp = renderer.view.width / renderer.view.resources.displayMetrics.density.toDouble()
                val wholeWorld = widthDp * projection.getMetersPerPixelAtLatitude(0.0) >= radarMercatorX(360.0)
                val west = if (wholeWorld) -180.0 else coordinates[3]
                val east = if (wholeWorld) 180.0 else coordinates[1]
                radarViewportBounds(coordinates[2], west, coordinates[0], east)?.let {
                    viewport = it
                    forecastBounds = radarForecastBounds(it, forecastBounds)
                    // The playback controls obscure the padded area. Let the local product fill the open map.
                    val bounds = projection.getVisibleRegion(false).latLngBounds
                    uncoveredViewport = radarViewportBounds(bounds.latitudeSouth, bounds.longitudeWest,
                        bounds.latitudeNorth, bounds.longitudeEast)
                    czechViewport = if (it.east - it.west <= chmiRadarCoverage.east - chmiRadarCoverage.west) {
                        uncoveredViewport?.takeIf(chmiRadarCoverage::contains)
                    } else null
                    viewportMeasured = true
                }
            }
        }
        val resized = android.view.View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (ready && (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop)) idle.onCameraIdle()
        }
        map?.addOnCameraIdleListener(idle)
        renderer.view.addOnLayoutChangeListener(resized)
        if (ready) idle.onCameraIdle()
        onDispose {
            map?.removeOnCameraIdleListener(idle)
            renderer.view.removeOnLayoutChangeListener(resized)
        }
    }
    LaunchedEffect(location.latitude, location.longitude, ready, renderer) {
        if (ready && !renderer.closed) renderer.map?.style?.getSourceAs<GeoJsonSource>("selected-place")
            ?.setGeoJson(Point.fromLngLat(location.longitude, location.latitude))
    }
    LaunchedEffect(location.latitude, location.longitude, options.ringKm, ready, renderer) {
        if (ready && !renderer.closed) renderer.map?.style?.updateRadarRing(
            location.latitude, location.longitude, options.ringKm)
    }
    LaunchedEffect(displayedFrame?.source, ready, renderer) {
        if (ready) renderer.showCoverage(displayedFrame?.source == NativeRadarSource.RAINVIEWER)
    }
    fun coversView(source: NativeRadarSource, bounds: NativeRadarBounds?): Boolean = when {
        source.isChmi -> czechRadar
        source == NativeRadarSource.RAINVIEWER -> true
        else -> bounds?.contains(viewport) == true &&
            (source != NativeRadarSource.EUROPE || NativeRadarData.sourceFor(viewport) == NativeRadarSource.EUROPE)
    }
    val displayedCoversView = displayedFrame?.let { coversView(it.source, displayedBounds) } == true
    LaunchedEffect(displayedFrame, displayedCoversView, failed, mode, forecastSource, ready, renderer, lightning, snapshot?.frames?.lastOrNull()) {
        val source = displayedFrame?.source ?: return@LaunchedEffect
        val sameProduct = when {
            mode == NativeRadarMode.OBSERVED -> source.isObserved
            forecastSource == NativeRadarSource.CHMI_NOWCAST -> source == forecastSource
            forecastSource.isCloudLayer -> source.isCloudLayer
            else -> source.accumulationHours > 0
        }
        if (failed && (!sameProduct || !displayedCoversView ||
                lightning && displayedFrame != snapshot?.frames?.lastOrNull())) {
            renderer.clearFrame()
            displayedFrame = null
            displayedBounds = null
        } else if (ready) renderer.setDisplayedFrameVisible(displayedCoversView)
    }
    // A style reload or rotation restores the camera too. Never discard a manual pan or zoom.
    var fittedZoom by rememberSaveable(location.latitude, location.longitude, options.ringKm) {
        mutableStateOf<Double?>(null)
    }
    fun cameraInset() = bottomPadding.coerceIn(0, ((renderer.view.height - topPadding) * 2 / 3).coerceAtLeast(0))
    fun homePosition(map: MapLibreMap): CameraPosition {
        val spanPx = minOf(renderer.view.width, renderer.view.height - topPadding - cameraInset())
        val density = renderer.view.resources.displayMetrics.density.toDouble()
        val zoom = radarRingZoom(location.latitude, options.ringKm, spanPx / density,
            maxOf(7.0, location.radarHomeZoom()), maxOf(renderer.view.width, renderer.view.height) / density)
        return CameraPosition.Builder(map.cameraPosition)
            .target(LatLng(location.latitude, location.longitude)).zoom(zoom).build()
    }
    val windowSize = LocalWindowInfo.current.containerSize
    var fittedHere by remember(renderer, windowSize) { mutableStateOf(false) }
    LaunchedEffect(visible, ready, renderer, controlsHeight, topPadding, bottomPadding,
        location.latitude, location.longitude, options.ringKm, windowSize) {
        val map = renderer.map ?: return@LaunchedEffect
        if (!visible || !ready || controlsHeight == 0 || renderer.view.height == 0) return@LaunchedEffect
        val previous = map.cameraPosition
        val atHome = previous.target?.let {
            kotlin.math.abs(it.latitude - location.latitude) < 0.0001 &&
                kotlin.math.abs(it.longitude - location.longitude) < 0.0001 &&
                fittedZoom?.let { zoom -> kotlin.math.abs(previous.zoom - zoom) < 0.001 } == true
        } == true
        map.moveCamera(CameraUpdateFactory.paddingTo(0.0, topPadding.toDouble(), 0.0, cameraInset().toDouble()))
        if (options.ringKm > 0 && renderer.view.width > 0 && (fittedZoom == null || atHome)) {
            val home = homePosition(map)
            // Refit both ways after rotation. Changes to the legend alone may only zoom out.
            if (!fittedHere || fittedZoom == null || home.zoom < previous.zoom - 0.001) {
                fittedHere = true
                fittedZoom = home.zoom
                map.moveCamera(CameraUpdateFactory.newCameraPosition(home))
            }
        }
    }
    val fallback = if (mode == NativeRadarMode.FORECAST && !showClouds && forecastSource != NativeRadarSource.CHMI_NOWCAST) {
        NativeRadarData.sourceFor(viewport)
    } else null
    val outsideRegionalCoverage = mode == NativeRadarMode.FORECAST && snapshot?.source == NativeRadarSource.EUROPE &&
        snapshot?.coverage?.contains(viewport) != true
    val preferHourlyDay = mode == NativeRadarMode.FORECAST && effectiveRange == RadarForecastRange.DAY && !showClouds
    val czechFallbackForMax = czechRadar && effectiveRange == RadarForecastRange.FULL
    val requestedForecastBounds = forecastBounds.takeIf {
        mode == NativeRadarMode.FORECAST && (!forecastSource.isChmi || snapshot?.source?.isChmi == false)
    }
    // A retry changes reload or recreates the renderer. Always check the listing again in either case.
    var canReuseChmi by remember(renderer, reload, mode, forecastSource, czechObservations) { mutableStateOf(false) }
    LaunchedEffect(mode, forecastSource, czechObservations, preferHourlyDay, czechFallbackForMax, fallback, outsideRegionalCoverage,
        requestedForecastBounds, viewportMeasured, reload, ready, visible, provider, renderer) {
        if (!visible || !ready || !viewportMeasured) return@LaunchedEffect
        var substitutes = 0
        while (visible) {
            val bounds = currentForecastBounds
            val coverageViewport = currentCzechViewport?.takeIf {
                forecastSource.isChmi || czechObservations || czechFallbackForMax
            } ?: currentViewport
            loading = snapshot == null || requestedForecastBounds != null && checkedForecastBounds != bounds
            when (val result = provider.fetch(mode, coverageViewport, forecastSource = forecastSource,
                czechObservations = czechObservations, preferHourlyDay = preferHourlyDay,
                allowChmiReuse = canReuseChmi && !failed && displayedFrame in snapshot?.frames.orEmpty(),
                czechFallbackForMax = czechFallbackForMax, checkForecastImage = { candidate ->
                    val available = radarForecastWindow(candidate.frames, effectiveRange)
                    val first = available[radarFrameIndex(available, selectedTime, observed = false)]
                    renderer.loadForecastImage(first, if (first.source.isAladin) chmiRadarCoverage else bounds)
                })) {
                is NativeRadarResult.Success -> {
                    canReuseChmi = result.snapshot.source.isChmi
                    if (mode == NativeRadarMode.FORECAST) checkedForecastBounds = bounds
                    snapshot = result.snapshot
                }
                is NativeRadarResult.Failure -> {
                    canReuseChmi = false
                    if (BuildConfig.DEBUG) Log.w("NativeRadar", "${result.source}: ${result.reason}: ${result.message}")
                    if (result.reason != NativeRadarFailure.NETWORK ||
                        snapshot?.canKeepForecastAt(Instant.now(), coverageViewport) != true ||
                        requestedForecastBounds != null && checkedForecastBounds != bounds) {
                        snapshot = null
                        failed = true
                        playing = false
                    }
                }
            }
            loading = false
            substitutes = if (czechObservations && snapshot?.source?.isChmi != true) substitutes + 1 else 0
            delay(radarRefreshMillis(snapshot?.source, substitutes))
        }
    }
    val frames = remember(snapshot, mode, effectiveRange) {
        val available = snapshot?.takeIf { it.mode == mode }?.frames.orEmpty()
        if (mode == NativeRadarMode.FORECAST) radarForecastWindow(available, effectiveRange) else available
    }
    LaunchedEffect(frames.size) {
        if (frames.size < 2) playing = false
    }
    val frameIndex = radarFrameIndex(frames, selectedTime, mode == NativeRadarMode.OBSERVED)
    val selected = frames.getOrNull(frameIndex)
    val visibleFrame = displayedFrame
    val visibleSource = visibleFrame?.source ?: snapshot?.takeIf { it.mode == mode }?.source
    // Before the first answer, expect the usual source for the place, so its scale does not resize the panel later.
    val expectedSource = when {
        viewportMeasured && mode == NativeRadarMode.FORECAST -> forecastSource
        !(if (viewportMeasured) czechRadar else location.chmiRadarCandidate()) ->
            if (mode == NativeRadarMode.OBSERVED) NativeRadarSource.RAINVIEWER else forecastSource
        mode == NativeRadarMode.OBSERVED -> NativeRadarSource.CHMI_OBSERVED
        showClouds -> NativeRadarSource.CHMI_ALADIN_CLOUDS
        else -> NativeRadarSource.CHMI_ALADIN
    }
    val renderBounds = when {
        selected?.source?.isAladin == true -> chmiRadarCoverage
        selected?.source?.isChmi == true -> chmiRadarImageBounds
        mode == NativeRadarMode.FORECAST -> checkedForecastBounds ?: forecastBounds
        else -> viewport
    }
    // Cancel transitions as soon as the viewport leaves the validated image, keeping the playback intent.
    val canRender = visible && ready && selected != null && coversView(selected.source, renderBounds)
    val playbackRange = effectiveRange.takeIf { mode == NativeRadarMode.FORECAST }
    val skipUnavailable = playbackRange != null
    var skippedFrames by remember(frames) { mutableStateOf(false) }
    fun lookahead(index: Int): List<Int> = radarPlaybackLookahead(frames, index, speed, playbackRange,
        count = if (playbackRange == RadarForecastRange.DAY) 6 else 3)
    val prefetchScope = rememberCoroutineScope()
    val buffer = remember(renderer, frames, renderBounds, speed, canRender) {
        RadarFrameBuffer(prefetchScope) { renderer.prefetchEncodedImage(frames[it], renderBounds) }
    }
    DisposableEffect(buffer) { onDispose { buffer.clear() } }
    LaunchedEffect(selected, renderBounds, canRender, reload, renderer, playing) {
        if (!canRender || playing) return@LaunchedEffect
        if (displayedFrame != null) delay(120)
        frameLoading = true
        try {
            buffer.await(frameIndex)
            renderer.load(selected, renderBounds)
            coroutineContext.ensureActive()
            renderer.display(selected, renderBounds, if (options.smooth && !lightning) 180L else 0L)
            displayedFrame = selected
            displayedBounds = renderBounds
            failed = false
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            if (BuildConfig.DEBUG) Log.w("NativeRadar", "Frame load failed for ${selected.source}", error)
            failed = true
            playing = false
        } finally { frameLoading = false }
    }
    LaunchedEffect(frames, selected, displayedFrame, displayedBounds, renderBounds, canRender, failed, playing, renderer, speed) {
        if (!canRender || failed || playing || selected.source == NativeRadarSource.RAINVIEWER ||
            frames.size < 2 || displayedFrame != selected || displayedBounds != renderBounds) return@LaunchedEffect
        buffer.prepare(lookahead(frameIndex))
    }
    LaunchedEffect(frames, renderBounds, playbackRange, speed, playing, canRender, renderer, options.smooth, lightning) {
        if (!canRender || !playing || frames.size < 2) return@LaunchedEffect
        try {
            coroutineScope {
                var index = frameIndex
                val initial = frames[index]
                if (displayedFrame != initial || displayedBounds != renderBounds) {
                    frameLoading = true
                    buffer.await(index)
                    renderer.load(initial, renderBounds)
                    renderer.display(initial, renderBounds, 0)
                    displayedFrame = initial
                    displayedBounds = renderBounds
                }
                // Decoding and motion for the following step run while the current step plays.
                val motionCache = RadarInterpolation.MotionCache()
                var prepared: Pair<Int, Deferred<List<RadarInterpolation>?>>? = null
                var lateIndex: Int? = null
                var shownAt = SystemClock.uptimeMillis()
                while (playing) {
                    val adjacent = nextRadarPlaybackIndex(frames, index, speed, playbackRange)
                    val current = frames[index]
                    val upcoming = if (current.source != NativeRadarSource.RAINVIEWER) lookahead(index) else emptyList()
                    lateIndex = lateIndex?.takeIf(buffer::isPending)
                    buffer.prepare(upcoming + listOfNotNull(lateIndex))
                    frameLoading = buffer.isPending(adjacent)
                    val nextIndex = if (skipUnavailable) {
                        val candidates = upcoming.toMutableList()
                        var candidate: Int
                        while (true) {
                            candidate = buffer.nextAvailable(candidates) { renderer.hasImage(frames[it], renderBounds) }
                                ?: throw IOException("No forecast image is currently available.")
                            try {
                                renderer.load(frames[candidate], renderBounds)
                                break
                            } catch (_: InvalidRadarImage) {
                                candidates.remove(candidate)
                            }
                        }
                        candidate
                    } else adjacent.also {
                        buffer.await(it)
                        renderer.load(frames[it], renderBounds)
                    }
                    val next = frames[nextIndex]
                    val skipped = nextIndex != adjacent
                    if (skipped) {
                        skippedFrames = true
                        // Let one slow image finish for the next loop while advancing on the buffered ones.
                        if (lateIndex == null && buffer.isPending(adjacent)) lateIndex = adjacent
                    }
                    val step = prepared?.takeIf { it.first == index && !skipped }?.second
                    if (step == null) prepared?.second?.cancel()
                    prepared = null
                    val preparedBlends = step?.await()
                    val duration = radarPlaybackMillis(current, frames[adjacent], speed)
                    // Only the first step estimates on the boundary; its deadline leaves time for a smooth blend.
                    val blends = if (!options.smooth || skipped || step != null) preparedBlends
                        else renderer.prepareBetween(current, next, renderBounds, motionCache,
                            SystemClock.uptimeMillis() + duration / 2)
                    val start = radarPlaybackStepStart(shownAt, SystemClock.uptimeMillis(), RADAR_SOURCE_HOLD_MILLIS)
                    frameLoading = false
                    coroutineContext.ensureActive()
                    if (!playing) break
                    if (options.smooth && !next.source.isObserved) {
                        val followingIndex = nextRadarPlaybackIndex(frames, nextIndex, speed, playbackRange)
                        val following = frames[followingIndex]
                        prepared = nextIndex to async {
                            try {
                                buffer.await(followingIndex)
                                if (skipUnavailable && !renderer.hasImage(following, renderBounds)) return@async null
                                renderer.load(following, renderBounds)
                                renderer.prepareBetween(next, following, renderBounds, motionCache, start + duration)
                            } catch (error: Exception) {
                                if (error is kotlinx.coroutines.CancellationException) throw error
                                null // The step reloads its frame on the boundary and reports a real failure there.
                            }
                        }
                    }
                    if (skipped || !options.smooth || lightning) {
                        delay(duration - (SystemClock.uptimeMillis() - start))
                        // Give a slow satellite image a chance to appear without blocking rain indefinitely.
                        if (lightning && settledLightning != current.validTime) {
                            withTimeoutOrNull(2500L) {
                                snapshotFlow { settledLightning }.first { it == current.validTime }
                                delay(250L)
                            }
                        }
                        renderer.display(next, renderBounds, 0)
                    } else showRadarPlaybackTransition(renderer, current, next, renderBounds, start, duration, blends) {
                        estimating = it
                    }
                    shownAt = SystemClock.uptimeMillis()
                    coroutineContext.ensureActive()
                    if (!playing) break
                    displayedFrame = next
                    displayedBounds = renderBounds
                    selectedTime = radarSelectedTime(frames, nextIndex)
                    index = nextIndex
                }
                prepared?.second?.cancel()
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            if (BuildConfig.DEBUG) Log.w("NativeRadar", "Playback frame load failed for ${displayedFrame?.source}", error)
            failed = true
            playing = false
        } finally { frameLoading = false }
    }
    LaunchedEffect(showDetails, visibleSource, provider) {
        legend = null; legendFailed = false
        val source = visibleSource ?: return@LaunchedEffect
        if (showDetails && source != NativeRadarSource.RAINVIEWER && !source.isAladin) {
            try {
                val image = decodeRadarBitmap(provider.fetchBytes(NativeRadarUrls.legend(source), 4_000_000))
                legend = withContext(Dispatchers.Default) { image.withRadarColors(source) }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                legendFailed = true
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().testTag("native-radar")) {
        key(renderer) { AndroidView(factory = { renderer.view }, modifier = Modifier.fillMaxSize(), update = { view ->
            view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            view.visibility = if (active) android.view.View.VISIBLE else android.view.View.INVISIBLE
        }) }
        val boltLabel = stringResource(R.string.lightning)
        val cloudLabel = stringResource(R.string.native_radar_clouds)
        val measurer = rememberTextMeasurer()
        val labelStyle = MaterialTheme.typography.labelLarge
        val density = LocalDensity.current
        fun labelWidth(label: String) = with(density) {
            measurer.measure(label, labelStyle).size.width.toDp() + 4.dp
        }
        // Four 48 dp targets, four gaps and the two outside margins always fit first.
        val labelSpace = maxWidth - 240.dp
        val boltWidth = labelWidth(boltLabel)
        Row(Modifier.fillMaxWidth().padding(top = maxOf(8, topInsetDp).dp, start = 12.dp, end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // The outline separates the buttons from the dark map, which has almost the same color.
            val outline = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            val controlColors = IconButtonDefaults.outlinedIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface)
            RadarLayerButton(boltLabel, Icons.Rounded.Bolt, lightning, boltWidth <= labelSpace,
                Modifier.testTag("radar-lightning"), activeColor = LightningInk, iconColor = lightningAccent(),
                onActiveColor = Color.White) { enabled ->
                feedback()
                selectView(selectedMode, withLightning = enabled)
            }
            RadarLayerButton(cloudLabel, Icons.Rounded.Cloud, mode == NativeRadarMode.FORECAST && showClouds,
                boltWidth + labelWidth(cloudLabel) <= labelSpace) { choice ->
                feedback()
                if (choice && range == RadarForecastRange.NOWCAST) range = RadarForecastRange.SIX_HOURS
                selectView(NativeRadarMode.FORECAST, clouds = choice)
            }
            Spacer(Modifier.weight(1f))
            OutlinedIconButton(onClick = {
                feedback()
                playing = false
                showOptions = true
            }, modifier = Modifier.size(48.dp).testTag("radar-settings"), border = outline, colors = controlColors) {
                Icon(Icons.Rounded.Tune, stringResource(R.string.radar_options))
            }
            OutlinedIconButton(onClick = {
                feedback()
                renderer.map?.let { map ->
                    val home = homePosition(map)
                    fittedZoom = home.zoom
                    val target = CameraUpdateFactory.newCameraPosition(home)
                    if (ValueAnimator.areAnimatorsEnabled()) map.animateCamera(target) else map.moveCamera(target)
                }
            }, modifier = Modifier.size(48.dp).semantics {
                if (options.ringKm > 0) stateDescription = "${options.ringKm} km"
            }, border = outline, colors = controlColors) {
                Icon(Icons.Rounded.MyLocation, stringResource(R.string.native_radar_recenter))
            }
        }
        RadarPlaybackPanel(
            collapsed = collapsed,
            onCollapse = { feedback(); collapsed = !collapsed },
            onLatest = if (mode == NativeRadarMode.OBSERVED && (selectedTime != null || playing)) ({
                feedback()
                playing = false
                selectedTime = null
            }) else null,
            lightning = if (!lightning) null else ({
                key(renderer) {
                    val archive = playing || selectedTime != null
                    var needsLatest by remember { mutableStateOf(true) }
                    val matches = visibleFrame == null || visibleFrame == selected && displayedCoversView
                    SideEffect { needsLatest = archive || (needsLatest && !matches) }
                    val availability = if (archive) {
                        when {
                            failed -> LightningAvailability.UNAVAILABLE
                            ready && viewportMeasured && displayedCoversView && visibleFrame != null &&
                                visibleFrame.source.isObserved && visibleFrame == selected -> LightningAvailability.READY
                            else -> LightningAvailability.WAITING
                        }
                    } else {
                        // Ordinary rain refreshes must not discard a valid, independently timed observation.
                        lightningAvailability(ready && viewportMeasured && (!needsLatest || matches),
                            mode, playing, visibleFrame, selectedTime, failed)
                    }
                    LightningReadout(provider, viewport, uncoveredViewport ?: viewport, zone,
                        mapWidthDp = renderer.view.width / renderer.view.resources.displayMetrics.density,
                        history = options.history, anchor = renderer.anchorLayer, place = location,
                        archiveEnd = selected?.validTime?.takeIf { archive }, playing = playing,
                        nextEnd = if (playing && frames.size > 1)
                            frames[nextRadarPlaybackIndex(frames, frameIndex, speed, playbackRange)].validTime else null,
                        onSettled = { settledLightning = it },
                        onLive = {
                            feedback()
                            playing = false
                            liveUrl = liveLightningMap(viewport)
                        },
                        visible = visible, active = visible && availability == LightningAvailability.READY,
                        blocked = availability == LightningAvailability.UNAVAILABLE, style = { renderer.map?.style })
                }
            }),
            mode = mode,
            range = effectiveRange,
            speed = speed,
            showClouds = showClouds,
            frames = frames,
            frameIndex = frameIndex,
            shownTime = visibleFrame?.validTime,
            source = visibleSource,
            zone = zone,
            playing = playing,
            ready = ready,
            loading = loading || frameLoading,
            failed = failed,
            onPlayPause = {
                feedback()
                if (!playing) skippedFrames = false
                // New radar can arrive before satellite coverage. Start replay in the archive.
                if (!playing && lightning && frameIndex == frames.lastIndex && frames.size > 1) {
                    selectedTime = frames.first().validTime.epochSecond
                }
                playing = !playing
            },
            onSeek = {
                if (it != frameIndex) touch.seek(options.haptics, it == 0 || it == frames.lastIndex)
                if (it != frameIndex || playing) {
                    playing = false
                    selectedTime = radarSelectedTime(frames, it)
                }
            },
            onMode = { choice ->
                if (choice != mode || lightning) {
                    feedback()
                    selectView(choice)
                }
            },
            onRange = { choice ->
                if (choice != effectiveRange) {
                    feedback()
                    range = choice
                    playing = false
                    selectedTime = null
                    if (failed) {
                        failed = false
                        reload++
                    }
                }
            },
            onSpeed = { choice ->
                if (choice != speed) feedback()
                speeds = IntArray(defaultSpeeds.size) { speeds.getOrElse(it) { defaultSpeeds[it] } }
                    .also { it[speedIndex] = choice }
                prefs.edit { putInt("speed_$speedIndex", choice) }
            },
            onRetry = {
                failed = false
                if (!ready) styleAttempt++ else reload++
            },
            onShowKey = { playing = false; showDetails = true },
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(start = 12.dp, end = 12.dp, bottom = controlsGapDp.dp)
                .widthIn(max = 640.dp).fillMaxWidth()
                // Leave room for the map buttons in the top corner.
                .heightIn(max = (if (options.ringKm > 0)
                    (maxHeight - topInsetDp.dp) * (2f / 3f) - controlsGapDp.dp
                else maxHeight - (topInsetDp + controlsGapDp + 56).dp).coerceAtLeast(120.dp))
                .onSizeChanged { controlsHeight = it.height },
            smoothed = estimating,
            offerNowcast = czechRadar && !showClouds,
            scale = radarScale(visibleSource ?: expectedSource),
            skippedFrames = skippedFrames,
            visible = visible,
        )
    }
    // Drop the live page and its connection whenever the app leaves the foreground.
    if (active && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) {
        liveUrl?.let { LiveLightningMap(it, onBack = { liveUrl = null }) }
    }
    if (showOptions) RadarOptionsSheet(options, onReset = {
        speeds = defaultSpeeds.copyOf()
        prefs.edit { clear() }
        if (options.start != RadarStart.FORECAST) applyStartOnReturn = true
        options = RadarOptions()
        feedback()
    }, onChange = { next ->
        if (next != options) {
            if (next.opacity != options.opacity) touch.seek(next.haptics, next.opacity == 20 || next.opacity == 100)
            else touch.click(next.haptics)
            if (next.start != options.start) applyStartOnReturn = true
            options = next
            next.save(prefs)
        }
    }, onClose = { showOptions = false })
    if (showDetails) WeatherSheet(onDismissRequest = { showDetails = false }, sheetState = rememberModalBottomSheetState()) {
        val openLink = radarLinkOpener()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.native_radar_key), style = MaterialTheme.typography.headlineSmall)
            if (lightning) {
                Text(stringResource(R.string.lightning), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.lightning_note))
                Text(stringResource(R.string.radar_area_note))
                Text(stringResource(R.string.radar_history_note))
                TextButton(onClick = {
                    openLink("https://view.eumetsat.int/productviewer/productDetails/mtg_fd%3Ali_afa")
                }) { Text("© EUMETSAT · Meteosat LI") }
            }
            Text(visibleSource?.providerName.orEmpty(), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(radarLayerNote(mode, showClouds, visibleSource)))
            if (visibleSource?.let(::radarScale) != null) Text(stringResource(R.string.native_radar_light_rain_note))
            if (visibleSource?.isChmi == true) {
                Row {
                    TextButton(onClick = {
                        openLink(if (visibleSource == NativeRadarSource.CHMI_ALADIN_CLOUDS)
                            "https://www.chmi.cz/web/chmi.cz/predpoved-pocasi/aladin/oblacnost"
                        else if (visibleSource == NativeRadarSource.CHMI_ALADIN)
                            "https://www.chmi.cz/web/chmi.cz/predpoved-pocasi/aladin/srazky"
                        else "https://produkty.chmi.cz/radar/")
                    }) { Text(visibleSource.modelName) }
                    TextButton(onClick = { openLink("https://creativecommons.org/licenses/by/4.0/") }) {
                        Text("CC BY 4.0")
                    }
                }
            }
            if (mode == NativeRadarMode.FORECAST) Text(stringResource(R.string.native_radar_smoothing_note))
            legend?.let { Image(it.asImageBitmap(), stringResource(R.string.native_radar_key),
                Modifier.fillMaxWidth().height(320.dp).background(Color.White)) }
            if ((mode == NativeRadarMode.FORECAST || visibleSource?.isChmi == true) && legend == null &&
                visibleSource?.isAladin != true) {
                if (legendFailed || visibleSource == null) Text(stringResource(R.string.native_radar_failed))
                else CircularProgressIndicator(Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun RadarLayerButton(
    label: String,
    icon: ImageVector,
    checked: Boolean,
    showLabel: Boolean,
    modifier: Modifier = Modifier,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    iconColor: Color = MaterialTheme.colorScheme.onSurface,
    onActiveColor: Color = MaterialTheme.colorScheme.onPrimary,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(checked = checked, onCheckedChange = onCheckedChange,
        modifier = modifier.semantics { contentDescription = label },
        shape = MaterialTheme.shapes.extraLarge,
        color = if (checked) activeColor else colors.surface,
        contentColor = if (checked) onActiveColor else colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (checked) onActiveColor else iconColor)
            if (showLabel) Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

private fun radarLayerNote(mode: NativeRadarMode, showClouds: Boolean, source: NativeRadarSource?): Int = when {
    source == NativeRadarSource.CHMI_OBSERVED -> R.string.native_radar_chmi_observed_note
    source == NativeRadarSource.CHMI_NOWCAST -> R.string.native_radar_chmi_nowcast_note
    source == NativeRadarSource.CHMI_ALADIN -> R.string.native_radar_chmi_aladin_note
    source == NativeRadarSource.CHMI_ALADIN_CLOUDS -> R.string.native_radar_chmi_aladin_clouds_note
    mode == NativeRadarMode.OBSERVED -> R.string.native_radar_observed_note
    showClouds -> R.string.native_radar_cloud_note
    else -> R.string.native_radar_model_note
}

private suspend fun decodeRadarBitmap(bytes: ByteArray): Bitmap {
    return withContext(Dispatchers.Default) {
        ensureActive()
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        check(options.outWidth in 1..1024 && options.outHeight in 1..1024)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Invalid radar image")
    }
}

private fun Bitmap.withRadarColors(source: NativeRadarSource): Bitmap {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    for (index in pixels.indices) pixels[index] = radarDisplayColor(source, pixels[index])
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

private fun maskChmiRadar(image: Bitmap, source: NativeRadarSource): Bitmap {
    val width = CHMI_RADAR_WIDTH
    val height = CHMI_RADAR_HEIGHT
    require(image.width == width && image.height == height)
    val pixels = IntArray(width * height)
    image.getPixels(pixels, 0, width, 0, 0, width, height)
    // Keep the full georeferenced extent while removing decorations.
    for (y in 0 until height) {
        for (x in 0 until width) {
            val index = y * width + x
            pixels[index] = radarDisplayColor(source, chmiRadarDataPixel(x, y, pixels[index]))
        }
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

private fun clearChmiAladinBorder(image: Bitmap): Bitmap = image.copy(Bitmap.Config.ARGB_8888, true).apply {
    val empty = IntArray(maxOf(width, height))
    // Keep the full geographic extent and remove the one-pixel frame drawn around the official image.
    setPixels(empty, 0, width, 0, 0, width, 1)
    setPixels(empty, 0, width, 0, height - 1, width, 1)
    setPixels(empty, 0, 1, 0, 0, 1, height)
    setPixels(empty, 0, 1, width - 1, 0, 1, height)
}

/**
 * ČHMÚ publishes every five minutes. After a substitute was shown in its place, ask it again soon, then less often:
 * each attempt downloads a 320 kB listing. [substitutes] counts the attempts in a row that ended without ČHMÚ.
 */
internal fun radarRefreshMillis(source: NativeRadarSource?, substitutes: Int): Long = when {
    source?.isChmi == true || substitutes > 2 -> 5 * 60_000L
    substitutes == 1 -> 20_000L
    else -> 60_000L
}

private fun CzechLocation.radarHomeZoom(): Double = if (chmiRadarCandidate()) 7.5 else 6.0

/** MapLibre returns unwrapped bounds, which can span more than one world when zoomed out. */
internal fun radarViewportBounds(south: Double, west: Double, north: Double, east: Double): NativeRadarBounds? {
    val bottom = south.coerceAtLeast(-MERCATOR_LATITUDE)
    val top = north.coerceAtMost(MERCATOR_LATITUDE)
    if (!west.isFinite() || !east.isFinite() || !(bottom < top) || !(west < east)) return null
    if (east - west >= 360.0) return NativeRadarBounds(bottom, -180.0, top, 180.0)
    val left = ((west + 180) % 360 + 360) % 360 - 180
    val right = left + (east - west)
    return if (right > left) NativeRadarBounds(bottom, left, top, right) else null
}

internal fun radarImageBounds(bounds: NativeRadarBounds): List<NativeRadarBounds> {
    if (bounds.east - bounds.west >= 360.0) return listOf(
        NativeRadarBounds(bounds.south, -180.0, bounds.north, 0.0),
        NativeRadarBounds(bounds.south, 0.0, bounds.north, 180.0),
    )
    val west = ((bounds.west + 180) % 360 + 360) % 360 - 180
    val east = west + bounds.east - bounds.west
    return if (east <= 180) listOf(NativeRadarBounds(bounds.south, west, bounds.north, east)) else listOf(
        NativeRadarBounds(bounds.south, west, bounds.north, 180.0),
        NativeRadarBounds(bounds.south, -180.0, bounds.north, east - 360),
    )
}

internal fun radarForecastBounds(viewport: NativeRadarBounds, previous: NativeRadarBounds? = null): NativeRadarBounds {
    val south = viewport.south.coerceAtLeast(-MERCATOR_LATITUDE)
    val north = viewport.north.coerceAtMost(MERCATOR_LATITUDE)
    val width = viewport.east - viewport.west
    val height = north - south
    if (previous != null && height > 0 && south >= previous.south && north <= previous.north) {
        val previousWidth = previous.east - previous.west
        val offset = ((viewport.west - previous.west) % 360 + 360) % 360
        if ((previousWidth >= 360 || offset + width <= previousWidth) &&
            previousWidth <= width * 2 && previous.north - previous.south <= height * 2) return previous
    }
    if (height <= 0) return viewport
    // Include a small margin so nearby pans reuse the same forecast request and image.
    val paddedSouth = (south - height / 8).coerceAtLeast(-MERCATOR_LATITUDE)
    val paddedNorth = (north + height / 8).coerceAtMost(MERCATOR_LATITUDE)
    if (width * 1.25 >= 360) return NativeRadarBounds(paddedSouth, -180.0, paddedNorth, 180.0)
    val west = ((viewport.west - width / 8 + 180) % 360 + 360) % 360 - 180
    return NativeRadarBounds(paddedSouth, west, paddedNorth, west + width * 1.25)
}

internal fun radarImageDimensions(bounds: NativeRadarBounds): Pair<Int, Int> {
    val width = radarMercatorX(bounds.east - bounds.west)
    val height = radarMercatorY(bounds.north) - radarMercatorY(bounds.south)
    val scale = 768 / maxOf(width, height)
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}

/** Keep the actual source frame for several refreshes without pausing longer at slower speeds. */
private const val RADAR_SOURCE_HOLD_MILLIS = 50L
/** Longest edge of motion estimates and estimated images; source frames stay at full size. */
private const val RADAR_ESTIMATE_MAX_EDGE = 320
/** Estimated images are rendered at most about 30 times per second. */
private const val RADAR_ESTIMATE_FRAME_MILLIS = 33L
private class InvalidRadarImage(cause: RuntimeException) : IOException("Invalid radar image.", cause)

/**
 * Plays from the displayed [from] frame to the loaded [to] frame over [durationMillis] from [start] and ends with
 * [to] displayed.
 *
 * With animations enabled and prepared [blends] between two images of the same product and run, the source frame
 * stays for [RADAR_SOURCE_HOLD_MILLIS] and motion estimates fill the rest. Adjacent forecast frames without
 * coherent motion fade their layer opacity over the same part of the step.
 */
private suspend fun showRadarPlaybackTransition(
    renderer: NativeRadarRenderer,
    from: NativeRadarFrame,
    to: NativeRadarFrame,
    bounds: NativeRadarBounds,
    start: Long,
    durationMillis: Long,
    blends: List<RadarInterpolation>?,
    onEstimate: (Boolean) -> Unit,
) {
    fun elapsed() = SystemClock.uptimeMillis() - start
    val animate = ValueAnimator.areAnimatorsEnabled()
    val nearbyForecast = radarNearbyForecast(from, to)
    try {
        if (animate && nearbyForecast && blends != null && renderer.beginBetween(from, bounds, blends)) {
            val hold = RADAR_SOURCE_HOLD_MILLIS
            delay(hold - elapsed())
            val span = (durationMillis - hold).coerceAtLeast(1)
            while (true) {
                val renderedAt = SystemClock.uptimeMillis()
                val progress = (elapsed() - hold).toFloat() / span
                if (progress >= 1f || !renderer.showBetween(progress)) break
                onEstimate(true)
                delay(RADAR_ESTIMATE_FRAME_MILLIS - (SystemClock.uptimeMillis() - renderedAt))
            }
            delay(durationMillis - elapsed())
            renderer.display(to, bounds, 0)
        } else {
            val fade = when {
                !animate || to.validTime <= from.validTime -> { delay(durationMillis - elapsed()); 0L }
                nearbyForecast -> {
                    delay(RADAR_SOURCE_HOLD_MILLIS - elapsed())
                    (durationMillis - elapsed()).coerceAtLeast(0L)
                }
                else -> (durationMillis / 2).coerceIn(120, 600).also { delay(durationMillis - it - elapsed()) }
            }
            onEstimate(nearbyForecast && fade > 0L)
            renderer.display(to, bounds, fade)
            delay(durationMillis - elapsed())
        }
    } finally {
        renderer.endBetween()
        onEstimate(false)
    }
}

private fun RadarImage<Bitmap>.estimateRaster(maxEdge: Int): RadarImage<RadarRaster> {
    val factor = radarTextureScale(value.width, value.height, maxEdge)
    val image = if (factor == 1f) value
        else value.scale((value.width * factor).roundToInt().coerceAtLeast(1), (value.height * factor).roundToInt().coerceAtLeast(1))
    val pixels = IntArray(image.width * image.height)
    image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
    return withPixels(RadarRaster(image.width, image.height, pixels))
}

private fun radarTextureScale(width: Int, height: Int, maxEdge: Int) =
    (maxEdge.toFloat() / maxOf(width, height)).coerceAtMost(1f)

private class NativeRadarRenderer(
    val view: MapView,
    private val provider: NativeRadarData,
    onTileFailure: () -> Unit,
) {
    var map: MapLibreMap? = null
    var closed = false
    /** The style layer directly above the radar, looked up once because listing the style crosses into native code. */
    var anchorLayer: String? = null
    private var currentLayers = emptyList<String>()
    private var currentFrame: NativeRadarFrame? = null
    private var currentBounds: NativeRadarBounds? = null
    private var displayedFrameVisible = true
    private data class TileFrame(val frame: NativeRadarFrame, val id: String, val bounds: NativeRadarBounds,
        var ready: Boolean = false)
    private var pendingTile: TileFrame? = null
    private var sequence = 0
    private var started = false
    private var resumed = false
    private val loading = Mutex()
    /** Estimates drawn into the displayed image layers; [originals] restores them. */
    private class Between(val layers: List<String>, val originals: List<Bitmap>, val blends: List<RadarInterpolation>,
        val pixels: List<IntArray>, val outputs: List<Bitmap>, var drawn: Boolean = false)
    private var between: Between? = null
    private val tileErrors = MapView.OnTileActionListener { operation, _, _, _, _, _, source ->
        if (!closed && operation == TileOperation.Error && source in currentLayers) {
            currentBounds = null
            onTileFailure()
        }
    }
    init { view.addOnTileActionListener(tileErrors) }
    private val images = object : LinkedHashMap<String, RadarImage<Bitmap>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RadarImage<Bitmap>>?) = size > 6
    }
    private val encodedImages = object : LruCache<String, RadarImage<ByteArray>>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, image: RadarImage<ByteArray>): Int = image.value.size
    }
    private fun imageUrl(frame: NativeRadarFrame, bounds: NativeRadarBounds): String {
        if (frame.source.isChmi) return "${frame.source}/${frame.run}/${frame.validTime}"
        val (width, height) = radarImageDimensions(bounds)
        return NativeRadarUrls.wmsViewport(frame, bounds, width, height)
    }

    private suspend fun imageBytes(frame: NativeRadarFrame, key: String): ByteArray =
        if (frame.source.isChmi) provider.chmiFrameBytes(frame) else provider.fetchBytes(key, 4_000_000)

    fun hasImage(frame: NativeRadarFrame, bounds: NativeRadarBounds): Boolean = radarImageBounds(bounds).all {
        val key = imageUrl(frame, it)
        images.containsKey(key) || encodedImages.get(key) != null
    }

    suspend fun prefetchEncodedImage(frame: NativeRadarFrame, bounds: NativeRadarBounds) = coroutineScope {
        radarImageBounds(bounds).forEach { part ->
            launch {
                val url = imageUrl(frame, part)
                if (images.containsKey(url) || encodedImages.get(url) != null) return@launch
                val bytes = imageBytes(frame, url)
                withContext(Dispatchers.Default) {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    check(options.outWidth in 1..1024 && options.outHeight in 1..1024)
                }
                coroutineContext.ensureActive()
                encodedImages.put(url, RadarImage(bytes))
            }
        }
    }

    suspend fun load(frame: NativeRadarFrame, bounds: NativeRadarBounds) = loading.withLock {
        check(!closed) { "Radar renderer is closed." }
        if (frame.source == NativeRadarSource.RAINVIEWER) {
            if (currentFrame == frame) {
                if (currentBounds != bounds) { awaitTiles(currentLayers.single()); currentBounds = bounds }
                return@withLock
            }
            val style = checkNotNull(map?.style)
            val tile = pendingTile?.takeIf { it.frame == frame && it.bounds == bounds } ?: run {
                removePendingTile()
                val id = "weather-${sequence++}"
                val tiles = TileSet("2.2.0", NativeRadarUrls.tileTemplate(frame)).apply {
                    maxZoom = 7f
                    attribution = "<a href=\"https://www.rainviewer.com/\">RainViewer</a>"
                }
                style.addSource(RasterSource(id, tiles, 512))
                addLayer(style, id)
                TileFrame(frame, id, bounds).also { pendingTile = it }
            }
            try {
                if (!tile.ready) { awaitTiles(tile.id); tile.ready = true }
            } catch (error: Exception) {
                if (pendingTile === tile) removePendingTile()
                throw error
            }
            return@withLock
        }
        loadForecastImage(frame, bounds)
    }

    // Competing providers must be able to decode independently of the active playback lock.
    suspend fun loadForecastImage(frame: NativeRadarFrame, bounds: NativeRadarBounds) = coroutineScope {
        check(!closed)
        radarImageBounds(bounds).forEach { part -> launch { loadImage(frame, part) } }
    }

    private suspend fun awaitTiles(sourceId: String) {
        check(withTimeoutOrNull(12_000) {
            suspendCancellableCoroutine { continuation ->
                lateinit var rendered: MapView.OnDidFinishRenderingFrameListener
                lateinit var tileAction: MapView.OnTileActionListener
                fun removeListeners() {
                    view.removeOnDidFinishRenderingFrameListener(rendered)
                    view.removeOnTileActionListener(tileAction)
                }
                rendered = MapView.OnDidFinishRenderingFrameListener { fullyRendered, _, _ ->
                    if (fullyRendered && continuation.isActive) {
                        removeListeners()
                        continuation.resume(Unit)
                    }
                }
                tileAction = MapView.OnTileActionListener { operation, _, _, _, _, _, source ->
                    if (source == sourceId && operation == TileOperation.Error && continuation.isActive) {
                        removeListeners()
                        continuation.resumeWithException(java.io.IOException("Radar tile request failed."))
                    }
                }
                view.addOnDidFinishRenderingFrameListener(rendered)
                view.addOnTileActionListener(tileAction)
                map?.triggerRepaint()
                continuation.invokeOnCancellation { removeListeners() }
            }
            true
        } == true) { "Radar tiles did not finish loading." }
    }

    private fun addLayer(style: Style, id: String) {
        val layer = RasterLayer(id, id).withProperties(rasterOpacity(0.001f), rasterFadeDuration(0f))
        // New rain textures must remain below satellite areas even at full opacity.
        val above = if (style.getLayer(LIGHTNING_AREA_LAYER) != null) LIGHTNING_AREA_LAYER else anchorLayer
        style.addLayerBelow(layer, above ?: "selected-place")
    }

    private fun removePendingTile() {
        val id = pendingTile?.id ?: return
        if (!closed) { map?.style?.removeLayer(id); map?.style?.removeSource(id) }
        pendingTile = null
    }

    fun clearFrame() {
        between = null
        removePendingTile()
        val style = map?.style?.takeUnless { closed }
        currentLayers.forEach { id -> style?.removeLayer(id); style?.removeSource(id) }
        currentLayers = emptyList()
        currentFrame = null
        currentBounds = null
        displayedFrameVisible = true
    }

    private var weatherOpacity = RADAR_LAYER_OPACITY

    fun setWeatherOpacity(value: Float) {
        if (closed || value == weatherOpacity) return
        weatherOpacity = value
        val style = map?.style ?: return
        currentLayers.forEach { style.getLayerAs<RasterLayer>(it)?.setProperties(rasterOpacity(value)) }
    }

    fun setDisplayedFrameVisible(visible: Boolean) {
        if (closed || displayedFrameVisible == visible) return
        displayedFrameVisible = visible
        val layerVisibility = visibility(if (visible) Property.VISIBLE else Property.NONE)
        val style = map?.style ?: return
        currentLayers.forEach { style.getLayerAs<RasterLayer>(it)?.setProperties(layerVisibility) }
    }

    fun showCoverage(observed: Boolean) {
        val style = map?.style?.takeUnless { closed } ?: return
        if (!observed) {
            style.removeLayer("radar-coverage")
            style.removeSource("radar-coverage")
        } else if (style.getSource("radar-coverage") == null) {
            style.addSource(RasterSource("radar-coverage", TileSet("2.2.0", NativeRadarUrls.rainViewerCoverageTemplate)
                .apply { maxZoom = 7f; attribution = "<a href=\"https://www.rainviewer.com/\">RainViewer</a>" }, 256))
            style.addLayerBelow(RasterLayer("radar-coverage", "radar-coverage")
                .withProperties(rasterOpacity(0.28f), rasterFadeDuration(0f)), "selected-place")
        }
    }

    private suspend fun loadImage(frame: NativeRadarFrame, bounds: NativeRadarBounds) {
        val url = imageUrl(frame, bounds)
        if (images.containsKey(url)) return
        val cached = encodedImages.get(url)
        val encoded = cached ?: RadarImage(imageBytes(frame, url))
        val raw = try {
            decodeRadarBitmap(encoded.value)
        } catch (error: IllegalArgumentException) {
            encodedImages.remove(url)
            throw InvalidRadarImage(error)
        } catch (error: IllegalStateException) {
            encodedImages.remove(url)
            throw InvalidRadarImage(error)
        }
        val bitmap = when (frame.source) {
            NativeRadarSource.CHMI_OBSERVED, NativeRadarSource.CHMI_NOWCAST ->
                withContext(Dispatchers.Default) { maskChmiRadar(raw, frame.source) }
            NativeRadarSource.CHMI_ALADIN ->
                withContext(Dispatchers.Default) { clearChmiAladinBorder(raw).withRadarColors(frame.source) }
            NativeRadarSource.CHMI_ALADIN_CLOUDS ->
                withContext(Dispatchers.Default) { clearChmiAladinBorder(raw) }
            NativeRadarSource.GDPS, NativeRadarSource.GDPS_HOURLY ->
                withContext(Dispatchers.Default) { raw.withRadarColors(frame.source) }
            else -> raw
        }
        coroutineContext.ensureActive()
        if (cached == null) encodedImages.put(url, encoded)
        images[url] = encoded.withPixels(bitmap)
    }

    /**
     * Estimates display-only blends from the loaded [from] image to the loaded [to] image, one per image part.
     * Rain matching uses smaller rasters. Clouds keep the source resolution so weak gradients survive matching.
     * If no part has coherent motion, keep the layer fade and avoid uploading a new image on every tick.
     * Returns null for tiles, incompatible frames, disabled animations or missing images.
     */
    suspend fun prepareBetween(
        from: NativeRadarFrame,
        to: NativeRadarFrame,
        bounds: NativeRadarBounds,
        motionCache: RadarInterpolation.MotionCache,
        deadline: Long,
    ): List<RadarInterpolation>? {
        if (closed || from.source == NativeRadarSource.CHMI_NOWCAST || !radarNearbyForecast(from, to) ||
            !ValueAnimator.areAnimatorsEnabled()) return null
        val pairs = radarImageBounds(bounds).map { part ->
            (images[imageUrl(from, part)] ?: return null) to (images[imageUrl(to, part)] ?: return null)
        }
        return withContext(Dispatchers.Default) {
            val context = coroutineContext
            pairs.map { (first, second) ->
                val edge = if (from.source == NativeRadarSource.GDPS_CLOUDS) maxOf(first.value.width, first.value.height)
                else RADAR_ESTIMATE_MAX_EDGE
                motionCache.prepare(first.estimateRaster(edge), second.estimateRaster(edge)) {
                    context.ensureActive()
                    SystemClock.uptimeMillis() < deadline
                }
            }
        }.map { it ?: return null }.takeIf { blends -> blends.any { it.usesMotion } }
    }

    /** Starts drawing [blends] into the layers that show [from]; false when [from] is no longer shown there. */
    fun beginBetween(from: NativeRadarFrame, bounds: NativeRadarBounds, blends: List<RadarInterpolation>): Boolean {
        endBetween()
        if (closed || currentFrame != from || currentBounds != bounds || currentLayers.size != blends.size) return false
        val originals = radarImageBounds(bounds).map { images[imageUrl(from, it)]?.value ?: return false }
        val outputs = blends.map {
            val scale = radarTextureScale(it.width, it.height, RADAR_ESTIMATE_MAX_EDGE)
            createBitmap((it.width * scale).roundToInt().coerceAtLeast(1),
                (it.height * scale).roundToInt().coerceAtLeast(1))
        }
        between = Between(currentLayers, originals, blends, outputs.map { IntArray(it.width * it.height) }, outputs)
        return true
    }

    /** Draws the estimate at [progress] between the prepared frames; false when the preparation is no longer shown. */
    suspend fun showBetween(progress: Float): Boolean {
        val session = between ?: return false
        withContext(Dispatchers.Default) {
            session.blends.forEachIndexed { index, blend ->
                val output = session.outputs[index]
                val pixels = session.pixels[index]
                blend.render(progress, pixels, output.width, output.height)
                output.setPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
            }
        }
        val style = map?.style
        if (closed || style == null || between !== session || currentLayers !== session.layers) return false
        // ImageSource copies the bitmap, so the same output bitmap can be redrawn for the next estimate.
        session.layers.forEachIndexed { index, id -> style.getSourceAs<ImageSource>(id)?.setImage(session.outputs[index]) }
        session.drawn = true
        return true
    }

    /** Releases the estimate buffers and restores the real image if an estimate is still on screen. */
    fun endBetween() {
        val session = between ?: return
        between = null
        val style = map?.style
        if (closed || style == null || !session.drawn || currentLayers !== session.layers) return
        session.layers.forEachIndexed { index, id -> style.getSourceAs<ImageSource>(id)?.setImage(session.originals[index]) }
    }

    suspend fun display(frame: NativeRadarFrame, bounds: NativeRadarBounds, fadeMillis: Long) {
        val style = map?.style ?: return
        if (closed) return
        if (currentFrame == frame && between == null &&
            (frame.source == NativeRadarSource.RAINVIEWER || currentBounds == bounds)) return
        between = null
        // An instant change within the same image extent keeps the shown layers and replaces their images, so no
        // new texture is ever drawn blank or at partial opacity.
        val parts = radarImageBounds(bounds)
        val sources = currentLayers.map { style.getSource(it) as? ImageSource }
        if (fadeMillis == 0L && frame.source != NativeRadarSource.RAINVIEWER && currentBounds == bounds &&
            sources.size == parts.size && sources.all { it != null }) {
            val replacements = parts.map { checkNotNull(images[imageUrl(frame, it)]).value }
            coroutineContext.ensureActive()
            sources.forEachIndexed { index, source -> source?.setImage(replacements[index]) }
            currentFrame = frame
            return
        }
        val prefix = "weather-${sequence++}"
        val ids = mutableListOf<String>()
        if (frame.source == NativeRadarSource.RAINVIEWER) {
            ids += checkNotNull(pendingTile?.takeIf { it.frame == frame }).id
            pendingTile = null
        } else {
            parts.forEachIndexed { index, part ->
                val image = checkNotNull(images[imageUrl(frame, part)]).value
                val id = "$prefix-$index"
                style.addSource(ImageSource(id, LatLngQuad(LatLng(part.north, part.west), LatLng(part.north, part.east),
                    LatLng(part.south, part.east), LatLng(part.south, part.west)), image))
                addLayer(style, id)
                ids += id
            }
        }
        val layers = ids.map { checkNotNull(style.getLayerAs<RasterLayer>(it)) }
        val old = currentLayers
        val oldLayers = old.mapNotNull { style.getLayerAs<RasterLayer>(it) }
        try {
            coroutineContext.ensureActive()
            if (fadeMillis > 0 && oldLayers.isNotEmpty() && ValueAnimator.areAnimatorsEnabled()) {
                val start = SystemClock.uptimeMillis()
                do {
                    val opacity = withFrameNanos {
                        ((SystemClock.uptimeMillis() - start).toFloat() / fadeMillis).coerceIn(0f, 1f) *
                            weatherOpacity
                    }
                    if (closed) return
                    layers.forEach { it.setProperties(rasterOpacity(opacity)) }
                    oldLayers.forEach { it.setProperties(rasterOpacity(radarCrossfadeUnderOpacity(opacity, weatherOpacity))) }
                } while (opacity < weatherOpacity)
            }
        } catch (error: Exception) {
            if (!closed) {
                ids.forEach { style.removeLayer(it); style.removeSource(it) }
                if (currentLayers === old) oldLayers.forEach { it.setProperties(rasterOpacity(weatherOpacity)) }
            }
            throw error
        }
        layers.forEach { it.setProperties(rasterOpacity(weatherOpacity)) }
        currentLayers = ids
        currentFrame = frame
        currentBounds = bounds
        displayedFrameVisible = true
        old.forEach { style.removeLayer(it); style.removeSource(it) }
    }
    fun synchronize(state: Lifecycle.State, active: Boolean) {
        if (closed) return
        val shouldStart = active && state.isAtLeast(Lifecycle.State.STARTED)
        val shouldResume = active && state.isAtLeast(Lifecycle.State.RESUMED)
        if (!shouldResume && resumed) { view.onPause(); resumed = false }
        if (!shouldStart && started) { view.onStop(); started = false }
        if (shouldStart && !started) { view.onStart(); started = true }
        if (shouldResume && !resumed) { view.onResume(); resumed = true }
    }
    fun close() {
        if (resumed) view.onPause()
        if (started) view.onStop()
        closed = true
        between = null
        view.removeOnTileActionListener(tileErrors)
        images.clear()
        encodedImages.evictAll()
        view.onDestroy()
        map = null
    }
}
