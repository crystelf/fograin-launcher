package com.fograin.launcher.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlfwKeysTest {

    @Test
    fun lettersAndDigitsUseAsciiCodes() {
        assertEquals('W'.code, GlfwKeys.key("W"))
        assertEquals('W'.code, GlfwKeys.key("w"))
        assertEquals('W'.code, GlfwKeys.key(GlfwKeys.NAME_W))
        assertEquals('0'.code, GlfwKeys.key("0"))
        assertEquals('9'.code, GlfwKeys.key("9"))
    }

    @Test
    fun namedKeysMapToGlfwConstants() {
        assertEquals(32, GlfwKeys.key("SPACE"))
        assertEquals(256, GlfwKeys.key("ESCAPE"))
        assertEquals(257, GlfwKeys.key("ENTER"))
        assertEquals(340, GlfwKeys.key("LEFT_SHIFT"))
        assertEquals(341, GlfwKeys.key("CTRL"))
        assertEquals(290, GlfwKeys.key("F1"))
        assertEquals(301, GlfwKeys.key("F12"))
        assertEquals(320, GlfwKeys.key("KP_0"))
        assertNull(GlfwKeys.key("NOT_A_KEY"))
    }

    @Test
    fun mouseButtonsAndModifiersResolve() {
        assertEquals(0, GlfwKeys.mouseButton("left"))
        assertEquals(1, GlfwKeys.mouseButton("RIGHT"))
        assertEquals(2, GlfwKeys.mouseButton("middle"))
        assertNull(GlfwKeys.mouseButton("side"))
        assertTrue(GlfwKeys.isModifier("LEFT_SHIFT"))
        assertFalse(GlfwKeys.isModifier("W"))
    }
}
