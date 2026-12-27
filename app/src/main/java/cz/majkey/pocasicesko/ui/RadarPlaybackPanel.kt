package cz.majkey.pocasicesko.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.NativeRadarFrame
import cz.majkey.pocasicesko.data.NativeRadarMode
import cz.majkey.pocasicesko.data.NativeRadarSource
import java.text.DecimalFormatSymbols
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val RadarControlHeight = 48.dp
private val RadarTimelineHeight = 28.dp
// The slider keeps a 48 dp touch target around a 28 dp drawing, so the end labels can sit closer to it.
private val RadarTimelineLabelOverlap = (-8).dp
// Over a drawn frame, a wait is reported only once it is long enough to notice, and then long enough to read.
private const val RADAR_SPINNER_DELAY_MILLIS = 400L
private const val RADAR_SPINNER_LINGER_MILLIS = 400L
// Covers the source frame held between two estimated steps at the faster playback speeds.
private const val RADAR_SMOOTHED_LINGER_MILLIS = 600L

/** Weather minutes per second offered for a time window. The current value is always offered. */
internal fun radarSpeedOptions(mode: NativeRadarMode, range: RadarForecastRange, current: Int): List<Int> {
    val base = if (mode == NativeRadarMode.OBSERVED) listOf(10, 30, 60) else when (range) {
        RadarForecastRange.SIX_HOURS -> listOf(10, 30, 60)
        RadarForecastRange.DAY -> listOf(10, 30, 60, 120, 180)
        RadarForecastRange.THREE_DAYS -> listOf(60, 180, 360, 720)
        RadarForecastRange.FULL -> listOf(180, 360, 720)
        RadarForecastRange.NOWCAST -> listOf(5, 10, 20)
    }
    return (base + current).distinct().sorted()
}

/**
 * Playback controls for the radar map: transport and time readout, color scale, timeline, then one line of options.
 *
 * [frames] is the selected time window and [frameIndex] its selected frame. [shownTime] is the valid time of the
 * source frame on the map. While [smoothed] is true the map shows a display-only blend that starts at that
 * frame, so the readout and the timeline keep to source times and a short marker names the blend.
 *
 * The panel waits while [loading] is set, the map is not [ready], or the map does not show the selected frame yet.
 * An empty map reports that at once; over a drawn frame only a wait of [RADAR_SPINNER_DELAY_MILLIS] does, so
 * cached frames and quick refreshes never flash the spinner. Loading keeps the panel height.
 */
