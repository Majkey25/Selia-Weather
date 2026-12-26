package cz.majkey.pocasicesko.ui

import java.util.BitSet
import org.junit.Assert.*
import org.junit.Test

class RadarControlsTest {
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
        assertTrue(lightningCentres(lit, 10).isEmpty())
        // Top right, bottom left of the next row, then a ring joined diagonally to a tail.
        val expected = listOf(9, 10, 44, 45, 46, 54, 56, 64, 65, 66, 77)
        expected.forEach(lit::set)
        val marks = lightningCentres(lit, 10)
        assertEquals(3, marks.size)
        assertTrue(marks.containsAll(listOf(9, 10)))
        assertTrue(marks.all(lit::get))
        assertEquals(expected.size, lit.cardinality())
    }

    @Test fun aLargeContiguousStormHasOneSymbolAcrossCellBoundaries() {
        val lit = BitSet().apply { set(0, 768 * 768) }
        val centre = lightningCentres(lit, 768).single()
        assertTrue(centre / 768 in 383..384 && centre % 768 in 383..384)
    }
}
