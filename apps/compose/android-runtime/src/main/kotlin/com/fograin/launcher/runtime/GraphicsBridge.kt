package com.fograin.launcher.runtime

import android.view.Surface

/**
 * EGL/GLES surface used by the game window.
 *
 * EGL contexts are thread-affine, so [createSurface] and [renderClear] must be
 * called from the same (non-UI) render thread. The splash renderer owns the
 * surface until the game's GLFW stub takes over; both go through this object so
 * there is exactly one `EGLContext`.
 */
object GraphicsBridge {
    init {
        RuntimeNative.ensureLoaded()
    }

    /** Creates the EGL surface/context from a `TextureView` surface. */
    @JvmStatic
    external fun createSurface(surface: Surface): Boolean

    /** Updates the viewport after a resize. */
    @JvmStatic
    external fun resize(width: Int, height: Int)

    /** Clears to `rgba` and presents the frame. */
    @JvmStatic
    external fun renderClear(red: Float, green: Float, blue: Float, alpha: Float): Boolean

    /** Presents the current back buffer. */
    @JvmStatic
    external fun swap(): Boolean

    /** Destroys the context and releases the native window. */
    @JvmStatic
    external fun destroySurface()

    /**
     * `[vendor, renderer, version, glslVersion]` as reported by GL.
     *
     * Shown in the in-game menu and written to diagnostics; the strings are
     * driver-provided, so the UI must treat them as untrusted text.
     */
    @JvmStatic
    external fun info(): Array<String>
}
