package cz.majkey.pocasicesko.data

import android.content.Context
import cz.majkey.pocasicesko.BuildConfig
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class WeatherWarningsRepository internal constructor(
    private val orpMapping: Map<Int, String>,
    private val savedFeed: SavedFeed? = null,
    private val fetchText: (String) -> String = { requestWarning(it).text.orEmpty() },
) {
    constructor(context: Context) : this(
        context.assets.open("csu-ruian-orp.csv").bufferedReader().use { parseWarningOrpMapping(it.readText()) },
        SavedFeed(File(context.cacheDir, "chmi_warnings.xml")),
    )

    private val mutex = Mutex()
    private var cachedOrp: CachedOrp? = null
    private var cachedNwsPoint: CachedNwsPoint? = null
    private var cachedFeed: CachedFeed? = null

    suspend fun fetch(
        location: CzechLocation,
        language: String = "en",
        now: Instant = Instant.now(),
    ): WeatherWarningsResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val countryCode = location.countryCode?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT)
            val czechCandidate = location.isInCzechia() || (countryCode == null &&
                location.latitude in 48.45..51.2 && location.longitude in 11.9..19.0)
            // The bounds only select the lookup; ČÚZK polygon membership must still resolve an ORP.
            var country = if (czechCandidate) "CZ" else countryCode
            fun result(status: WeatherWarningsStatus, warnings: List<WeatherWarning> = emptyList(), checkedAt: Instant = now) =
                WeatherWarningsResult(status, warnings, checkedAt,
                    sourceName = when (country) {
                        "CZ" -> "ČHMÚ"
                        "US" -> "National Weather Service"
                        "GB", "UK" -> "Met Office"
                        else -> "WMO"
                    },
                    sourceUrl = when (country) {
                        "CZ" -> CHMI_WARNING_PAGE
                        "US" -> NWS_WARNING_PAGE
                        "GB", "UK" -> "https://weather.metoffice.gov.uk/warnings-and-advice/uk-warnings"
                        else -> "https://severeweather.wmo.int/sources.html"
                    },
                )
            var received = false
            try {
                require(location.latitude.isFinite() && location.latitude in -90.0..90.0 &&
                    location.longitude.isFinite() && location.longitude in -180.0..180.0)
                currentCoroutineContext().ensureActive()
                if (country == null) {
                    verifyNwsPoint(location, now)
                    country = "US"
                }
                if (country == "GB" || country == "UK") return@withLock result(WeatherWarningsStatus.UNAVAILABLE)
                if (country != "CZ" && country != "US") return@withLock result(WeatherWarningsStatus.UNSUPPORTED)
                val orp = if (country == "CZ") orp(location, now) else null
                val url = if (country == "CZ") CHMI_CAP_URL else nwsUrl(location)
                val cached = cachedFeed?.takeIf { it.url == url }
                val feed = cached?.takeIf { it.checkedAt.isFreshAt(now, FEED_CACHE_SECONDS) } ?: run {
                    val text = if (orp == null || savedFeed == null) fetchText(url) else savedFeed.fetch(url)
                    // Even a 304 reads a disk copy that another repository may have replaced.
                    val bulletin = cached?.bulletin?.takeIf { cached.text == text }
                    CachedFeed(url, text, now, bulletin).also { cachedFeed = it }
                }
                received = true
                currentCoroutineContext().ensureActive()
                result(WeatherWarningsStatus.AVAILABLE, feed.warnings(orp, language, now), feed.checkedAt)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                cachedFeed = null
                // An unreadable copy would otherwise be reused until the feed changes.
                if (received) savedFeed?.discard()
                result(WeatherWarningsStatus.UNAVAILABLE)
            }
        }
    }

    private fun verifyNwsPoint(location: CzechLocation, now: Instant) {
        cachedNwsPoint?.takeIf {
            it.latitude == location.latitude && it.longitude == location.longitude && it.checkedAt.isFreshAt(now, NWS_POINT_CACHE_SECONDS)
        }?.let { return }
        validateNwsWarningPoint(fetchText(nwsPointUrl(location)), location)
        cachedNwsPoint = CachedNwsPoint(location.latitude, location.longitude, now)
    }

    private fun orp(location: CzechLocation, now: Instant): String {
        cachedOrp?.takeIf {
            it.latitude == location.latitude && it.longitude == location.longitude && it.checkedAt.isFreshAt(now, ORP_CACHE_SECONDS)
        }?.let { return it.code }
        val code = parseWarningOrpCode(fetchText(orpUrl(location)), orpMapping)
        cachedOrp = CachedOrp(location.latitude, location.longitude, code, now)
        return code
    }

    companion object {
        internal fun orpUrl(location: CzechLocation): String =
            "https://ags.cuzk.gov.cz/arcgis/rest/services/RUIAN/MapServer/14/query" +
                "?geometry=${location.longitude}%2C${location.latitude}&geometryType=esriGeometryPoint&inSR=4326" +
                "&spatialRel=esriSpatialRelIntersects&outFields=kod&returnGeometry=false&f=json"

        internal fun nwsUrl(location: CzechLocation): String =
            "https://api.weather.gov/alerts/active?point=${location.latitude},${location.longitude}"

        internal fun nwsPointUrl(location: CzechLocation): String =
            "https://api.weather.gov/points/" + String.format(Locale.US, "%.4f,%.4f", location.latitude, location.longitude)
    }
}

