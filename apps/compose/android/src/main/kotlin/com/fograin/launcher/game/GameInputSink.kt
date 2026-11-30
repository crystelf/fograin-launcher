package com.fograin.launcher.game

import com.fograin.launcher.runtime.InputBridge

/**
 * Everything [GameInputRouter] may do to the running game.
 *
 * The router stays free of Android/JNI types so its gesture state machine can
 * be unit tested on the JVM; the production implementation is
 * [NativeGameInputSink].
 */
interface GameInputSink {
    fun key(key: Int, pressed: Boolean, mods: Int = 0)
    fun mouse(button: Int, pressed: Boolean)
    fun char(codepoint: Int)
    fun look(dx: Float, dy: Float)
    fun cursor(x: Float, y: Float)
    fun scroll(dx: Float, dy: Float)
    fun openChat()
    fun openMenu()
    fun toggleGroup(groupId: String)
    fun releaseAll()
}

/** Forwards control events to the native queue in `libfograin_runtime`. */
class NativeGameInputSink(
    private val onChat: () -> Unit,
    private val onMenu: () -> Unit,
    private val onToggleGroup: (String) -> Unit,
) : GameInputSink {

    override fun key(key: Int, pressed: Boolean, mods: Int) {
        InputBridge.sendKey(
            key,
            0,
            if (pressed) InputBridge.ACTION_PRESS else InputBridge.ACTION_RELEASE,
            mods,
        )
    }

    override fun mouse(button: Int, pressed: Boolean) {
        InputBridge.sendMouseButton(
            button,
            if (pressed) InputBridge.ACTION_PRESS else InputBridge.ACTION_RELEASE,
            0,
        )
    }

    override fun char(codepoint: Int) {
        InputBridge.sendChar(codepoint, 0)
    }

    override fun look(dx: Float, dy: Float) {
        InputBridge.addLookDelta(dx, dy)
    }

    override fun cursor(x: Float, y: Float) {
        InputBridge.setCursorPos(x, y)
    }

    override fun scroll(dx: Float, dy: Float) {
        InputBridge.sendScroll(dx, dy)
    }

    override fun openChat() {
        onChat()
    }

    override fun openMenu() {
        onMenu()
    }

    override fun toggleGroup(groupId: String) {
        onToggleGroup(groupId)
    }

    override fun releaseAll() {
        InputBridge.releaseAll()
    }
}
