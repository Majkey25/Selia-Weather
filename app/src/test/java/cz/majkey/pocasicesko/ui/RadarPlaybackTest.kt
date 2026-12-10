package cz.majkey.pocasicesko.ui

import cz.majkey.pocasicesko.data.NativeRadarFrame
import cz.majkey.pocasicesko.data.NativeRadarSource
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class RadarPlaybackTest {
    private val run = Instant.parse("2026-12-10T00:00:00Z")

    @Test fun forecastWindowUsesTimestampsAndKeepsTheFullHorizonAvailable() {
        val frames = listOf(1, 2, 5, 7, 9, 25, 30, 73, 79).map(::frame)
        assertEquals(frames.take(4), radarForecastWindow(frames, RadarForecastRange.SIX_HOURS))
        assertEquals(frames.take(6), radarForecastWindow(frames, RadarForecastRange.DAY))
        assertEquals(frames.dropLast(1), radarForecastWindow(frames, RadarForecastRange.THREE_DAYS))
        assertEquals(frames, radarForecastWindow(frames, RadarForecastRange.FULL))
    }

    @Test fun playbackUsesWeatherTimeAcrossVariableIntervalsAndLoops() {
        assertEquals(6_000L, radarPlaybackMillis(frame(1), frame(2), 10))
        assertEquals(1_000L, radarPlaybackMillis(frame(1), frame(2), 60))
        assertEquals(3_000L, radarPlaybackMillis(frame(2), frame(5), 60))
        assertEquals(500L, radarPlaybackMillis(frame(2), frame(5), 360))
        assertEquals(900L, radarPlaybackMillis(frame(5), frame(1), 60))
    }

    @Test fun fasterPlaybackSelectsRealFramesAndStillVisitsTheEnd() {
        val frames = (1..6).map(::frame)
        assertEquals(1, nextRadarPlaybackIndex(frames, 0, 60))
        assertEquals(3, nextRadarPlaybackIndex(frames, 0, 360))
        assertEquals(5, nextRadarPlaybackIndex(frames, 3, 360))
        assertEquals(0, nextRadarPlaybackIndex(frames, 5, 360))
    }

    @Test fun shortForecastsPlayEveryPublishedFrameAtHigherSpeed() {
        val frames = (1..25).map(::frame)
        for (range in listOf(RadarForecastRange.SIX_HOURS, RadarForecastRange.DAY)) {
            val window = radarForecastWindow(frames, range)
            for (index in 0 until window.lastIndex) {
                assertEquals(index + 1, nextRadarPlaybackIndex(window, index, range.defaultSpeed, range))
            }
            assertEquals(0, nextRadarPlaybackIndex(window, window.lastIndex, range.defaultSpeed, range))
        }
    }

    @Test fun forecastLookaheadPrefetchesAtMostThreeDistinctFramesIncludingAcrossTheLoop() {
        val frames = (1..7).map(::frame)
        assertEquals(listOf(6, 0, 1), radarPlaybackLookahead(frames, 5, 60, RadarForecastRange.SIX_HOURS))
        assertEquals(listOf(1), radarPlaybackLookahead(frames.take(2), 0, 60, RadarForecastRange.SIX_HOURS))
    }

    private fun frame(hour: Int) = NativeRadarFrame(run.plusSeconds(hour * 3600L), run, NativeRadarSource.GDPS_HOURLY)
}
