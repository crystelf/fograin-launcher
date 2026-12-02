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
        val seed = GameSettings(showFps = true, lookSensitivity = 1.8f)
        assertEquals(seed.normalized(), store.loadSettings(seed))
    }

    @Test
    fun settingsSurviveARoundTrip() = withStore { store, _ ->
        val settings = GameSettings(
            showFps = true,
            lookSensitivity = 2.5f,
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
    fun legacyLayoutKeepsVisibilityButResetsGeometry() = withStore { store, directory ->
        val target = File(directory, "${GameStore.GAME_DIR}/${GameStore.CONTROLS_DIR}/" +
            GameStore.DEFAULT_LAYOUT_FILE)
        target.parentFile?.mkdirs()
        target.writeText(
            """{"schema":2,"id":"default","name":"Default","groups":[""" +
                """{"id":"default","name":"Default","visible":false,""" +
                """"controls":[{"type":"button","id":"legacy","x":10,"y":20,""" +
                """"w":100,"h":100}]}]}""",
        )

        val loaded = store.loadLayout()
        assertEquals(ControlLayout.SCHEMA, loaded.schema)
        assertTrue(loaded.groups.none { it.visible }, "group visibility carries over")
        assertTrue(
            loaded.groups.flatMap { it.controls }.none { it.id == "legacy" },
            "old geometry is replaced by the current default",
        )
        assertEquals(
            DefaultControls.layout().normalized().groups.first().controls.map { it.id },
            loaded.groups.first().controls.map { it.id },
        )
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
