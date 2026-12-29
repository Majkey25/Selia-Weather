package cz.majkey.pocasicesko.data

import java.io.IOException
import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Base64
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

private const val CHMI_RADAR_ROOT = "https://opendata.chmi.cz/meteorology/weather/radar/composite/"
private const val OBSERVATIONS = CHMI_RADAR_ROOT + "pseudocappi2km/png/"
private const val NOWCASTS = CHMI_RADAR_ROOT + "fct_pseudocappi2km/png/"
internal const val CHMI_RADAR_LEGEND = "https://opendata.chmi.cz/meteorology/weather/radar/scl/scl-dbz-mmh.png"
private const val ALADIN_INDEX = "https://data-provider.chmi.cz/api/map/init/pocasi."
private const val ALADIN_IMAGES = "https://data-provider.chmi.cz/api/data/forecast/aladin/"
private const val INDEX_BYTES = 512 * 1024
private const val RECENT_INDEX_CHARS = 16 * 1024
private const val IMAGE_BYTES = 256 * 1024
private const val TAR_BYTES = 2 * 1024 * 1024
internal const val CHMI_RADAR_WIDTH = 680
internal const val CHMI_RADAR_HEIGHT = 460
private const val ALADIN_WIDTH = 598
private const val ALADIN_HEIGHT = 378

