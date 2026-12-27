package cz.majkey.pocasicesko.ui

import android.content.SharedPreferences
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import cz.majkey.pocasicesko.R
import kotlin.math.roundToInt

internal enum class RadarStart(val label: Int) {
    FORECAST(R.string.native_radar_forecast),
    OBSERVED(R.string.native_radar_observed),
    LIGHTNING(R.string.lightning),
}

internal val radarRingDistances = listOf(0, 10, 25, 50, 100)

internal data class RadarOptions(
    val opacity: Int = 80,
    val history: Boolean = true,
    val smooth: Boolean = true,
    val haptics: Boolean = true,
    val start: RadarStart = RadarStart.FORECAST,
    val ringKm: Int = 0,
) {
    fun save(prefs: SharedPreferences) = prefs.edit {
        putInt("opacity", opacity)
        putBoolean("history", history)
        putBoolean("smooth", smooth)
        putBoolean("haptics", haptics)
        putString("start", start.name)
        putInt("ringKm", ringKm)
    }

    companion object {
        fun read(prefs: SharedPreferences) = RadarOptions(
            prefs.getInt("opacity", 80).coerceIn(20, 100),
            prefs.getBoolean("history", true),
            prefs.getBoolean("smooth", true),
            prefs.getBoolean("haptics", true),
            RadarStart.entries.find { it.name == prefs.getString("start", null) } ?: RadarStart.FORECAST,
            prefs.getInt("ringKm", 0).takeIf { it in radarRingDistances } ?: 0,
        )
    }
}

// Use the system's touch feedback setting. Only direct actions can call this, never playback.
internal class RadarTouch(
    private val perform: (Int) -> Unit,
    private val time: () -> Long = SystemClock::uptimeMillis,
) {
    constructor(view: View) : this({ view.performHapticFeedback(it) })

    private var lastTick = -100L

    fun click(enabled: Boolean) {
        if (enabled) perform(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    fun seek(enabled: Boolean, edge: Boolean) {
        val now = time()
        if (!enabled || (!edge && now - lastTick < 60)) return
        lastTick = now
        if (edge) click(true) else perform(HapticFeedbackConstants.CLOCK_TICK)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RadarOptionsSheet(
    options: RadarOptions,
    onChange: (RadarOptions) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    WeatherSheet(onDismissRequest = onClose) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.radar_options), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = onClose, modifier = Modifier.testTag("radar-done")) {
                Icon(Icons.Rounded.Close, stringResource(R.string.radar_options_close))
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            val label = stringResource(R.string.radar_opacity)
            val percent = "${options.opacity}%"
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(percent, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            Slider(value = options.opacity.toFloat(), onValueChange = { onChange(options.copy(opacity = it.roundToInt())) },
                valueRange = 20f..100f, steps = 15, modifier = Modifier.testTag("radar-opacity").semantics {
                    contentDescription = label
                    stateDescription = percent
                })
            RadarSettingChoices(stringResource(R.string.radar_ring), "radar-ring", radarRingDistances,
                options.ringKm, { onChange(options.copy(ringKm = it)) }) {
                if (it == 0) stringResource(R.string.radar_ring_off) else it.toString()
            }
            RadarSettingChoices(stringResource(R.string.radar_start), "radar-start", RadarStart.entries,
                options.start, { onChange(options.copy(start = it)) }) { stringResource(it.label) }
            HorizontalDivider(Modifier.padding(top = 12.dp))
            RadarToggle(Icons.Rounded.Bolt, R.string.radar_history, options.history, "radar-history") {
                onChange(options.copy(history = it))
            }
            RadarToggle(Icons.Rounded.Movie, R.string.radar_smooth, options.smooth, "radar-smooth") {
                onChange(options.copy(smooth = it))
            }
            RadarToggle(Icons.Rounded.Vibration, R.string.radar_haptics, options.haptics, "radar-haptics") {
                onChange(options.copy(haptics = it))
            }
            HorizontalDivider()
            TextButton(onClick = onReset, modifier = Modifier.testTag("radar-reset")
                .align(Alignment.CenterHorizontally).padding(vertical = 8.dp)) {
                Icon(Icons.Rounded.RestartAlt, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.radar_reset))
            }
        }
    }
}

@Composable
private fun RadarToggle(icon: ImageVector, label: Int, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).testTag(tag)
        .toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun <T> RadarSettingChoices(
    title: String,
    tag: String,
    values: List<T>,
    selected: T,
    choose: (T) -> Unit,
    name: @Composable (T) -> String,
) {
    Text(title, Modifier.padding(top = 10.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium)
    BoxWithConstraints(Modifier.fillMaxWidth().testTag(tag)) {
        // At large font sizes each label can take its own row, without narrowing touch targets.
        if (maxWidth < 300.dp * LocalDensity.current.fontScale) {
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                values.forEach { value ->
                    FilterChip(selected = selected == value, onClick = { choose(value) },
                        label = { Text(name(value)) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        } else {
            RadarChoiceRow(values, selected, choose, Modifier.fillMaxWidth()) {
                Text(name(it), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
            }
        }
    }
}
