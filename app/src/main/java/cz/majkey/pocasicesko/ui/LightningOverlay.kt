package cz.majkey.pocasicesko.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.widget.Toast
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.BitSet
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.atan
import kotlin.math.sinh
import kotlinx.coroutines.*
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point

private const val TRAIL = "lightning-trail"
internal const val LIGHTNING_AREA_LAYER = "lightning-area"
private const val BOLTS = "lightning-bolts"
private data class LightningFocus(val area: NativeRadarBounds, val latitude: Double, val longitude: Double) {
    fun measure(lit: BitSet, bounds: NativeRadarBounds) =
        flashProximity(lit, bounds, area, latitude, longitude)
}

private data class LightningImage(
    val window: LightningWindow,
    val bitmap: Bitmap,
    val marks: List<Point>,
    val features: FeatureCollection,
    val lit: BitSet,
    val focus: LightningFocus?,
    val proximity: FlashProximity?,
) {
    val sparse get() = marks.size <= 32
}

// The symbol for a partial block can be outside the visible map even if the raster is visible.
internal fun visibleLightning(lit: BitSet, bounds: NativeRadarBounds, view: NativeRadarBounds): Boolean {
    val size = LIGHTNING_SIZE
    val north = radarMercatorY(bounds.north)
    fun x(lon: Double) = (lon - bounds.west) * size / (bounds.east - bounds.west)
    fun y(lat: Double) = (north - radarMercatorY(lat)) * size / (north - radarMercatorY(bounds.south))
    val left = floor(x(view.west)).toInt().coerceIn(0, size)
    val right = ceil(x(view.east)).toInt().coerceIn(0, size)
    val top = floor(y(view.north)).toInt().coerceIn(0, size)
    val bottom = ceil(y(view.south)).toInt().coerceIn(0, size)
    if (left >= right) return false
    var i = lit.nextSetBit(top * size + left)
    while (i >= 0 && i < bottom * size) {
        if (i % size in left until right) return true
        val row = i / size + if (i % size >= right) 1 else 0
        i = lit.nextSetBit(row * size + left)
    }
    return false
}

@Composable
internal fun radarLinkOpener(): (String) -> Unit {
    val context = LocalContext.current
    val handler = LocalUriHandler.current
    return { url ->
        try {
            handler.openUri(url)
        } catch (e: RuntimeException) {
            if (e !is IllegalArgumentException && e !is SecurityException) throw e
            Toast.makeText(context, R.string.support_unavailable, Toast.LENGTH_LONG).show()
        }
    }
}

// Keep the full footprint even where crowded symbols are thinned.
// A symbol always sits on a detected pixel. The number of symbols is not a flash count.
private fun lightningImage(
    bytes: ByteArray,
    window: LightningWindow,
    bounds: NativeRadarBounds,
    focus: LightningFocus? = null,
): LightningImage {
    val size = LIGHTNING_SIZE
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    require(opts.outWidth == size && opts.outHeight == size && opts.outMimeType == "image/png")
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    require(bitmap.hasAlpha())
    val pixels = IntArray(size * size)
    bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
    val north = radarMercatorY(bounds.north)
    val height = north - radarMercatorY(bounds.south)
    val radius = radarMercatorX(180.0) / Math.PI
    val lit = BitSet(size * size)
    val tint = IntArray(pixels.size)
    for (i in pixels.indices) {
        if (pixels[i] ushr 24 != 0) {
            lit.set(i)
            tint[i] = 0xff6736dd.toInt()
        }
    }
    val marks = lightningCentres(lit, size).map { pixel ->
        val lon = bounds.west + (bounds.east - bounds.west) * (pixel % size + 0.5) / size
        val lat = Math.toDegrees(atan(sinh((north - height * (pixel / size + 0.5) / size) / radius)))
        Point.fromLngLat(lon, lat)
    }
    val footprint = Bitmap.createBitmap(tint, size, size, Bitmap.Config.ARGB_8888)
    val features = FeatureCollection.fromFeatures(marks.map { Feature.fromGeometry(it) })
    // Prepare the distance with the frame so the label does not blink during playback.
    val proximity = if (lit.isEmpty) null else focus?.measure(lit, bounds)
    return LightningImage(window, footprint, marks, features, lit, focus, proximity)
}

