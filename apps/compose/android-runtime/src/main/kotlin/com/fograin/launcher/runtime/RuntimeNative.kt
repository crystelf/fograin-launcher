package com.fograin.launcher.runtime

/**
 * JNI entry points of `libfograin_runtime.so`.
 *
 * The library is loaded explicitly rather than lazily so a packaging error
 * (missing ABI, non-16 KB-aligned segment) fails at startup with a readable
 * exception instead of an `UnsatisfiedLinkError` in the middle of a session.
 *
 * This class is intentionally tiny: the JVM launcher and the EGL bridge each
 * own their own Kotlin surface so a caller cannot accidentally boot two JVMs
 * or create two graphics contexts.
 */
object RuntimeNative {
    init {
        System.loadLibrary("fograin_runtime")
    }

    /** ABI contract version; bump together with the native constant. */
    @JvmStatic
    external fun abiVersion(): Int

    /** `arm64-v8a`, `x86_64`, … of the loaded library. */
    @JvmStatic
    external fun abiName(): String

    /** Runtime page size in bytes; 16384 on a 16 KB-page device. */
    @JvmStatic
    external fun pageSize(): Int

    /** Writes one line to logcat at [android.util.Log] [priority]. */
    @JvmStatic
    external fun log(priority: Int, message: String)

    /**
     * Forces class initialization, which loads the native library.
     *
     * `VMLauncher` and `GraphicsBridge` call this in their own `init` so the
     * failure message names the library instead of a random caller.
     */
    @JvmStatic
    fun ensureLoaded() {
        // The `init` block above performs the load; reaching here means the
        // library is available.
    }
}
