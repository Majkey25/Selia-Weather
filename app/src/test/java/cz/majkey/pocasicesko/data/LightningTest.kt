package cz.majkey.pocasicesko.data

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*

class LightningTest {
    @Test fun liveMapUsesOnlyTheApproximateRegionAndStartsSilent() {
        val url = liveLightningMap(NativeRadarBounds(49.82, 14.19, 50.33, 14.68))
        assertEquals("https://map.blitzortung.org/index.php", url.substringBefore('?'))
        assertEquals("7/50/14", url.substringAfter('#'))
        assertTrue(url.contains("Cookies=0"))
        assertTrue(url.contains("Advertisment=0"))
        assertTrue(url.contains("AudioCheckboxChecked=0"))
        assertTrue(url.contains("LightningCheckboxChecked=1"))
        assertEquals(url, liveLightningMap(NativeRadarBounds(49.80, 14.12, 50.36, 14.74)))
    }

    @Test fun liveMapHandlesWorldCopiesAndTheDateLine() {
        fun region(west: Double) = liveLightningMap(NativeRadarBounds(-5.0, west, 5.0, west + 10)).substringAfter('#')
        assertEquals("5/0/-179", region(176.0))
        assertEquals(region(176.0), region(-184.0))
        assertEquals(region(176.0), region(536.0))
        assertEquals("3/0/0", liveLightningMap(NativeRadarBounds(-85.0, -180.0, 85.0, 180.0)).substringAfter('#'))
    }

    private val now = Instant.parse("2026-12-26T18:15:00Z")
    private val start = now.minusSeconds(600)
    private val xml = """
        <WMS_Capabilities version="1.3.0" xmlns="http://www.opengis.net/wms"><Capability>
          <Layer><Layer><Name>other</Name><Dimension name="time" default="$now"/></Layer>
            <Layer><Name>li_afa</Name>
              <Dimension name="time" default="$start" units="ISO8601" nearestValue="1">2025-01-01T00:00:00.000Z/2026-12-26T18:05:00.000Z/PT5M</Dimension>
            </Layer>
          </Layer>
        </Capability></WMS_Capabilities>
    """.trimIndent()

    @Test fun exactPublishedWindowOnly() {
        val window = lightningCatalogue(xml).latest
        assertEquals(start, window.start)
        assertEquals(now.minusSeconds(300), window.end)
        assertFalse(window.fresh(start.plusSeconds(299)))
        assertTrue(window.fresh(window.end))
        assertTrue(window.fresh(window.end.plusSeconds(1199)))
        assertFalse(window.fresh(window.end.plusSeconds(1200)))
        val url = window.url(chmiRadarCoverage)
        assertTrue(url.endsWith("&time=2026-12-26T18:05:00.000Z"))
        assertTrue(url.contains("&layers=li_afa&styles=mtg_li_afa&"))
    }

    @Test fun aReplayedCatalogDoesNotReplaceNewerMeasurements() {
        val current = LightningWindow(start)
        assertTrue(current.keepOver(current, now))
        assertTrue(current.keepOver(LightningWindow(start.minusSeconds(300)), now))
        assertTrue(current.keepOver(LightningWindow(start.minusSeconds(1800)), now))
        assertTrue(current.keepOver(LightningWindow(now), now))
        assertFalse(current.keepOver(LightningWindow(start.plusSeconds(300)), now))
        assertFalse(current.keepOver(current, current.expiresAt))
    }

    @Test fun differentProductOrUnexpectedCadenceDoesNotBecomeLightning() {
        for (invalid in listOf(
            xml.replace("li_afa", "other"),
            xml.replace("PT5M", "PT10M"),
            xml.replace("18:05:00.000Z", "18:00:00.000Z"),
            xml.replace("18:05:", "18:06:"),
            "<!DOCTYPE test>" + xml,
        )) assertTrue(runCatching { lightningCatalogue(invalid) }.isFailure)
    }

    @Test fun boundsExcludeBothUnpublishedAndRetiredMeasurements() {
        val catalog = lightningCatalogue(xml)
        assertTrue(LightningWindow(catalog.first) in catalog)
        assertTrue(catalog.latest in catalog)
        assertFalse(LightningWindow(catalog.first.minusSeconds(300)) in catalog)
        assertFalse(LightningWindow(catalog.latest.end) in catalog)
        assertTrue(runCatching { lightningCatalogue(xml.replace("2025-", "2027-")) }.isFailure)
    }

    @Test fun slowIndexIsSharedWhenPlaybackMovesToAnotherFrame() = runBlocking {
        var requests = 0
        var time = 0L
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val schedule = LightningSchedule(this, { time }) {
            requests++
            started.complete(Unit)
            release.await()
            lightningCatalogue(xml)
        }
        val firstFrame = launch { schedule.get() }
        started.await()
        time += 4_000
        firstFrame.cancelAndJoin()
        val secondFrame = async { schedule.get() }
        release.complete(Unit)
        assertEquals(start, secondFrame.await().latest.start)
        assertEquals(1, requests)
        time += 119_999
        schedule.get()
        assertEquals(1, requests)
        time++
        schedule.get()
        assertEquals(2, requests)
        schedule.stop()
    }

    @Test fun aFailedRefreshDoesNotBlockKnownArchiveWindowsOrPretendTheyAreLive() = runBlocking {
        var time = 0L
        var requests = 0
        val schedule = LightningSchedule(this, { time }) {
            if (++requests == 2) error("Index offline")
            lightningCatalogue(xml)
        }
        val published = schedule.get().latest
        time += 120_001L
        assertEquals(published, schedule.get(published).latest)
        assertTrue(runCatching { schedule.get() }.isFailure)
        assertEquals(published, schedule.get(published).latest)
        assertTrue(runCatching { schedule.get(LightningWindow(start.plusSeconds(300))) }.isFailure)
        time += 30_000L
        assertEquals(published, schedule.get().latest)
        assertEquals(3, requests)
        schedule.stop()
    }

    @Test fun paddingCrossingAGridLineDoesNotAlternateRequests() {
        val view = NativeRadarBounds(49.0, 13.42, 51.99, 15.92)
        val larger = lightningBounds(view.copy(north = 52.01))!!
        assertEquals(larger, lightningBounds(view, larger))
        assertEquals(56.0, lightningBounds(view.copy(north = 54.01), larger)!!.north, 0.0)
        assertEquals(52.0, lightningBounds(view.copy(south = 50.1), larger)!!.north, 0.0)
    }

    @Test fun onlyCoarseBoxesInsideFootprint() {
        assertEquals(NativeRadarBounds(48.0, 12.0, 52.0, 16.0),
            lightningBounds(NativeRadarBounds(49.201, 13.42, 51.123, 15.92)))
        assertNull(lightningBounds(NativeRadarBounds(39.0, -76.0, 41.0, -72.0)))
        assertNull(lightningBounds(NativeRadarBounds(68.0, 65.0, 69.0, 69.0)))
        assertNull(lightningBounds(NativeRadarBounds(-50.0, 178.0, -40.0, 185.0)))
        assertNull(lightningBounds(NativeRadarBounds(-80.0, -180.0, 80.0, 180.0)))
    }
}
