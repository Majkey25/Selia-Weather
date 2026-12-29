package cz.majkey.pocasicesko.ui

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A fresh identity per fetch, even at the same URL. Treat the bytes and their decoded pixels as immutable. */
internal class RadarImage<T> private constructor(val value: T, val id: Id) {
    constructor(value: T) : this(value, Id())
    class Id

    /** Only for deterministic decoding and scaling of this image. The result retains no reference to [value]. */
    fun <R> withPixels(pixels: R) = RadarImage(pixels, id)
}

/** Row-major, non-premultiplied ARGB pixels in `Bitmap.getPixels` order. */
internal class RadarRaster(val width: Int, val height: Int, val pixels: IntArray) {
    init { require(width > 0 && height > 0 && pixels.size == width * height) { "Invalid radar raster." } }
}

/**
 * Full from->to displacement in pixels, one vector per [block]-pixel square of the first raster.
 * A feature at `p` in the first raster is found at `p + v` in the second.
 */
internal class RadarMotionField(val block: Int, val columns: Int, val rows: Int, val dx: FloatArray, val dy: FloatArray) {
    init { require(block > 0 && columns > 0 && rows > 0 && dx.size == columns * rows && dy.size == dx.size) }

    /** Bilinear vector at pixel ([x], [y]), clamped to the edge blocks, written to [out] as dx, dy. */
    fun sample(x: Float, y: Float, out: FloatArray) {
        val gx = ((x + 0.5f) / block - 0.5f).coerceIn(0f, (columns - 1).toFloat())
        val gy = ((y + 0.5f) / block - 0.5f).coerceIn(0f, (rows - 1).toFloat())
        val x0 = gx.toInt(); val y0 = gy.toInt()
        val x1 = min(x0 + 1, columns - 1); val y1 = min(y0 + 1, rows - 1)
        val fx = gx - x0; val fy = gy - y0
        fun at(values: FloatArray) = lerp(lerp(values[y0 * columns + x0], values[y0 * columns + x1], fx),
            lerp(values[y1 * columns + x0], values[y1 * columns + x1], fx), fy)
        out[0] = at(dx); out[1] = at(dy)
    }
}

/**
 * Display-only blend between two real rasters of the same product, run and area.
 *
 * Motion compensation is used only when a coarse, median-smoothed displacement field aligns the rasters clearly
 * better than no displacement. Otherwise rendering is a plain crossfade. Progress 0 and 1 return the source
 * rasters unchanged; every other output is an estimate and must not be presented as source data.
 */
