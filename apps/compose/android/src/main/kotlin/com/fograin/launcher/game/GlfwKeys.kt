package com.fograin.launcher.game

/**
 * GLFW key and mouse-button codes used by the control layout.
 *
 * Values come from the GLFW 3.3/3.4 headers (`GLFW_KEY_*`), which LWJGL passes
 * through unchanged. Keeping the table here means layout JSON stores readable
 * names (`"W"`, `"SPACE"`) rather than magic numbers.
 */
object GlfwKeys {
    const val NAME_SPACE = "SPACE"
    const val NAME_LEFT_SHIFT = "LEFT_SHIFT"
    const val NAME_LEFT_CONTROL = "LEFT_CONTROL"
    const val NAME_ESCAPE = "ESCAPE"
    const val NAME_ENTER = "ENTER"
    const val NAME_BACKSPACE = "BACKSPACE"
    const val NAME_TAB = "TAB"
    const val NAME_E = "E"
    const val NAME_T = "T"
    const val NAME_W = "W"
    const val NAME_A = "A"
    const val NAME_S = "S"
    const val NAME_D = "D"

    const val SPACE = 32
    const val ESCAPE = 256
    const val ENTER = 257
    const val T = 84
    const val TAB = 258
    const val BACKSPACE = 259
    const val INSERT = 260
    const val DELETE = 261
    const val RIGHT = 262
    const val LEFT = 263
    const val DOWN = 264
    const val UP = 265
    const val PAGE_UP = 266
    const val PAGE_DOWN = 267
    const val HOME = 268
    const val END = 269
    const val CAPS_LOCK = 280
    const val SCROLL_LOCK = 281
    const val NUM_LOCK = 282
    const val PRINT_SCREEN = 283
    const val PAUSE = 284
    const val LEFT_SHIFT = 340
    const val LEFT_CONTROL = 341
    const val LEFT_ALT = 342
    const val LEFT_SUPER = 343
    const val RIGHT_SHIFT = 344
    const val RIGHT_CONTROL = 345
    const val RIGHT_ALT = 346
    const val RIGHT_SUPER = 347
    const val MENU = 348

    const val MOUSE_LEFT = 0
    const val MOUSE_RIGHT = 1
    const val MOUSE_MIDDLE = 2

    private val byName: Map<String, Int> = buildMap {
        // Printable ASCII: GLFW uses the code point for letters and digits.
        for (code in 'A'.code..'Z'.code) put(code.toChar().toString(), code)
        for (code in '0'.code..'9'.code) put(code.toChar().toString(), code)
        put("SPACE", SPACE)
        put("APOSTROPHE", 39)
        put("COMMA", 44)
        put("MINUS", 45)
        put("PERIOD", 46)
        put("SLASH", 47)
        put("SEMICOLON", 59)
        put("EQUAL", 61)
        put("LEFT_BRACKET", 91)
        put("BACKSLASH", 92)
        put("RIGHT_BRACKET", 93)
        put("GRAVE_ACCENT", 96)
        put("ESCAPE", ESCAPE)
        put("ENTER", ENTER)
        put("TAB", TAB)
        put("BACKSPACE", BACKSPACE)
        put("INSERT", INSERT)
        put("DELETE", DELETE)
        put("RIGHT", RIGHT)
        put("LEFT", LEFT)
        put("DOWN", DOWN)
        put("UP", UP)
        put("PAGE_UP", PAGE_UP)
        put("PAGE_DOWN", PAGE_DOWN)
        put("HOME", HOME)
        put("END", END)
        put("CAPS_LOCK", CAPS_LOCK)
        put("SCROLL_LOCK", SCROLL_LOCK)
        put("NUM_LOCK", NUM_LOCK)
        put("PRINT_SCREEN", PRINT_SCREEN)
        put("PAUSE", PAUSE)
        put("LEFT_SHIFT", LEFT_SHIFT)
        put("LEFT_CONTROL", LEFT_CONTROL)
        put("LEFT_ALT", LEFT_ALT)
        put("LEFT_SUPER", LEFT_SUPER)
        put("RIGHT_SHIFT", RIGHT_SHIFT)
        put("RIGHT_CONTROL", RIGHT_CONTROL)
        put("RIGHT_ALT", RIGHT_ALT)
        put("RIGHT_SUPER", RIGHT_SUPER)
        put("MENU", MENU)
        for (index in 1..25) put("F$index", 289 + index)
        for (index in 0..9) put("KP_$index", 320 + index)
        put("KP_DECIMAL", 330)
        put("KP_DIVIDE", 331)
        put("KP_MULTIPLY", 332)
        put("KP_SUBTRACT", 333)
        put("KP_ADD", 334)
        put("KP_ENTER", 335)
        put("KP_EQUAL", 336)
        // Friendly aliases used by hand-written layouts.
        put("ESC", ESCAPE)
        put("RETURN", ENTER)
        put("SPACEBAR", SPACE)
        put("CONTROL", LEFT_CONTROL)
        put("CTRL", LEFT_CONTROL)
        put("SHIFT", LEFT_SHIFT)
        put("ALT", LEFT_ALT)
    }

    private val mouseByName: Map<String, Int> = mapOf(
        "LEFT" to MOUSE_LEFT,
        "RIGHT" to MOUSE_RIGHT,
        "MIDDLE" to MOUSE_MIDDLE,
        "0" to MOUSE_LEFT,
        "1" to MOUSE_RIGHT,
        "2" to MOUSE_MIDDLE,
    )

    /** Looks up a GLFW key by name; `null` for an unknown name. */
    fun key(name: String): Int? = byName[name.trim().uppercase()]

    /** Looks up a GLFW mouse button by name; `null` for an unknown name. */
    fun mouseButton(name: String): Int? = mouseByName[name.trim().uppercase()]

    /** True when the name resolves to a modifier key. */
    fun isModifier(name: String): Boolean = when (key(name)) {
        LEFT_SHIFT, RIGHT_SHIFT, LEFT_CONTROL, RIGHT_CONTROL,
        LEFT_ALT, RIGHT_ALT, LEFT_SUPER, RIGHT_SUPER,
        -> true

        else -> false
    }
}
