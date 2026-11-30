package com.fograin.launcher.game

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GameStoreTest {

    private fun withStore(block: (GameStore, File) -> Unit) {
        val directory = Files.createTempDirectory("fograin-game-store").toFile()
        try {
            block(GameStore(directory), directory)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun settingsSeedIsUsedWhenNoFileExists() = withStore { store, _ ->
        val seed = GameSettings(showFps = true, gestureMode = GameSettings.GESTURE_FIGHT)
        assertEquals(seed.normalized(), store.loadSettings(seed))
    }

    @Test
    fun settingsSurviveARoundTrip() = withStore { store, _ ->
        val settings = GameSettings(
            showFps = true,
            showMemory = true,
            gestureMode = GameSettings.GESTURE_FIGHT,
            mouseSensitivity = 2.5f,
            ballX = 0.2f,
            ballY = 0.7f,
        ).normalized()
        store.saveSettings(settings)
        assertEquals(settings, store.loadSettings(GameSettings()))
    }

    @Test
    fun corruptSettingsFallBackToTheSeed() = withStore { store, directory ->
        val target = File(directory, "${GameStore.GAME_DIR}/${GameStore.SETTINGS_FILE}")
        target.parentFile?.mkdirs()
        target.writeText("{not json")
        val seed = GameSettings(showFps = true)
        assertEquals(seed.normalized(), store.loadSettings(seed))
    }

    @Test
    fun layoutIsSavedResetAndReloaded() = withStore { store, _ ->
        val initial = store.loadLayout()
        assertEquals(DefaultControls.layout().normalized(), initial)

        val hidden = initial.withGroupVisible(DefaultControls.GROUP_DEFAULT, false)
        store.saveLayout(hidden)
        assertEquals(hidden.normalized(), store.loadLayout())
        assertTrue(store.loadLayout().groups.none { it.visible })

        val reset = store.resetLayout()
        assertEquals(DefaultControls.layout().normalized(), reset)
        assertTrue(store.loadLayout().groups.all { it.visible })
    }
}
