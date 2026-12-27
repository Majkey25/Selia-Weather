package cz.majkey.pocasicesko.data

import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

private const val SERVICE = "https://view.eumetsat.int/geoserver/mtg_fd/ows?service=WMS&version=1.3.0"
internal const val LIGHTNING_INDEX = "$SERVICE&request=GetCapabilities"
internal const val LIGHTNING_SIZE = 768
private val preciseTime = DateTimeFormatterBuilder().appendInstant(3).toFormatter(Locale.ROOT)

// MTG LI timestamps mark the start of a five-minute accumulation, not individual strike times.
internal data class LightningWindow(val start: Instant) {
    val end: Instant = start.plusSeconds(300)
    // Allow time for publication of the next five-minute window and a polling cycle.
    val expiresAt: Instant = end.plusSeconds(1200)
    fun fresh(now: Instant) = now >= end && now < expiresAt

    fun keepOver(candidate: LightningWindow, now: Instant): Boolean =
        fresh(now) && (candidate.start <= start || !candidate.fresh(now))

    fun url(bounds: NativeRadarBounds): String {
        val box = listOf(radarMercatorX(bounds.west), radarMercatorY(bounds.south),
            radarMercatorX(bounds.east), radarMercatorY(bounds.north)).joinToString(",")
        // GeoServer treats whole-second values without milliseconds as a time range.
        return "$SERVICE&request=GetMap&layers=li_afa&styles=mtg_li_afa&format=image/png" +
            "&transparent=true&crs=EPSG:3857&width=$LIGHTNING_SIZE&height=$LIGHTNING_SIZE" +
            "&bbox=$box&time=${preciseTime.format(start)}"
    }
}

// An archive overlay must end exactly at the measured frame, never at the next available time.
internal fun archivedLightning(end: Instant, now: Instant): LightningWindow? =
    if (end > now || end.nano != 0 || end.epochSecond % 300L != 0L) null
    else LightningWindow(end.minusSeconds(300))

internal data class LightningCatalogue(val first: Instant, val latest: LightningWindow) {
    operator fun contains(window: LightningWindow) = window.start in first..latest.start
}

// Calls are confined to the UI thread. The screen owns the request, so advancing or
// scrubbing a frame cannot repeatedly cancel a slow capabilities response.
internal class LightningSchedule(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val fetch: suspend () -> LightningCatalogue,
) {
    private var request: Deferred<Result<LightningCatalogue>>? = null
    private var refreshAt = 0L

    private var known: LightningCatalogue? = null

    suspend fun get(archive: LightningWindow? = null): LightningCatalogue {
        val existing = request
        val result = if (existing != null && (!existing.isCompleted || clock() < refreshAt)) existing
        else scope.async {
            runCatching { fetch() }.also {
                it.onSuccess { catalogue -> known = catalogue }
                refreshAt = clock() + if (it.isSuccess) 120_000L else 15_000L
            }
        }.also { request = it }
        // Refresh in the background without blocking already published archive windows.
        if (archive != null) known?.takeIf { archive in it }?.let { return it }
        return result.await().getOrThrow()
    }

    fun stop() {
        request?.cancel()
        request = null
    }
}

internal fun lightningCatalogue(xml: String): LightningCatalogue {
    val layers = radarCapabilities(xml).getElementsByTagNameNS("*", "Layer")
    val layer = (0 until layers.length).map { layers.item(it) as org.w3c.dom.Element }.single {
        it.radarChildren("Name").singleOrNull()?.textContent?.trim() == "li_afa"
    }
    val time = layer.radarChildren("Dimension").single { it.getAttribute("name") == "time" }
    val start = Instant.parse(time.getAttribute("default"))
    require(time.getAttribute("units") == "ISO8601" && start.nano == 0 && start.epochSecond % 300L == 0L)
    val period = time.textContent.trim().split('/')
    require(period.size == 3 && period.last() == "PT5M" && Instant.parse(period[1]) == start)
    val first = Instant.parse(period.first())
    require(first <= start && first.nano == 0 && first.epochSecond % 300L == 0L)
    return LightningCatalogue(first, LightningWindow(start))
}

// Use coarse, reusable map rectangles. Never send the selected place or exact camera centre.
// Avoid the satellite limb where the nominal WMS rectangle includes space.
internal fun lightningBounds(view: NativeRadarBounds, previous: NativeRadarBounds? = null): NativeRadarBounds? {
    if (view.east - view.west > 36 || view.north - view.south > 36) return null
    if (view.south < -70 || view.north > 70 || view.west < -70 || view.east > 70) return null
    val lat = maxOf(-view.south, view.north)
    val lon = maxOf(-view.west, view.east)
    if (cos(Math.toRadians(lat)) * cos(Math.toRadians(lon)) < cos(Math.toRadians(75.0))) return null
    val box = NativeRadarBounds(floor(view.south / 2) * 2, floor(view.west / 2) * 2,
        ceil(view.north / 2) * 2, ceil(view.east / 2) * 2)
    // A wrapping status label can move the camera padding across a grid line.
    // Reuse a covering box, but request finer detail after a substantial zoom.
    return previous?.takeIf {
        it.contains(view) && it.north - it.south <= box.north - box.south + 2 &&
            it.east - it.west <= box.east - box.west + 2
    } ?: box
}

// Only open the provider's hosted map on request. Never send precise coordinates.
internal fun liveLightningMap(view: NativeRadarBounds): String {
    val lat = Math.round((view.north + view.south) / 2).coerceIn(-85L, 85L)
    val lon = Math.round((view.east + view.west) / 2 % 360)
    val normalized = Math.floorMod(lon + 180, 360L) - 180
    val span = maxOf(view.east - view.west, view.north - view.south)
    val zoom = when {
        span <= 3 -> 7
        span <= 9 -> 6
        span <= 18 -> 5
        span <= 36 -> 4
        else -> 3
    }
    // "Advertisment" is the spelling used by the provider's documented embed settings.
    return "https://map.blitzortung.org/index.php?interactive=1&Cookies=0&Advertisment=0" +
        "&LightningCheckboxChecked=1&CirclesCheckboxChecked=1&LinksCheckboxChecked=0" +
        "&AudioCheckboxChecked=0#$zoom/$lat/$normalized"
}
