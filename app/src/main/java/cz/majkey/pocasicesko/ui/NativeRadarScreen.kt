package cz.majkey.pocasicesko.ui

import android.animation.ValueAnimator
import android.util.Log
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import android.view.ViewGroup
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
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
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.tile.TileOperation
import org.maplibre.geojson.Point
import java.time.Duration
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
) {
    var opened by rememberSaveable { mutableStateOf(active) }
    LaunchedEffect(active) { if (active) opened = true }
    if (!opened) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    val visible = active && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val styleUrl = "https://tiles.openfreemap.org/styles/" + if (LocalWeatherAppearance.current.dark) "dark" else "positron"
    val zone = remember(timezone) { runCatching { ZoneId.of(timezone ?: "UTC") }.getOrDefault(ZoneId.of("UTC")) }
    var mode by rememberSaveable { mutableStateOf(NativeRadarMode.FORECAST) }
    var range by rememberSaveable { mutableStateOf(RadarForecastRange.SIX_HOURS) }
    var showClouds by rememberSaveable { mutableStateOf(false) }
    var speeds by rememberSaveable {
        mutableStateOf((RadarForecastRange.entries.map { it.defaultSpeed } + 10).toIntArray())
    }
    val speedIndex = if (mode == NativeRadarMode.OBSERVED) RadarForecastRange.entries.size else range.ordinal
    val speed = speeds[speedIndex]
    val forecastSource = when {
        showClouds -> NativeRadarSource.GDPS_CLOUDS
        range == RadarForecastRange.FULL -> NativeRadarSource.GDPS
        else -> NativeRadarSource.GDPS_HOURLY
    }
    var camera by remember(location.latitude, location.longitude) {
        mutableStateOf(CameraPosition.Builder().target(LatLng(location.latitude, location.longitude)).zoom(6.0).build())
    }
    var viewport by remember(location.latitude, location.longitude) {
        val latitude = location.latitude.coerceIn(-82.0, 82.0)
        mutableStateOf(NativeRadarBounds(latitude - 2, location.longitude - 3, latitude + 2, location.longitude + 3))
    }
    var forecastBounds by remember(location.latitude, location.longitude) {
        mutableStateOf(radarForecastBounds(viewport))
    }
    var snapshot by remember(mode, forecastSource) { mutableStateOf<NativeRadarSnapshot?>(null) }
    var selectedTime by rememberSaveable { mutableStateOf<Long?>(null) }
    var displayedFrame by remember { mutableStateOf<NativeRadarFrame?>(null) }
    var displayedBounds by remember { mutableStateOf<NativeRadarBounds?>(null) }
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
    val provider = remember { NativeRadarData() }
    val renderer = remember(styleUrl, styleAttempt) {
        NativeRadarRenderer(MapView(context.also { MapLibre.getInstance(it) }).also { it.onCreate(null) }) {
            failed = true; playing = false
        }
    }
    val currentViewport by rememberUpdatedState(viewport)
    val currentLocation by rememberUpdatedState(location)
    val currentCamera by rememberUpdatedState(camera)
    val topPadding = with(LocalDensity.current) { topInsetDp.dp.roundToPx() }
    val bottomPadding = controlsHeight + with(LocalDensity.current) { (bottomInsetDp + 28).dp.roundToPx() }
    fun clearMapFrames() {
        displayedFrame = null
        displayedBounds = null
        renderer.clear()
        loading = true
        if (ready) failed = false
    }

    DisposableEffect(renderer) {
        val styleError = MapView.OnDidFailLoadingMapListener { if (!renderer.closed) failed = true }
        renderer.view.addOnDidFailLoadingMapListener(styleError)
        onDispose { renderer.close() }
    }
    LaunchedEffect(renderer) { displayedFrame = null; playing = false }
    LaunchedEffect(renderer, active, lifecycleState) {
        renderer.synchronize(lifecycleState, active)
        if (!active || !lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) playing = false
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
                    map.moveCamera(CameraUpdateFactory.newCameraPosition(currentCamera))
                    style.addSource(GeoJsonSource("selected-place", Point.fromLngLat(currentLocation.longitude, currentLocation.latitude)))
                    style.addLayer(CircleLayer("selected-place", "selected-place").withProperties(
                        circleColor("#286EA6"), circleRadius(5f), circleStrokeColor("#FFFFFF"), circleStrokeWidth(2f)))
                    ready = true
                }
            }
        }
        delay(15_000)
        if (!ready && !renderer.closed) failed = true
    }
    DisposableEffect(renderer, ready) {
        val map = renderer.map
        val idle = MapLibreMap.OnCameraIdleListener {
            if (!renderer.closed && map != null && renderer.view.width > 0 && renderer.view.height > 0) {
                camera = map.cameraPosition
                val bounds = map.projection.visibleRegion.latLngBounds
                viewport = NativeRadarBounds(bounds.latitudeSouth, bounds.longitudeWest, bounds.latitudeNorth,
                    if (bounds.longitudeEast > bounds.longitudeWest) bounds.longitudeEast else bounds.longitudeEast + 360)
                forecastBounds = radarForecastBounds(viewport, forecastBounds)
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
    LaunchedEffect(location.latitude, location.longitude) {
        renderer.map?.let { map ->
            val target = CameraPosition.Builder(map.cameraPosition)
                .target(LatLng(location.latitude, location.longitude)).zoom(6.0).build()
            map.moveCamera(CameraUpdateFactory.newCameraPosition(target))
        }
    }
    LaunchedEffect(location.latitude, location.longitude, ready, renderer) {
        if (ready && !renderer.closed) renderer.map?.style?.getSourceAs<GeoJsonSource>("selected-place")
            ?.setGeoJson(Point.fromLngLat(location.longitude, location.latitude))
    }
    LaunchedEffect(mode, ready, renderer) {
        if (ready) renderer.showCoverage(mode == NativeRadarMode.OBSERVED)
    }
    LaunchedEffect(visible, ready, renderer, controlsHeight, topPadding, bottomPadding) {
        val map = renderer.map ?: return@LaunchedEffect
        if (!visible || !ready || controlsHeight == 0 || renderer.view.height == 0) return@LaunchedEffect
        val safeBottom = bottomPadding.coerceAtMost((renderer.view.height - topPadding) * 2 / 3).coerceAtLeast(0)
        map.moveCamera(CameraUpdateFactory.paddingTo(0.0, topPadding.toDouble(), 0.0, safeBottom.toDouble()))
    }
    val fallback = if (mode == NativeRadarMode.FORECAST) NativeRadarData.sourceFor(viewport) else null
    val outsideRegionalCoverage = mode == NativeRadarMode.FORECAST && snapshot?.source == NativeRadarSource.EUROPE &&
        snapshot?.coverage?.contains(viewport) != true
    LaunchedEffect(mode, forecastSource, fallback, outsideRegionalCoverage, reload, visible) {
        if (!visible) return@LaunchedEffect
        delay(350)
        while (visible) {
            loading = true
            when (val result = provider.fetch(mode, currentViewport, forecastSource = forecastSource)) {
                is NativeRadarResult.Success -> snapshot = result.snapshot
                is NativeRadarResult.Failure -> {
                    if (BuildConfig.DEBUG) Log.w("NativeRadar", "${result.source}: ${result.reason}: ${result.message}")
                    snapshot = null; failed = true; playing = false
                }
            }
            loading = false
            delay(60_000)
        }
    }
    val frames = remember(snapshot, mode, range) {
        val available = snapshot?.takeIf { it.mode == mode }?.frames.orEmpty()
        if (mode == NativeRadarMode.FORECAST) radarForecastWindow(available, range) else available
    }
    val frameIndex = selectedTime?.let { time ->
        frames.indexOfFirst { it.validTime.epochSecond >= time }.takeIf { it >= 0 }
    } ?: if (mode == NativeRadarMode.OBSERVED) frames.lastIndex else 0
    val selected = frames.getOrNull(frameIndex)
    val visibleFrame = displayedFrame?.takeIf { (it.source == NativeRadarSource.RAINVIEWER) == (mode == NativeRadarMode.OBSERVED) }
    val visibleSource = visibleFrame?.source ?: snapshot?.takeIf { it.mode == mode }?.source
    val renderBounds = if (mode == NativeRadarMode.FORECAST) forecastBounds else viewport
    LaunchedEffect(selected, renderBounds, ready, visible, reload, renderer, playing) {
        if (!ready || !visible || selected == null || playing) return@LaunchedEffect
        delay(120)
        frameLoading = true
        try {
            renderer.load(selected, renderBounds)
            coroutineContext.ensureActive()
            renderer.display(selected, renderBounds, 180L)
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
    val playbackRange = range.takeIf { mode == NativeRadarMode.FORECAST }
    LaunchedEffect(frames, renderBounds, playbackRange, speed, playing, ready, visible, renderer) {
        if (!visible || !ready || !playing || frames.size < 2) return@LaunchedEffect
        try {
            coroutineScope {
                var index = frameIndex
                val initial = frames[index]
                if (displayedFrame != initial || displayedBounds != renderBounds) {
                    frameLoading = true
                    renderer.load(initial, renderBounds)
                    renderer.display(initial, renderBounds, 0)
                    displayedFrame = initial
                    displayedBounds = renderBounds
                }
                val buffer = mutableMapOf<Int, Deferred<Unit>>()
                while (playing) {
                    val nextIndex = nextRadarPlaybackIndex(frames, index, speed, playbackRange)
                    val next = frames[nextIndex]
                    val current = frames[index]
                    if (playbackRange != null) {
                        for (upcoming in radarPlaybackLookahead(frames, index, speed, playbackRange)) {
                            buffer.getOrPut(upcoming) {
                                async {
                                    try { renderer.prefetchEncodedForecast(frames[upcoming], renderBounds) } catch (error: Exception) {
                                        if (error is kotlinx.coroutines.CancellationException) throw error
                                        // Display will retry the currently needed frame if lookahead fails.
                                    }
                                }
                            }
                        }
                    }
                    frameLoading = buffer[nextIndex]?.isCompleted == false
                    buffer.remove(nextIndex)?.await()
                    renderer.load(next, renderBounds)
                    frameLoading = false
                    coroutineContext.ensureActive()
                    if (!playing) break
                    val duration = radarPlaybackMillis(current, next, speed)
                    showRadarPlaybackTransition(renderer, current, next, renderBounds, duration) { estimating = it }
                    coroutineContext.ensureActive()
                    if (!playing) break
                    displayedFrame = next
                    displayedBounds = renderBounds
                    selectedTime = next.validTime.epochSecond
                    index = nextIndex
                }
                buffer.values.forEach { it.cancel() }
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            if (BuildConfig.DEBUG) Log.w("NativeRadar", "Playback frame load failed for ${displayedFrame?.source}", error)
            failed = true
            playing = false
        } finally { frameLoading = false }
    }
    LaunchedEffect(showDetails, visibleSource) {
        legend = null; legendFailed = false
        val source = visibleSource ?: return@LaunchedEffect
        if (showDetails && source != NativeRadarSource.RAINVIEWER) {
            try { legend = decodeRadarBitmap(requestNativeRadarBytes(NativeRadarUrls.legend(source), 4_000_000)) } catch (error: Exception) {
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
        FilledTonalIconButton(onClick = {
            renderer.map?.let { map ->
                val cameraPosition = CameraPosition.Builder(map.cameraPosition)
                    .target(LatLng(location.latitude, location.longitude)).zoom(7.0).build()
                val target = CameraUpdateFactory.newCameraPosition(cameraPosition)
                if (ValueAnimator.areAnimatorsEnabled()) map.animateCamera(target) else map.moveCamera(target)
            }
        }, modifier = Modifier.align(Alignment.TopEnd).padding(top = (topInsetDp + 12).dp, end = 12.dp).size(48.dp)) {
            Icon(Icons.Rounded.MyLocation, stringResource(R.string.native_radar_recenter))
        }
        RadarPlaybackPanel(
            mode = mode,
            range = range,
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
            onPlayPause = { playing = !playing },
            onSeek = {
                playing = false
                selectedTime = frames[it].validTime.epochSecond
            },
            onMode = { choice ->
                if (choice != mode) {
                    mode = choice
                    playing = false
                    selectedTime = null
                    clearMapFrames()
                }
            },
            onRange = { choice ->
                if (choice != range) {
                    if (!showClouds && (choice == RadarForecastRange.FULL || range == RadarForecastRange.FULL)) {
                        clearMapFrames()
                    }
                    range = choice
                    playing = false
                    selectedTime = null
                }
            },
            onSpeed = { choice -> speeds = speeds.copyOf().also { it[speedIndex] = choice } },
            onClouds = { choice ->
                if (choice != showClouds) {
                    showClouds = choice
                    playing = false
                    selectedTime = null
                    clearMapFrames()
                }
            },
            onRetry = { if (!ready) styleAttempt++ else reload++ },
            onShowKey = { playing = false; showDetails = true },
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(start = 12.dp, end = 12.dp, bottom = (bottomInsetDp + 28).dp)
                .widthIn(max = 640.dp).fillMaxWidth()
                .heightIn(max = (maxHeight - (topInsetDp + bottomInsetDp + 84).dp).coerceAtLeast(120.dp))
                .onSizeChanged { controlsHeight = it.height },
            smoothed = estimating,
        )
    }
    if (showDetails) ModalBottomSheet(onDismissRequest = { showDetails = false }) {
        SheetSystemBars()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.native_radar_key), style = MaterialTheme.typography.headlineSmall)
            Text(visibleSource?.providerName.orEmpty(), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(radarLayerNote(mode, showClouds)))
            if (mode == NativeRadarMode.FORECAST) Text(stringResource(R.string.native_radar_smoothing_note))
            legend?.let { Image(it.asImageBitmap(), stringResource(R.string.native_radar_key),
                Modifier.fillMaxWidth().height(320.dp).background(Color.White)) }
            if (mode == NativeRadarMode.FORECAST && legend == null) {
                if (legendFailed || visibleSource == null) Text(stringResource(R.string.native_radar_failed))
                else CircularProgressIndicator(Modifier.size(24.dp))
            }
        }
    }
}

private fun radarLayerNote(mode: NativeRadarMode, showClouds: Boolean): Int = when {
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

/** Share of each playback step that keeps the real source frame on screen before estimates begin. */
private const val RADAR_SOURCE_HOLD = 0.2f
private const val RADAR_ESTIMATE_MAX_EDGE = 320
/** Estimated images are rendered at most about 30 times per second. */
private const val RADAR_ESTIMATE_FRAME_MILLIS = 33L

/**
 * Plays from the displayed [from] frame to the loaded [to] frame over [durationMillis] and ends with [to] displayed.
 *
 * With animations enabled and a coherent motion estimate between two images of the same product and run, the
 * source frame stays for [RADAR_SOURCE_HOLD] of the step and motion-compensated estimates fill the rest. Adjacent
 * forecast frames without a reliable motion estimate blend their opacity over the same part of the step.
 */
private suspend fun showRadarPlaybackTransition(
    renderer: NativeRadarRenderer,
    from: NativeRadarFrame,
    to: NativeRadarFrame,
    bounds: NativeRadarBounds,
    durationMillis: Long,
    onEstimate: (Boolean) -> Unit,
) {
    val start = SystemClock.uptimeMillis()
    fun elapsed() = SystemClock.uptimeMillis() - start
    val animate = ValueAnimator.areAnimatorsEnabled()
    val nearbyForecast = from.source != NativeRadarSource.RAINVIEWER && from.source == to.source &&
        from.run == to.run && from.validTime < to.validTime && Duration.between(from.validTime, to.validTime).toHours() <= 3
    try {
        // Expensive matches leave enough of the step for a smooth crossfade on slower phones.
        if (animate && nearbyForecast && renderer.prepareBetween(from, to, bounds, start + durationMillis / 2)) {
            val hold = (durationMillis * RADAR_SOURCE_HOLD).toLong()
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
                !animate -> { delay(durationMillis - elapsed()); 0L }
                nearbyForecast -> {
                    delay((durationMillis * RADAR_SOURCE_HOLD).toLong() - elapsed())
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

private fun Bitmap.radarRaster() =
    RadarRaster(width, height, IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) })

private class NativeRadarRenderer(val view: MapView, onTileFailure: () -> Unit) {
    var map: MapLibreMap? = null
    var closed = false
    private var currentLayers = emptyList<String>()
    private var currentFrame: NativeRadarFrame? = null
    private var currentBounds: NativeRadarBounds? = null
    private data class TileFrame(val frame: NativeRadarFrame, val id: String, val bounds: NativeRadarBounds,
        var ready: Boolean = false)
    private var pendingTile: TileFrame? = null
    private var sequence = 0
    private var transition: ValueAnimator? = null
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
    private val images = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 6
    }
    private val encodedImages = object : LruCache<String, ByteArray>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }
    private fun imageUrl(frame: NativeRadarFrame, bounds: NativeRadarBounds): String {
        val (width, height) = radarImageDimensions(bounds)
        return NativeRadarUrls.wmsViewport(frame, bounds, width, height)
    }

    suspend fun prefetchEncodedForecast(frame: NativeRadarFrame, bounds: NativeRadarBounds) {
        for (part in radarImageBounds(bounds)) {
            val url = imageUrl(frame, part)
            if (encodedImages.get(url) != null) continue
            val bytes = requestNativeRadarBytes(url, 4_000_000)
            withContext(Dispatchers.Default) {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                check(options.outWidth in 1..1024 && options.outHeight in 1..1024)
            }
            coroutineContext.ensureActive()
            encodedImages.put(url, bytes)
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
        for (part in radarImageBounds(bounds)) loadImage(frame, part)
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
        val label = style.layers.firstOrNull { it is SymbolLayer }?.id ?: "selected-place"
        style.addLayerBelow(layer, label)
    }

    private fun removePendingTile() {
        val id = pendingTile?.id ?: return
        if (!closed) { map?.style?.removeLayer(id); map?.style?.removeSource(id) }
        pendingTile = null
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
        val bytes = cached ?: requestNativeRadarBytes(url, 4_000_000)
        val bitmap = decodeRadarBitmap(bytes)
        coroutineContext.ensureActive()
        if (cached == null) encodedImages.put(url, bytes)
        images[url] = bitmap
    }

    /**
     * Prepares motion-compensated estimates from the displayed [from] image to the loaded [to] image.
     * Returns false for tiles, different products or runs, missing images, or when no part has coherent motion.
     */
    suspend fun prepareBetween(
        from: NativeRadarFrame,
        to: NativeRadarFrame,
        bounds: NativeRadarBounds,
        deadline: Long,
    ): Boolean {
        endBetween()
        if (closed || from.source == NativeRadarSource.RAINVIEWER || from.source != to.source || from.run != to.run ||
            from.validTime >= to.validTime || currentFrame != from || currentBounds != bounds) return false
        val layers = currentLayers
        val parts = radarImageBounds(bounds)
        if (layers.size != parts.size) return false
        val pairs = parts.map { part ->
            (images[imageUrl(from, part)] ?: return false) to (images[imageUrl(to, part)] ?: return false)
        }
        transition?.end()
        val blends = withContext(Dispatchers.Default) {
            val context = coroutineContext
            pairs.map { (first, second) ->
                context.ensureActive()
                if (SystemClock.uptimeMillis() >= deadline) return@withContext emptyList()
                RadarInterpolation.create(first.radarRaster(), second.radarRaster()) {
                    context.ensureActive()
                    SystemClock.uptimeMillis() < deadline
                }
            }
        }.map { it ?: return false }
        coroutineContext.ensureActive()
        if (closed || currentLayers !== layers || blends.none { it.usesMotion }) return false
        // Keep model frames sharp while limiting the cost of each intermediate texture upload.
        val outputs = blends.map {
            val scale = (RADAR_ESTIMATE_MAX_EDGE.toFloat() / maxOf(it.width, it.height)).coerceAtMost(1f)
            createBitmap((it.width * scale).roundToInt().coerceAtLeast(1),
                (it.height * scale).roundToInt().coerceAtLeast(1))
        }
        between = Between(layers, pairs.map { it.first }, blends, outputs.map { IntArray(it.width * it.height) }, outputs)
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
        if (frame.source == NativeRadarSource.RAINVIEWER && currentFrame == frame) return
        between = null
        transition?.end()
        val prefix = "weather-${sequence++}"
        val ids = mutableListOf<String>()
        if (frame.source == NativeRadarSource.RAINVIEWER) {
            ids += checkNotNull(pendingTile?.takeIf { it.frame == frame }).id
            pendingTile = null
        } else {
            radarImageBounds(bounds).forEachIndexed { index, part ->
                val image = checkNotNull(images[imageUrl(frame, part)])
                val id = "$prefix-$index"
                style.addSource(ImageSource(id, LatLngQuad(LatLng(part.north, part.west), LatLng(part.north, part.east),
                    LatLng(part.south, part.east), LatLng(part.south, part.west)), image))
                addLayer(style, id)
                ids += id
            }
        }
        val layers = ids.map { checkNotNull(style.getLayerAs<RasterLayer>(it)) }
        try {
            coroutineContext.ensureActive()
        } catch (error: Exception) {
            if (!closed) ids.forEach { style.removeLayer(it); style.removeSource(it) }
            throw error
        }
        val old = currentLayers
        val oldLayers = old.mapNotNull { style.getLayerAs<RasterLayer>(it) }
        currentLayers = ids
        currentFrame = frame
        currentBounds = bounds
        transition = ValueAnimator.ofFloat(0f, 0.72f).apply {
            duration = fadeMillis
            addUpdateListener {
                if (!closed) {
                    val opacity = it.animatedValue as Float
                    layers.forEach { layer -> layer.setProperties(rasterOpacity(opacity)) }
                    oldLayers.forEach { layer -> layer.setProperties(rasterOpacity(0.72f - opacity)) }
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!closed) old.forEach { style.removeLayer(it); style.removeSource(it) }
                }
            })
            start()
        }
    }
    fun clear() {
        between = null
        transition?.end()
        currentLayers.forEach { map?.style?.removeLayer(it); map?.style?.removeSource(it) }
        currentLayers = emptyList()
        currentFrame = null
        currentBounds = null
        removePendingTile()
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
        transition?.cancel()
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
