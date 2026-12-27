package cz.majkey.pocasicesko.ui

import java.util.BitSet
import java.time.Instant
import cz.majkey.pocasicesko.data.archivedLightning
import cz.majkey.pocasicesko.data.NativeRadarBounds
import org.junit.Assert.*
import org.junit.Test

class RadarControlsTest {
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
        assertEquals(6, flashProximity(lit, bounds, view, 49.5, 14.0)?.sector)
        lit.clear()
        assertNull(flashProximity(lit, bounds, view, 49.5, 12.5))
    }

    @Test fun speckleDoesNotCreateAnUnboundedGeoJsonLayer() {
        val lit = BitSet()
        for (row in 0 until 768 step 2) for (x in 0 until 768 step 2) lit.set(row * 768 + x)
        assertEquals(1024, lightningCentres(lit, 768).size)
        assertEquals(384 * 384, lit.cardinality())
    }
}
