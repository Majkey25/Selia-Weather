package cz.majkey.pocasicesko.ui

import cz.majkey.pocasicesko.astro.MoonCalculator
import java.time.ZonedDateTime
import kotlin.math.IEEErem
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.shredzone.commons.suncalc.SunPosition

class MoonPhaseCanvasTest {
    @Test
    fun litSideFacesTheSun() {
        val phases = mutableSetOf<Boolean>()
        for (time in listOf("2026-12-16T17:00:00Z", "2026-12-28T06:00:00Z", "2026-06-20T20:00:00Z", "2026-07-08T02:00:00Z")) {
            for ((latitude, longitude) in listOf(50.0755 to 14.4378, -33.8688 to 151.2093)) {
                val at = ZonedDateTime.parse(time)
                val moon = MoonCalculator.calculate(at, latitude, longitude)
                val sun = SunPosition.compute().on(at).at(latitude, longitude).execute()
                val sunAltitude = Math.toRadians(sun.altitude)
                val moonAltitude = Math.toRadians(moon.altitudeDegrees)
                val azimuth = Math.toRadians(sun.azimuth - moon.azimuthDegrees)
                // Direction from the Moon to the Sun, clockwise from the top of the disk.
                val expected = Math.toDegrees(atan2(sin(azimuth) * cos(sunAltitude),
                    cos(moonAltitude) * sin(sunAltitude) - sin(moonAltitude) * cos(sunAltitude) * cos(azimuth)))
                val drawn = (if (moon.waxing) 90 else 270) + moonRotationDegrees(moon.brightLimbAngleDegrees, moon.waxing)
                assertEquals("$time $latitude", 0.0, (drawn - expected).IEEErem(360.0), 3.0)
                phases += moon.waxing
            }
        }
        assertTrue(phases.containsAll(listOf(true, false)))
    }

    @Test
    fun terminatorMovesFromNewThroughQuarterToFull() {
        assertEquals(40f, moonTerminatorX(0.0, waxing = true, radius = 40f), 0f)
        assertEquals(0f, moonTerminatorX(0.5, waxing = true, radius = 40f), 0f)
        assertEquals(-40f, moonTerminatorX(1.0, waxing = true, radius = 40f), 0f)
    }

    @Test
    fun waningTerminatorMirrorsWaxingAndClampsFraction() {
        assertEquals(40f, moonTerminatorX(1.0, waxing = false, radius = 40f), 0f)
        assertEquals(0f, moonTerminatorX(0.5, waxing = false, radius = 40f), 0f)
        assertEquals(-40f, moonTerminatorX(-1.0, waxing = false, radius = 40f), 0f)
    }
}
