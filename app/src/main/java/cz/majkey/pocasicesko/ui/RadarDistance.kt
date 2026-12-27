package cz.majkey.pocasicesko.ui

import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.*

private const val RING = "radar-distance"
private const val CAPTION = "radar-distance-label"
private const val CASING = "radar-distance-casing"

// A MapLibre world at zoom zero spans 512 dp. Reserve space around the line for its label.
internal fun radarRingZoom(
    latitude: Double, km: Int, spanDp: Double, homeZoom: Double, longestSideDp: Double = spanDp,
): Double {
    if (km <= 0 || spanDp <= 0) return homeZoom
    val scale = cos(Math.toRadians(abs(latitude) + Math.toDegrees(km / 6371.0)))
    if (scale <= 0.0) return homeZoom
    val fit = log2((spanDp * 0.42) * 40075.0 * scale / (512.0 * km))
    // Allow a margin below the satellite service's 36-degree viewport limit.
    val minimumZoom = log2(longestSideDp * 360.0 / (512.0 * 35.0))
    return minOf(homeZoom, maxOf(0.0, fit, minimumZoom))
}

// Compute on the sphere and keep longitudes continuous across the date line.
// A circle enclosing a pole cannot be drawn as a closed path on a Mercator map.
internal fun distanceRing(lat: Double, lon: Double, km: Int): List<Point> {
    val angle = km / 6371.0
    if (km <= 0 || abs(lat) + Math.toDegrees(angle) >= 90.0) return emptyList()
    val phi = Math.toRadians(lat)
    return List(121) { i ->
        val bearing = Math.toRadians((i % 120) * 3.0)
        val y = asin((sin(phi) * cos(angle) + cos(phi) * sin(angle) * cos(bearing)).coerceIn(-1.0, 1.0))
        val x = atan2(sin(bearing) * sin(angle) * cos(phi), cos(angle) - sin(phi) * sin(y))
        Point.fromLngLat(lon + Math.toDegrees(x), Math.toDegrees(y))
    }
}

internal fun Style.updateRadarRing(lat: Double, lon: Double, km: Int) {
    if (getSource(RING) != null) {
        removeLayer(CAPTION)
        removeLayer(RING)
        removeLayer(CASING)
        removeSource(CAPTION)
        removeSource(RING)
    }
    val points = distanceRing(lat, lon, km)
    if (points.isEmpty()) return
    val anchor = getLayer("lightning-bolts")?.id ?: "selected-place"
    addSource(GeoJsonSource(RING, LineString.fromLngLats(points)))
    addLayerBelow(LineLayer(CASING, RING).withProperties(
        lineColor("#FFFFFF"), lineWidth(3.2f), lineOpacity(0.82f)), anchor)
    addLayerBelow(LineLayer(RING, RING).withProperties(
        lineColor("#233E52"), lineWidth(1.5f), lineDasharray(arrayOf(4f, 3f))), anchor)
    addSource(GeoJsonSource(CAPTION, points[15]))
    addLayerBelow(SymbolLayer(CAPTION, CAPTION).withProperties(
        textField("$km km"), textFont(arrayOf("Noto Sans Regular")), textSize(13f),
        textColor("#172737"), textHaloColor("#FFFFFF"), textHaloWidth(2f)), anchor)
}