// PseudoCAPPI in EPSG:3857. The raster includes a margin above and to the right of the actual data.
internal val chmiRadarImageBounds = NativeRadarBounds(48.047, 11.267, 52.167, 20.770)
internal val chmiRadarCoverage = NativeRadarBounds(48.047, 11.267, 51.458, 19.624)
private val timeFormat = DateTimeFormatter.ofPattern("uuuuMMdd.HHmm", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)
private val aladinFormat = DateTimeFormatter.ofPattern("uuuuMMddHHmm", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT).withZone(ZoneOffset.UTC)
private val observedName = Regex("""pacz2gmaps3\.z_cappi020\.([0-9]{8}\.[0-9]{4})\.0\.png""")
private val archiveName = Regex("""pacz2gmaps3\.fct_z_cappi020\.([0-9]{8}\.[0-9]{4})\.ft60s10\.tar""")
private val nowcastName = Regex("""pacz2gmaps3\.fct_z_cappi020\.([0-9]{8}\.[0-9]{4})\.(10|20|30|40|50|60)\.png""")
private val href = Regex("""href="([^"<>]{1,100})"""")

private fun chmiInstant(value: String): Instant = LocalDateTime.parse(value, timeFormat).toInstant(ZoneOffset.UTC)
private fun Instant.chmiTime(): String = timeFormat.format(atOffset(ZoneOffset.UTC))

internal class ChmiRadarData(private val fetch: suspend (String, Int) -> ByteArray) {
    // Keep the preceding run available while the renderer switches to the newest one.
    private val nowcasts = LinkedHashMap<Instant, Map<Instant, ByteArray>>()
    private var latestObservation: Pair<Instant, ByteArray>? = null
    private val firstAladinImages = mutableMapOf<NativeRadarSource, Pair<NativeRadarFrame, ByteArray>>()

    private var lastListing: NativeRadarSnapshot? = null
    private var lastRequestAt = Instant.MIN
    private var requestId = 0L
    private val latestRequestBySource = mutableMapOf<NativeRadarSource, Long>()

    private class Listing(val snapshot: NativeRadarSnapshot, val storeFrames: () -> Unit)

    private suspend fun listing(
        now: Instant,
        source: NativeRadarSource,
        allowReuse: Boolean,
        load: suspend () -> Listing,
    ): NativeRadarSnapshot {
        val context = currentCoroutineContext()
        val request = synchronized(this) {
            context.ensureActive()
            val previous = lastListing
            val forward = now >= lastRequestAt
            lastRequestAt = now
            if (allowReuse && forward && previous?.source == source) {
                val issue = previous.frames.first().run ?: previous.horizon
                // Both listings accept only UTC five-minute issues. A late issue may arrive at any time.
                if (now < issue.plusSeconds(300) && hasFrames(previous)) return previous
            }
            // A failed refresh or a superseded request must not revive the previous success.
            lastListing = null
            requestId++
            latestRequestBySource[source] = requestId
            requestId
        }
        val loaded = load()
        synchronized(this) {
            context.ensureActive()
            // Publish the bytes and listing together. Observations and nowcasts have separate image caches.
            if (latestRequestBySource[source] == request) {
                loaded.storeFrames()
                if (request == requestId) lastListing = loaded.snapshot
            } else if (source == NativeRadarSource.CHMI_NOWCAST && !hasFrames(loaded.snapshot)) {
                // A forecast needs its archive. Individual frames cannot be downloaded on demand.
                throw CancellationException("Superseded ČHMÚ nowcast.")
            }
        }
        return loaded.snapshot
    }

    // Keep checking gaps and the inclusive two-hour boundary until the window has 24 fixed slots.
    private fun hasFrames(snapshot: NativeRadarSnapshot): Boolean = when (snapshot.source) {
        NativeRadarSource.CHMI_OBSERVED -> latestObservation?.first == snapshot.horizon &&
            snapshot.frames.size == 24 && snapshot.frames.first().validTime == snapshot.horizon.minusSeconds(23 * 300L)
        NativeRadarSource.CHMI_NOWCAST -> nowcasts.containsKey(snapshot.frames.first().run)
        else -> false
    }

    suspend fun observations(now: Instant, allowReuse: Boolean = false): NativeRadarSnapshot =
        listing(now, NativeRadarSource.CHMI_OBSERVED, allowReuse) { loadObservations(now) }

    private suspend fun loadObservations(now: Instant): Listing {
        val frames = chmiObservationTimes(fetch(OBSERVATIONS, INDEX_BYTES).decodeToString(), now)
            .map { NativeRadarFrame(it, null, NativeRadarSource.CHMI_OBSERVED) }
        if (frames.size < 2 || frames.last().validTime < now.minusSeconds(20 * 60)) {
            throw IOException("No recent ČHMÚ observations.")
        }
        val latest = frames.last()
        val image = frameBytes(latest)
        requireChmiPng(image)
        val snapshot = NativeRadarSnapshot(NativeRadarMode.OBSERVED, NativeRadarSource.CHMI_OBSERVED,
            immutableFrames(frames), chmiRadarCoverage, now)
        return Listing(snapshot) { latestObservation = latest.validTime to image }
    }

    suspend fun nowcast(now: Instant, allowReuse: Boolean = false): NativeRadarSnapshot =
        listing(now, NativeRadarSource.CHMI_NOWCAST, allowReuse) { loadNowcast(now) }

    private suspend fun loadNowcast(now: Instant): Listing {
        val index = fetch(NOWCASTS, INDEX_BYTES).decodeToString()
        val runs = chmiIndexTimes(index, archiveName).filter { it <= now && it >= now.minusSeconds(20 * 60) }
        for (run in runs.takeLast(2).asReversed()) {
            val images = synchronized(this) { nowcasts[run] } ?: try {
                val url = "${NOWCASTS}pacz2gmaps3.fct_z_cappi020.${run.chmiTime()}.ft60s10.tar"
                parseChmiForecastTar(fetch(url, TAR_BYTES), run)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                continue
            }
            val frames = images.keys.filter { it > now }.sorted().map {
                NativeRadarFrame(it, run, NativeRadarSource.CHMI_NOWCAST)
            }
            if (frames.size >= 2) {
                val snapshot = NativeRadarSnapshot(NativeRadarMode.FORECAST, NativeRadarSource.CHMI_NOWCAST,
                    immutableFrames(frames), chmiRadarCoverage, now)
                return Listing(snapshot) {
                    nowcasts[run] = images
                    if (nowcasts.size > 2) nowcasts.remove(nowcasts.keys.first())
                }
            }
        }
        throw IOException("No complete recent ČHMÚ nowcast.")
    }

    suspend fun aladinForecast(source: NativeRadarSource, now: Instant): NativeRadarSnapshot {
        val index = fetch(ALADIN_INDEX + aladinLayer(source), 64 * 1024).decodeToString()
        val snapshot = parseChmiAladinForecast(index, now, source)
        val first = snapshot.frames.first()
        val image = frameBytes(first)
        // A late image at the end of the run must not suppress the usable forecast.
        synchronized(this) { firstAladinImages[source] = first to image }
        return snapshot
    }

    suspend fun frameBytes(frame: NativeRadarFrame): ByteArray = when (frame.source) {
        NativeRadarSource.CHMI_OBSERVED -> synchronized(this) { latestObservation?.takeIf { it.first == frame.validTime }?.second }
            ?: fetch(
            "${OBSERVATIONS}pacz2gmaps3.z_cappi020.${frame.validTime.chmiTime()}.0.png", IMAGE_BYTES,
        )
        NativeRadarSource.CHMI_NOWCAST -> synchronized(this) { nowcasts[frame.run]?.get(frame.validTime) }
            ?: throw IOException("The ČHMÚ nowcast frame has expired.")
        NativeRadarSource.CHMI_ALADIN, NativeRadarSource.CHMI_ALADIN_CLOUDS ->
            synchronized(this) { firstAladinImages[frame.source]?.takeIf { it.first == frame }?.second }
                ?: aladinBytes(frame)
        else -> error("Expected a ČHMÚ frame.")
    }

    private suspend fun aladinBytes(frame: NativeRadarFrame): ByteArray {
        val url = "$ALADIN_IMAGES${aladinLayer(frame.source)}/${aladinFormat.format(frame.validTime)}"
        val data = JSONObject(fetch(url, 512 * 1024).decodeToString()).getString("img")
        val prefix = "data:image/png;base64,"
        require(data.startsWith(prefix))
        return Base64.getDecoder().decode(data.removePrefix(prefix)).also { requireChmiPng(it, ALADIN_WIDTH, ALADIN_HEIGHT) }
    }
}

internal fun chmiRadarDataPixel(x: Int, y: Int, color: Int): Int {
    val rgb = color and 0x00ffffff
    // The highest reflectivity class is nearly white. Only black text and gray no-data pixels are removed.
    return if (y < 82 || x >= 598 || rgb == 0 || rgb == 0xc4c4c4) 0 else color
}

internal fun CzechLocation.chmiRadarCandidate(): Boolean = isInCzechia() ||
    (countryCode.isNullOrBlank() && latitude in 48.45..51.2 && longitude in 11.9..19.0)

private fun aladinLayer(source: NativeRadarSource): String = when (source) {
    NativeRadarSource.CHMI_ALADIN -> "srazky"
    NativeRadarSource.CHMI_ALADIN_CLOUDS -> "oblacnost"
    else -> error("Expected a ČHMÚ ALADIN product.")
}

internal fun parseChmiAladinForecast(json: String, now: Instant, source: NativeRadarSource): NativeRadarSnapshot {
    val config = JSONObject(json)
    val layerId = aladinLayer(source)
    require(config.getString("id") == "pocasi.$layerId")
    fun JSONObject.objects(key: String): List<JSONObject> = getJSONArray(key).let { array ->
        (0 until array.length()).map(array::getJSONObject)
    }
    val layer = config.objects("layers").single { it.getString("id") == layerId }
    require(layer.getString("dataRefBase") == "$ALADIN_IMAGES$layerId/" && layer.getString("type") == "image" &&
        layer.getString("projection") == "EPSG:3857")
    val coverage = config.objects("boundingBoxes").single { it.getString("id") == layer.getString("boundingBox") }
    require(listOf(
        "xmin" to chmiRadarCoverage.west, "xmax" to chmiRadarCoverage.east,
        "ymin" to chmiRadarCoverage.south, "ymax" to chmiRadarCoverage.north,
    ).all { (key, bound) -> abs(coverage.getDouble(key) - bound) < 0.001 })
    val timeline = config.objects("timelines").single { it.getString("id") == layer.getString("timeline") }
    val run = Instant.parse(timeline.getString("startTime"))
    require(run <= now && run >= now.minusSeconds(12 * 3600) && run.epochSecond % 21600L == 0L)
    val times = layer.objects("dataParts").map {
        LocalDateTime.parse(it.getString("dataRef"), aladinFormat).toInstant(ZoneOffset.UTC)
    }.filter { it > now }
    require(times.size in 2..72 && times.first() <= now.plusSeconds(3600) &&
        times.last() <= run.plusSeconds(72 * 3600) &&
        times.zipWithNext().all { (from, to) -> to == from.plusSeconds(3600) })
    return NativeRadarSnapshot(NativeRadarMode.FORECAST, source,
        times.map { NativeRadarFrame(it, run, source) }, chmiRadarCoverage, now)
}

internal fun chmiObservationTimes(index: String, now: Instant): List<Instant> {
    fun recent(text: String) = chmiIndexTimes(text, observedName).filter { it <= now && it >= now.minusSeconds(2 * 3600) }
    // The listing holds a week of files in time order. Its end is enough and far quicker to read on a phone.
    return recent(index.takeLast(RECENT_INDEX_CHARS)).takeIf { it.size >= 2 } ?: recent(index)
}

private fun chmiIndexTimes(index: String, name: Regex): List<Instant> = href.findAll(index).mapNotNull {
    name.matchEntire(it.groupValues[1])?.groupValues?.get(1)?.let { time ->
        runCatching { chmiInstant(time) }.getOrNull()?.takeIf { instant -> instant.epochSecond % 300L == 0L }
    }
}.distinct().sorted().toList()

// Read the small official archive in memory. Paths are matched against the requested run and never extracted.
internal fun parseChmiForecastTar(archive: ByteArray, run: Instant): Map<Instant, ByteArray> {
    val result = mutableMapOf<Instant, ByteArray>()
    val directory = "${run.chmiTime()}/"
    var offset = 0
    var foundDirectory = false
    require(archive.size in 1024..TAR_BYTES && archive.size % 512 == 0)
    fun field(from: Int, length: Int): String =
        archive.decodeToString(offset + from, offset + from + length).substringBefore('\u0000')
    while (offset + 512 <= archive.size) {
        if ((offset until offset + 512).all { archive[it] == 0.toByte() }) break
        val checksum = (0 until 512).sumOf { if (it in 148..155) 32 else archive[offset + it].toInt() and 0xff }
        require(field(148, 8).trim().toIntOrNull(8) == checksum)
        val name = field(0, 100)
        val size = field(124, 12).trim().toIntOrNull(8) ?: error("Invalid ČHMÚ archive size.")
        require(size in 0..IMAGE_BYTES && field(345, 155).isEmpty())
        val data = offset + 512
        val next = data + ((size + 511) / 512) * 512
        require(next <= archive.size)
        when (archive[offset + 156].toInt().toChar()) {
            '5' -> {
                require(!foundDirectory && name == directory && size == 0)
                foundDirectory = true
            }
            '0', '\u0000' -> {
                require(name.startsWith(directory) && size > 0)
                val match = nowcastName.matchEntire(name.removePrefix(directory))
                    ?: error("Unexpected ČHMÚ archive member.")
                val validTime = chmiInstant(match.groupValues[1])
                require(validTime == run.plusSeconds(match.groupValues[2].toLong() * 60))
                val image = archive.copyOfRange(data, data + size)
                requireChmiPng(image)
                require(result.put(validTime, image) == null)
            }
            else -> error("Unsupported ČHMÚ archive member.")
        }
        offset = next
    }
    require(foundDirectory && result.size == 6 && archive.size - offset >= 1024 &&
        (offset until archive.size).all { archive[it] == 0.toByte() }) { "Incomplete ČHMÚ nowcast archive." }
    return result
}

private fun requireChmiPng(image: ByteArray, width: Int = CHMI_RADAR_WIDTH, height: Int = CHMI_RADAR_HEIGHT) {
    require(image.size in 57..IMAGE_BYTES)
    val header = ByteBuffer.wrap(image)
    require(header.long == 0x89504e470d0a1a0aUL.toLong() && header.int == 13 && header.int == 0x49484452 &&
        header.int == width && header.int == height) { "Unexpected ČHMÚ PNG dimensions." }
}
