package cz.majkey.pocasicesko.ui

import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarInterpolationTest {
    @Test fun movingCellAppearsOnceAtTheMidpointInsteadOfTwoGhosts() {
        val from = raster(Blob(40f, 48f))
        val to = raster(Blob(72f, 48f))
        val blend = checkNotNull(RadarInterpolation.create(from, to))
        assertTrue(blend.usesMotion)
        val middle = render(blend, 0.5f)
        val truth = raster(Blob(56f, 48f))

        assertTrue(alpha(middle, 56, 48) >= 240)
        assertTrue(alpha(middle, 40, 48) <= 25)
        assertTrue(alpha(middle, 72, 48) <= 25)
        val crossfade = IntArray(from.pixels.size) { (alpha(from.pixels, it) + alpha(to.pixels, it)) / 2 }
        val motionError = alphaError(middle, truth.pixels)
        assertTrue("motion $motionError", motionError < 0.25f * crossfadeError(crossfade, truth.pixels))
    }

    @Test fun motionFollowsProgressAndKeepsSourceFramesExact() {
        val from = raster(Blob(40f, 48f))
        val to = raster(Blob(72f, 48f))
        val blend = checkNotNull(RadarInterpolation.create(from, to))

        assertArrayEquals(from.pixels, render(blend, 0f))
        assertArrayEquals(to.pixels, render(blend, 1f))
        assertEquals(48f, centroidX(render(blend, 0.25f)), 1f)
        assertEquals(64f, centroidX(render(blend, 0.75f)), 1f)
    }

    @Test fun boundedTexturePreservesMotionInSourceCoordinates() {
        val blend = checkNotNull(RadarInterpolation.create(raster(Blob(40f, 48f)), raster(Blob(72f, 48f))))
        val width = blend.width / 2
        val height = blend.height / 2
        val output = IntArray(width * height)
        blend.render(0.5f, output, width, height)

        assertEquals(27.75f, centroidX(output, width = width), 0.5f)
        assertTrue(alpha(output, 28, 24, width) >= 240)
        assertTrue(alpha(output, 20, 24, width) <= 25)
        assertTrue(alpha(output, 36, 24, width) <= 25)
    }

    @Test fun separateCellsKeepTheirOwnMotion() {
        val width = 192
        val from = raster(Blob(50f, 30f), Blob(140f, 100f), width = width, height = 132)
        val to = raster(Blob(74f, 30f), Blob(116f, 100f), width = width, height = 132)
        val blend = checkNotNull(RadarInterpolation.create(from, to))
        assertTrue(blend.usesMotion)
        val middle = render(blend, 0.5f)

        assertEquals(62f, centroidX(middle, rows = 0 until 66, width = width), 1.5f)
        assertEquals(128f, centroidX(middle, rows = 66 until 132, width = width), 1.5f)
    }

    @Test fun largeDisplacementWithinTheSearchBoundIsStillFound() {
        // The bound is 35% of the short side: 67 px here.
        val from = raster(Blob(60f, 96f), width = 320, height = 192)
        val to = raster(Blob(120f, 96f), width = 320, height = 192)
        val blend = checkNotNull(RadarInterpolation.create(from, to))
        assertTrue(blend.usesMotion)
        assertEquals(90f, centroidX(render(blend, 0.5f), width = 320), 1.5f)
    }

    @Test fun identicalFramesCheckTheDeadlineButSkipBothMatchers() {
        val frame = raster(Blob(40f, 48f), Blob(90f, 30f))
        val copy = RadarRaster(frame.width, frame.height, frame.pixels.copyOf())
        for (useBlood in listOf(false, true)) {
            var checks = 0
            val blend = checkNotNull(RadarInterpolation.create(frame, copy, useBlood) { checks++; true })
            assertEquals(1, checks)
            assertFalse(blend.usesMotion)
            assertArrayEquals(frame.pixels, render(blend, 0.5f))
        }
    }

    @Test fun aSmallMovingPatchDoesNotMoveAnOtherwiseStaticFrame() {
        val fixed = Blob(90f, 96f, 60f)
        fun frame(x: Float) = raster(fixed, Blob(x, 96f, 4f), width = 320, height = 192)
        val blend = checkNotNull(RadarInterpolation.create(frame(270f), frame(274f), useBlood = false))
        assertFalse(blend.usesMotion)
    }

    @Test fun aChangeAtTheLastPixelStillRunsMatchingAndCrossfades() {
        val from = raster(width = 320, height = 202)
        val to = raster(width = 320, height = 202)
        to.pixels[to.pixels.lastIndex] = 0xff807000.toInt()
        var checks = 0
        val blend = checkNotNull(RadarInterpolation.create(from, to, useBlood = false) { checks++; true })
        assertTrue(checks > 1)
        assertFalse(blend.usesMotion)
        assertArrayEquals(from.pixels, render(blend, 0f))
        assertEquals(0x80807000.toInt(), render(blend, 0.5f).last())
        assertArrayEquals(to.pixels, render(blend, 1f))
    }

    @Test fun uncorrelatedSparseOrDenseNoiseFallsBackToCrossfade() {
        for (density in listOf(0.004, 0.5)) {
            val blend = checkNotNull(RadarInterpolation.create(noise(1, density), noise(2, density)))
            assertFalse("density $density", blend.usesMotion)
        }
    }

    @Test fun newCellFadesInWithoutInventedMotion() {
        val blend = checkNotNull(RadarInterpolation.create(raster(), raster(Blob(56f, 48f))))
        assertFalse(blend.usesMotion)
        assertEquals(128f, alpha(render(blend, 0.5f), 56, 48).toFloat(), 1f)
    }

    @Test fun canFallBackWhenMatchingWouldMissThePlaybackDeadline() {
        val from = raster(Blob(40f, 48f))
        val to = raster(Blob(72f, 48f))
        val blend = checkNotNull(RadarInterpolation.create(from, to) { false })
        assertFalse(blend.usesMotion)
        assertArrayEquals(to.pixels, render(blend, 1f))
    }

    @Test fun replayReusesMotionAcrossDecodesButNotReplacementDirectionOrSizeChanges() {
        val cache = RadarInterpolation.MotionCache()
        val from = RadarImage(raster(Blob(40f, 48f)))
        val to = RadarImage(raster(Blob(72f, 48f)))
        val initial = checkNotNull(cache.prepare(from, to))
        val field = checkNotNull(initial.motion)
        fun decodeAgain(image: RadarImage<RadarRaster>) = image.value.let {
            image.withPixels(RadarRaster(it.width, it.height, it.pixels.copyOf()))
        }
        val replay = checkNotNull(cache.prepare(decodeAgain(from), decodeAgain(to)))
        assertNotSame(initial, replay)
        assertSame(field, replay.motion)
        assertArrayEquals(render(initial, 0.5f), render(replay, 0.5f))

        assertFalse(checkNotNull(cache.prepare(RadarImage(to.value), to)).usesMotion)
        assertFalse(checkNotNull(cache.prepare(from, RadarImage(from.value))).usesMotion)
        assertNotSame(field, checkNotNull(cache.prepare(to, from)).motion)
        val small = from.withPixels(raster(width = 64))
        assertNull(cache.prepare(small, to))
        assertFalse(checkNotNull(cache.prepare(small, to.withPixels(raster(width = 64)))).usesMotion)
    }

    @Test fun replayHonoursDeadlinesAndCancellationAndOnlyCachesSuccessfulMotion() {
        val cache = RadarInterpolation.MotionCache()
        val from = RadarImage(raster(Blob(40f, 48f)))
        val to = RadarImage(raster(Blob(72f, 48f)))
        var checks = 0
        assertFalse(checkNotNull(cache.prepare(from, to) { ++checks == 1 }).usesMotion)
        val field = checkNotNull(cache.prepare(from, to)?.motion)
        assertFalse(checkNotNull(cache.prepare(from, to) { false }).usesMotion)
        assertThrows(CancellationException::class.java) {
            cache.prepare(from, to) { throw CancellationException() }
        }
        assertSame(field, cache.prepare(from, to)?.motion)

        val unrelated = RadarImage(noise(3, 0.5))
        repeat(2) {
            checks = 0
            assertFalse(checkNotNull(cache.prepare(from, unrelated) { checks++; true }).usesMotion)
            assertTrue(checks > 1)
        }
    }

    @Test fun replayKeepsOnlyTheLast24SuccessfulMatchesInUseOrder() {
        val cache = RadarInterpolation.MotionCache()
        val from = RadarImage(raster(Blob(40f, 48f)))
        val targets = List(25) { RadarImage(raster(Blob(72f, 48f))) }
        fun match(index: Int) = checkNotNull(cache.prepare(from, targets[index])?.motion)
        val first = match(0)
        val second = match(1)
        for (index in 2..23) match(index)
        assertSame(first, match(0))
        match(24)
        assertSame(first, match(0))
        assertNotSame(second, match(1))
    }

    @Test fun differentRasterSizesAreNotBlended() {
        assertNull(RadarInterpolation.create(raster(width = 128), raster(width = 64)))
        assertNull(RadarInterpolation.create(raster(width = 128, height = 96), raster(width = 96, height = 128)))
    }

    private data class Blob(val x: Float, val y: Float, val radius: Float = 12f)

    /** Opaque textured cells, so matching has to align internal intensity rather than just edges. */
    private fun raster(vararg blobs: Blob, width: Int = 128, height: Int = 96): RadarRaster {
        val pixels = IntArray(width * height)
        for (y in 0 until height) for (x in 0 until width) for (blob in blobs) {
            val dx = x - blob.x; val dy = y - blob.y
            val distance = hypot(dx, dy)
            if (distance > blob.radius) continue
            val shade = (80 + 150 * (1 - distance / blob.radius) + 20 * (dx / blob.radius)).toInt().coerceIn(0, 255)
            pixels[y * width + x] = (0xFF shl 24) or (20 shl 16) or (shade / 2 shl 8) or shade
        }
        return RadarRaster(width, height, pixels)
    }

    private fun noise(seed: Int, density: Double, width: Int = 128, height: Int = 96): RadarRaster {
        val random = Random(seed)
        return RadarRaster(width, height, IntArray(width * height) {
            if (random.nextDouble() < density) (0xFF shl 24) or random.nextInt(0x1000000) else 0
        })
    }

    private fun render(blend: RadarInterpolation, progress: Float) =
        IntArray(blend.width * blend.height).also { blend.render(progress, it) }

    private fun alpha(pixels: IntArray, index: Int) = pixels[index] ushr 24
    private fun alpha(pixels: IntArray, x: Int, y: Int, width: Int = 128) = alpha(pixels, y * width + x)

    private fun alphaError(pixels: IntArray, truth: IntArray) =
        pixels.indices.sumOf { abs(alpha(pixels, it) - alpha(truth, it)) }.toFloat()

    private fun crossfadeError(alphas: IntArray, truth: IntArray) =
        alphas.indices.sumOf { abs(alphas[it] - alpha(truth, it)) }.toFloat()

    private fun centroidX(pixels: IntArray, rows: IntRange? = null, width: Int = 128): Float {
        var mass = 0.0; var sum = 0.0
        for (i in pixels.indices) {
            if (rows != null && i / width !in rows) continue
            val a = alpha(pixels, i).toDouble()
            mass += a; sum += a * (i % width)
        }
        return (sum / mass).toFloat()
    }
}