internal class RadarInterpolation private constructor(
    private val from: RadarRaster,
    private val to: RadarRaster,
    val motion: RadarMotionField?,
    val usesBlood: Boolean = false,
) {
    val width get() = from.width
    val height get() = from.height
    val usesMotion get() = motion != null

    fun render(progress: Float, out: IntArray, outputWidth: Int = width, outputHeight: Int = height) {
        require(outputWidth in 1..width && outputHeight in 1..height &&
            out.size == outputWidth * outputHeight) { "Invalid radar output." }
        val t = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
        val fullSize = outputWidth == width && outputHeight == height
        if (fullSize && t == 0f) { from.pixels.copyInto(out); return }
        if (fullSize && t == 1f) { to.pixels.copyInto(out); return }
        val field = motion?.takeIf { t > 0f && t < 1f }
        if (usesBlood && field != null && RadarBlood.compute(
                from.pixels, to.pixels, field.dx, field.dy, out, width, height, outputWidth, outputHeight, t,
            ) == 1
        ) return
        val sum = Accumulator(width, height)
        if (field == null && fullSize) {
            for (i in out.indices) {
                sum.reset(); sum.pixel(from.pixels[i], 1f - t); sum.pixel(to.pixels[i], t)
                out[i] = sum.color()
            }
            return
        }
        // Find, per block, the first-raster point that reaches it at progress t; two fixed-point steps settle the
        // smooth field, and pixels interpolate between the solved block vectors.
        val vector = FloatArray(2)
        val solved = field?.let {
            val solvedX = FloatArray(it.dx.size)
            val solvedY = FloatArray(it.dy.size)
            for (i in solvedX.indices) {
                val x = (i % it.columns + 0.5f) * it.block - 0.5f
                val y = (i / it.columns + 0.5f) * it.block - 0.5f
                it.sample(x, y, vector)
                repeat(2) { field.sample(x - t * vector[0], y - t * vector[1], vector) }
                solvedX[i] = vector[0]; solvedY[i] = vector[1]
            }
            RadarMotionField(it.block, it.columns, it.rows, solvedX, solvedY)
        }
        val scaleX = width.toFloat() / outputWidth
        val scaleY = height.toFloat() / outputHeight
        for (row in 0 until outputHeight) {
            val y = (row + 0.5f) * scaleY - 0.5f
            for (column in 0 until outputWidth) {
                val x = (column + 0.5f) * scaleX - 0.5f
                solved?.sample(x, y, vector)
                sum.reset()
                sum.add(from.pixels, x - t * vector[0], y - t * vector[1], 1f - t)
                sum.add(to.pixels, x + (1f - t) * vector[0], y + (1f - t) * vector[1], t)
                out[row * outputWidth + column] = sum.color()
            }
        }
    }

    /** Premultiplied weighted sum of non-premultiplied ARGB pixels; outside the raster is transparent. */
    private class Accumulator(private val width: Int, private val height: Int) {
        private var a = 0f; private var r = 0f; private var g = 0f; private var b = 0f

        fun reset() { a = 0f; r = 0f; g = 0f; b = 0f }

        fun pixel(color: Int, weight: Float) {
            val alpha = color ushr 24
            if (alpha == 0 || weight == 0f) return
            val scaled = weight * alpha / 255f
            a += alpha * weight
            r += (color shr 16 and 0xFF) * scaled; g += (color shr 8 and 0xFF) * scaled; b += (color and 0xFF) * scaled
        }

        /** Adds a bilinear sample at pixel coordinates ([x], [y]). */
        fun add(pixels: IntArray, x: Float, y: Float, weight: Float) {
            val fx = floor(x); val fy = floor(y)
            val x0 = fx.toInt(); val y0 = fy.toInt()
            val wx = x - fx; val wy = y - fy
            if (x0 >= 0 && y0 >= 0 && x0 + 1 < width && y0 + 1 < height) {
                val i = y0 * width + x0
                pixel(pixels[i], weight * (1f - wx) * (1f - wy)); pixel(pixels[i + 1], weight * wx * (1f - wy))
                pixel(pixels[i + width], weight * (1f - wx) * wy); pixel(pixels[i + width + 1], weight * wx * wy)
                return
            }
            fun at(px: Int, py: Int) = if (px < 0 || py < 0 || px >= width || py >= height) 0 else pixels[py * width + px]
            pixel(at(x0, y0), weight * (1f - wx) * (1f - wy)); pixel(at(x0 + 1, y0), weight * wx * (1f - wy))
            pixel(at(x0, y0 + 1), weight * (1f - wx) * wy); pixel(at(x0 + 1, y0 + 1), weight * wx * wy)
        }

        fun color(): Int = unpremultiply(a, r, g, b)
    }

    /** One playback session. Keep at most a day of hourly matches, never their input images. */
    class MotionCache {
        private data class Key(val from: RadarImage.Id, val to: RadarImage.Id, val width: Int, val height: Int)
        private class Match(val field: RadarMotionField, val usesBlood: Boolean)
        private val matches = object : LinkedHashMap<Key, Match>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Match>?) = size > 24
        }

        fun prepare(
            first: RadarImage<RadarRaster>,
            second: RadarImage<RadarRaster>,
            canContinue: () -> Boolean = { true },
        ): RadarInterpolation? {
            val from = first.value
            val to = second.value
            if (from.width != to.width || from.height != to.height) return null
            val key = Key(first.id, second.id, from.width, from.height)
            synchronized(matches) { matches[key] }?.let {
                return if (canContinue()) RadarInterpolation(from, to, it.field, it.usesBlood)
                else RadarInterpolation(from, to, null)
            }
            val blend = create(from, to, canContinue = canContinue) ?: return null
            val field = blend.motion ?: return blend
            if (!canContinue()) return RadarInterpolation(from, to, null)
            // At most 24 x 4096 vectors (768 KiB). Cancelled lookahead can overlap a new preparation.
            if (field.dx.size <= 4096) {
                synchronized(matches) { matches[key] = Match(field, blend.usesBlood) }
            }
            return blend
        }
    }

    companion object {
        /** Returns null when the rasters cannot be blended pixel for pixel. */
        fun create(
            from: RadarRaster,
            to: RadarRaster,
            useBlood: Boolean = RadarBlood.available,
            canContinue: () -> Boolean = { true },
        ): RadarInterpolation? {
            if (from.width != to.width || from.height != to.height) return null
            if (!canContinue() || from.pixels.contentEquals(to.pixels)) return RadarInterpolation(from, to, null)
            if (useBlood && max(from.width, from.height) <= RadarBlood.MAX_EDGE) {
                val block = CELL * CELL
                val columns = ceilDiv(from.width, block)
                val rows = ceilDiv(from.height, block)
                val dx = FloatArray(columns * rows)
                val dy = FloatArray(dx.size)
                val result = RadarBlood.compute(from.pixels, to.pixels, dx, dy, null, from.width, from.height, 0, 0, 0f)
                if (!canContinue() || result == 2) return RadarInterpolation(from, to, null)
                if (result == 1) {
                    return RadarInterpolation(from, to, RadarMotionField(block, columns, rows, dx, dy), usesBlood = true)
                }
            }
            return RadarInterpolation(from, to, estimateRadarMotion(from.width, from.height, from.pixels, to.pixels, canContinue))
        }
    }
}

