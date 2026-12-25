package cz.majkey.pocasicesko.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.majkey.pocasicesko.R
import cz.majkey.pocasicesko.data.HourlyWeather

internal data class MeteogramHourGeometry(
    val centerX: Float,
    val temperatureY: Float,
    val precipitationHeight: Float,
    val precipitationAlpha: Float,
)

internal data class HourlyMeteogramGeometry(
    val hours: List<MeteogramHourGeometry>,
)

internal enum class HourlyView { OVERVIEW, PRECIPITATION, WIND }

internal data class HourlyChart(
    val points: List<MeteogramHourGeometry>,
    val wind: List<Pair<Float, Float?>>,
)

internal fun hourlyChart(rows: List<ForecastHourRow>): HourlyChart {
    val peak = rows.maxOf { maxOf(it.hour.windSpeed, it.precipitationHour?.windGusts ?: 0.0) }.coerceAtLeast(1.0)
    val points = calculateHourlyMeteogram(rows.map { it.hour }, rows.size.toFloat(), 1f, 1f,
        rows.map { it.precipitationHour }).hours
    return HourlyChart(points, rows.map {
        (it.hour.windSpeed / peak).toFloat() to it.precipitationHour?.windGusts?.let { gust -> (gust / peak).toFloat() }
    })
}

@Composable
internal fun HourlyViewSelector(selected: HourlyView, onSelect: (HourlyView) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        HourlyView.entries.forEach { view ->
            val (icon, label) = when (view) {
                HourlyView.OVERVIEW -> Icons.AutoMirrored.Rounded.ShowChart to R.string.hourly_overview
                HourlyView.PRECIPITATION -> Icons.Rounded.WaterDrop to R.string.precipitation
                HourlyView.WIND -> Icons.Rounded.Air to R.string.wind
            }
            val active = view == selected
            val color = if (active) colors.primary else colors.onSurfaceVariant
            Column(Modifier.selectable(active, role = Role.Tab) { onSelect(view) },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.heightIn(min = 46.dp).padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, Modifier.size(17.dp), tint = color)
                    Text(stringResource(label), color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.size(32.dp, 2.dp).background(if (active) color else Color.Transparent))
            }
        }
    }
}

@Composable
internal fun WindKey() {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)) {
        listOf(R.string.wind, R.string.wind_gusts).forEachIndexed { index, label ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val colors = MaterialTheme.colorScheme
                Spacer(if (index == 0) Modifier.size(9.dp, 10.dp).background(colors.onSurface)
                    else Modifier.size(9.dp, 15.dp).border(2.dp, colors.primary))
                Text(stringResource(label), fontSize = 12.sp)
            }
        }
    }
}

// Adjacent columns meet halfway between hours. Every column uses the same full-day scales.
@Composable
internal fun HourlyMeteogram(chart: HourlyChart, index: Int, view: HourlyView, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier) {
        val point = chart.points[index]
        val baseline = size.height * 0.96f
        val center = size.width / 2f
        drawLine(colors.outlineVariant, Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
        fun bar(x: Float, width: Float, fraction: Float, color: Color, outline: Boolean = false) {
            if (fraction <= 0f) return
            val height = (size.height * fraction).coerceAtLeast(2.dp.toPx())
            val style = if (outline) Stroke(1.75.dp.toPx()) else androidx.compose.ui.graphics.drawscope.Fill
            drawRoundRect(color, Offset(x - width / 2, baseline - height), Size(width, height),
                CornerRadius(2.dp.toPx()), style = style)
        }
        if (view == HourlyView.WIND) {
            val (speed, gust) = chart.wind[index]
            bar(center - 7.dp.toPx(), 11.dp.toPx(), speed * 0.88f, colors.onSurface)
            gust?.let { bar(center + 7.dp.toPx(), 11.dp.toPx(), it * 0.88f, colors.primary, outline = true) }
            return@Canvas
        }
        if (view == HourlyView.PRECIPITATION) {
            bar(center, size.width * 0.46f, point.precipitationHeight * 3f, colors.secondary)
            return@Canvas
        }
        bar(center, size.width * 0.38f, point.precipitationHeight, colors.secondary.copy(alpha = point.precipitationAlpha))
        val y = size.height * point.temperatureY
        val here = Offset(center, y)
        val stroke = 2.dp.toPx()
        chart.points.getOrNull(index - 1)?.let {
            drawLine(colors.primary, Offset(0f, (y + size.height * it.temperatureY) / 2), here, stroke)
        }
        chart.points.getOrNull(index + 1)?.let {
            drawLine(colors.primary, here, Offset(size.width, (y + size.height * it.temperatureY) / 2), stroke)
        }
        drawCircle(colors.primary, 3.dp.toPx(), here)
    }
}


internal fun calculateHourlyMeteogram(
    hours: List<HourlyWeather>,
    width: Float,
    height: Float,
    columnWidth: Float,
    precipitationHours: List<HourlyWeather?> = hours,
): HourlyMeteogramGeometry {
    require(width.isFinite() && width > 0f)
    require(height.isFinite() && height > 0f)
    require(columnWidth.isFinite() && columnWidth > 0f)
    require(precipitationHours.size == hours.size)
    if (hours.isEmpty()) return HourlyMeteogramGeometry(emptyList())
    require(hours.all { it.temperature.isFinite() })
    require(precipitationHours.all {
        it == null || it.precipitation.isFinite() && it.precipitation >= 0.0 &&
            (it.precipitationProbability == null || it.precipitationProbability in 0..100)
    })

    val minimumTemperature = hours.minOf(HourlyWeather::temperature)
    val temperatureRange = (hours.maxOf(HourlyWeather::temperature) - minimumTemperature).coerceAtLeast(1.0)
    val maximumPrecipitation = (precipitationHours.mapNotNull { it?.precipitation }.maxOrNull() ?: 0.0).coerceAtLeast(0.1)
    return HourlyMeteogramGeometry(
        hours.mapIndexed { index, hour ->
            val precipitation = precipitationHours[index]
            MeteogramHourGeometry(
                centerX = columnWidth * index + columnWidth / 2f,
                temperatureY = height * (
                    0.54f -
                        ((hour.temperature - minimumTemperature) / temperatureRange).toFloat() * 0.42f
                    ),
                precipitationHeight = height * 0.30f *
                    ((precipitation?.precipitation ?: 0.0) / maximumPrecipitation).toFloat().coerceIn(0f, 1f),
                precipitationAlpha = precipitation?.precipitationProbability?.let {
                    (0.30f + it / 100f * 0.70f).coerceIn(0.30f, 1f)
                } ?: 0.65f,
            )
        },
    )
}

internal fun hourlyAccessibilityDescription(
    time: String,
    condition: String,
    temperature: String,
    precipitationLabel: String,
    windLabel: String,
): String = "$time, $condition, $temperature, $precipitationLabel, $windLabel"

internal fun windArrowRotation(degrees: Int): Float =
    ((Math.floorMod(degrees, 360) + 180) % 360).toFloat()
