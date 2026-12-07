package com.fograin.launcher.game

import android.util.Log
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/**
 * Small JSON store for the `:game` process.
 *
 * Files live under `filesDir/game/` and are private to the app. Writes are
 * temp-file + fsync + rename so a kill during a slider drag cannot leave a
 * truncated settings file; a corrupt file falls back to defaults and is only
 * overwritten on the next explicit save.
 *
 * All methods do file I/O and must be called off the UI thread.
 */
class GameStore(filesDir: File) {
    private val gameDir = File(filesDir, GAME_DIR)
    private val settingsFile = File(gameDir, SETTINGS_FILE)
    private val controlsDir = File(gameDir, CONTROLS_DIR)
    private val layoutFile = File(controlsDir, DEFAULT_LAYOUT_FILE)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun loadSettings(seed: GameSettings): GameSettings {
        if (!settingsFile.isFile) return seed.normalized()
        return try {
            json.decodeFromString(GameSettings.serializer(), settingsFile.readText())
                .normalized()
        } catch (error: Throwable) {
            Log.w(TAG, "settings.json is unreadable; using launcher defaults", error)
            seed.normalized()
        }
    }

    fun saveSettings(settings: GameSettings) {
        writeAtomic(settingsFile, json.encodeToString(GameSettings.serializer(), settings.normalized()))
    }

    fun loadLayout(): ControlLayout {
        if (!layoutFile.isFile) {
            val fallback = DefaultControls.layout()
            saveLayout(fallback)
            return fallback
        }
        return try {
            val decoded = json.decodeFromString(ControlLayout.serializer(), layoutFile.readText())
            if (decoded.schema < ControlLayout.SCHEMA) {
                // Old schemas positioned controls in viewport fractions and
                // did not have the mouse caps. Restore the built-in geometry
                // and keep the user's per-group visibility.
                val migrated = migrateLegacy(decoded)
                saveLayout(migrated)
                migrated
            } else {
                decoded.normalized()
            }
        } catch (error: Throwable) {
            Log.w(TAG, "controls/default.json is unreadable; restoring the default", error)
            val fallback = DefaultControls.layout()
            saveLayout(fallback)
            fallback
        }
    }

    /** Keeps group visibility from a schema 1 file, resets geometry to dp. */
    private fun migrateLegacy(legacy: ControlLayout): ControlLayout {
        val visibility = legacy.groups.associate { it.id to it.visible }
        val fallback = DefaultControls.layout()
        return fallback.copy(
            groups = fallback.groups.map { group ->
                group.copy(visible = visibility[group.id] ?: true)
            },
        ).normalized()
    }

    fun saveLayout(layout: ControlLayout) {
        writeAtomic(
            layoutFile,
            json.encodeToString(ControlLayout.serializer(), layout.normalized()),
        )
    }

    /** Restores and persists the built-in layout. */
    fun resetLayout(): ControlLayout {
        val fallback = DefaultControls.layout()
        saveLayout(fallback)
        return fallback
    }

    private fun writeAtomic(file: File, text: String) {
        synchronized(this) {
            val parent = file.parentFile ?: return
            if (!parent.isDirectory && !parent.mkdirs()) {
                Log.w(TAG, "cannot create ${parent.absolutePath}")
                return
            }
            val temporary = File(parent, "${file.name}.tmp")
            try {
                FileOutputStream(temporary).use { output ->
                    output.write(text.toByteArray(Charsets.UTF_8))
                    output.flush()
                    output.fd.sync()
                }
                if (!temporary.renameTo(file)) {
                    // rename over an existing file is atomic on the same
                    // filesystem but some FUSE-backed app dirs refuse it.
                    if (file.exists() && !file.delete()) {
                        Log.w(TAG, "cannot replace ${file.absolutePath}")
                        temporary.delete()
                        return
                    }
                    if (!temporary.renameTo(file)) {
                        Log.w(TAG, "cannot move ${temporary.name} into place")
                        temporary.delete()
                    }
                }
            } catch (error: Throwable) {
                Log.w(TAG, "cannot write ${file.absolutePath}", error)
                temporary.delete()
            }
        }
    }

    companion object {
        const val GAME_DIR = "game"
        const val SETTINGS_FILE = "settings.json"
        const val CONTROLS_DIR = "controls"
        const val DEFAULT_LAYOUT_FILE = "default.json"
        private const val TAG = "GameStore"
    }
}