/** Cell size of the finest matching grid in pixels; final vectors are per 4 x 4 cells. */
private const val CELL = 4
/** Matching window side in cells, at every pyramid level. */
private const val WINDOW = 6
/** Largest displacement searched, as a share of the raster's short side. */
private const val MAX_DISPLACEMENT_SHARE = 0.35f
/** Windows covering less alpha than half a full cell carry no usable motion. */
private const val MIN_WINDOW_MASS = 0.5f
/** Motion must remove at least 20% of the pixel difference to be worth showing. */
private const val MAX_ALIGNMENT_RATIO = 0.8f
/** Frames differing by less than this share of their alpha mass are effectively static. */
private const val MIN_CHANGE_RATIO = 0.02f

/** Cell means of premultiplied ARGB in 0..1, interleaved as a, r, g, b. Cells outside the grid are transparent. */
private class CellGrid(val cell: Int, val columns: Int, val rows: Int, val values: FloatArray) {
    fun index(x: Int, y: Int) = if (x < 0 || y < 0 || x >= columns || y >= rows) -1 else (y * columns + x) * 4

    fun half(): CellGrid {
        val c = ceilDiv(columns, 2); val h = ceilDiv(rows, 2)
        val out = FloatArray(c * h * 4)
        for (y in 0 until h) for (x in 0 until c) {
            var n = 0
            for (sy in 2 * y until min(2 * y + 2, rows)) for (sx in 2 * x until min(2 * x + 2, columns)) {
                for (k in 0 until 4) out[(y * c + x) * 4 + k] += values[(sy * columns + sx) * 4 + k]
                n++
            }
            for (k in 0 until 4) out[(y * c + x) * 4 + k] /= n
        }
        return CellGrid(cell * 2, c, h, out)
    }

    companion object {
        fun of(width: Int, height: Int, pixels: IntArray): CellGrid {
            val c = ceilDiv(width, CELL); val h = ceilDiv(height, CELL)
            val out = FloatArray(c * h * 4)
            for (y in 0 until height) for (x in 0 until width) {
                val color = pixels[y * width + x]
                if (color == 0) continue
                val i = ((y / CELL) * c + x / CELL) * 4
                out[i] += (color ushr 24) / 255f; out[i + 1] += (color shr 16 and 0xFF) / 255f
                out[i + 2] += (color shr 8 and 0xFF) / 255f; out[i + 3] += (color and 0xFF) / 255f
            }
            for (y in 0 until h) for (x in 0 until c) {
                val n = (min(CELL, height - y * CELL) * min(CELL, width - x * CELL)).toFloat()
                for (k in 0 until 4) out[(y * c + x) * 4 + k] /= n
            }
            return CellGrid(CELL, c, h, out)
        }
    }
}

/**
 * Coarse-to-fine forward block matching on premultiplied cell averages, median-smoothed per level.
 * Candidates are whole cells, so every candidate compares equally sharp samples; the finest level adds a
 * parabolic sub-cell fit. Work is bounded by the raster size.
 * Returns null when the first raster is empty or motion does not align the rasters clearly better than a crossfade,
 * judged on full-resolution pixels; this also rejects the chance matches found in uncorrelated noise.
 */
