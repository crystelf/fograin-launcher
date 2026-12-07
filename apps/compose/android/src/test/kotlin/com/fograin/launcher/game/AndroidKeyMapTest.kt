package com.fograin.launcher.game

import android.view.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidKeyMapTest {

    @Test
    fun lettersAndDigitsMapToGlfwKeys() {
        assertEquals('W'.code, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_W))
        assertEquals('A'.code, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_A))
        assertEquals('0'.code, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_0))
        assertEquals('9'.code, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_9))
    }

    @Test
    fun editingAndNavigationKeysMap() {
        assertEquals(GlfwKeys.SPACE, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_SPACE))
        assertEquals(GlfwKeys.ENTER, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_ENTER))
        assertEquals(GlfwKeys.BACKSPACE, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_DEL))
        assertEquals(GlfwKeys.ESCAPE, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_ESCAPE))
        assertEquals(GlfwKeys.LEFT, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(290, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_F1))
        assertEquals(301, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_F12))
        assertNull(AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_VOLUME_UP))
        assertNull(AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_HOME))
    }

    @Test
    fun modifiersAreReportedSeparately() {
        assertEquals(GlfwKeys.LEFT_SHIFT, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_SHIFT_LEFT))
        assertEquals(GlfwKeys.LEFT_CONTROL, AndroidKeyMap.toGlfw(KeyEvent.KEYCODE_CTRL_LEFT))
        assertTrue(AndroidKeyMap.isModifier(KeyEvent.KEYCODE_SHIFT_RIGHT))
        assertFalse(AndroidKeyMap.isModifier(KeyEvent.KEYCODE_W))
    }

    @Test
    fun metaStateBecomesGlfwModifierBits() {
        val shiftAndControl = KeyEvent.META_SHIFT_ON or KeyEvent.META_CTRL_ON
        val mods = AndroidKeyMap.mods(shiftAndControl)
        assertTrue(mods and AndroidKeyMap.MOD_SHIFT != 0)
        assertTrue(mods and AndroidKeyMap.MOD_CONTROL != 0)
        assertEquals(0, mods and AndroidKeyMap.MOD_ALT)
    }
}
