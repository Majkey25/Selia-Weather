package cz.majkey.pocasicesko.ui

import android.view.HapticFeedbackConstants
import kotlin.math.*
import java.util.BitSet
import java.time.Instant
import cz.majkey.pocasicesko.data.archivedLightning
import cz.majkey.pocasicesko.data.NativeRadarBounds
import org.maplibre.geojson.Point
import org.junit.Assert.*
import org.junit.Test

class RadarControlsTest {
    @Test fun touchFeedbackHonoursOptOutAndLimitsSliderTicks() {
        var clock = 0L
        val effects = mutableListOf<Int>()
        val touch = RadarTouch({ effects += it }, { clock })
        touch.click(false)
        touch.seek(false, true)
        touch.seek(false, false)
        assertTrue(effects.isEmpty())
        touch.seek(true, false)
        clock = 59
        touch.seek(true, false)
        clock = 60
        touch.seek(true, false)
        clock = 61
        touch.seek(true, true)
        assertEquals(listOf(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.CLOCK_TICK,
            HapticFeedbackConstants.CONTEXT_CLICK), effects)
    }

    @Test fun recenterFitsTheEntireRingOnACompactDisplay() {
        val home = 7.5
        assertEquals(home, radarRingZoom(50.08, 0, 360.0, home), 0.0)
        assertEquals(home, radarRingZoom(50.08, 25, 360.0, home), 0.0)
        for (span in listOf(160.0, 360.0, 640.0)) {
            val zoom = radarRingZoom(50.08, 100, span, home)
            val radius = 100 * 512 * 2.0.pow(zoom) / (40075.0 * cos(Math.toRadians(50.08)))
            assertTrue(radius < span / 2)
        }
    }

    @Test fun fittingARingInLandscapeKeepsSatelliteCoverage() {
        val zoom = radarRingZoom(50.08, 100, 110.0, 7.5, 740.0)
        val degrees = 740 * 360 / (512 * 2.0.pow(zoom))
        assertTrue(degrees < 36)
        val radius = 100 * 512 * 2.0.pow(zoom) / (40075.0 * cos(Math.toRadians(50.08)))
        assertTrue(radius < 55.0)
    }

    @Test fun ringStaysAtTheChosenDistanceAcrossLatitudesAndTheDateLine() {
        assertTrue(distanceRing(50.0, 14.0, 0).isEmpty())
        for ((lat, lon) in listOf(50.08 to 14.42, -43.0 to 179.99, 78.1 to -10.0)) {
            for (km in radarRingDistances.filter { it > 0 }) {
                val ring = distanceRing(lat, lon, km)
                assertEquals(ring.first(), ring.last())
                val phi = Math.toRadians(lat)
                for (p in ring) {
                    val y = Math.toRadians(p.latitude())
                    val dx = Math.toRadians(p.longitude() - lon)
                    assertTrue(abs(dx) < 0.1)
                    val arc = acos(sin(phi) * sin(y) + cos(phi) * cos(y) * cos(dx))
                    assertEquals(km.toDouble(), arc * 6371, 0.001)
                }
            }
        }
    }

    @Test fun archiveMatchesTheEndAndRejectsFutureOrFractionalRadarTimes() {
        val now = Instant.parse("2026-12-27T00:00:00Z")
        val end = now.minusSeconds(7200)
        assertEquals(end.minusSeconds(300), archivedLightning(end, now)?.start)
        assertNull(archivedLightning(end.plusNanos(1), now))
        assertNull(archivedLightning(now.minusSeconds(1), now))
        assertNull(archivedLightning(now.plusSeconds(300), now))
    }

    @Test fun crossfadeUsesTheChosenOpacityEvenAtOneHundredPercent() {
        for (target in listOf(0.20f, 0.55f, 0.80f, 1f)) {
            for (step in 0..100) {
                val top = target * (step / 100f)
                val bottom = radarCrossfadeUnderOpacity(top, target)
                assertEquals(target, top + bottom * (1f - top), 1e-5f)
            }
            assertEquals(0f, radarCrossfadeUnderOpacity(target, target), 0f)
        }
    }

    @Test fun centresRemainOnLitPixelsAndDoNotConnectAcrossRowEdges() {
        val lit = BitSet()
        // Use the full image size so this ring is small relative to the marker spacing.
        val size = cz.majkey.pocasicesko.data.LIGHTNING_SIZE
        assertTrue(lightningCentres(lit, size).isEmpty())
        val edge = listOf(size - 1, size)
        val centre = (size / 2) * size + (size / 2)
        val ring = listOf(-size - 1, -size, -size + 1, -1, 1, size - 1, size, size + 1, 2 * size + 2)
            .map { centre + it }
        val expected = edge + ring
        expected.forEach(lit::set)
        val marks = lightningCentres(lit, size)
        assertEquals(3, marks.size)
        assertTrue(marks.containsAll(edge))
        assertTrue(marks.all(lit::get))
        assertEquals(expected.size, lit.cardinality())
    }

