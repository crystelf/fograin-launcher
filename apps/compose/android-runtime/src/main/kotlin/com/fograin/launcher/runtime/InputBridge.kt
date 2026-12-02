package com.fograin.launcher.runtime

/**
 * Producer side of the native input queue.
 *
 * The game JVM drains this queue from its own `glfwPollEvents`; the overlay in
 * the `:game` process only enqueues. Keys use GLFW key codes, mouse buttons use
 * GLFW button indexes and characters are Unicode code points.
 *
 * All calls are cheap and lock-protected; they must not be made before the game
 * has created its window (the native bridge drops them and reports
 * [isReady] `false` until then).
 */
object InputBridge {
    init {
        RuntimeNative.ensureLoaded()
    }

    /** GLFW key/mouse actions. */
    const val ACTION_RELEASE = 0
    const val ACTION_PRESS = 1
    const val ACTION_REPEAT = 2

    /** GLFW cursor modes, mirrored by `glfwSetInputMode`. */
    const val CURSOR_NORMAL = 0x00034001
    const val CURSOR_HIDDEN = 0x00034002
    const val CURSOR_DISABLED = 0x00034003

    @JvmStatic
    external fun sendKey(key: Int, scancode: Int, action: Int, mods: Int)

    @JvmStatic
    external fun sendChar(codepoint: Int, mods: Int)

    @JvmStatic
    external fun sendMouseButton(button: Int, action: Int, mods: Int)

    /** Places the virtual cursor at a window-pixel position (menu mode). */
    @JvmStatic
    external fun setCursorPos(x: Float, y: Float)

    /**
     * Moves the virtual cursor by a delta and queues a cursor callback.
     *
     * In look mode the same entry point accumulates the view delta; the
     * native bridge switches on the game's cursor mode.
     */
    @JvmStatic
    external fun addLookDelta(dx: Float, dy: Float)

    @JvmStatic
    external fun sendScroll(x: Float, y: Float)

    /** Queues key-up/mouse-up for everything held, then clears the state. */
    @JvmStatic
    external fun releaseAll()

    /**
     * Tells the bridge the physical surface size. Used to clamp the menu cursor
     * and to center it on first use; not a substitute for the game's own
     * framebuffer-size handling.
     */
    @JvmStatic
    external fun setWindowSize(width: Int, height: Int)

    @JvmStatic
    external fun cursorMode(): Int

    @JvmStatic
    external fun cursorX(): Float

    @JvmStatic
    external fun cursorY(): Float

    @JvmStatic
    external fun isReady(): Boolean

    /** Frames presented by `glfwSwapBuffers`; feed the HUD sampler. */
    @JvmStatic
    external fun frameCount(): Long

    /** Convenience wrapper for a complete key press/release pair. */
    fun tapKey(key: Int, mods: Int = 0) {
        sendKey(key, 0, ACTION_PRESS, mods)
        sendKey(key, 0, ACTION_RELEASE, mods)
    }

    /** Convenience wrapper for a complete mouse click. */
    fun clickMouse(button: Int) {
        sendMouseButton(button, ACTION_PRESS, 0)
        sendMouseButton(button, ACTION_RELEASE, 0)
    }
}
