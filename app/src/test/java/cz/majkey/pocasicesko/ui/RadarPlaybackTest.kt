package cz.majkey.pocasicesko.ui

import cz.majkey.pocasicesko.data.NativeRadarFrame
import cz.majkey.pocasicesko.data.NativeRadarSource
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarPlaybackTest {
    private val run = Instant.parse("2026-12-10T00:00:00Z")

    @Test fun shorterTimelinePreservesTheClosestAvailableEndInsteadOfRestarting() {
        val frames = listOf(1, 7, 13).map(::frame)
        assertEquals(2, radarFrameIndex(frames, frame(70).validTime.epochSecond, false))
        assertEquals(1, radarFrameIndex(frames, frame(5).validTime.epochSecond, false))
        assertEquals(0, radarFrameIndex(frames, null, false))
        assertEquals(2, radarFrameIndex(frames, null, true))
    }

    @Test fun pausingAtTheLiveEdgeKeepsFollowingNewObservationsOnly() {
        val observations = (0L..2L).map {
            NativeRadarFrame(run.plusSeconds(it * 300L), null, NativeRadarSource.CHMI_OBSERVED)
        }
        val selection = radarSelectedTime(observations, observations.lastIndex)
        assertEquals(null, selection)
        val updated = observations + NativeRadarFrame(run.plusSeconds(900L), null, NativeRadarSource.CHMI_OBSERVED)
        assertEquals(updated.lastIndex, radarFrameIndex(updated, selection, true))
        assertEquals(observations[1].validTime.epochSecond, radarSelectedTime(observations, 1))
        val forecast = listOf(frame(1), frame(2))
        assertEquals(forecast.last().validTime.epochSecond, radarSelectedTime(forecast, 1))
    }

    @Test fun sharePreviewDownloadsWithPlaybackAndCancelFramesLeftBehind() = runBlocking {
        val requested = mutableListOf<Int>()
        val cancelled = mutableListOf<Int>()
        val downloaded = CompletableDeferred<Unit>()
        val buffer = RadarFrameBuffer(this) { index ->
            requested += index
            try {
                downloaded.await()
            } finally {
                if (!downloaded.isCompleted) cancelled += index
            }
        }
        try {
            buffer.prepare(listOf(1, 2, 3))
            yield()
            buffer.prepare(listOf(1, 2, 3))
            yield()
            assertEquals(listOf(1, 2, 3), requested)
            assertTrue(buffer.isPending(2))
            buffer.prepare(listOf(2, 3, 4))
            yield()
            assertEquals(listOf(1), cancelled)
            assertEquals(listOf(1, 2, 3, 4), requested)
            downloaded.complete(Unit)
            buffer.await(2)
            assertFalse(buffer.isPending(2))
        } finally {
            buffer.clear()
        }
    }

    @Test fun cancellingPrefetchDoesNotCancelTheSelectedFrameLoad() = runBlocking {
        val buffer = RadarFrameBuffer(this) { awaitCancellation() }
        buffer.prepare(listOf(1))
        val seek = async(start = CoroutineStart.UNDISPATCHED) {
            buffer.await(1)
            true
        }
        buffer.clear()
        assertTrue(seek.await())
    }

    @Test fun missingHourlyFrameCanYieldToTheNextDownloadedImageAndRecoverOnTheNextLoop() = runBlocking {
        val downloaded = mutableSetOf<Int>()
        var firstAvailable = false
        val buffer = RadarFrameBuffer(this) { index ->
            if (index != 1 || firstAvailable) downloaded += index
            else throw java.io.IOException("Test frame unavailable")
        }
        buffer.prepare(listOf(1, 2, 3))
        assertEquals(2, buffer.nextAvailable(listOf(1, 2, 3), downloaded::contains))
        buffer.clear()
        firstAvailable = true
        buffer.prepare(listOf(1, 2, 3))
        assertEquals(1, buffer.nextAvailable(listOf(1, 2, 3), downloaded::contains))
    }

    @Test fun completeForecastOutageDoesNotReplayTheCurrentImageAtAFalseTime() = runBlocking {
        val buffer = RadarFrameBuffer(this) { throw java.io.IOException("Test frame unavailable") }
        buffer.prepare(listOf(1, 2))
        assertEquals(null, buffer.nextAvailable(listOf(1, 2)) { false })
    }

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

    @Test fun blendsJoinOnlyNearbyForwardFramesOfOneForecastRun() {
        assertTrue(radarNearbyForecast(frame(1), frame(2)))
        assertTrue(radarNearbyForecast(frame(1), frame(4)))
        assertFalse(radarNearbyForecast(frame(1), frame(5)))
        assertFalse(radarNearbyForecast(frame(2), frame(1)))
        assertFalse(radarNearbyForecast(frame(1), frame(1)))
        assertFalse(radarNearbyForecast(frame(7), frame(8).copy(run = run.plusSeconds(6 * 3600L))))
        assertFalse(radarNearbyForecast(frame(1), NativeRadarFrame(frame(2).validTime, run, NativeRadarSource.GDPS_CLOUDS)))
        val observed = NativeRadarFrame(run, null, NativeRadarSource.RAINVIEWER, path = "/v2/radar/a")
        assertFalse(radarNearbyForecast(observed, observed.copy(validTime = run.plusSeconds(600), path = "/v2/radar/b")))
    }

    @Test fun waitingForAFrameShortensItsHoldButNeverSkipsMotion() {
        assertEquals(1_000L, radarPlaybackStepStart(shownAt = 1_000L, now = 1_000L, holdMillis = 200L))
        assertEquals(1_000L, radarPlaybackStepStart(shownAt = 1_000L, now = 1_150L, holdMillis = 200L))
        assertEquals(4_800L, radarPlaybackStepStart(shownAt = 1_000L, now = 5_000L, holdMillis = 200L))
    }

    @Test fun crossfadeKeepsOverlappingRadarAtFullOpacity() {
        assertEquals(RADAR_LAYER_OPACITY, radarCrossfadeUnderOpacity(0f), 1e-6f)
        assertEquals(0f, radarCrossfadeUnderOpacity(RADAR_LAYER_OPACITY), 1e-6f)
        for (step in 0..72) {
            val top = step / 100f
            val composite = top + radarCrossfadeUnderOpacity(top) * (1f - top)
            assertEquals(RADAR_LAYER_OPACITY, composite, 1e-5f)
        }
    }

    private fun frame(hour: Int) = NativeRadarFrame(run.plusSeconds(hour * 3600L), run, NativeRadarSource.GDPS_HOURLY)
}