@Composable
internal fun RadarPlaybackPanel(
    mode: NativeRadarMode,
    range: RadarForecastRange,
    speed: Int,
    showClouds: Boolean,
    frames: List<NativeRadarFrame>,
    frameIndex: Int,
    shownTime: Instant?,
    source: NativeRadarSource?,
    zone: ZoneId,
    playing: Boolean,
    ready: Boolean,
    loading: Boolean,
    failed: Boolean,
    onPlayPause: () -> Unit,
    onSeek: (Int) -> Unit,
    onMode: (NativeRadarMode) -> Unit,
    onRange: (RadarForecastRange) -> Unit,
    onSpeed: (Int) -> Unit,
    onRetry: () -> Unit,
    onShowKey: () -> Unit,
    modifier: Modifier = Modifier,
    smoothed: Boolean = false,
    offerNowcast: Boolean = false,
    skippedFrames: Boolean = false,
    visible: Boolean = true,
    scale: RadarScale? = null,
    lightning: (@Composable () -> Unit)? = null,
    onLatest: (() -> Unit)? = null,
    collapsed: Boolean = false,
    onCollapse: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val largeText = LocalDensity.current.fontScale >= 1.2f
    val timeFormat = remember(locale, zone, largeText) {
        // Name the zone only when it differs from the clock the user reads every day.
        val now = Instant.now()
        val remote = zone.rules.getOffset(now) != ZoneId.systemDefault().rules.getOffset(now)
        val time = if (remote) "HH:mm z" else "HH:mm"
        val date = if (largeText) "d MMM" else "EEE d MMM"
        DateTimeFormatter.ofPattern("$time · $date", locale).withZone(zone)
    }
    val forecast = mode == NativeRadarMode.FORECAST
    val availableHours = remember(forecast, frames, range, source) {
        if (forecast && range.hours > 1 && frames.size > 1 && frames.first().source == source) {
            Duration.between(frames.first().validTime, frames.last().validTime).toHours().toInt()
                .takeIf { it < range.hours }
        } else null
    }
    // The caller's loading flag drops between its load phases; the selection the map has not drawn yet does not.
    val keyLabel = stringResource(R.string.native_radar_key)
    val pending = frames.getOrNull(frameIndex)?.let { it.validTime != shownTime } == true
    // A hidden page must not keep an animation running.
    val waiting = visible && !failed && (loading || !ready || pending)
    Surface(modifier, shape = RoundedCornerShape(24.dp), color = colors.surface, shadowElevation = 4.dp,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    if (failed) FilledIconButton(onClick = onRetry, modifier = Modifier.testTag("radar-retry")) {
                        Icon(Icons.Rounded.Refresh, stringResource(R.string.radar_retry))
                    } else FilledIconButton(onClick = onPlayPause, enabled = ready && frames.size > 1,
                        modifier = Modifier.testTag("radar-play")) {
                        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            stringResource(if (playing) R.string.native_radar_pause else R.string.native_radar_play))
                    }
                    RadarSpinner(rememberSteady(waiting, if (shownTime == null) 0L else RADAR_SPINNER_DELAY_MILLIS,
                        RADAR_SPINNER_LINGER_MILLIS))
                }
                Column(Modifier.weight(1f).heightIn(min = 48.dp)
                    .clickable(onClickLabel = keyLabel, role = Role.Button, onClick = onShowKey),
                    verticalArrangement = Arrangement.Center) {
                    RadarReadout(shownTime?.let { timeFormat.format(it) } ?: stringResource(when {
                        waiting -> R.string.native_radar_loading
                        failed && frames.isEmpty() -> R.string.radar_unavailable
                        else -> R.string.native_radar_select_time
                    }), frames, zone, timeFormat)
                    if (failed) {
                        Text(stringResource(R.string.native_radar_failed), style = MaterialTheme.typography.bodySmall,
                            color = colors.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    } else {
                        RadarSourceLine(source?.let { !it.isObserved } ?: forecast, showClouds, source)
                        if (skippedFrames) Text(stringResource(R.string.native_radar_some_frames_missing),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
                if (forecast) {
                    val spoken = AnnotatedString(stringResource(R.string.native_radar_smoothed_a11y))
                    // Playback alternates source frames and estimates every step; the marker must not blink with it.
                    val marked = rememberSteady(smoothed, 0L, if (playing) RADAR_SMOOTHED_LINGER_MILLIS else 0L)
                    val markAlpha by animateFloatAsState(if (marked) 1f else 0f, label = "radar-smoothed")
                    Text("≈", style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurfaceVariant.copy(alpha = markAlpha),
                        modifier = Modifier.clearAndSetSemantics { if (marked) text = spoken })
                }
                if (onCollapse != null) {
                    IconButton(onClick = onCollapse, modifier = Modifier.testTag("radar-collapse")) {
                        Icon(if (collapsed) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                            stringResource(if (collapsed) R.string.radar_show_controls else R.string.radar_hide_controls))
                    }
                }
            }
            lightning?.invoke()
            if (scale != null) RadarScaleBar(scale, Modifier.padding(top = 4.dp, bottom = 2.dp))
            if (collapsed) return@Column
            if (frames.size > 1) {
                RadarTimeline(frames, frameIndex.coerceIn(0, frames.lastIndex), zone, timeFormat, availableHours, onSeek)
            } else if (frames.isEmpty() && (waiting || failed)) RadarTimelinePlaceholder()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End)) {
                RadarChoiceRow(listOf(NativeRadarMode.OBSERVED, NativeRadarMode.FORECAST), mode, onMode, Modifier.weight(1f)) {
                    Text(stringResource(if (it == NativeRadarMode.FORECAST) R.string.native_radar_forecast
                        else R.string.native_radar_observed), style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center, maxLines = 2)
                }
                // Keep the time actions together if a long translation needs a second row.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (forecast) {
                        val ranges = RadarForecastRange.entries.dropLast(1)
                        RadarMenu(stringResource(R.string.native_radar_window), radarRangeLabel(range), null,
                            if (offerNowcast) listOf(RadarForecastRange.NOWCAST) + ranges else ranges, range, onRange,
                            Modifier.testTag("radar-window")) {
                            stringResource(when (it) {
                                RadarForecastRange.FULL -> R.string.native_radar_full_range
                                RadarForecastRange.NOWCAST -> R.string.native_radar_chmi_nowcast_a11y
                                else -> R.string.native_radar_window_hours_a11y
                            }, it.hours)
                        }
                    }
                    if (!forecast) {
                        IconButton(onClick = { onLatest?.invoke() }, enabled = onLatest != null,
                            modifier = Modifier.testTag("radar-latest")) {
                            Icon(Icons.Rounded.SkipNext, stringResource(R.string.radar_back_latest))
                        }
                    }
                    RadarMenu(stringResource(R.string.native_radar_speed), radarSpeedLabel(speed), Icons.Rounded.Speed,
                        radarSpeedOptions(mode, range, speed), speed, onSpeed) { radarSpeedLabel(it) }
                }
            }
        }
    }
}