internal val LightningInk = Color(0xFF5F34CB)

@Composable
internal fun lightningAccent() = if (LocalWeatherAppearance.current.dark) Color(0xFFC9B7FF) else LightningInk

private fun boltIcon(): Bitmap = createBitmap(60, 60).also { bitmap ->
    bitmap.density = 480
    val path = Path().apply {
        moveTo(34f, 11f); lineTo(17f, 33f); lineTo(28f, 33f)
        lineTo(25f, 49f); lineTo(43f, 26f); lineTo(32f, 26f); close()
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(bitmap).apply {
        paint.color = 0x33231252
        drawCircle(30f, 31f, 29f, paint)
        paint.color = android.graphics.Color.WHITE
        drawCircle(30f, 29f, 27f, paint)
        paint.color = 0xff5f34cb.toInt()
        drawCircle(30f, 29f, 23f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.style = Paint.Style.FILL_AND_STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 2.5f
        drawPath(path, paint)
    }
}

private fun Style.drawLightning(frame: LightningImage, bounds: NativeRadarBounds, anchor: String?) {
    val corners = LatLngQuad(LatLng(bounds.north, bounds.west), LatLng(bounds.north, bounds.east),
        LatLng(bounds.south, bounds.east), LatLng(bounds.south, bounds.west))
    addSource(ImageSource(LIGHTNING_AREA_LAYER, corners, frame.bitmap))
    addLayerBelow(RasterLayer(LIGHTNING_AREA_LAYER, LIGHTNING_AREA_LAYER).withProperties(rasterOpacity(0.60f), rasterFadeDuration(0f)), anchor ?: "selected-place")
    addImage(BOLTS, boltIcon())
    addSource(GeoJsonSource(BOLTS, frame.features))
    // Sparse cells must not lose their only symbol to a base-map label.
    addLayerBelow(SymbolLayer(BOLTS, BOLTS).withProperties(iconImage(BOLTS), iconPadding(2f),
        iconAllowOverlap(frame.sparse), iconIgnorePlacement(frame.sparse), iconSize(1f)), "selected-place")
}

// Updating an existing source keeps the bolt sprite and placement history across archive frames.
private fun Style.updateLightning(previous: LightningImage, frame: LightningImage) {
    getSourceAs<ImageSource>(LIGHTNING_AREA_LAYER)?.setImage(frame.bitmap)
    getSourceAs<GeoJsonSource>(BOLTS)?.setGeoJson(frame.features)
    if (previous.sparse != frame.sparse) {
        getLayerAs<SymbolLayer>(BOLTS)?.setProperties(iconAllowOverlap(frame.sparse), iconIgnorePlacement(frame.sparse))
    }
}

private fun Style.clearLightning() {
    removeLayer(BOLTS)
    removeLayer(LIGHTNING_AREA_LAYER)
    removeSource(BOLTS)
    removeSource(LIGHTNING_AREA_LAYER)
    removeImage(BOLTS)
}

internal enum class LightningAvailability { READY, WAITING, UNAVAILABLE }

internal fun lightningAvailability(
    ready: Boolean,
    mode: NativeRadarMode,
    playing: Boolean,
    shown: NativeRadarFrame?,
    selectedTime: Long?,
    failed: Boolean,
): LightningAvailability = when {
    ready && !playing && mode == NativeRadarMode.OBSERVED &&
        selectedTime == null && (shown == null || shown.source.isObserved) -> LightningAvailability.READY
    failed -> LightningAvailability.UNAVAILABLE
    else -> LightningAvailability.WAITING
}

private fun NativeRadarBounds.includes(mark: Point) =
    mark.latitude() in south..north && mark.longitude() in west..east

// Sparse symbols ignore base-map labels. Keep their 20 dp discs apart at the current zoom,
// prioritising visible marks and leaving the full satellite footprint and distances untouched.
internal fun spacedBolts(marks: List<Point>, area: NativeRadarBounds, widthDp: Float): List<Point> {
    if (marks.size !in 2..32 || widthDp <= 0f) return marks
    val gap = radarMercatorX(area.east - area.west) * 23 / widthDp
    val kept = mutableListOf<Point>()
    for (p in marks.sortedBy { !area.includes(it) }) {
        if (kept.none { other ->
            Math.hypot(radarMercatorX(p.longitude() - other.longitude()),
                radarMercatorY(p.latitude()) - radarMercatorY(other.latitude())) < gap
        }) kept += p
    }
    return if (kept.size == marks.size) marks else kept
}

@Composable
internal fun LightningReadout(
    provider: NativeRadarData,
    viewport: NativeRadarBounds,
    visibleArea: NativeRadarBounds,
    zone: ZoneId,
    mapWidthDp: Float,
    visible: Boolean,
    active: Boolean,
    blocked: Boolean,
    history: Boolean,
    archiveEnd: Instant?,
    nextEnd: Instant?,
    onSettled: (Instant?) -> Unit,
    onLive: () -> Unit,
    playing: Boolean,
    anchor: String?,
    place: CzechLocation,
    style: () -> Style?,
) {
    var previousBounds by remember { mutableStateOf<NativeRadarBounds?>(null) }
    val bounds = lightningBounds(viewport, previousBounds)
    val location = LightningFocus(visibleArea, place.latitude, place.longitude)
    SideEffect { previousBounds = bounds }
    // A replay reuses compressed PNGs and never caches another viewport or an error.
    val cache = remember(bounds, provider) {
        object : LruCache<LightningWindow, ByteArray>(4 * 1024 * 1024) {
            override fun sizeOf(key: LightningWindow, value: ByteArray) = value.size
        }
    }
    val replay = rememberCoroutineScope()
    val schedule = remember(provider) {
        LightningSchedule(replay, android.os.SystemClock::elapsedRealtime) {
            withContext(Dispatchers.Default) {
                lightningCatalogue(provider.fetchBytes(LIGHTNING_INDEX, MAX_RADAR_METADATA_BYTES).decodeToString())
            }
        }
    }
    DisposableEffect(schedule, visible, bounds != null) { onDispose { schedule.stop() } }
    var available by remember(provider) { mutableStateOf<LightningCatalogue?>(null) }
    val pending = remember(provider, bounds) { mutableMapOf<LightningWindow, Deferred<Result<LightningImage>>>() }
    DisposableEffect(pending, visible, playing) {
        onDispose {
            pending.values.forEach { it.cancel() }
            pending.clear()
        }
    }
    var ahead by remember(provider, bounds, active, playing) { mutableStateOf<LightningImage?>(null) }
    var frame by remember(bounds, active, provider, archiveEnd) {
        mutableStateOf(ahead?.takeIf { it.window.end == archiveEnd })
    }
    var prior by remember(bounds, active, provider, archiveEnd) { mutableStateOf<LightningImage?>(null) }
    var problem by remember(bounds, active, provider, archiveEnd) { mutableIntStateOf(0) }
    SideEffect {
        onSettled(archiveEnd?.takeIf { frame != null || problem != 0 || bounds == null || blocked })
    }
    LaunchedEffect(bounds, active, provider, archiveEnd, playing, nextEnd) {
        if (!active || bounds == null) return@LaunchedEffect
        suspend fun load(window: LightningWindow) = withContext(Dispatchers.Default) {
            val bytes = cache.get(window) ?: provider.fetchBytes(window.url(bounds), 1_000_000)
            lightningImage(bytes, window, bounds, location).also { cache.put(window, bytes) }
        }
        if (archiveEnd != null) {
            // A transparent image for a window not yet published is not evidence of a clear sky.
            val window = archivedLightning(archiveEnd, Instant.now())
            if (window == null) {
                problem = R.string.radar_archive_missing
                return@LaunchedEffect
            }
            if (!playing && cache.get(window) == null) delay(240)
            while (isActive) {
                try {
                    val catalogue = schedule.get(window)
                    // Keep at most two playback downloads. A slow one can finish into the cache
                    // even if the rain timeline has already moved on to the next frame.
                    pending.entries.removeAll { it.key != window && it.value.isCompleted }
                    fun stage(target: LightningWindow) = pending.getOrPut(target) {
                        replay.async { runCatching { load(target).also { ahead = it } } }
                    }
                    if (playing && window in catalogue && frame == null && window !in pending) {
                        if (pending.size >= 2) {
                            val oldest = pending.entries.first()
                            oldest.value.join()
                            pending.remove(oldest.key)
                        }
                        stage(window)
                    }
                    val upcoming = nextEnd?.let { archivedLightning(it, Instant.now()) }
                    if (playing && pending.size < 2 && upcoming != null && upcoming in catalogue && upcoming != window) {
                        stage(upcoming)
                    }
                    if (window !in catalogue) {
                        frame = null
                        problem = if (window.start > catalogue.latest.start) R.string.radar_archive_pending
                            else R.string.radar_archive_missing
                        if (playing || window.start < catalogue.first) return@LaunchedEffect
                        delay(120_000L)
                        continue
                    }
                    if (frame == null) frame = pending[window]?.await()?.getOrThrow() ?: load(window)
                    pending.remove(window)
                    problem = 0
                    return@LaunchedEffect
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    pending.remove(window)?.cancel()
                    problem = R.string.lightning_failed
                    if (playing) return@LaunchedEffect
                    delay(30_000L)
                }
            }
            return@LaunchedEffect
        }
        delay(300)
        while (isActive) {
            try {
                val catalogue = schedule.get()
                available = catalogue
                val candidate = catalogue.latest
                val now = Instant.now()
                val window = frame?.window?.takeIf { it.keepOver(candidate, now) } ?: candidate
                if (!window.fresh(now)) {
                    frame = null
                    problem = R.string.lightning_stale
                } else if (frame?.window != window) {
                    val image = load(window)
                    ensureActive()
                    if (window.fresh(Instant.now())) {
                        val previous = LightningWindow(window.start.minusSeconds(300))
                        prior = frame?.takeIf { it.window == previous }
                        frame = image
                        problem = 0
                    } else {
                        frame = null
                        problem = R.string.lightning_stale
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // Keep a still-valid observation with its timestamp until the independent expiry.
                if (frame == null) problem = R.string.lightning_failed
            }
            delay(if (frame == null) 30_000L else 120_000L)
        }
    }
    val image = frame
    // Loading history separately keeps the latest frame on screen during an optional archive request.
    LaunchedEffect(image, history) {
        if (!history || image == null || bounds == null || archiveEnd != null) return@LaunchedEffect
        val previous = LightningWindow(image.window.start.minusSeconds(300))
        if (prior?.window == previous || available?.contains(previous) != true) return@LaunchedEffect
        try {
            prior = withContext(Dispatchers.Default) {
                val bytes = cache.get(previous) ?: provider.fetchBytes(previous.url(bounds), 1_000_000)
                lightningImage(bytes, previous, bounds).also { cache.put(previous, bytes) }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            prior = null
        }
    }
    // Expire the overlay even if the next request stalls.
    LaunchedEffect(image) {
        if (image == null || archiveEnd != null) return@LaunchedEffect
        delay((image.window.expiresAt.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0))
        if (frame === image) { frame = null; problem = R.string.lightning_stale }
    }
    val mapStyle = if (image != null && image.marks.isNotEmpty() && bounds != null) style() else null
    if (mapStyle != null && image != null && bounds != null) {
        val drawn = remember(image, visibleArea, mapWidthDp) {
            val marks = spacedBolts(image.marks, visibleArea, mapWidthDp)
            if (marks === image.marks) image
            else image.copy(marks = marks, features = FeatureCollection.fromFeatures(marks.map { Feature.fromGeometry(it) }))
        }
        val rendered = remember(mapStyle, bounds, anchor) { object { var frame: LightningImage = drawn } }
        DisposableEffect(rendered) {
            mapStyle.drawLightning(drawn, bounds, anchor)
            onDispose { if (style() === mapStyle) mapStyle.clearLightning() }
        }
        SideEffect {
            if (rendered.frame !== drawn) {
                mapStyle.updateLightning(rendered.frame, drawn)
                rendered.frame = drawn
            }
        }
    }
    val trail = prior?.takeIf { history && it.window.end == image?.window?.start && it.marks.isNotEmpty() }
    DisposableEffect(image, trail, mapStyle, anchor) {
        val layer = if (trail != null) style() else null
        if (layer != null && trail != null) {
            layer.addSource(GeoJsonSource(TRAIL, trail.features))
            layer.addLayerBelow(CircleLayer(TRAIL, TRAIL).withProperties(circleColor("#FFFFFF"),
                circleRadius(3.2f), circleStrokeWidth(1.8f), circleStrokeColor("#5F34CB")),
                if (layer.getLayer(BOLTS) != null) BOLTS else "selected-place")
        }
        onDispose {
            if (layer != null && style() === layer) {
                layer.removeLayer(TRAIL)
                layer.removeSource(TRAIL)
            }
        }
    }
    val detected = remember(image, bounds, visibleArea) {
        image != null && bounds != null && visibleLightning(image.lit, bounds, visibleArea)
    }
    val label = when {
        bounds == null -> R.string.lightning_outside
        blocked -> R.string.lightning_failed
        problem != 0 -> problem
        image == null -> R.string.lightning_loading
        !detected -> R.string.lightning_empty
        else -> R.string.lightning_areas
    }
    val format = remember(zone) { DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(zone) }
    fun interval(window: LightningWindow) = "${format.format(window.start)}–${format.format(window.end)}"
    val focus = when {
        image == null || bounds == null || !detected -> null
        image.focus == location -> image.proximity
        // Panning can change the visible area without requiring another download.
        else -> key(image, location) {
            produceState<FlashProximity?>(null) {
                value = withContext(Dispatchers.Default) { location.measure(image.lit, bounds) }
            }.value
        }
    }
    val observedAt = image?.window?.end
    val age by key(observedAt) {
        fun elapsed() = (System.currentTimeMillis() - (observedAt?.toEpochMilli() ?: 0L)).coerceAtLeast(0)
        produceState((elapsed() / 60_000L).toInt()) {
            if (observedAt != null && archiveEnd == null) while (isActive) {
                delay(60_000L - elapsed() % 60_000L)
                value = (elapsed() / 60_000L).toInt()
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val accent = lightningAccent()
    // A wrapping interval can change the camera padding and thus which areas are visible.
    // Keep the tallest measured status until the available width or font size changes.
    val density = LocalDensity.current
    var reserve by remember(LocalWindowInfo.current.containerSize.width, density, place.name) {
        mutableStateOf(60.dp)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("lightning-status")
        .background(accent.copy(alpha = 0.085f), RoundedCornerShape(16.dp))
        .padding(start = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).heightIn(min = reserve).onSizeChanged {
            val height = with(density) { it.height.toDp() }
            if (height > reserve) reserve = height
        }, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
            val stamp = when {
                archiveEnd != null -> stringResource(R.string.radar_archive)
                image != null -> stringResource(R.string.radar_ago, age)
                else -> ""
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = accent,
                    modifier = Modifier.semantics { if (!playing) liveRegion = LiveRegionMode.Polite })
                if (stamp.isNotEmpty()) Text(stamp, style = MaterialTheme.typography.labelMedium, color = accent)
            }
            if (image != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bolt, null, tint = Color.White, modifier = Modifier
                            .size(16.dp).background(LightningInk, CircleShape))
                        Spacer(Modifier.width(4.dp))
                        Text(interval(image.window), style = MaterialTheme.typography.labelMedium)
                    }
                    if (trail != null && trail.marks.any(visibleArea::includes)) {
                        val time = interval(trail.window)
                        val priorLabel = stringResource(R.string.lightning_previous)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clearAndSetSemantics {
                            contentDescription = "$priorLabel $time"
                        }) {
                            Spacer(Modifier.size(10.dp).background(Color.White, CircleShape)
                                .border(2.dp, LightningInk, CircleShape))
                            Spacer(Modifier.width(4.dp))
                            Text(time, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    focus?.let { nearest ->
                        val text = if (nearest.km < 5) stringResource(R.string.radar_area_local, place.name)
                        else stringResource(R.string.radar_area_distance, place.name, nearest.km,
                            stringResource(R.string.radar_directions).split(" ")[nearest.sector])
                        Text(text, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text("© EUMETSAT", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
        val openMap = stringResource(R.string.lightning_live_a11y)
        TextButton(onClick = onLive, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            modifier = Modifier.testTag("lightning-live").semantics { contentDescription = openMap }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Sensors, null, Modifier.size(18.dp), tint = accent)
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.lightning_live), color = accent, style = MaterialTheme.typography.labelLarge)
                }
                Text("Blitzortung", color = accent, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