private fun estimateRadarMotion(
    width: Int,
    height: Int,
    pixelsFrom: IntArray,
    pixelsTo: IntArray,
    canContinue: () -> Boolean,
): RadarMotionField? {
    // Premultiplied copies live only while estimating; transparent pixels become exactly 0.
    val from = IntArray(pixelsFrom.size) { premultiply(pixelsFrom[it]) }
    val to = IntArray(pixelsTo.size) { premultiply(pixelsTo[it]) }
    val levels = mutableListOf(CellGrid.of(width, height, from) to CellGrid.of(width, height, to))
    // The coarsest level still has two matching blocks across the short side.
    while (min(width, height) / (levels.last().first.cell * 2 * CELL) >= 2) {
        levels += levels.last().first.half() to levels.last().second.half()
    }
    val vector = FloatArray(2)
    var field: RadarMotionField? = null
    var content = BooleanArray(0)
    for ((a, b) in levels.asReversed()) {
        val block = a.cell * CELL
        val columns = ceilDiv(width, block); val rows = ceilDiv(height, block)
        // Predictions and candidates are in whole cells of this level.
        val cx = IntArray(columns * rows); val cy = IntArray(columns * rows)
        field?.let { coarse ->
            for (i in cx.indices) {
                coarse.sample((i % columns + 0.5f) * block - 0.5f, (i / columns + 0.5f) * block - 0.5f, vector)
                cx[i] = (vector[0] / a.cell).roundToInt(); cy[i] = (vector[1] / a.cell).roundToInt()
            }
        }
        val radius = if (field == null) ceil(MAX_DISPLACEMENT_SHARE * min(width, height) / a.cell).toInt() else 2
        val finest = a.cell == CELL
        val dx = FloatArray(columns * rows); val dy = FloatArray(columns * rows)
        content = BooleanArray(columns * rows)
        for (i in cx.indices) {
            if (i % columns == 0 && !canContinue()) return null
            val x0 = (i % columns) * CELL; val y0 = (i / columns) * CELL
            dx[i] = cx[i] * a.cell.toFloat(); dy[i] = cy[i] * a.cell.toFloat()
            if (windowMass(a, x0, y0) < MIN_WINDOW_MASS) continue
            content[i] = true
            val predicted = windowCost(a, b, x0, y0, cx[i], cy[i])
            var best = windowCost(a, b, x0, y0, 0, 0)
            var bestX = 0; var bestY = 0
            for (oy in -radius..radius) for (ox in -radius..radius) {
                val cost = if (ox == 0 && oy == 0) predicted else windowCost(a, b, x0, y0, cx[i] + ox, cy[i] + oy)
                if (cost < best) { best = cost; bestX = cx[i] + ox; bestY = cy[i] + oy }
            }
            // Improvements within matching noise keep the coarser motion, which holds uniform interiors together.
            if (best >= predicted - max(0.03f * predicted, 0.02f)) { bestX = cx[i]; bestY = cy[i]; best = predicted }
            dx[i] = bestX * a.cell.toFloat(); dy[i] = bestY * a.cell.toFloat()
            if (finest && best > 0f) {
                dx[i] += a.cell * vertex(windowCost(a, b, x0, y0, bestX - 1, bestY), best, windowCost(a, b, x0, y0, bestX + 1, bestY))
                dy[i] += a.cell * vertex(windowCost(a, b, x0, y0, bestX, bestY - 1), best, windowCost(a, b, x0, y0, bestX, bestY + 1))
            }
        }
        field = medianSmooth(RadarMotionField(block, columns, rows, dx, dy), content)
    }
    val result = checkNotNull(field)
    if (content.none { it }) return null
    // Judge the field on sharp pixels with nearest sampling, so no interpolation blur can flatter it.
    var still = 0L; var moved = 0L; var mass = 0L
    for (y in 0 until height) for (x in 0 until width) {
        if (x == 0 && !canContinue()) return null
        val color = from[y * width + x]
        val same = to[y * width + x]
        still += difference(color, same)
        mass += (color ushr 24) + (same ushr 24)
        if (color == 0) continue
        result.sample(x.toFloat(), y.toFloat(), vector)
        val tx = (x + vector[0]).roundToInt(); val ty = (y + vector[1]).roundToInt()
        moved += difference(color, if (tx in 0 until width && ty in 0 until height) to[ty * width + tx] else 0)
    }
    // Second-raster content that nothing maps onto counts against the field as well.
    for (y in 0 until height) for (x in 0 until width) {
        if (x == 0 && !canContinue()) return null
        val color = to[y * width + x]
        if (color == 0 || from[y * width + x] != 0) continue
        result.sample(x.toFloat(), y.toFloat(), vector)
        val sx = (x - vector[0]).roundToInt(); val sy = (y - vector[1]).roundToInt()
        if (sx !in 0 until width || sy !in 0 until height || from[sy * width + sx] == 0) moved += difference(color, 0)
    }
    return result.takeIf { still > MIN_CHANGE_RATIO * mass && moved <= MAX_ALIGNMENT_RATIO * still }
}

