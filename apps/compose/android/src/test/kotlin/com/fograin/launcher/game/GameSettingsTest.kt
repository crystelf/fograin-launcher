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
        assertTrue(settings.showTouchControls)
        assertEquals(1f, settings.lookSensitivity)
        assertTrue(settings.ballX in 0f..1f)
    }

    @Test
    fun invalidValuesAreClampedOrReset() {
        val settings = GameSettings(
            lookSensitivity = 12f,
            ballX = 4f,
            ballY = Float.NaN,
        ).normalized()

        assertEquals(GameSettings.MAX_SENSITIVITY, settings.lookSensitivity)
        assertEquals(1f, settings.ballX)
        assertEquals(0.30f, settings.ballY)
    }

    @Test
    fun launcherAndroidConfigSeedsTheStore() {
        val core = CoreAndroidSettings(
            showFps = true,
            gestureMode = "fight",
            longPressAction = "use",
            mouseSpeed = 2f,
            cursorSpeed = 0.5f,
        )
        val settings = GameSettings.fromCore(core)
        assertTrue(settings.showFps)
        assertEquals(2f, settings.lookSensitivity)
    }

    @Test
    fun missingCoreSectionUsesDefaults() {
        val settings = GameSettings.fromCore(null)
        assertEquals(GameSettings(), settings)
    }
}
