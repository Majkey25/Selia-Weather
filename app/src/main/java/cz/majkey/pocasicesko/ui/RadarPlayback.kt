package cz.majkey.pocasicesko.ui

import cz.majkey.pocasicesko.data.NativeRadarFrame
import cz.majkey.pocasicesko.data.NativeRadarSource
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

internal enum class RadarForecastRange(val hours: Int, val defaultSpeed: Int) {
    SIX_HOURS(6, 60),
    DAY(24, 120),
    THREE_DAYS(72, 360),
    FULL(0, 720),
    NOWCAST(1, 10),
}

internal fun radarForecastWindow(frames: List<NativeRadarFrame>, range: RadarForecastRange): List<NativeRadarFrame> {
    if (range == RadarForecastRange.FULL || range == RadarForecastRange.NOWCAST || frames.isEmpty()) return frames
    val end = frames.first().validTime.plusSeconds(range.hours * 3600L)
    return frames.takeWhile { it.validTime <= end }
}

internal fun radarFrameIndex(frames: List<NativeRadarFrame>, time: Long?, observed: Boolean): Int {
    if (time == null) return if (observed) frames.lastIndex else 0
    val index = frames.indexOfFirst { it.validTime.epochSecond >= time }
    return if (index >= 0) index else frames.lastIndex
}

// Both scrubbing and playback follow new observations at the live edge. Keeping its timestamp
// would silently pin the archive when settings, the legend or the app lifecycle pause playback.
internal fun radarSelectedTime(frames: List<NativeRadarFrame>, index: Int): Long? {
    val frame = frames[index]
    return if (frame.source.isObserved && index == frames.lastIndex) null else frame.validTime.epochSecond
}

private const val MIN_RADAR_FRAME_MILLIS = 500L

internal fun nextRadarPlaybackIndex(
    frames: List<NativeRadarFrame>,
    current: Int,
    minutesPerSecond: Int,
    forecastRange: RadarForecastRange? = null,
): Int {
    if (current == frames.lastIndex) return 0
    if (forecastRange == RadarForecastRange.SIX_HOURS || forecastRange == RadarForecastRange.DAY ||
        forecastRange == RadarForecastRange.NOWCAST) return current + 1
    // At higher speeds, keep the full slider but play selected real frames at a readable cadence.
    return (current + 1 until frames.lastIndex).firstOrNull {
        radarPlaybackMillis(frames[current], frames[it], minutesPerSecond) >= MIN_RADAR_FRAME_MILLIS
    } ?: frames.lastIndex
}

internal fun radarPlaybackMillis(from: NativeRadarFrame, to: NativeRadarFrame, minutesPerSecond: Int): Long {
    val interval = Duration.between(from.validTime, to.validTime).toMillis()
    return if (interval > 0) interval / (minutesPerSecond * 60L) else 900L
}

internal fun radarPlaybackLookahead(
    frames: List<NativeRadarFrame>,
    current: Int,
    minutesPerSecond: Int,
    forecastRange: RadarForecastRange?,
    count: Int = 3,
): List<Int> = buildList {
    var index = current
    repeat(count) {
        index = nextRadarPlaybackIndex(frames, index, minutesPerSecond, forecastRange)
        if (index == current) return@buildList
        add(index)
    }
}

/** Keeps one download per upcoming frame, including across the switch from preview to playback. */
internal class RadarFrameBuffer(
    private val scope: CoroutineScope,
    private val fetch: suspend (Int) -> Unit,
) {
    private val pending = mutableMapOf<Int, Job>()

    fun prepare(indices: List<Int>) {
        pending.keys.filterNot { it in indices }.forEach { pending.remove(it)?.cancel() }
        for (index in indices) {
            pending.getOrPut(index) {
                scope.launch {
                    try {
                        fetch(index)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        // The renderer retries if this frame is actually selected.
                    }
                }
            }
        }
    }

    fun isPending(index: Int): Boolean = pending[index]?.isCompleted == false

    suspend fun await(index: Int) { pending[index]?.join() }

    /** Favors the adjacent time, then keeps playing with a genuinely available image. */
    suspend fun nextAvailable(indices: List<Int>, ready: (Int) -> Boolean): Int? {
        val next = indices.firstOrNull() ?: return null
        if (!ready(next)) withTimeoutOrNull(1_200) { await(next) }
        while (true) {
            indices.firstOrNull(ready)?.let { return it }
            val active = indices.mapNotNull { pending[it]?.takeUnless(Job::isCompleted) }
            if (active.isEmpty()) return null
            select<Unit> { active.forEach { job -> job.onJoin {} } }
        }
    }

    fun clear() = prepare(emptyList())
}

/** Opacity of a fully shown radar image layer. */
internal const val RADAR_LAYER_OPACITY = 0.8f

/**
 * Opacity of the outgoing layer under an incoming layer at [top] opacity, so overlapping radar keeps
 * [RADAR_LAYER_OPACITY] instead of dimming halfway through a crossfade.
 */
internal fun radarCrossfadeUnderOpacity(top: Float, target: Float = RADAR_LAYER_OPACITY): Float =
    if (top >= target) 0f else ((target - top) / (1f - top)).coerceIn(0f, target)

/** Adjacent frames of one forecast product and run, close enough in time for a display-only blend. */
internal fun radarNearbyForecast(from: NativeRadarFrame, to: NativeRadarFrame): Boolean =
    !from.source.isObserved && from.source == to.source && from.run == to.run &&
        from.validTime < to.validTime && Duration.between(from.validTime, to.validTime).toHours() <= 3

/**
 * Start of a playback step whose source frame has been on screen since [shownAt]. Waiting for the next frame
 * counts toward the [holdMillis] spent on the source frame, but never skips any part of the following motion.
 */
internal fun radarPlaybackStepStart(shownAt: Long, now: Long, holdMillis: Long): Long = maxOf(shownAt, now - holdMillis)