    @Test fun largeStormIncludesTheLocationEvenIfTheCentreIsOutsideTheView() {
        val lit = BitSet().apply { set(0, 768 * 768) }
        val bounds = NativeRadarBounds(48.0, 12.0, 52.0, 16.0)
        val view = NativeRadarBounds(49.0, 12.0, 50.0, 13.0)
        val marks = lightningCentres(lit, 768)
        assertTrue(marks.size in 2..1024)
        assertEquals(0, flashProximity(lit, bounds, view, 49.5, 12.5)?.km)
        assertNull(flashProximity(lit, bounds, view, 49.5, 14.0))
        assertNull(flashProximity(lit, bounds, view, 48.99, 12.5))
        assertNull(flashProximity(lit, bounds, view, 49.5, 20.0))
        assertNull(flashProximity(lit, bounds, view, 53.0, 12.5))
        lit.clear()
        assertNull(flashProximity(lit, bounds, view, 49.5, 12.5))
    }

    @Test fun aVisibleStormWestOfThePlaceReportsItsDirection() {
        val bounds = NativeRadarBounds(48.0, 12.0, 52.0, 16.0)
        val view = NativeRadarBounds(49.0, 12.0, 51.0, 15.0)
        val lit = BitSet().apply { set(392 * 768 + 96) }
        assertEquals(6, flashProximity(lit, bounds, view, 50.0, 14.0)?.sector)
        assertNull(flashProximity(lit, bounds, view, 50.0, 15.01))
    }

    @Test fun proximityChecksBothSidesAfterAGapAndBreaksTiesToTheWest() {
        val bounds = NativeRadarBounds(49.0, 6.0, 51.0, 18.0)
        val row = 384 * 768
        val lit = BitSet().apply { set(384); set(row + 351); set(row + 416) }
        assertEquals(FlashProximity(35, 6), flashProximity(lit, bounds, bounds, 50.0, 12.0))
        lit.set(row + 400)
        assertEquals(FlashProximity(20, 2), flashProximity(lit, bounds, bounds, 50.0, 12.0))
    }

    @Test fun proximitySkipsClippedHitsAndChecksTheLastWestwardHit() {
        val bounds = NativeRadarBounds(49.0, 6.0, 51.0, 18.0)
        val view = bounds.copy(west = 11.0, east = 12.0)
        // Only columns 320 through 383 are visible.
        val lit = BitSet().apply { set(380 * 768 + 384); set(383 * 768 + 319) }
        assertNull(flashProximity(lit, bounds, view, 50.0, 12.0))
        lit.set(384 * 768 + 351)
        assertEquals(FlashProximity(35, 6), flashProximity(lit, bounds, view, 50.0, 12.0))
    }

    @Test fun separateStormsInOneCellKeepBothSymbolsOnASparseMap() {
        val lit = BitSet().apply { set(2 * 768 + 2); set(21 * 768 + 21) }
        assertEquals(listOf(2 * 768 + 2, 21 * 768 + 21), lightningCentres(lit, 768))
    }

    @Test fun zoomSeparatesNearbyBoltsAndOffscreenMarksNeverHideVisibleOnes() {
        val map = NativeRadarBounds(0.0, 0.0, 2.0, 3.6)
        val a = Point.fromLngLat(0.05, 1.0)
        val b = Point.fromLngLat(0.20, 1.0)
        val c = Point.fromLngLat(0.05, 1.3)
        val marks = listOf(a, b, c)
        assertEquals(listOf(a, c), spacedBolts(marks, map, 360f))
        assertEquals(marks, spacedBolts(marks, map.copy(east = 1.8), 360f))
        assertEquals(listOf(a), spacedBolts(listOf(Point.fromLngLat(-0.02, 1.0), a), map, 360f))
    }

    @Test fun speckleDoesNotCreateAnUnboundedGeoJsonLayer() {
        val lit = BitSet()
        for (row in 0 until 768 step 2) for (x in 0 until 768 step 2) lit.set(row * 768 + x)
        assertEquals(1024, lightningCentres(lit, 768).size)
        assertEquals(384 * 384, lit.cardinality())
    }
}
