package com.fograin.launcher.game

import android.view.KeyEvent

/**
 * Maps Android hardware-keyboard events onto GLFW key codes.
 *
 * Only keys Minecraft can use are mapped; Home/volume/Back are left to the
 * system or the activity's navigation handling. The function is pure so the
 * mapping is covered by a JVM unit test.
 */
object AndroidKeyMap {

    const val MOD_SHIFT = 0x0001
    const val MOD_CONTROL = 0x0002
    const val MOD_ALT = 0x0004
    const val MOD_SUPER = 0x0008
    const val MOD_CAPS_LOCK = 0x0010
    const val MOD_NUM_LOCK = 0x0020

    fun toGlfw(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_A -> 'A'.code
        KeyEvent.KEYCODE_B -> 'B'.code
        KeyEvent.KEYCODE_C -> 'C'.code
        KeyEvent.KEYCODE_D -> 'D'.code
        KeyEvent.KEYCODE_E -> 'E'.code
        KeyEvent.KEYCODE_F -> 'F'.code
        KeyEvent.KEYCODE_G -> 'G'.code
        KeyEvent.KEYCODE_H -> 'H'.code
        KeyEvent.KEYCODE_I -> 'I'.code
        KeyEvent.KEYCODE_J -> 'J'.code
        KeyEvent.KEYCODE_K -> 'K'.code
        KeyEvent.KEYCODE_L -> 'L'.code
        KeyEvent.KEYCODE_M -> 'M'.code
        KeyEvent.KEYCODE_N -> 'N'.code
        KeyEvent.KEYCODE_O -> 'O'.code
        KeyEvent.KEYCODE_P -> 'P'.code
        KeyEvent.KEYCODE_Q -> 'Q'.code
        KeyEvent.KEYCODE_R -> 'R'.code
        KeyEvent.KEYCODE_S -> 'S'.code
        KeyEvent.KEYCODE_T -> 'T'.code
        KeyEvent.KEYCODE_U -> 'U'.code
        KeyEvent.KEYCODE_V -> 'V'.code
        KeyEvent.KEYCODE_W -> 'W'.code
        KeyEvent.KEYCODE_X -> 'X'.code
        KeyEvent.KEYCODE_Y -> 'Y'.code
        KeyEvent.KEYCODE_Z -> 'Z'.code

        KeyEvent.KEYCODE_0 -> '0'.code
        KeyEvent.KEYCODE_1 -> '1'.code
        KeyEvent.KEYCODE_2 -> '2'.code
        KeyEvent.KEYCODE_3 -> '3'.code
        KeyEvent.KEYCODE_4 -> '4'.code
        KeyEvent.KEYCODE_5 -> '5'.code
        KeyEvent.KEYCODE_6 -> '6'.code
        KeyEvent.KEYCODE_7 -> '7'.code
        KeyEvent.KEYCODE_8 -> '8'.code
        KeyEvent.KEYCODE_9 -> '9'.code

        KeyEvent.KEYCODE_SPACE -> GlfwKeys.SPACE
        KeyEvent.KEYCODE_ENTER -> GlfwKeys.ENTER
        KeyEvent.KEYCODE_TAB -> GlfwKeys.TAB
        KeyEvent.KEYCODE_DEL -> GlfwKeys.BACKSPACE
        KeyEvent.KEYCODE_FORWARD_DEL -> GlfwKeys.DELETE
        KeyEvent.KEYCODE_ESCAPE -> GlfwKeys.ESCAPE
        KeyEvent.KEYCODE_MOVE_HOME -> GlfwKeys.HOME
        KeyEvent.KEYCODE_MOVE_END -> GlfwKeys.END
        KeyEvent.KEYCODE_PAGE_UP -> GlfwKeys.PAGE_UP
        KeyEvent.KEYCODE_PAGE_DOWN -> GlfwKeys.PAGE_DOWN
        KeyEvent.KEYCODE_INSERT -> GlfwKeys.INSERT
        KeyEvent.KEYCODE_DPAD_LEFT -> GlfwKeys.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> GlfwKeys.RIGHT
        KeyEvent.KEYCODE_DPAD_UP -> GlfwKeys.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> GlfwKeys.DOWN
        KeyEvent.KEYCODE_CAPS_LOCK -> GlfwKeys.CAPS_LOCK
        KeyEvent.KEYCODE_NUM_LOCK -> GlfwKeys.NUM_LOCK
        KeyEvent.KEYCODE_SCROLL_LOCK -> GlfwKeys.SCROLL_LOCK
        KeyEvent.KEYCODE_SYSRQ -> GlfwKeys.PRINT_SCREEN
        KeyEvent.KEYCODE_BREAK -> GlfwKeys.PAUSE

        KeyEvent.KEYCODE_MINUS -> 45
        KeyEvent.KEYCODE_EQUALS -> 61
        KeyEvent.KEYCODE_LEFT_BRACKET -> 91
        KeyEvent.KEYCODE_RIGHT_BRACKET -> 93
        KeyEvent.KEYCODE_BACKSLASH -> 92
        KeyEvent.KEYCODE_SEMICOLON -> 59
        KeyEvent.KEYCODE_APOSTROPHE -> 39
        KeyEvent.KEYCODE_SLASH -> 47
        KeyEvent.KEYCODE_GRAVE -> 96
        KeyEvent.KEYCODE_COMMA -> 44
        KeyEvent.KEYCODE_PERIOD -> 46

        KeyEvent.KEYCODE_SHIFT_LEFT -> GlfwKeys.LEFT_SHIFT
        KeyEvent.KEYCODE_SHIFT_RIGHT -> GlfwKeys.RIGHT_SHIFT
        KeyEvent.KEYCODE_CTRL_LEFT -> GlfwKeys.LEFT_CONTROL
        KeyEvent.KEYCODE_CTRL_RIGHT -> GlfwKeys.RIGHT_CONTROL
        KeyEvent.KEYCODE_ALT_LEFT -> GlfwKeys.LEFT_ALT
        KeyEvent.KEYCODE_ALT_RIGHT -> GlfwKeys.RIGHT_ALT
        KeyEvent.KEYCODE_META_LEFT -> GlfwKeys.LEFT_SUPER
        KeyEvent.KEYCODE_META_RIGHT -> GlfwKeys.RIGHT_SUPER
        KeyEvent.KEYCODE_MENU -> GlfwKeys.MENU

        KeyEvent.KEYCODE_F1 -> 290
        KeyEvent.KEYCODE_F2 -> 291
        KeyEvent.KEYCODE_F3 -> 292
        KeyEvent.KEYCODE_F4 -> 293
        KeyEvent.KEYCODE_F5 -> 294
        KeyEvent.KEYCODE_F6 -> 295
        KeyEvent.KEYCODE_F7 -> 296
        KeyEvent.KEYCODE_F8 -> 297
        KeyEvent.KEYCODE_F9 -> 298
        KeyEvent.KEYCODE_F10 -> 299
        KeyEvent.KEYCODE_F11 -> 300
        KeyEvent.KEYCODE_F12 -> 301

        KeyEvent.KEYCODE_NUMPAD_0 -> 320
        KeyEvent.KEYCODE_NUMPAD_1 -> 321
        KeyEvent.KEYCODE_NUMPAD_2 -> 322
        KeyEvent.KEYCODE_NUMPAD_3 -> 323
        KeyEvent.KEYCODE_NUMPAD_4 -> 324
        KeyEvent.KEYCODE_NUMPAD_5 -> 325
        KeyEvent.KEYCODE_NUMPAD_6 -> 326
        KeyEvent.KEYCODE_NUMPAD_7 -> 327
        KeyEvent.KEYCODE_NUMPAD_8 -> 328
        KeyEvent.KEYCODE_NUMPAD_9 -> 329
        KeyEvent.KEYCODE_NUMPAD_DOT -> 330
        KeyEvent.KEYCODE_NUMPAD_DIVIDE -> 331
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> 332
        KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> 333
        KeyEvent.KEYCODE_NUMPAD_ADD -> 334
        KeyEvent.KEYCODE_NUMPAD_ENTER -> 335
        KeyEvent.KEYCODE_NUMPAD_EQUALS -> 336
        KeyEvent.KEYCODE_NUMPAD_COMMA -> 44

        else -> null
    }

    /** GLFW modifier bit mask for a `KeyEvent.getMetaState()` value. */
    fun mods(metaState: Int): Int {
        var mods = 0
        if (metaState and KeyEvent.META_SHIFT_ON != 0) mods = mods or MOD_SHIFT
        if (metaState and KeyEvent.META_CTRL_ON != 0) mods = mods or MOD_CONTROL
        if (metaState and KeyEvent.META_ALT_ON != 0) mods = mods or MOD_ALT
        if (metaState and KeyEvent.META_META_ON != 0) mods = mods or MOD_SUPER
        if (metaState and KeyEvent.META_CAPS_LOCK_ON != 0) mods = mods or MOD_CAPS_LOCK
        if (metaState and KeyEvent.META_NUM_LOCK_ON != 0) mods = mods or MOD_NUM_LOCK
        return mods
    }

    fun isModifier(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_SHIFT_LEFT,
        KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_CTRL_LEFT,
        KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT,
        KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_META_LEFT,
        KeyEvent.KEYCODE_META_RIGHT,
        -> true

        else -> false
    }
}
