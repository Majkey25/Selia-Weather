package cz.majkey.pocasicesko.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.CzechLocation
import cz.majkey.pocasicesko.data.TemperatureOutlookPoint
import cz.majkey.pocasicesko.data.TemperatureOutlookRange
import cz.majkey.pocasicesko.data.TemperatureSpread
import cz.majkey.pocasicesko.units.WeatherUnitFormatter
import java.io.IOException
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.json.JSONException
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemperatureOutlookSheet(
    location: CzechLocation,
    month: YearMonth,
    units: WeatherUnitFormatter,
    loadOutlook: suspend (CzechLocation, TemperatureOutlookRange, YearMonth) -> List<TemperatureOutlookPoint>,
    onDismiss: () -> Unit,
) {
    var range by rememberSaveable { mutableStateOf(TemperatureOutlookRange.FORTNIGHT) }
    val downloadRange = range.downloadRange
    val reports = remember(location, month) { mutableStateMapOf<TemperatureOutlookRange, List<TemperatureOutlookPoint>>() }
    var attempt by remember(downloadRange) { mutableIntStateOf(0) }
    var failed by remember(downloadRange, location, month, attempt) { mutableStateOf(false) }
    val report = reports[downloadRange]
    LaunchedEffect(downloadRange, location, month, attempt) {
        if (report == null) {
            val points = try {
                loadOutlook(location, downloadRange, month)
            } catch (_: IOException) {
                emptyList()
            } catch (_: JSONException) {
                emptyList()
            }
            if (points.any { it.spread != null }) reports[downloadRange] = points else failed = true
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.temperature_outlook), Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall)
            Text(location.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TemperatureOutlookRange.entries.forEach { option ->
                    val label = when (option) {
                        TemperatureOutlookRange.SEASON -> stringResource(R.string.temperature_outlook_six_months)
                        TemperatureOutlookRange.CLIMATE -> stringResource(R.string.temperature_outlook_year)
                        else -> stringResource(R.string.temperature_outlook_days, option.count)
                    }
                    FilterChip(selected = range == option, onClick = { range = option }, label = { Text(label) })
                }
            }
            when {
                failed -> {
                    Text(stringResource(R.string.temperature_outlook_unavailable),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
                }
                report == null -> Box(Modifier.fillMaxWidth().height(104.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> {
                    val visiblePeriods = remember(report, range) { report.take(range.count) }
                    TemperatureOutlookContent(visiblePeriods, range, units)
                }
            }
        }
    }
}

@Composable
private fun TemperatureOutlookContent(
    points: List<TemperatureOutlookPoint>,
    range: TemperatureOutlookRange,
    units: WeatherUnitFormatter,
) {
    val colors = MaterialTheme.colorScheme
    val fullRange = colors.primary.copy(alpha = 0.17f)
    val middleHalf = colors.primary.copy(alpha = 0.39f)
    val covered = points.count { it.spread != null }
    var showValues by rememberSaveable(range) { mutableStateOf(false) }
    val meanLabel = if (range.monthly) R.string.temperature_outlook_monthly_mean else R.string.temperature_outlook_mean
    val explanation = when (range) {
        TemperatureOutlookRange.SEASON -> R.string.temperature_outlook_season_explanation
        TemperatureOutlookRange.CLIMATE -> R.string.temperature_outlook_climate_explanation
        else -> R.string.temperature_outlook_explanation
    }
    val source = when (range) {
        TemperatureOutlookRange.FOUR_WEEKS -> R.string.temperature_outlook_ec46_source
        TemperatureOutlookRange.SEASON -> R.string.temperature_outlook_season_source
        TemperatureOutlookRange.CLIMATE -> R.string.temperature_outlook_climate_source
        else -> R.string.temperature_outlook_source
    }

    Text(stringResource(meanLabel, units.temperatureSymbol),
        Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    if (range.monthly) Text(stringResource(explanation), style = MaterialTheme.typography.bodyMedium)
    if (covered > 0) {
        TemperatureOutlookChart(points, range.monthly, units, fullRange, middleHalf)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlookLegend(colors.primary, stringResource(R.string.temperature_outlook_median))
            OutlookLegend(middleHalf, stringResource(R.string.temperature_outlook_middle))
            OutlookLegend(fullRange, stringResource(R.string.temperature_outlook_range))
        }
    }
    if (covered < range.count) {
        val coverage = if (range.monthly) R.string.temperature_outlook_month_coverage else R.string.temperature_outlook_coverage
        Text(stringResource(coverage, covered, range.count),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    if (!range.monthly) Text(stringResource(explanation), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(source), color = colors.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { showValues = !showValues }) {
        Text(stringResource(if (showValues) R.string.temperature_outlook_hide_values else R.string.temperature_outlook_show_values))
    }
    if (showValues) {
        val locale = LocalConfiguration.current.locales[0]
        val dateFormatter = remember(locale, range) {
            when (range) {
                TemperatureOutlookRange.CLIMATE -> DateTimeFormatter.ofPattern("LLLL", locale)
                TemperatureOutlookRange.SEASON -> DateTimeFormatter.ofPattern("LLLL uuuu", locale)
                else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
            }
        }
        points.forEach { point ->
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { },
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(point.date.format(dateFormatter), style = MaterialTheme.typography.titleSmall)
                val spread = point.spread
                if (spread == null) {
                    Text(stringResource(R.string.temperature_outlook_period_unavailable), style = MaterialTheme.typography.bodySmall)
                } else {
                    val valuesLabel = if (range == TemperatureOutlookRange.CLIMATE)
                        R.string.temperature_outlook_climate_values else R.string.temperature_outlook_day_values
                    Text(stringResource(valuesLabel,
                        units.preciseTemperature(spread.median), units.preciseTemperature(spread.lowerQuartile),
                        units.preciseTemperature(spread.upperQuartile), units.preciseTemperature(spread.minimum),
                        units.preciseTemperature(spread.maximum), spread.memberCount),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun OutlookLegend(color: Color, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(14.dp, 9.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun TemperatureOutlookChart(
    points: List<TemperatureOutlookPoint>,
    monthly: Boolean,
    units: WeatherUnitFormatter,
    fullRange: Color,
    middleHalf: Color,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val locale = LocalConfiguration.current.locales[0]
    val dateFormatter = remember(locale, monthly) {
        val pattern = if (monthly) "LLL" else android.text.format.DateFormat.getBestDateTimePattern(locale, "Md")
        DateTimeFormatter.ofPattern(pattern, locale)
    }
    val measurer = rememberTextMeasurer()
    val available = points.mapNotNull { it.spread }
    val minimum = available.minOf { it.minimum }
    val maximum = available.maxOf { it.maximum }
    val step = listOf(1, 2, 5, 10, 20, 50).first { it >= (maximum - minimum) / 4 }
    val low = floor(minimum / step).toInt() * step
    val high = (ceil(maximum / step).toInt() * step).coerceAtLeast(low + step)
    val ticks = (low..high step step).map { it to measurer.measure(units.temperature(it.toDouble()), style) }
    val dates = points.map { measurer.measure(it.date.format(dateFormatter), style) }
    val runs = remember(points) {
        val result = mutableListOf<List<IndexedValue<TemperatureSpread>>>()
        var current = mutableListOf<IndexedValue<TemperatureSpread>>()
        points.forEachIndexed { index, point ->
            if (point.spread != null) {
                current.add(IndexedValue(index, point.spread))
            } else if (current.isNotEmpty()) {
                result.add(current)
                current = mutableListOf()
            }
        }
        if (current.isNotEmpty()) result.add(current)
        result
    }
    Canvas(Modifier.fillMaxWidth().height(224.dp).clearAndSetSemantics { }) {
        val dateWidth = dates.maxOf { it.size.width }.toFloat()
        val left = maxOf(ticks.maxOf { it.second.size.width } + 8.dp.toPx(), dateWidth / 2)
        val right = size.width - dateWidth / 2
        val top = ticks.maxOf { it.second.size.height } / 2f + 3.dp.toPx()
        val bottom = size.height - dates.maxOf { it.size.height } - 10.dp.toPx()
        if (right <= left || bottom <= top) return@Canvas
        fun x(index: Int): Float =
            if (points.size == 1) (left + right) / 2 else left + (right - left) * index / points.lastIndex
        fun y(value: Double): Float = bottom - ((value - low) / (high - low)).toFloat() * (bottom - top)

        ticks.forEach { (value, label) ->
            val yy = y(value.toDouble())
            drawLine(if (value == 0) colors.outline else colors.outlineVariant, Offset(left, yy), Offset(right, yy))
            drawText(label, topLeft = Offset(left - 8.dp.toPx() - label.size.width, yy - label.size.height / 2f))
        }
        val maxIntervals = if (points.size > 7) 4 else 3
        val intervals = ((right - left) / (dateWidth + 8.dp.toPx())).toInt().coerceIn(1, maxIntervals)
        (0..intervals).map { (it * points.lastIndex / intervals.toFloat()).roundToInt() }.distinct().forEach { index ->
            val label = dates[index]
            drawText(label, topLeft = Offset(x(index) - label.size.width / 2f, bottom + 7.dp.toPx()))
        }

        runs.forEach { run ->
            fun path(value: (TemperatureSpread) -> Double) = Path().apply {
                run.forEachIndexed { index, point ->
                    val px = x(point.index)
                    val py = y(value(point.value))
                    if (index == 0) moveTo(px, py) else lineTo(px, py)
                }
            }
            fun band(upper: (TemperatureSpread) -> Double, lower: (TemperatureSpread) -> Double) =
                path(upper).apply {
                    run.asReversed().forEach { point -> lineTo(x(point.index), y(lower(point.value))) }
                    close()
                }
            if (run.size == 1) {
                val (index, spread) = run.single()
                val xx = x(index)
                drawLine(fullRange, Offset(xx, y(spread.minimum)), Offset(xx, y(spread.maximum)), 8.dp.toPx())
                drawLine(middleHalf, Offset(xx, y(spread.lowerQuartile)), Offset(xx, y(spread.upperQuartile)), 8.dp.toPx())
                drawCircle(colors.primary, 2.5.dp.toPx(), Offset(xx, y(spread.median)))
            } else {
                drawPath(band(TemperatureSpread::maximum, TemperatureSpread::minimum), fullRange)
                drawPath(band(TemperatureSpread::upperQuartile, TemperatureSpread::lowerQuartile), middleHalf)
                drawPath(path(TemperatureSpread::median), colors.primary, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}