private data class CachedOrp(val latitude: Double, val longitude: Double, val code: String, val checkedAt: Instant)
private data class CachedNwsPoint(val latitude: Double, val longitude: Double, val checkedAt: Instant)
private class CachedFeed(val url: String, val text: String, val checkedAt: Instant, var bulletin: ChmiBulletin?) {
    fun warnings(orp: String?, language: String, now: Instant): List<WeatherWarning> {
        if (orp == null) return parseNwsWarnings(text, now)
        val local = bulletin?.takeIf { it.orpCode == orp && it.language == language }
            ?: parseChmiBulletin(text, orp, language).also { bulletin = it }
        return local.warningsAt(now)
    }
}

private fun Instant.isFreshAt(now: Instant, lifetimeSeconds: Long): Boolean = Duration.between(this, now).seconds in 0 until lifetimeSeconds

internal class WarningResponse(val text: String?, val lastModified: Long)

/** ČHMÚ sends 1.5 MB without compression. The server confirms an unchanged feed without sending it again. */
internal class SavedFeed(
    private val file: File,
    private val request: (url: String, knownVersion: Long) -> WarningResponse = ::requestWarning,
) {
    fun fetch(url: String): String {
        // The file time holds the server's Last-Modified value.
        val knownVersion = file.lastModified()
        var response = request(url, knownVersion)
        if (response.text == null && knownVersion > 0) {
            // A 304 validates only the version we sent. Another repository may have replaced the file.
            synchronized(fileLock) {
                if (file.lastModified() == knownVersion) {
                    try {
                        return file.readText()
                    } catch (_: IOException) {
                        // A missing or unreadable cache requires a complete response.
                    }
                }
            }
            response = request(url, 0)
        }
        val text = response.text ?: throw IOException("Expected a complete warning feed.")
        try {
            save(text, response.lastModified)
        } catch (_: IOException) {
            // A full disk must not hide the downloaded warnings.
        }
        return text
    }

    fun discard() {
        synchronized(fileLock) { file.delete() }
    }

    private companion object {
        // The foreground and background repositories share one file. Keep network I/O outside the lock.
        val fileLock = Any()
    }

    private fun save(text: String, lastModified: Long) {
        val temporary = File.createTempFile(file.name, ".tmp", file.parentFile)
        try {
            temporary.writeText(text)
            if (lastModified > 0 && temporary.setLastModified(lastModified)) {
                synchronized(fileLock) {
                    Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                }
            } else discard()
        } finally {
            temporary.delete()
        }
    }
}

private fun requestWarning(url: String, knownVersion: Long = 0): WarningResponse {
    val connection = URL(url).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 5_000
        connection.readTimeout = 8_000
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.setRequestProperty("Accept", "application/geo+json, application/json, application/cap+xml, text/xml")
        connection.setRequestProperty("User-Agent", "Selia-Weather/${BuildConfig.VERSION_NAME} (Android; https://github.com/Majkey25/Selia-Weather)")
        if (knownVersion > 0) connection.ifModifiedSince = knownVersion
        when (val status = connection.responseCode) {
            HttpURLConnection.HTTP_OK -> WarningResponse(connection.inputStream.use {
                readLimited(it, MAX_WARNING_RESPONSE_BYTES).toString(Charsets.UTF_8)
            }, connection.lastModified)
            HttpURLConnection.HTTP_NOT_MODIFIED -> WarningResponse(null, knownVersion)
            else -> throw IOException("Warning source returned HTTP $status.")
        }
    } finally {
        connection.disconnect()
    }
}

private const val CHMI_CAP_URL = "https://vystrahy-cr.chmi.cz/data/XOCZ50_OKPR.xml"
private const val FEED_CACHE_SECONDS = 60L
private const val ORP_CACHE_SECONDS = 24 * 60 * 60L
private const val NWS_POINT_CACHE_SECONDS = 24 * 60 * 60L
