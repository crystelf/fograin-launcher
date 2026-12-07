package com.fograin.launcher.runtime

/**
 * ART-side input queue for Pojav. Events use GLFW codes; the native bridge
 * drops them until the game installs its callbacks.
 */
object InputBridge {
    /** GLFW key/mouse actions. */
    const val ACTION_RELEASE = 0
    const val ACTION_PRESS = 1
    const val ACTION_REPEAT = 2

    /** GLFW cursor modes, mirrored by `glfwSetInputMode`. */
    const val CURSOR_NORMAL = 0x00034001
    const val CURSOR_HIDDEN = 0x00034002
    const val CURSOR_DISABLED = 0x00034003

    private val heldKeys = LinkedHashSet<Int>()
    private val heldButtons = LinkedHashSet<Int>()

    @Volatile
    private var cursorX = 0f

    @Volatile
    private var cursorY = 0f

    @Volatile
    private var windowWidth = 0

    @Volatile
    private var windowHeight = 0

    fun sendKey(key: Int, scancode: Int, action: Int, mods: Int) {
        synchronized(heldKeys) {
            when (action) {
                ACTION_PRESS -> heldKeys.add(key)
                ACTION_RELEASE -> heldKeys.remove(key)
            }
        }
        PojavBridge.nativeSendKey(key, scancode, action, mods)
    }

    /** Forwards one Unicode code point as GLFW UTF-16 unit(s). */
    fun sendChar(codepoint: Int, mods: Int) {
        val chars = if (codepoint > 0xFFFF) {
            Character.toChars(codepoint)
        } else {
            charArrayOf(codepoint.toChar())
        }
        for (value in chars) {
            PojavBridge.nativeSendCharMods(value, mods)
            PojavBridge.nativeSendChar(value)
        }
    }

    fun sendMouseButton(button: Int, action: Int, mods: Int) {
        synchronized(heldButtons) {
            when (action) {
                ACTION_PRESS -> heldButtons.add(button)
                ACTION_RELEASE -> heldButtons.remove(button)
            }
        }
        PojavBridge.nativeSendMouseButton(button, action, mods)
    }

    /** Places the virtual cursor at a window-pixel position (menu mode). */
    fun setCursorPos(x: Float, y: Float) {
        cursorX = x
        cursorY = y
        PojavBridge.nativeSendCursorPos(x, y)
    }

    /** Moves the virtual cursor by a delta (camera look). */
    fun addLookDelta(dx: Float, dy: Float) {
        val currentX = if (cursorX == 0f && cursorY == 0f) {
            // Start from the window centre: GLFW reports the last cursor
            // position, and starting at (0, 0) would snap the camera.
            (windowWidth / 2f).also { cursorX = it }
        } else {
            cursorX
        }
        val currentY = if (cursorY == 0f) (windowHeight / 2f).also { cursorY = it } else cursorY
        setCursorPos(currentX + dx, currentY + dy)
    }

    fun sendScroll(x: Float, y: Float) {
        PojavBridge.nativeSendScroll(x.toDouble(), y.toDouble())
    }

    /** Queues key-up/mouse-up for everything held, then clears the state. */
    fun releaseAll() {
        val keys = synchronized(heldKeys) { heldKeys.toList().also { heldKeys.clear() } }
        for (key in keys) {
            PojavBridge.nativeSendKey(key, 0, ACTION_RELEASE, 0)
        }
        val buttons = synchronized(heldButtons) { heldButtons.toList().also { heldButtons.clear() } }
        for (button in buttons) {
            PojavBridge.nativeSendMouseButton(button, ACTION_RELEASE, 0)
        }
    }

    /** Sends the physical surface size to the bridge. */
    fun setWindowSize(width: Int, height: Int) {
        windowWidth = width
        windowHeight = height
        PojavBridge.nativeSendScreenSize(width, height)
    }

    fun cursorMode(): Int =
        if (PojavBridge.isGrabbing()) CURSOR_DISABLED else CURSOR_NORMAL

    fun cursorX(): Float = cursorX

    fun cursorY(): Float = cursorY

    fun isReady(): Boolean = PojavBridge.isInputReady()

    /** Frames presented by `pojavSwapBuffers`; feed the HUD sampler. */
    fun frameCount(): Long = PojavBridge.frameCount()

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