/**
 * [active] without its short blips: it turns on after [onDelayMillis] of continuous activity and off after
 * [offDelayMillis] of continuous inactivity.
 */
@Composable
private fun rememberSteady(active: Boolean, onDelayMillis: Long, offDelayMillis: Long): Boolean {
    var steady by remember { mutableStateOf(active && onDelayMillis == 0L) }
    LaunchedEffect(active, onDelayMillis, offDelayMillis) {
        if (steady != active) {
            delay(if (active) onDelayMillis else offDelayMillis)
            steady = active
        }
    }
    return steady
}

/** Progress ring around the transport button. It never changes the layout. */
@Composable
private fun RadarSpinner(visible: Boolean) {
    val label = stringResource(R.string.native_radar_loading)
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        CircularProgressIndicator(Modifier.size(RadarControlHeight).semantics { contentDescription = label },
            strokeWidth = 2.dp)
    }
}

/**
 * The time or status above the source line. It reserves the tallest readout of the window, so a date that wraps
 * at a larger text size cannot change the panel height from one frame to the next.
 */
@Composable
private fun RadarReadout(text: String, frames: List<NativeRadarFrame>, zone: ZoneId, timeFormat: DateTimeFormatter) {
    // Tabular digits give every time of a day the same width, so one sample per local day is enough.
    val style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum")
    val samples = remember(frames, zone, timeFormat) {
        frames.distinctBy {
            val localTime = it.validTime.atZone(zone)
            localTime.toLocalDate() to localTime.offset
        }.map { timeFormat.format(it.validTime) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f, fill = false)) {
            samples.forEach { Text(it, Modifier.alpha(0f).clearAndSetSemantics {}, style = style) }
            Text(text, Modifier.testTag("radar-frame-time"), style = style)
        }
        Icon(Icons.Rounded.Info, null,
            Modifier.padding(start = 5.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Identifies the map product and its units. */
@Composable
private fun RadarSourceLine(forecast: Boolean, showClouds: Boolean, source: NativeRadarSource?) {
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val detail = when {
        source == null -> stringResource(
            if (forecast && showClouds) R.string.native_radar_clouds else R.string.native_radar_precipitation)
        source == NativeRadarSource.GDPS_CLOUDS -> "${source.modelName} · ${stringResource(R.string.native_radar_clouds)} %"
        source == NativeRadarSource.CHMI_ALADIN_CLOUDS -> "${source.modelName} · ${stringResource(R.string.native_radar_clouds)}"
        source == NativeRadarSource.CHMI_OBSERVED -> "${source.modelName} · ${stringResource(R.string.native_radar_chmi_measured_step)}"
        source == NativeRadarSource.CHMI_NOWCAST -> "${source.modelName} · ${stringResource(R.string.native_radar_chmi_forecast_step)}"
        source.accumulationHours > 0 -> "${source.modelName} · mm / ${source.accumulationHours} h"
        else -> source.modelName
    }
    FlowRow(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (source?.isAladin != true && source != NativeRadarSource.CHMI_OBSERVED) {
            Text(stringResource(if (forecast && source != NativeRadarSource.CHMI_NOWCAST) R.string.native_radar_kind_model
                else R.string.native_radar_kind_radar),
                style = style, color = color, fontWeight = FontWeight.SemiBold)
        }
        Text(detail, style = style, color = color)
    }
}

/** Timeline that snaps to source frames. Small marks are source times; taller marks are local midnights. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RadarTimeline(
    frames: List<NativeRadarFrame>,
    frameIndex: Int,
    zone: ZoneId,
    timeFormat: DateTimeFormatter,
    availableHours: Int?,
    onSeek: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val last = frames.lastIndex
    val timelineLabel = stringResource(R.string.native_radar_select_time)
    val frameTime = timeFormat.format(frames[frameIndex].validTime)
    val midnights = remember(frames, zone) {
        BooleanArray(frames.size) { frames[it].validTime.atZone(zone).toLocalTime() == LocalTime.MIDNIGHT }
    }
    val edgeFormat = remember(frames, locale, zone) {
        val week = Duration.between(frames.first().validTime, frames.last().validTime) >= Duration.ofDays(6)
        DateTimeFormatter.ofPattern(if (week) "EEE d MMM" else "EEE HH:mm", locale).withZone(zone)
    }
    val interactions = remember { MutableInteractionSource() }
    val dragging by interactions.collectIsDraggedAsState()
    Column(verticalArrangement = Arrangement.spacedBy(RadarTimelineLabelOverlap)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Slider(
                value = frameIndex.toFloat(),
                onValueChange = { onSeek(it.roundToInt().coerceIn(0, last)) },
                valueRange = 0f..last.toFloat(),
                steps = last - 1,
                interactionSource = interactions,
                thumb = {
                    Canvas(Modifier.size(20.dp, RadarTimelineHeight)) {
                        drawCircle(colors.surface, 10.dp.toPx())
                        drawCircle(colors.primary, 9.dp.toPx())
                        drawCircle(colors.onPrimary, (if (dragging) 5 else 3).dp.toPx())
                    }
                },
                track = {
                    Canvas(Modifier.fillMaxWidth().height(RadarTimelineHeight)) {
                        val y = size.height / 2
                        val line = 4.dp.toPx()
                        drawLine(colors.outlineVariant, Offset(0f, y), Offset(size.width, y), line, StrokeCap.Round)
                        if (frameIndex > 0) drawLine(colors.primary, Offset(0f, y),
                            Offset(size.width * frameIndex / last, y), line, StrokeCap.Round)
                        // Dense windows keep only the day marks, so the ruler never turns into a solid bar.
                        val everyFrame = size.width / last >= 5.dp.toPx()
                        for (index in 0..last) {
                            val midnight = midnights[index]
                            if (!midnight && !everyFrame) continue
                            val x = size.width * index / last
                            drawLine(if (midnight) colors.primary else colors.outline, Offset(x, y + 5.dp.toPx()),
                                Offset(x, y + (if (midnight) 12.dp else 8.dp).toPx()), (if (midnight) 2.dp else 1.dp).toPx())
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("radar-timeline").semantics {
                    contentDescription = timelineLabel
                    stateDescription = frameTime
                    // Material treats zero intermediate steps as continuous and sends fractional adjustments.
                    if (last == 1) setProgress { requested ->
                        if (requested !in 0f..1f || requested == frameIndex.toFloat()) return@setProgress false
                        onSeek(1 - frameIndex)
                        true
                    }
                },
            )
            if (dragging) {
                val days = frames.first().validTime.atZone(zone).toLocalDate() != frames.last().validTime.atZone(zone).toLocalDate()
                val clock = remember(zone, locale, days) {
                    DateTimeFormatter.ofPattern(if (days) "EEE d · HH:mm" else "HH:mm", locale).withZone(zone)
                }
                var width by remember { mutableIntStateOf(0) }
                val edge = with(LocalDensity.current) { 10.dp.roundToPx() }
                val max = constraints.maxWidth
                Text(clock.format(frames[frameIndex].validTime),
                    modifier = Modifier.offset {
                        val x = edge + (max - 2 * edge) * frameIndex.toFloat() / last
                        IntOffset((x - width / 2).roundToInt().coerceIn(0, (max - width).coerceAtLeast(0)), -20.dp.roundToPx())
                    }.onSizeChanged { width = it.width }.clearAndSetSemantics {}
                        .background(colors.inverseSurface, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp),
                    textAlign = TextAlign.Center, color = colors.inverseOnSurface, style = MaterialTheme.typography.labelLarge)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(edgeFormat.format(frames.first().validTime), Modifier.weight(1f).testTag("radar-range-start"),
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            if (availableHours != null) {
                val description = stringResource(R.string.native_radar_available_hours, availableHours)
                Text(stringResource(R.string.native_radar_duration_hours, availableHours),
                    modifier = Modifier.clearAndSetSemantics { contentDescription = description },
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
            }
            Text(edgeFormat.format(frames.last().validTime), Modifier.weight(1f).testTag("radar-range-end"),
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, textAlign = TextAlign.End)
        }
    }
}

/** Holds the timeline's place while its frames load, so the panel and the map padding under it stay put. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RadarTimelinePlaceholder() {
    val color = MaterialTheme.colorScheme.outlineVariant
    Column(Modifier.clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(RadarTimelineLabelOverlap)) {
        // The same slider slots as the timeline give the same height without repeating its sizing rules.
        Slider(value = 0f, onValueChange = {}, enabled = false,
            thumb = { Spacer(Modifier.size(4.dp, RadarTimelineHeight)) },
            track = {
                Canvas(Modifier.fillMaxWidth().height(RadarTimelineHeight)) {
                    drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 4.dp.toPx(),
                        StrokeCap.Round)
                }
            })
        Text("", style = MaterialTheme.typography.labelSmall)
    }
}

/** One visible set of exclusive choices that share the given width equally. */
@Composable
internal fun <T> RadarChoiceRow(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.height(IntrinsicSize.Min).drawBehind {
        val inset = 4.dp.toPx()
        val height = size.height - 2 * inset
        drawRoundRect(colors.surfaceContainerHigh, Offset(0f, inset), Size(size.width, height), CornerRadius(height / 2))
    }.selectableGroup()) {
        options.forEach { option ->
            val chosen = option == selected
            val container by animateColorAsState(if (chosen) colors.primary else colors.primary.copy(alpha = 0f),
                label = "radar-choice-container")
            val contentColor by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurfaceVariant,
                label = "radar-choice-content")
            Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = RadarControlHeight)
                .clip(CircleShape)
                .selectable(selected = chosen, role = Role.RadioButton, onClick = { onSelect(option) })
                .padding(horizontal = 2.dp, vertical = 6.dp)
                .background(container, CircleShape)
                .padding(horizontal = 3.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center) {
                CompositionLocalProvider(LocalContentColor provides contentColor) { content(option) }
            }
        }
    }
}