/** Forward matching cost of the window whose top-left content cell is ([x0], [y0]), displaced by whole cells. */
private fun windowCost(a: CellGrid, b: CellGrid, x0: Int, y0: Int, vx: Int, vy: Int): Float {
    var cost = 0f
    val start = -(WINDOW - CELL) / 2
    for (j in start until start + WINDOW) for (i in start until start + WINDOW) {
        val ia = a.index(x0 + i, y0 + j); val ib = b.index(x0 + i + vx, y0 + j + vy)
        for (k in 0 until 4) cost += abs((if (ia < 0) 0f else a.values[ia + k]) - (if (ib < 0) 0f else b.values[ib + k]))
    }
    return cost
}

/** First-raster alpha inside the matching window, in full-cell units. */
private fun windowMass(a: CellGrid, x0: Int, y0: Int): Float {
    var mass = 0f
    val start = -(WINDOW - CELL) / 2
    for (j in start until start + WINDOW) for (i in start until start + WINDOW) {
        val index = a.index(x0 + i, y0 + j)
        if (index >= 0) mass += a.values[index]
    }
    return mass
}

/** Offset of a parabola's minimum through three equally spaced costs, limited to half a step. */
private fun vertex(before: Float, at: Float, after: Float): Float {
    val curvature = before - 2 * at + after
    return if (curvature <= 0f) 0f else ((before - after) / (2 * curvature)).coerceIn(-0.5f, 0.5f)
}

/**
 * Component-wise 3x3 median over content blocks, then empty blocks take the mean of already known neighbours,
 * ring by ring, so motion extends smoothly around moving cells into the space they move through.
 */
private fun medianSmooth(field: RadarMotionField, content: BooleanArray): RadarMotionField {
    val columns = field.columns; val rows = field.rows
    val dx = field.dx.copyOf(); val dy = field.dy.copyOf()
    val xs = FloatArray(9); val ys = FloatArray(9)
    for (y in 0 until rows) for (x in 0 until columns) {
        if (!content[y * columns + x]) continue
        var n = 0
        for (sy in max(0, y - 1)..min(rows - 1, y + 1)) for (sx in max(0, x - 1)..min(columns - 1, x + 1)) {
            val i = sy * columns + sx
            if (content[i]) { xs[n] = field.dx[i]; ys[n] = field.dy[i]; n++ }
        }
        xs.sort(0, n); ys.sort(0, n)
        dx[y * columns + x] = xs[n / 2]; dy[y * columns + x] = ys[n / 2]
    }
    val known = content.copyOf()
    var ring = known.indices.filter { !known[it] }
    while (ring.isNotEmpty()) {
        val reached = ring.filter { i ->
            var n = 0; var sumX = 0f; var sumY = 0f
            val x = i % columns; val y = i / columns
            for (sy in max(0, y - 1)..min(rows - 1, y + 1)) for (sx in max(0, x - 1)..min(columns - 1, x + 1)) {
                val j = sy * columns + sx
                if (known[j]) { sumX += dx[j]; sumY += dy[j]; n++ }
            }
            if (n > 0) { dx[i] = sumX / n; dy[i] = sumY / n }
            n > 0
        }
        // No content at all keeps the propagated coarser motion.
        if (reached.isEmpty()) break
        reached.forEach { known[it] = true }
        ring = ring.filter { !known[it] }
    }
    return RadarMotionField(field.block, columns, rows, dx, dy)
}

private fun difference(first: Int, second: Int): Int =
    abs((first ushr 24) - (second ushr 24)) + abs((first shr 16 and 0xFF) - (second shr 16 and 0xFF)) +
        abs((first shr 8 and 0xFF) - (second shr 8 and 0xFF)) + abs((first and 0xFF) - (second and 0xFF))

private fun premultiply(color: Int): Int {
    val alpha = color ushr 24
    return if (alpha == 0) 0 else (alpha shl 24) or ((color shr 16 and 0xFF) * alpha / 255 shl 16) or
        ((color shr 8 and 0xFF) * alpha / 255 shl 8) or ((color and 0xFF) * alpha / 255)
}

private fun unpremultiply(a: Float, r: Float, g: Float, b: Float): Int {
    val alpha = (a + 0.5f).toInt().coerceIn(0, 255)
    if (alpha == 0) return 0
    fun channel(value: Float) = (value * 255f / a + 0.5f).toInt().coerceIn(0, 255)
    return (alpha shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
}

private fun lerp(start: Float, end: Float, amount: Float) = start + (end - start) * amount

private fun ceilDiv(value: Int, divisor: Int) = (value + divisor - 1) / divisor
