package cz.majkey.pocasicesko.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.WaterDrop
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
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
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
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.NativeRadarFrame
import cz.majkey.pocasicesko.data.NativeRadarMode
import cz.majkey.pocasicesko.data.NativeRadarSource
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val RadarControlHeight = 48.dp
private val RadarTimelineHeight = 28.dp
// The slider keeps a 48 dp touch target around a 28 dp drawing, so the end labels can sit closer to it.
private val RadarTimelineLabelOverlap = (-8).dp

/** Weather minutes per second offered for a time window. The current value is always offered. */
internal fun radarSpeedOptions(mode: NativeRadarMode, range: RadarForecastRange, current: Int): List<Int> {
    val base = if (mode == NativeRadarMode.OBSERVED) listOf(10, 30, 60) else when (range) {
        RadarForecastRange.SIX_HOURS -> listOf(10, 30, 60)
        RadarForecastRange.DAY -> listOf(10, 30, 60, 120, 180)
        RadarForecastRange.THREE_DAYS -> listOf(60, 180, 360, 720)
        RadarForecastRange.FULL -> listOf(180, 360, 720)
    }
    return (base + current).distinct().sorted()
}

/**
 * Playback controls for the radar map: transport and time readout, timeline, then one flowing group of options.
 *
 * [frames] is the selected time window and [frameIndex] its selected frame. [shownTime] is the valid time of the
 * source frame on the map. While [smoothed] is true the map shows a display-only blend that starts at that
 * frame, so the readout and the timeline keep to source times and a short marker names the blend.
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
    onClouds: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onShowKey: () -> Unit,
    modifier: Modifier = Modifier,
    smoothed: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val timeFormat = remember(locale, zone) {
        // Name the zone only when it differs from the clock the user reads every day.
        val now = Instant.now()
        val remote = zone.rules.getOffset(now) != ZoneId.systemDefault().rules.getOffset(now)
        DateTimeFormatter.ofPattern(if (remote) "EEE d MMM · HH:mm z" else "EEE d MMM · HH:mm", locale).withZone(zone)
    }
    val forecast = mode == NativeRadarMode.FORECAST
    val busy = !failed && (loading || !ready)
    Surface(modifier, shape = RoundedCornerShape(24.dp), color = colors.surface,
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
                    if (busy) {
                        val loadingLabel = stringResource(R.string.native_radar_loading)
                        CircularProgressIndicator(Modifier.size(RadarControlHeight)
                            .semantics { contentDescription = loadingLabel }, strokeWidth = 2.dp)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(shownTime?.let { timeFormat.format(it) } ?: stringResource(
                        if (busy) R.string.native_radar_loading else R.string.native_radar_select_time),
                        modifier = Modifier.testTag("radar-frame-time"),
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (failed) {
                        Text(stringResource(R.string.native_radar_failed), style = MaterialTheme.typography.bodySmall,
                            color = colors.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    } else RadarSourceLine(forecast, showClouds, source)
                }
                if (forecast) {
                    val spoken = AnnotatedString(stringResource(R.string.native_radar_smoothed_a11y))
                    Text("≈", style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurfaceVariant.copy(alpha = if (smoothed) 1f else 0f),
                        modifier = Modifier.clearAndSetSemantics { if (smoothed) text = spoken })
                }
                IconButton(onClick = onShowKey) { Icon(Icons.Rounded.Info, stringResource(R.string.native_radar_key)) }
            }
            if (frames.size > 1) RadarTimeline(frames, frameIndex.coerceIn(0, frames.lastIndex), zone, timeFormat, onSeek)
            // Forecast-only choices come first, so the mode and speed line stays put when the mode changes.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (forecast) {
                    RadarChoiceRow(RadarForecastRange.entries, range, onRange, Modifier.weight(1f), fill = true,
                        description = {
                            if (it == RadarForecastRange.FULL) stringResource(R.string.native_radar_full_range)
                            else stringResource(R.string.native_radar_window_hours_a11y, it.hours)
                        }) {
                        // A no-break space keeps "24 h" whole, so a tight line wraps the controls, not the label.
                        RadarChoiceLabel(if (it == RadarForecastRange.FULL) stringResource(R.string.native_radar_window_max)
                            else stringResource(R.string.native_radar_duration_hours, it.hours).replace(' ', '\u00A0'))
                    }
                    RadarChoiceRow(listOf(false, true), showClouds, onClouds, description = {
                        stringResource(if (it) R.string.native_radar_clouds else R.string.native_radar_precipitation)
                    }) {
                        Icon(if (it) Icons.Rounded.Cloud else Icons.Rounded.WaterDrop, contentDescription = null,
                            modifier = Modifier.padding(horizontal = 4.dp).size(20.dp))
                    }
                }
                RadarChoiceRow(listOf(NativeRadarMode.OBSERVED, NativeRadarMode.FORECAST), mode, onMode,
                    Modifier.weight(1f), fill = true) {
                    RadarChoiceLabel(stringResource(if (it == NativeRadarMode.FORECAST) R.string.native_radar_forecast
                        else R.string.native_radar_observed))
                }
                RadarSpeedMenu(mode, range, speed, onSpeed)
            }
        }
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
        source.accumulationHours > 0 -> "${source.modelName} · mm / ${source.accumulationHours} h"
        else -> source.modelName
    }
    FlowRow(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(if (forecast) R.string.native_radar_kind_model else R.string.native_radar_kind_radar),
            style = style, color = color, fontWeight = FontWeight.SemiBold)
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
    Column(verticalArrangement = Arrangement.spacedBy(RadarTimelineLabelOverlap)) {
        Slider(
            value = frameIndex.toFloat(),
            onValueChange = { onSeek(it.roundToInt().coerceIn(0, last)) },
            valueRange = 0f..last.toFloat(),
            steps = last - 1,
            interactionSource = interactions,
            thumb = { SliderDefaults.Thumb(interactions, thumbSize = DpSize(4.dp, RadarTimelineHeight)) },
            track = {
                Canvas(Modifier.fillMaxWidth().height(RadarTimelineHeight)) {
                    val y = size.height / 2
                    val line = 4.dp.toPx()
                    drawLine(colors.outline, Offset(0f, y), Offset(size.width, y), line, StrokeCap.Round)
                    if (frameIndex > 0) drawLine(colors.primary, Offset(0f, y),
                        Offset(size.width * frameIndex / last, y), line, StrokeCap.Round)
                    // Dense windows keep only the day marks, so the ruler never turns into a solid bar.
                    val everyFrame = size.width / last >= 5.dp.toPx()
                    for (index in 0..last) {
                        val midnight = midnights[index]
                        if (!midnight && !everyFrame) continue
                        val x = size.width * index / last
                        drawLine(colors.onSurfaceVariant, Offset(x, y + 5.dp.toPx()),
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(edgeFormat.format(frames.first().validTime), Modifier.weight(1f).testTag("radar-range-start"),
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Text(edgeFormat.format(frames.last().validTime), Modifier.weight(1f).testTag("radar-range-end"),
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, textAlign = TextAlign.End)
        }
    }
}

/** One visible set of exclusive choices. [fill] shares the given width equally between the options. */
@Composable
private fun <T> RadarChoiceRow(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    description: (@Composable (T) -> String)? = null,
    content: @Composable (T) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.height(IntrinsicSize.Min).drawBehind {
        val inset = 4.dp.toPx()
        val height = size.height - 2 * inset
        drawRoundRect(colors.outlineVariant, Offset(0f, inset), Size(size.width, height), CornerRadius(height / 2))
    }.selectableGroup()) {
        options.forEach { option ->
            val chosen = option == selected
            val spoken = description?.invoke(option)
            val container by animateColorAsState(if (chosen) colors.primary else colors.primary.copy(alpha = 0f),
                label = "radar-choice-container")
            val contentColor by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface,
                label = "radar-choice-content")
            Box((if (fill) Modifier.weight(1f) else Modifier).fillMaxHeight().heightIn(min = RadarControlHeight)
                .clip(CircleShape)
                .selectable(selected = chosen, role = Role.RadioButton, onClick = { onSelect(option) })
                .then(if (spoken == null) Modifier else Modifier.semantics { contentDescription = spoken })
                .padding(horizontal = 2.dp, vertical = 6.dp)
                .background(container, CircleShape)
                .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center) {
                CompositionLocalProvider(LocalContentColor provides contentColor) { content(option) }
            }
        }
    }
}

@Composable
private fun RadarChoiceLabel(label: String) {
    Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2)
}

@Composable
private fun RadarSpeedMenu(mode: NativeRadarMode, range: RadarForecastRange, speed: Int, onSpeed: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val label = stringResource(R.string.native_radar_speed)
    val value = radarSpeedLabel(speed)
    Box {
        TextButton(onClick = { expanded = true }, contentPadding = PaddingValues(start = 8.dp, end = 2.dp),
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = value
            }) {
            Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(value)
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Text(label, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            radarSpeedOptions(mode, range, speed).forEach { option ->
                DropdownMenuItem(text = { Text(radarSpeedLabel(option)) },
                    modifier = Modifier.semantics { selected = option == speed },
                    trailingIcon = if (option == speed) { { Icon(Icons.Rounded.Check, contentDescription = null) } } else null,
                    onClick = { expanded = false; onSpeed(option) })
            }
        }
    }
}

@Composable
private fun radarSpeedLabel(minutesPerSecond: Int): String =
    if (minutesPerSecond % 60 == 0) stringResource(R.string.native_radar_speed_hours, minutesPerSecond / 60)
    else stringResource(R.string.native_radar_speed_minutes, minutesPerSecond)
