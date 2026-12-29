package cz.majkey.pocasicesko.data

import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherWarningsTest {
    private val now = Instant.parse("2026-09-22T10:00:00Z")
    private val brno = CzechLocation("Brno", REGION_SOUTH_MORAVIAN, 49.1951, 16.6068, "CZ")

    @Test
    fun capUsesExactOrpPreferredLanguageAndIncludesIssuedFutureWarnings() {
        val xml = cap(
            info("cs", "6203", "Silný vítr") + info("en-GB", "6203", "Strong wind") +
                info("en-GB", "1100", "Prague only"),
        )
        val warning = parseChmiWarnings(xml, "6203", "en", now).single()
        assertEquals("Strong wind", warning.headline)
        assertEquals(Instant.parse("2026-09-22T11:00:00Z"), warning.onset)
        assertEquals("ČHMÚ", warning.source)
        assertEquals("Silný vítr", parseChmiWarnings(xml, "6203", "cs-CZ", now).single().headline)
        assertTrue(parseChmiWarnings(xml, "2101", "en", now).isEmpty())
    }

    @Test
    fun capDropsExplicitAllClearExpiredAndCancelledButKeepsRealMinorWarnings() {
        val clear = info("cs", "6203", "No warning").replace("Likely", "Unlikely").replace("Prepare", "None")
        val minor = info("cs", "6203", "Frost").replace("Moderate", "Minor")
        val expired = info("cs", "6203", "Expired").replace("2026-09-22T14:00:00Z", "2026-09-22T09:00:00Z")
        val warning = parseChmiWarnings(cap(clear + minor + expired), "6203", "cs", now).single()
        assertEquals("Frost", warning.headline)
        assertEquals(WeatherWarningSeverity.MINOR, warning.severity)
        assertTrue(parseChmiWarnings(cap(minor).replace("<msgType>Update", "<msgType>Cancel"), "6203", "cs", now).isEmpty())
    }

    @Test
    fun capRejectsDoctypesMalformedLocationsAndStaleSnapshots() {
        val xml = cap(info("cs", "6203", "Wind"))
        assertThrows(IllegalArgumentException::class.java) {
            parseChmiWarnings("<!DOCTYPE alert [<!ENTITY x SYSTEM 'file:///never-read'>]>$xml", "6203", "cs", now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseChmiWarnings(xml.replace("CISORP", "UnknownCode"), "6203", "cs", now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseChmiWarnings(xml, "6203", "cs", now.plusSeconds(3 * 24 * 60 * 60))
        }
        assertEquals(CHMI_WARNING_PAGE, safeWarningUrl("https://chmi.cz.evil.test/", CHMI_WARNING_PAGE, "chmi.cz"))
        assertEquals(CHMI_WARNING_PAGE, safeWarningUrl("javascript:alert(1)", CHMI_WARNING_PAGE, "chmi.cz"))
    }

    @Test
    fun capRequiresExpiryForLocalWarningsButAcceptsOfficialAllClearWithoutExpiry() {
        val noExpiry = info("cs", "6203", "Wind").replace("<expires>2026-09-22T14:00:00Z</expires>", "")
        assertThrows(IOException::class.java) { parseChmiWarnings(cap(noExpiry), "6203", "cs", now) }
        val clear = noExpiry.replace("Likely", "Unlikely").replace("Prepare", "None")
        assertTrue(parseChmiWarnings(cap(clear), "6203", "cs", now).isEmpty())
    }

    @Test
    fun nwsRemovesExpiredAndSupersededAlertsAndKeepsMinor() {
        val json = """{"type":"FeatureCollection","updated":"2026-09-22T10:00:00Z","features":[
            ${nws("old")},
            ${nws("updated", "Update", """, "references":[{"identifier":"old"}]""")},
            ${nws("expired").replace("2026-09-22T14:00:00Z", "2026-09-22T09:00:00Z")}
        ]}"""
        val warning = parseNwsWarnings(json, now).single()
        assertEquals("updated", warning.id)
        assertEquals(WeatherWarningSeverity.MINOR, warning.severity)
        assertEquals(NWS_WARNING_PAGE, warning.webUrl)
        assertThrows(IllegalArgumentException::class.java) {
            parseNwsWarnings(json, now.plusSeconds(3 * 24 * 60 * 60))
        }
    }

    @Test
    fun officialNumericMapResolvesRuianCodesWithoutGuessingNames() {
        val mapping = parseWarningOrpMapping(File("src/main/assets/csu-ruian-orp.csv").readText())
        assertEquals(206, mapping.size)
        assertEquals("6203", parseWarningOrpCode("""{"features":[{"attributes":{"kod":1317}}]}""", mapping))
        assertEquals("1100", mapping[19])
        assertThrows(IllegalArgumentException::class.java) { parseWarningOrpCode("""{"features":[]}""", mapping) }
        assertThrows(IllegalArgumentException::class.java) {
            parseWarningOrpCode("""{"features":[{"attributes":{"kod":19}},{"attributes":{"kod":1317}}]}""", mapping)
        }
        assertThrows(IOException::class.java) { parseWarningOrpCode("""{"features":[{"attributes":{"kod":1}}]}""", mapping) }
    }

    @Test
    fun repositoryCachesOneExactPointAndRechecksExpiryWithoutReturningStaleSuccess() = runBlocking {
        val requests = mutableListOf<String>()
        var fail = false
        val repository = WeatherWarningsRepository(mapOf(1317 to "6203")) { url ->
            requests.add(url)
            if (fail) throw IOException("Offline")
            if (url.contains("/query?")) """{"features":[{"attributes":{"kod":1317}}]}"""
            else cap(info("cs", "6203", "Wind"))
        }
        assertEquals(WeatherWarningsStatus.AVAILABLE, repository.fetch(brno, "cs", now).status)
        assertEquals(1, repository.fetch(brno, "cs", now.plusSeconds(20)).warnings.size)
        assertEquals(2, requests.size)
        repository.fetch(brno.copy(longitude = brno.longitude + 0.000001), "cs", now.plusSeconds(25))
        assertEquals(3, requests.size)
        assertTrue(requests.first().contains("geometry=16.6068%2C49.1951"))
        fail = true
        val failure = repository.fetch(brno, "cs", now.plusSeconds(61))
        assertEquals(WeatherWarningsStatus.UNAVAILABLE, failure.status)
        assertTrue(failure.warnings.isEmpty())
    }

    @Test
    fun cachedCzechBulletinRechecksEffectiveTimeExpiryLanguageAndLocation() = runBlocking {
        val local = info("cs", "6203", "Vítr")
            .replace("<onset>2026-09-22T11:00:00Z", "<effective>2026-09-22T10:00:10Z</effective><onset>2026-09-22T10:00:20Z")
            .replace("2026-09-22T14:00:00Z", "2026-09-22T10:00:30Z")
        val xml = cap(local + info("en", "6203", "Wind") + info("en", "1100", "Ice"))
        val prague = CzechLocation("Prague", "", 50.0755, 14.4378, "CZ")
        var downloads = 0
        val repository = WeatherWarningsRepository(mapOf(1317 to "6203", 19 to "1100")) { url ->
            when (url) {
                WeatherWarningsRepository.orpUrl(brno) -> """{"features":[{"attributes":{"kod":1317}}]}"""
                WeatherWarningsRepository.orpUrl(prague) -> """{"features":[{"attributes":{"kod":19}}]}"""
                else -> xml.also { downloads++ }
            }
        }
        suspend fun headlines(seconds: Long, language: String = "cs", location: CzechLocation = brno): List<String> {
            val result = repository.fetch(location, language, now.plusSeconds(seconds))
            assertEquals(WeatherWarningsStatus.AVAILABLE, result.status)
            assertEquals(now, result.checkedAt)
            return result.warnings.map { it.headline }
        }
        assertTrue(headlines(0).isEmpty())
        assertEquals(listOf("Vítr"), headlines(10))
        assertTrue(headlines(30).isEmpty())
        assertEquals(listOf("Wind"), headlines(31, "en"))
        assertEquals(listOf("Ice"), headlines(32, "en", prague))
        assertEquals(1, downloads)
    }

    @Test
    fun anIncompleteLocalWarningOnlyInvalidatesTheBulletinWhileEffective() = runBlocking {
        val xml = cap(info("cs", "6203", "Wind")
            .replace("<severity>Moderate</severity>", "<effective>2026-09-22T10:00:10Z</effective>")
            .replace("2026-09-22T14:00:00Z", "2026-09-22T10:00:30Z"))
        val repository = WeatherWarningsRepository(mapOf(1317 to "6203")) { url ->
            if (url == WeatherWarningsRepository.orpUrl(brno)) """{"features":[{"attributes":{"kod":1317}}]}""" else xml
        }
        suspend fun status(seconds: Long) = repository.fetch(brno, "cs", now.plusSeconds(seconds)).status
        assertEquals(WeatherWarningsStatus.AVAILABLE, status(0))
        assertEquals(WeatherWarningsStatus.UNAVAILABLE, status(10))
        assertEquals(WeatherWarningsStatus.AVAILABLE, status(30))
    }

    @Test

    fun unchangedCzechFeedIsReusedFromDiskByANewProcessAndReplacedWhenItChanges() = runBlocking {
        val file = File.createTempFile("warnings", ".xml").apply { delete() }
        try {
            var version = 1_790_000_000_000L
            var headline = "Wind"
            val downloads = mutableListOf<Long>()
            fun repository() = WeatherWarningsRepository(mapOf(1317 to "6203"), SavedFeed(file) { url, known ->
                assertTrue(url.endsWith(".xml"))
                if (known == version) WarningResponse(null, known) else {
                    downloads += known
                    WarningResponse(cap(info("cs", "6203", headline)), version)
                }
            }) { """{"features":[{"attributes":{"kod":1317}}]}""" }
            suspend fun headlines() = repository().fetch(brno, "cs", now).warnings.map { it.headline }
            val first = headlines()
            assertEquals(1, first.size)
            assertEquals(first, headlines())
            assertEquals(listOf(0L), downloads)
            version += 60_000
            headline = "Ice"
            assertTrue(headlines().single() != first.single())
            assertEquals(2, downloads.size)

            val shared = repository()
            val ice = shared.fetch(brno, "cs", now).warnings.single()
            assertEquals("Ice", ice.headline)
            assertSame(ice, shared.fetch(brno, "cs", now.plusSeconds(1)).warnings.single())
            assertSame(ice, shared.fetch(brno, "cs", now.plusSeconds(60)).warnings.single())
            file.writeText(cap(info("cs", "6203", "Fog")))
            assertTrue(file.setLastModified(version))
            val refreshed = shared.fetch(brno, "cs", now.plusSeconds(120))
            assertEquals("Fog", refreshed.warnings.single().headline)
            assertEquals(now.plusSeconds(120), refreshed.checkedAt)
            assertEquals(2, downloads.size)
            val stale = shared.fetch(brno, "cs", Instant.parse("2026-09-24T08:00:01Z"))
            assertEquals(WeatherWarningsStatus.UNAVAILABLE, stale.status)

            for ((index, damaged) in listOf("<alert", "<!DOCTYPE html><html/>").withIndex()) {
                file.writeText(damaged)
                file.setLastModified(version)
                assertEquals(WeatherWarningsStatus.UNAVAILABLE, repository().fetch(brno, "cs", now).status)
                assertEquals("A damaged copy must be downloaded again", 1, headlines().size)
                assertEquals(3 + index, downloads.size)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingFileAfterNotModifiedRequiresOneCompleteResponse() {
        val file = File.createTempFile("warnings", ".xml")
        try {
            val version = 1_790_000_000_000L
            assertTrue(file.setLastModified(version))
            val requests = mutableListOf<Long>()
            val feed = SavedFeed(file) { _, known ->
                requests += known
                if (known == version) {
                    assertTrue(file.delete())
                    WarningResponse(null, version)
                } else WarningResponse("replacement", version)
            }
            assertEquals("replacement", feed.fetch("local"))
            assertEquals(listOf(version, 0L), requests)
            assertEquals("replacement", file.readText())
        } finally {
            file.delete()
        }
    }

    @Test
    fun notModifiedCannotValidateAnOlderAllClearWrittenDuringTheRequest() = runBlocking {
        val file = File.createTempFile("warnings", ".xml").apply { delete() }
        try {
            val version = 1_790_000_000_000L
            val wind = cap(info("cs", "6203", "Wind"))
            val requests = mutableListOf<Long>()
            var offline = false
            val repository = WeatherWarningsRepository(mapOf(1317 to "6203"), SavedFeed(file) { _, known ->
                requests += known
                if (known == version) {
                    // An older request from another repository finishes before this 304.
                    file.writeText(cap("").replace("<msgType>Update", "<msgType>Cancel"))
                    assertTrue(file.setLastModified(version - 60_000))
                    WarningResponse(null, known)
                } else {
                    if (offline) throw IOException("Offline")
                    WarningResponse(wind, version)
                }
            }) { """{"features":[{"attributes":{"kod":1317}}]}""" }
            val first = repository.fetch(brno, "cs", now)
            val refreshed = repository.fetch(brno, "cs", now.plusSeconds(60))
            assertEquals(listOf("Wind"), refreshed.warnings.map { it.headline })
            assertEquals(now.plusSeconds(60), refreshed.checkedAt)
            assertSame(first.warnings.single(), refreshed.warnings.single())
            assertEquals(listOf(0L, version, 0L), requests)

            offline = true
            val failed = repository.fetch(brno, "cs", now.plusSeconds(120))
            assertEquals(WeatherWarningsStatus.UNAVAILABLE, failed.status)
            assertTrue(failed.warnings.isEmpty())
            offline = false
            val recovered = repository.fetch(brno, "cs", now.plusSeconds(121))
            assertEquals(first.warnings, recovered.warnings)
            assertEquals(now.plusSeconds(121), recovered.checkedAt)
        } finally {
            file.delete()
        }
    }

    @Test
    fun repositoryDistinguishesUnsupportedAndUnavailableAndPropagatesCancellation() = runBlocking {
        val repository = WeatherWarningsRepository(emptyMap()) { throw AssertionError("No network expected") }
        val uk = repository.fetch(brno.copy(countryCode = "GB"), now = now)
        assertEquals(WeatherWarningsStatus.UNAVAILABLE, uk.status)
        assertTrue(uk.sourceUrl.startsWith("https://weather.metoffice.gov.uk/"))
        assertEquals(WeatherWarningsStatus.UNSUPPORTED, repository.fetch(brno.copy(countryCode = "JP"), now = now).status)
        val cancelled = WeatherWarningsRepository(emptyMap()) { throw CancellationException() }
        var propagated = false
        try {
            cancelled.fetch(brno.copy(countryCode = "US"), now = now)
        } catch (_: CancellationException) {
            propagated = true
        }
        assertTrue(propagated)
        assertFalse(WeatherWarningsRepository.nwsUrl(brno).contains("zone="))
    }

    @Test
    fun unknownCountryPinUsesVerifiedNwsCoverageAndCachesOnlyThatExactCoordinate() = runBlocking {
        val pin = CzechLocation("Pin", REGION_WORLD, 40.712812345, -74.006012345)
        val requests = mutableListOf<String>()
        val repository = WeatherWarningsRepository(emptyMap()) { url ->
            requests.add(url)
            if (url.contains("/points/")) nwsPoint()
            else """{"type":"FeatureCollection","updated":"2026-09-22T10:00:00Z","features":[]}"""
        }
        val result = repository.fetch(pin, now = now)
        assertEquals(WeatherWarningsStatus.AVAILABLE, result.status)
        assertEquals("National Weather Service", result.sourceName)
        assertTrue(result.warnings.isEmpty())
        assertEquals("https://api.weather.gov/points/40.7128,-74.0060", requests.first())
        assertTrue(requests.last().contains("point=40.712812345,-74.006012345"))
        repository.fetch(pin, now = now.plusSeconds(61))
        assertEquals(1, requests.count { it.contains("/points/") })
        repository.fetch(pin, now = now.plusSeconds(24 * 60 * 60))
        assertEquals(2, requests.count { it.contains("/points/") })
        val foreign = repository.fetch(CzechLocation("London pin", REGION_WORLD, 51.5074, -0.1278), now = now)
        assertEquals(WeatherWarningsStatus.UNAVAILABLE, foreign.status)
        assertTrue(foreign.warnings.isEmpty())
        assertTrue(requests.last().contains("/points/51.5074,-0.1278"))
    }

    @Test
    fun unknownCountryCoverageFailureOrUntrustedMetadataNeverBecomesAnAllClear() = runBlocking {
        val pin = CzechLocation("Pin", REGION_WORLD, 40.7128, -74.006)
        val offline = WeatherWarningsRepository(emptyMap()) { throw IOException("HTTP 404 or unavailable") }
        assertEquals(WeatherWarningsStatus.UNAVAILABLE, offline.fetch(pin, now = now).status)
        listOf(
            nwsPoint().replace("https://api.weather.gov/points/", "https://api.weather.gov.evil.test/points/"),
            nwsPoint().replace("https://api.weather.gov/zones/", "https://untrusted.test/zones/"),
            nwsPoint().replace("\"coordinates\":[-74.006,40.7128]", "\"coordinates\":[-0.1278,51.5074]"),
        ).forEach { payload ->
            val repository = WeatherWarningsRepository(emptyMap()) { payload }
            assertEquals(WeatherWarningsStatus.UNAVAILABLE, repository.fetch(pin, now = now).status)
        }
    }

    @Test
    fun unknownCountryCzechGpsRequiresExactOrpEvenWhenRegionIsWorld() = runBlocking {
        val requests = mutableListOf<String>()
        var insideCzechia = true
        val repository = WeatherWarningsRepository(mapOf(1317 to "6203")) { url ->
            requests.add(url)
            if (url.contains("/query?")) {
                if (insideCzechia) """{"features":[{"attributes":{"kod":1317}}]}""" else """{"features":[]}"""
            } else cap(info("cs", "6203", "Wind"))
        }
        val result = repository.fetch(brno.copy(countryCode = null, region = REGION_WORLD), "cs", now)
        assertEquals(WeatherWarningsStatus.AVAILABLE, result.status)
        assertEquals("ČHMÚ", result.sourceName)
        assertTrue(requests.first().startsWith("https://ags.cuzk.gov.cz/"))
        insideCzechia = false
        val foreign = repository.fetch(CzechLocation("Dresden", REGION_WORLD, 51.0504, 13.7373), now = now)
        assertEquals(WeatherWarningsStatus.UNAVAILABLE, foreign.status)
        assertTrue(foreign.warnings.isEmpty())
        assertTrue(requests.last().startsWith("https://ags.cuzk.gov.cz/"))
    }

    private fun nwsPoint(): String = """
        {"id":"https://api.weather.gov/points/40.7128,-74.006","type":"Feature",
        "geometry":{"type":"Point","coordinates":[-74.006,40.7128]},
        "properties":{"forecastZone":"https://api.weather.gov/zones/forecast/NYZ072"}}
    """.trimIndent()

    private fun cap(infos: String): String = """
        <alert xmlns="urn:oasis:names:tc:emergency:cap:1.2">
            <identifier>chmi-current</identifier><sender>chmi@chmi.cz</sender>
            <sent>2026-09-22T08:00:00Z</sent><status>Actual</status><msgType>Update</msgType><scope>Public</scope>
            $infos
        </alert>
    """.trimIndent()

    private fun info(language: String, orp: String, event: String): String = """
        <info><language>$language</language><event>$event</event><responseType>Prepare</responseType>
            <certainty>Likely</certainty><severity>Moderate</severity>
            <onset>2026-09-22T11:00:00Z</onset><expires>2026-09-22T14:00:00Z</expires>
            <headline>$event</headline><description>Provider text</description><instruction>Provider advice</instruction>
            <web>https://vystrahy-cr.chmi.cz/</web>
            <area><geocode><valueName>CISORP</valueName><value>$orp</value></geocode></area>
        </info>
    """.trimIndent()

    private fun nws(id: String, type: String = "Alert", additional: String = ""): String = """
        {"properties":{"id":"$id","status":"Actual","messageType":"$type","event":"Frost",
        "severity":"Minor","effective":"2026-09-22T08:00:00Z","expires":"2026-09-22T14:00:00Z",
        "web":"http://unsafe.test/"$additional}}
    """.trimIndent()
}
