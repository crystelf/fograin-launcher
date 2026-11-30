package com.fograin.launcher.game

import com.fograin.launcher.platform.CoreAndroidSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GameSettingsTest {

    @Test
    fun defaultsAreValid() {
        val settings = GameSettings().normalized()
        assertEquals(GameSettings.SCHEMA, settings.schema)
        assertEquals(GameSettings.GESTURE_BUILD, settings.gestureMode)
        assertEquals(GameSettings.LONG_PRESS_ATTACK, settings.longPressAction)
        assertTrue(settings.showTouchControls)
        assertTrue(settings.keepScreenOn)
        assertTrue(settings.ballX in 0f..1f)
    }

    @Test
    fun invalidValuesAreClampedOrReset() {
        val settings = GameSettings(
            gestureMode = "dance",
            longPressAction = "jump",
            mouseSensitivity = 12f,
            cursorSpeed = -3f,
            ballX = 4f,
            ballY = Float.NaN,
        ).normalized()

        assertEquals(GameSettings.GESTURE_BUILD, settings.gestureMode)
        assertEquals(GameSettings.LONG_PRESS_ATTACK, settings.longPressAction)
        assertEquals(GameSettings.MAX_SENSITIVITY, settings.mouseSensitivity)
        assertEquals(GameSettings.MIN_SENSITIVITY, settings.cursorSpeed)
        assertEquals(1f, settings.ballX)
        assertEquals(0.30f, settings.ballY)
    }

    @Test
    fun launcherAndroidConfigSeedsTheStore() {
        val core = CoreAndroidSettings(
            showFps = true,
            showMemory = true,
            gestureMode = "fight",
            longPressAction = "use",
            mouseSpeed = 2f,
            cursorSpeed = 0.5f,
        )
        val settings = GameSettings.fromCore(core)
        assertTrue(settings.showFps)
        assertTrue(settings.showMemory)
        assertEquals(GameSettings.GESTURE_FIGHT, settings.gestureMode)
        assertEquals(GameSettings.LONG_PRESS_USE, settings.longPressAction)
        assertEquals(2f, settings.mouseSensitivity)
        assertEquals(0.5f, settings.cursorSpeed)
    }

    @Test
    fun missingCoreSectionUsesDefaults() {
        val settings = GameSettings.fromCore(null)
        assertEquals(GameSettings(), settings)
    }
}