/** A setting that shows its [icon] or else its current [value], and lists the full names of its [options] when opened. */
@Composable
private fun <T> RadarMenu(
    label: String,
    value: String,
    icon: ImageVector?,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    text: @Composable (T) -> String,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val spoken = modifier.semantics {
            contentDescription = label
            stateDescription = value
        }
        if (icon != null) IconButton(onClick = { expanded = true }, modifier = spoken) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        } else TextButton(onClick = { expanded = true }, contentPadding = PaddingValues(start = 8.dp, end = 2.dp), modifier = spoken) {
            Text(value)
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) { WithTextScale {
            Text(label, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            options.forEach { option ->
                DropdownMenuItem(text = { Text(text(option)) },
                    modifier = Modifier.semantics { this.selected = option == selected },
                    trailingIcon = if (option == selected) { { Icon(Icons.Rounded.Check, contentDescription = null) } } else null,
                    onClick = { expanded = false; onSelect(option) })
            }
        } }
    }
}

/** The color of each precipitation step with the amounts at its main boundaries. */
@Composable
private fun RadarScaleBar(scale: RadarScale, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.native_radar_scale_a11y)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.labelSmall
    val decimal = DecimalFormatSymbols.getInstance(LocalConfiguration.current.locales[0]).decimalSeparator
    Row(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)) {
                scale.colors.forEach { Box(Modifier.weight(1f).fillMaxHeight().background(Color(it))) }
            }
            Row(Modifier.fillMaxWidth()) {
                scale.colors.indices.forEach { step ->
                    Box(Modifier.weight(1f)) {
                        val label = scale.labels.firstOrNull { it.first == step }?.second
                        // A label is wider than its step at large text sizes and may run over the unlabelled steps after it.
                        if (label != null) Text(label.replace('.', decimal), style = style, color = color, softWrap = false,
                            modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true))
                    }
                }
            }
        }
        Text(scale.unit, style = style, color = color)
    }
}

/** A no-break space keeps "24 h" whole. */
@Composable
private fun radarRangeLabel(range: RadarForecastRange): String =
    if (range == RadarForecastRange.FULL) stringResource(R.string.native_radar_window_max)
    else stringResource(R.string.native_radar_duration_hours, range.hours).replace(' ', '\u00A0')

@Composable
private fun radarSpeedLabel(minutesPerSecond: Int): String =
    if (minutesPerSecond % 60 == 0) stringResource(R.string.native_radar_speed_hours, minutesPerSecond / 60)
    else stringResource(R.string.native_radar_speed_minutes, minutesPerSecond)
