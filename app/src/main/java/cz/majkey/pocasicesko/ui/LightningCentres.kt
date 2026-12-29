package cz.majkey.pocasicesko.ui

import cz.majkey.pocasicesko.data.LIGHTNING_SIZE
import cz.majkey.pocasicesko.data.NativeRadarBounds
import cz.majkey.pocasicesko.data.radarMercatorX
import cz.majkey.pocasicesko.data.radarMercatorY
import java.util.BitSet
import kotlin.math.*

// Thin crowded areas before passing them to MapLibre. Use a real detected pixel even for a crescent or ring.
internal fun lightningCentres(lit: BitSet, size: Int): List<Int> {
    if (lit.isEmpty) return emptyList()
    val remaining = lit.clone() as BitSet
    val queue = IntArray(lit.cardinality())
    val spacing = maxOf(1, size / 32)
    val across = (size + spacing - 1) / spacing
    val occupied = BitSet(across * across)
    val centres = mutableListOf<Int>()
    // On a sparse map, separate storms can share a grid cell while still being easy to distinguish.
    val sparse = mutableListOf<Int>()
    var dense = false
    fun mark(pixel: Int) {
        val cell = pixel / size / spacing * across + pixel % size / spacing
        if (!occupied[cell]) {
            occupied.set(cell)
            centres += pixel
        }
    }
    var seed = remaining.nextSetBit(0)
    while (seed >= 0) {
        queue[0] = seed
        remaining.clear(seed)
        var head = 0
        var count = 1
        var sx = 0L
        var sy = 0L
        while (head < count) {
            val pixel = queue[head++]
            val x = pixel % size
            val y = pixel / size
            sx += x
            sy += y
            for (row in maxOf(y - 1, 0)..minOf(y + 1, size - 1)) {
                val last = row * size + minOf(size - 1, x + 1)
                var i = row * size + maxOf(0, x - 1)
                while (i <= last) {
                    if (remaining[i]) {
                        remaining.clear(i)
                        queue[count++] = i
                    }
                    i++
                }
            }
        }
        val cx = sx.toDouble() / count
        val cy = sy.toDouble() / count
        var centre = seed
        var best = Double.MAX_VALUE
        for (i in 0 until count) {
            val x = queue[i] % size - cx
            val y = queue[i] / size - cy
            val distance = x * x + y * y
            if (distance < best) {
                best = distance
                centre = queue[i]
            }
        }
        if (sparse.size >= 32 || count > spacing * spacing) dense = true
        if (!dense) sparse += centre
        mark(centre)
        // Keep widely separated parts of a large area visible when its centre is off screen.
        if (count > spacing * spacing) {
            for (i in 0 until count) {
                val p = queue[i]
                if (p % size % (spacing * 2) == spacing && p / size % (spacing * 2) == spacing) mark(p)
            }
        }
        seed = remaining.nextSetBit(seed + 1)
    }
    return if (dense) centres else sparse
}

// Scan the two closest lit columns per visible row. Distance to the centre of a
// large storm can be tens of kilometres even while the selected place is inside it.
internal data class FlashProximity(val km: Int, val sector: Int)

internal fun flashProximity(
    lit: BitSet,
    bounds: NativeRadarBounds,
    view: NativeRadarBounds,
    latitude: Double,
    longitude: Double,
): FlashProximity? {
    // The downloaded two-degree grid extends beyond the visible map and under the controls.
    // Only compare areas with a place the user can see in the same viewport.
    if (latitude !in view.south..view.north || longitude !in view.west..view.east) return null
    val size = LIGHTNING_SIZE
    val north = radarMercatorY(bounds.north)
    val dy = (north - radarMercatorY(bounds.south)) / size
    val dx = (bounds.east - bounds.west) / size
    val left = floor((view.west - bounds.west) / dx).toInt().coerceIn(0, size)
    val right = ceil((view.east - bounds.west) / dx).toInt().coerceIn(0, size)
    if (left >= right) return null
    val first = floor((north - radarMercatorY(view.north)) / dy).toInt().coerceIn(0, size)
    val last = ceil((north - radarMercatorY(view.south)) / dy).toInt().coerceIn(0, size)
    val radius = radarMercatorX(180.0) / Math.PI
    val phi = Math.toRadians(latitude)
    val split = floor((longitude - bounds.west) / dx).toInt().coerceIn(left, right - 1)
    var best = Double.POSITIVE_INFINITY
    var bearing = 0.0
    var nextRow = first
    while (nextRow < last) {
        val row = nextRow
        val offset = row * size
        val x0 = lit.previousSetBit(offset + split) - offset
        val next = lit.nextSetBit(offset + split)
        // A hit in a later row rules out all intervening rows. Still check this row's west side.
        nextRow = if (next < 0) last else maxOf(row + 1, next / size)
        val x1 = next - offset
        if (x0 !in left until right && x1 !in left until right) continue
        val lat = atan(sinh((north - dy * (row + 0.5)) / radius))
        fun checkPixel(x: Int) {
            if (x !in left until right) return
            val delta = Math.toRadians(bounds.west + (x + 0.5) * dx - longitude)
            val h = sin((lat - phi) / 2).pow(2) + cos(phi) * cos(lat) * sin(delta / 2).pow(2)
            if (h < best) {
                best = h
                bearing = atan2(sin(delta) * cos(lat), cos(phi) * sin(lat) - sin(phi) * cos(lat) * cos(delta))
            }
        }
        checkPixel(x0)
        if (x1 != x0) checkPixel(x1)
    }
    if (!best.isFinite()) return null
    val km = 12742.0 * asin(sqrt(best.coerceIn(0.0, 1.0)))
    return FlashProximity(if (km < 5) 0 else (km / 5).roundToInt() * 5,
        Math.floorMod((Math.toDegrees(bearing) / 45).roundToInt(), 8))
}
