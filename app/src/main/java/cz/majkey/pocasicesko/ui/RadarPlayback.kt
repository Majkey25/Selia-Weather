package cz.majkey.pocasicesko.ui

import cz.majkey.pocasicesko.data.NativeRadarFrame
import java.time.Duration

internal enum class RadarForecastRange(val hours: Int, val defaultSpeed: Int) {
    SIX_HOURS(6, 60),
    DAY(24, 120),
    THREE_DAYS(72, 360),
    FULL(0, 720),
}

internal fun radarForecastWindow(frames: List<NativeRadarFrame>, range: RadarForecastRange): List<NativeRadarFrame> {
    if (range == RadarForecastRange.FULL || frames.isEmpty()) return frames
    val end = frames.first().validTime.plusSeconds(range.hours * 3600L)
    return frames.takeWhile { it.validTime <= end }
}

private const val MIN_RADAR_FRAME_MILLIS = 500L

internal fun nextRadarPlaybackIndex(
    frames: List<NativeRadarFrame>,
    current: Int,
    minutesPerSecond: Int,
    forecastRange: RadarForecastRange? = null,
): Int {
    if (current == frames.lastIndex) return 0
    if (forecastRange == RadarForecastRange.SIX_HOURS || forecastRange == RadarForecastRange.DAY) return current + 1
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
    forecastRange: RadarForecastRange,
): List<Int> = buildList {
    var index = current
    // At roughly one to two seconds per WMS image, three requests can sustain about two frames per second.
    repeat(3) {
        index = nextRadarPlaybackIndex(frames, index, minutesPerSecond, forecastRange)
        if (index == current) return@buildList
        add(index)
    }
}
