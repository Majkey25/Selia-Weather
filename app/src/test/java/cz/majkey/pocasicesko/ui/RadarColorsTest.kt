package cz.majkey.pocasicesko.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import cz.majkey.pocasicesko.data.NativeRadarSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarColorsTest {
    /** Legend of the ČHMÚ ALADIN map and the matching colors of the radar images, weakest first. */
    private val aladin = listOf(0xFF380071, 0xFF3000AA, 0xFF0000FF, 0xFF006DC2, 0xFF00A100, 0xFF00BE00, 0xFF34DA00,
        0xFF9DDE00, 0xFFE2DE00, 0xFFFFB100, 0xFFFF8500, 0xFFFF5800, 0xFFFF0000, 0xFFA10000).map { it.toInt() }
    private val radar = listOf(0xFF380070, 0xFF3000A8, 0xFF0000FC, 0xFF006CC0, 0xFF00A000, 0xFF00BC00, 0xFF34D800,
        0xFF9CDC00, 0xFFE0DC00, 0xFFFCB000, 0xFFFC8400, 0xFFFC5800, 0xFFFC0000, 0xFFA00000).map { it.toInt() }

    @Test
    fun everyChmiStepKeepsItsPlaceOnTheShownScale() {
        val forecast = requireNotNull(radarScale(NativeRadarSource.CHMI_ALADIN)).colors
        val observed = requireNotNull(radarScale(NativeRadarSource.CHMI_OBSERVED)).colors
        assertEquals(aladin.size, forecast.size)
        assertEquals("The radar has one more step for its strongest echoes", radar.size + 1, observed.size)
        assertEquals(0xFFFCFCFC.toInt(), observed.last())
        assertEquals("Steps must stay distinct", forecast.size, forecast.distinct().size)
        aladin.forEachIndexed { step, color ->
            assertClose(forecast[step], radarDisplayColor(NativeRadarSource.CHMI_ALADIN, color))
        }
        radar.forEachIndexed { step, color ->
            assertClose(observed[step], radarDisplayColor(NativeRadarSource.CHMI_OBSERVED, color))
            assertClose(observed[step], radarDisplayColor(NativeRadarSource.CHMI_NOWCAST, color))
        }
    }

    @Test
    fun lightRainStandsOutOnTheDarkMap() {
        val land = Color(0xFF1D2830)
        fun contrast(rain: Int): Float {
            val shown = Color(rain).copy(alpha = RADAR_LAYER_OPACITY).let { top ->
                Color(land.red + (top.red - land.red) * top.alpha, land.green + (top.green - land.green) * top.alpha,
                    land.blue + (top.blue - land.blue) * top.alpha)
            }
            return (shown.luminance() + 0.05f) / (land.luminance() + 0.05f)
        }
        aladin.take(4).forEach { source ->
            assertTrue(contrast(radarDisplayColor(NativeRadarSource.CHMI_ALADIN, source)) >= 2f)
        }
        assertTrue("The original weakest color was invisible", contrast(aladin.first()) < 1.2f)
        assertTrue(contrast(radarDisplayColor(NativeRadarSource.GDPS_HOURLY, 0xFF00008D.toInt())) >= 2f)
    }

    @Test
    fun transparencyCloudsAndStrongRainStayUnchanged() {
        assertEquals(0, radarDisplayColor(NativeRadarSource.CHMI_ALADIN, 0))
        assertEquals(0, radarDisplayColor(NativeRadarSource.GDPS_HOURLY, 0))
        val white = 0xFFFCFCFC.toInt()
        assertEquals(white, radarDisplayColor(NativeRadarSource.CHMI_OBSERVED, white))
        val navy = 0xFF00008D.toInt()
        assertEquals(navy, radarDisplayColor(NativeRadarSource.GDPS_CLOUDS, navy))
        listOf(0xFF14E9EA, 0xFFFDBA00, 0xFF940000, 0xFF000000).map { it.toInt() }.forEach {
            assertEquals(it, radarDisplayColor(NativeRadarSource.GDPS, it))
        }
    }

    @Test
    fun gdpsLightRainKeepsItsOpacityAndMovesSteadilyTowardsBlue() {
        val ramp = listOf(0x8000008D, 0x800000B6, 0x800000DE, 0x80001AF8, 0x800060FD).map { it.toInt() }
        val shown = ramp.map { radarDisplayColor(NativeRadarSource.GDPS_HOURLY, it) }
        assertTrue(shown.all { it ushr 24 == 0x80 })
        assertTrue("Neighboring steps must look different: ${shown.map(Int::toUInt)}", shown.zipWithNext().all { (weaker, stronger) ->
            (weaker shr 16 and 0xFF) - (stronger shr 16 and 0xFF) >= 15 && (weaker shr 8 and 0xFF) - (stronger shr 8 and 0xFF) >= 8
        })
    }

    @Test
    fun radarLiesBelowBordersAndNamesInBothMapStyles() {
        assertEquals("boundary_state", radarAnchorLayer(listOf("background", "water", "water_name", "highway_major_casing",
            "highway_name_other", "boundary_state", "boundary_country_z0-4", "place_city")))
        assertEquals("boundary_3", radarAnchorLayer(listOf("background", "highway_major_subtle", "boundary_3", "boundary_2", "label_city")))
        assertNull(radarAnchorLayer(listOf("background", "water")))
    }

    @Test
    fun onlyProductsWithKnownColorsShowAScale() {
        assertNotNull(radarScale(NativeRadarSource.GDPS_HOURLY))
        assertEquals("mm", radarScale(NativeRadarSource.GDPS)?.unit)
        listOf(NativeRadarSource.RAINVIEWER, NativeRadarSource.CHMI_ALADIN_CLOUDS, NativeRadarSource.GDPS_CLOUDS,
            NativeRadarSource.EUROPE, NativeRadarSource.GLOBAL).forEach { assertNull(radarScale(it)) }
    }

    /** Both ČHMÚ products publish the same color with a difference of up to three levels. */
    private fun assertClose(expected: Int, actual: Int) = listOf(24, 16, 8, 0).forEach { shift ->
        assertEquals((expected shr shift and 0xFF).toFloat(), (actual shr shift and 0xFF).toFloat(), 3f)
    }
}
