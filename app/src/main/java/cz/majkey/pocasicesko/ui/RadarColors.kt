package cz.majkey.pocasicesko.ui

import cz.majkey.pocasicesko.data.NativeRadarSource
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.backgroundColor
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.SymbolLayer

/** Equal color steps from the weakest rain up. [labels] pairs a step with the amount at its lower bound. */
internal class RadarScale(val colors: List<Int>, val labels: List<Pair<Int, String>>, val unit: String = "mm/h")

private val LIGHT_RAIN = intArrayOf(0xFF7CC4FF.toInt(), 0xFF4BA3FF.toInt(), 0xFF2684FF.toInt(), 0xFF1A66E5.toInt())

private val CHMI_COLORS = LIGHT_RAIN.toList() + listOf(0xFF00A000, 0xFF00BC00, 0xFF34D800, 0xFF9CDC00, 0xFFE0DC00,
    0xFFFCB000, 0xFFFC8400, 0xFFFC5800, 0xFFFC0000, 0xFFA00000).map { it.toInt() }

// Amounts follow the official legends: scl-dbz-mmh.png for the radar, the map service index for ALADIN and
// GetLegendGraphic for GDPS. The radar adds a near-white step for its strongest echoes.
private val CHMI_RADAR_SCALE = RadarScale(CHMI_COLORS + 0xFFFCFCFC.toInt(), listOf(1 to "0.1", 5 to "1", 9 to "10", 13 to "100"))
private val ALADIN_SCALE = RadarScale(CHMI_COLORS, listOf(0 to "0.1", 3 to "1", 7 to "10", 10 to "30", 12 to "60"))
private val GDPS_HOURLY_SCALE = RadarScale(listOf(0xFF00008D, 0xFF0000B6, 0xFF0000DE, 0xFF001AF8, 0xFF0060FD, 0xFF00AEFD, 0xFF14E9EA,
    0xFF53FCAA, 0xFFA3FD5A, 0xFFE4EF19, 0xFFFDBA00, 0xFFFD6A00, 0xFFFA2500, 0xFFE40000, 0xFFBD0000, 0xFF940000)
    .map { gdpsRainColor(it.toInt()) }, listOf(0 to "0.1", 3 to "1", 7 to "10", 11 to "30", 14 to "60"))
private val GDPS_SIX_HOUR_SCALE = RadarScale(GDPS_HOURLY_SCALE.colors, GDPS_HOURLY_SCALE.labels, "mm")

/** The scale shown beside the map, for the products whose colors are known. The others link to the source's legend. */
internal fun radarScale(source: NativeRadarSource): RadarScale? = when (source) {
    NativeRadarSource.CHMI_OBSERVED, NativeRadarSource.CHMI_NOWCAST -> CHMI_RADAR_SCALE
    NativeRadarSource.CHMI_ALADIN -> ALADIN_SCALE
    NativeRadarSource.GDPS_HOURLY -> GDPS_HOURLY_SCALE
    NativeRadarSource.GDPS -> GDPS_SIX_HOUR_SCALE
    else -> null
}

/**
 * The sources draw light rain in near-black purple and navy, which vanishes on a dark map and looks severe on a
 * light one. Only those weakest steps change to light blues; every step stays distinct and in order.
 */
internal fun radarDisplayColor(source: NativeRadarSource, color: Int): Int = when (source) {
    NativeRadarSource.CHMI_OBSERVED, NativeRadarSource.CHMI_NOWCAST, NativeRadarSource.CHMI_ALADIN -> chmiRainColor(color)
    NativeRadarSource.GDPS, NativeRadarSource.GDPS_HOURLY -> gdpsRainColor(color)
    else -> color
}

/** The radar and model images round the same published colors differently, so compare without the lowest two bits. */
private fun chmiRainColor(color: Int): Int = when (color and 0xFFFCFCFC.toInt()) {
    0xFF380070.toInt() -> LIGHT_RAIN[0]
    0xFF3000A8.toInt() -> LIGHT_RAIN[1]
    0xFF0000FC.toInt() -> LIGHT_RAIN[2]
    0xFF006CC0.toInt() -> LIGHT_RAIN[3]
    else -> color
}

/** The GDPS ramp starts at navy, brightens to pure blue and then gains green. That stretch becomes the light blues. */
private fun gdpsRainColor(color: Int): Int {
    val red = color shr 16 and 0xFF
    val green = color shr 8 and 0xFF
    val blue = color and 0xFF
    if (color ushr 24 == 0 || red > 8 || green >= 128 || blue < 112 || green > 8 && blue < 240) return color
    // One even fade to the pure blue that follows keeps neighboring steps apart.
    val position = ((blue - 128).coerceAtLeast(0) + green) / 255f
    fun channel(shift: Int): Int {
        val start = LIGHT_RAIN[0] shr shift and 0xFF
        return start + (((0xFF0080FF.toInt() shr shift and 0xFF) - start) * position).toInt()
    }
    return (color and 0xFF000000.toInt()) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

/** The first border layer. Rain covers roads and water; borders and names stay on top to keep the map readable. */
internal fun radarAnchorLayer(layerIds: List<String>): String? = layerIds.firstOrNull { it.startsWith("boundary") }

/** The dark base map is nearly black with dim gray names. Lift the land, borders and names to a readable contrast. */
internal fun Style.brightenDarkMap() {
    layers.forEach { layer ->
        val id = layer.id
        when (layer) {
            is BackgroundLayer -> layer.setProperties(backgroundColor("#1D2830"))
            is FillLayer -> layer.setProperties(fillColor(if (id == "water") "#0F171E" else "#22303A"))
            is LineLayer -> layer.setProperties(lineColor(when {
                id.startsWith("boundary_country") -> "#B4C4CF"
                id.startsWith("boundary") -> "#6F8492"
                id == "waterway" -> "#0F171E"
                else -> "#3A4954"
            }))
            is SymbolLayer -> if (id.startsWith("place") || id == "water_name") {
                layer.setProperties(textColor("#EAF1F5"), textHaloColor("#0F171E"))
            }
        }
    }
}
