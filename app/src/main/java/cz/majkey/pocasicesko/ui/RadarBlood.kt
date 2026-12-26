package cz.majkey.pocasicesko.ui

import android.os.Process

/** One JNI call per forecast pair or rendered estimate. Source images stay in Kotlin. */
internal object RadarBlood {
    // Limit uninterruptible native work to the small playback rasters. Large cloud
    // textures keep Kotlin's row-by-row deadline and cancellation checks.
    const val MAX_EDGE = 320

    val available: Boolean = System.getProperty("java.vm.name") == "Dalvik" &&
        System.getProperty("os.arch").orEmpty() in listOf("aarch64", "arm64") && Process.is64Bit() &&
        try {
            System.loadLibrary("radar_jni")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }

    /** Null output requests motion estimation. 1 = success, 2 = no motion, 0 = refused. */
    external fun compute(
        from: IntArray,
        to: IntArray,
        dx: FloatArray,
        dy: FloatArray,
        out: IntArray?,
        width: Int,
        height: Int,
        outputWidth: Int,
        outputHeight: Int,
        progress: Float,
    ): Int
}
