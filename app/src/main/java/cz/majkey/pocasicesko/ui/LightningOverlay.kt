package cz.majkey.pocasicesko.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.widget.Toast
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
private const val AREA = "lightning-area"
private const val BOLTS = "lightning-bolts"
private data class LightningImage(
    val window: LightningWindow,
    val bitmap: Bitmap,
    val marks: List<Point>,
    val lit: BitSet,
)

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

// Keep the original footprint. One symbol per occupied block makes small areas legible.
// A symbol always sits on a detected pixel. The number of symbols is not a flash count.
private fun lightningImage(bytes: ByteArray, window: LightningWindow, bounds: NativeRadarBounds): LightningImage {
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
    val marks = mutableListOf<Point>()
    val block = 24
    for (top in 0 until size step block) for (left in 0 until size step block) {
        var best = Int.MAX_VALUE
        var px = 0
        var py = 0
        for (y in top until top + block) for (x in left until left + block) {
            if (pixels[y * size + x] ushr 24 == 0) continue
            lit.set(y * size + x)
            val dx = x - left - block / 2
            val dy = y - top - block / 2
            val score = dx * dx + dy * dy
            if (score < best) { best = score; px = x; py = y }
        }
        if (best == Int.MAX_VALUE) continue
        val lon = bounds.west + (bounds.east - bounds.west) * (px + 0.5) / size
        val lat = Math.toDegrees(atan(sinh((north - height * (py + 0.5) / size) / radius)))
        marks += Point.fromLngLat(lon, lat)
    }
    return LightningImage(window, bitmap, marks, lit)
}

private fun boltIcon(): Bitmap = createBitmap(48, 56).also { bitmap ->
    bitmap.density = 320
    val path = Path().apply {
        moveTo(27f, 4f); lineTo(7f, 31f); lineTo(21f, 31f)
        lineTo(17f, 52f); lineTo(41f, 23f); lineTo(26f, 23f); close()
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
        color = 0xff241934.toInt()
        strokeWidth = 6f
    }
    Canvas(bitmap).apply {
        drawPath(path, paint)
        paint.color = 0xffffe253.toInt()
        paint.strokeWidth = 1f
        drawPath(path, paint)
    }
}

private fun Style.drawLightning(frame: LightningImage, bounds: NativeRadarBounds) {
    val corners = LatLngQuad(LatLng(bounds.north, bounds.west), LatLng(bounds.north, bounds.east),
        LatLng(bounds.south, bounds.east), LatLng(bounds.south, bounds.west))
    addSource(ImageSource(AREA, corners, frame.bitmap))
    addLayerBelow(RasterLayer(AREA, AREA).withProperties(rasterOpacity(0.78f), rasterFadeDuration(0f)), "selected-place")
    addImage(BOLTS, boltIcon())
    addSource(GeoJsonSource(BOLTS, FeatureCollection.fromFeatures(frame.marks.map { Feature.fromGeometry(it) })))
    addLayerBelow(SymbolLayer(BOLTS, BOLTS).withProperties(iconImage(BOLTS), iconPadding(2f),
        iconSize(0.82f)), "selected-place")
}

private fun Style.clearLightning() {
    removeLayer(BOLTS)
    removeLayer(AREA)
    removeSource(BOLTS)
    removeSource(AREA)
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

@Composable
internal fun LightningReadout(
    provider: NativeRadarData,
    viewport: NativeRadarBounds,
    visibleArea: NativeRadarBounds,
    zone: ZoneId,
    active: Boolean,
    blocked: Boolean,
    style: () -> Style?,
) {
    var previousBounds by remember { mutableStateOf<NativeRadarBounds?>(null) }
    val bounds = lightningBounds(viewport, previousBounds)
    SideEffect { previousBounds = bounds }
    var frame by remember(bounds, active, provider) { mutableStateOf<LightningImage?>(null) }
    var prior by remember(bounds, active, provider) { mutableStateOf<LightningImage?>(null) }
    var problem by remember(bounds, active, provider) { mutableIntStateOf(0) }
    LaunchedEffect(bounds, active, provider) {
        if (!active || bounds == null) return@LaunchedEffect
        suspend fun load(window: LightningWindow) = withContext(Dispatchers.Default) {
            lightningImage(provider.fetchBytes(window.url(bounds), 1_000_000), window, bounds)
        }
        delay(300)
        while (isActive) {
            try {
                val candidate = withContext(Dispatchers.Default) {
                    lightningWindow(provider.fetchBytes(LIGHTNING_INDEX, MAX_RADAR_METADATA_BYTES).decodeToString())
                }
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
                        // A missing archive frame must not hide a valid current observation.
                        if (prior == null) prior = try {
                            load(previous)
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            null
                        }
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
            delay(120_000L)
        }
    }
    val image = frame
    // Expire the overlay even if the next request stalls.
    LaunchedEffect(image) {
        if (image == null) return@LaunchedEffect
        delay((image.window.expiresAt.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0))
        if (frame === image) { frame = null; problem = R.string.lightning_stale }
    }
    DisposableEffect(image) {
        val layer = if (image != null && image.marks.isNotEmpty() && bounds != null) style() else null
        if (layer != null) layer.drawLightning(checkNotNull(image), checkNotNull(bounds))
        onDispose { if (layer != null && style() === layer) layer.clearLightning() }
    }
    val trail = prior?.takeIf { it.window.end == image?.window?.start && it.marks.isNotEmpty() }
    DisposableEffect(image, trail) {
        val layer = if (trail != null) style() else null
        if (layer != null && trail != null) {
            layer.addSource(GeoJsonSource(TRAIL, FeatureCollection.fromFeatures(trail.marks.map { Feature.fromGeometry(it) })))
            layer.addLayerBelow(CircleLayer(TRAIL, TRAIL).withProperties(circleColor("#FFAE45"),
                circleRadius(3.5f), circleStrokeWidth(1.25f), circleStrokeColor("#412137")),
                if (layer.getLayer(AREA) != null) AREA else "selected-place")
        }
        onDispose {
            if (layer != null && style() === layer) {
                layer.removeLayer(TRAIL)
                layer.removeSource(TRAIL)
            }
        }
    }
    val openLink = radarLinkOpener()
    val detected = remember(image, bounds, visibleArea) {
        image != null && bounds != null && visibleLightning(image.lit, bounds, visibleArea)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("lightning-status"), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Bolt, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            val label = when {
                bounds == null -> R.string.lightning_outside
                blocked -> R.string.lightning_failed
                problem != 0 -> problem
                image == null -> R.string.lightning_loading
                !detected -> R.string.lightning_empty
                else -> R.string.lightning_areas
            }
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
            // Reserve both times while loading. Changing the map padding can change the requested grid box.
            val format = remember(zone) { DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(zone) }
            val priorLabel = stringResource(R.string.lightning_previous)
            val text = buildString {
                if (image != null) append("${format.format(image.window.start)}–${format.format(image.window.end)} · © EUMETSAT")
                if (trail != null && trail.marks.any(visibleArea::includes)) {
                    append("\n●  ${format.format(trail.window.start)}–${format.format(trail.window.end)}")
                }
            }
            Text(text, minLines = 2, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if ("●" in text) Modifier.clearAndSetSemantics {
                    contentDescription = text.replace("●", priorLabel)
                } else Modifier)
        }
        val openMap = stringResource(R.string.lightning_live_a11y)
        TextButton(onClick = { openLink(liveLightningMap(viewport)) },
            modifier = Modifier.semantics { contentDescription = openMap }) {
            Text(stringResource(R.string.lightning_live))
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
        }
    }
}
