package cz.majkey.pocasicesko.ui

import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.random.Random
import kotlin.system.measureNanoTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RadarBloodTest {
    @Test fun benchmarkSparseAndDenseForecasts() {
        assumeTrue(Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a")
        assertTrue(RadarBlood.available)
        val w = 320
        val h = 202
        for (dense in listOf(false, true)) {
            val rng = Random(13432)
            val a = IntArray(w * h)
            val b = IntArray(w * h)
            for (i in a.indices) {
                val x = i % w
                val y = i / w
                val inside = if (dense) (x / 25 + y / 30) % 3 == 0
                    else (x - 134) * (x - 134) + (y - 105) * (y - 105) < 1225
                if (!inside) continue
                a[i] = rng.nextInt()
                val shift = if (dense) -5 else 9
                if (x + shift in 0 until w) b[i + shift] = a[i]
            }
            val first = RadarRaster(w, h, a)
            val last = RadarRaster(w, h, b)
            val pixels = Array(2) { IntArray(w * h) }
            val match = Array(2) { LongArray(21) }
            val render = Array(2) { LongArray(21) }
            repeat(29) { iteration ->
                for (j in 0..1) {
                    val i = (iteration + j) % 2
                    lateinit var blend: RadarInterpolation
                    val createNanos = measureNanoTime {
                        blend = checkNotNull(RadarInterpolation.create(first, last, useBlood = i == 1))
                    }
                    assertTrue(blend.usesMotion)
                    assertEquals(i == 1, blend.usesBlood)
                    val renderNanos = measureNanoTime { blend.render((iteration + 1) / 30f, pixels[i]) }
                    if (iteration >= 8) {
                        match[i][iteration - 8] = createNanos
                        render[i][iteration - 8] = renderNanos
                    }
                }
                assertArrayEquals(pixels[0], pixels[1])
            }
            for (i in 0..1) {
                val message = "dense=$dense native=${i == 1} matchMedianUs=${match[i].sorted()[10] / 1000} " +
                    "renderMedianUs=${render[i].sorted()[10] / 1000}"
                Log.i("RadarBloodTest", message)
                InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                    putString("bloodTiming", message)
                })
            }
        }
    }

    @Test fun arm64MatchesKotlinAndHonoursTheDeadline() {
        assumeTrue(Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a")
        assertTrue("The ARM64 build did not load the radar kernel", RadarBlood.available)
        val width = 319
        val height = 201
        fun cell(cx: Int) = RadarRaster(width, height, IntArray(width * height) { i ->
            val x = i % width - cx
            val y = i / width - 94
            val d = x * x + y * y
            if (d >= 624) 0 else ((255 - d / 3) shl 24) or 0x285ac0
        })
        val first = cell(94)
        val last = cell(135)
        val fallback = checkNotNull(RadarInterpolation.create(first, last, useBlood = false))
        val cache = RadarInterpolation.MotionCache()
        val from = RadarImage(first)
        val to = RadarImage(last)
        val blend = checkNotNull(cache.prepare(from, to))
        assertTrue(fallback.usesMotion)
        assertTrue(blend.usesBlood)
        val replay = checkNotNull(cache.prepare(from, to))
        assertTrue(replay.usesBlood)
        assertSame(blend.motion, replay.motion)
        val vectors = checkNotNull(blend.motion)
        val expected = checkNotNull(fallback.motion)
        assertArrayEquals(expected.dx, vectors.dx, 0f)
        assertArrayEquals(expected.dy, vectors.dy, 0f)
        for ((w, h) in listOf(width to height, 160 to 101)) {
            for (progress in listOf(0.25f, 0.5f, 0.75f)) {
                val reference = IntArray(w * h)
                val result = IntArray(w * h)
                fallback.render(progress, reference, w, h)
                assertEquals(1, RadarBlood.compute(
                    first.pixels, last.pixels, vectors.dx, vectors.dy, result, width, height, w, h, progress,
                ))
                assertArrayEquals(reference, result)
                result.fill(0)
                replay.render(progress, result, w, h)
                assertArrayEquals(reference, result)
            }
        }
        val pixels = IntArray(width * height)
        blend.render(0f, pixels)
        assertArrayEquals(first.pixels, pixels)
        blend.render(1f, pixels)
        assertArrayEquals(last.pixels, pixels)
        assertEquals(2, RadarBlood.compute(
            first.pixels, first.pixels, vectors.dx, vectors.dy, null, width, height, 0, 0, 0f,
        ))
        var calls = 0
        assertFalse(checkNotNull(RadarInterpolation.create(first, last) { ++calls == 1 }).usesMotion)
        assertEquals(0, RadarBlood.compute(
            first.pixels, last.pixels, vectors.dx, vectors.dy, IntArray(1), width, height, width, height, 0.5f,
        ))
    }
}
