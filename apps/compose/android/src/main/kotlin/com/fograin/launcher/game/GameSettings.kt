package com.fograin.launcher.game

import com.fograin.launcher.platform.CoreAndroidSettings
import kotlinx.serialization.Serializable

/**
 * In-game settings owned by the `:game` process.
 *
 * The launcher's `[android]` config seeds this on first launch; after that the
 * file is authoritative so dragging a slider does not write `launcher.toml`
 * from a second process. Renderer/runtime selection stays a launcher setting.
 */
@Serializable
data class GameSettings(
    val schema: Int = SCHEMA,
    val showFps: Boolean = false,
    val showMemory: Boolean = false,
    val keepScreenOn: Boolean = true,
    val maxRefreshRate: Boolean = true,
    val showTouchControls: Boolean = true,
    val gestureMode: String = GESTURE_BUILD,
    val longPressAction: String = LONG_PRESS_ATTACK,
    val blockLeftHalf: Boolean = false,
    val swipeAcceleration: Boolean = true,
    val mouseSensitivity: Float = 1f,
    val cursorSpeed: Float = 1f,
    val logAutoScroll: Boolean = true,
    /** Floating ball centre, normalized to the safe drawing area. */
    val ballX: Float = 0.93f,
    val ballY: Float = 0.30f,
) {
    /** Applies enum fallbacks and the same clamps as the Rust config. */
    fun normalized(): GameSettings = copy(
        schema = SCHEMA,
        gestureMode = gestureMode.takeIf { it in GESTURE_MODES } ?: GESTURE_BUILD,
        longPressAction = longPressAction.takeIf { it in LONG_PRESS_ACTIONS }
            ?: LONG_PRESS_ATTACK,
        mouseSensitivity = clampFinite(mouseSensitivity, MIN_SENSITIVITY, MAX_SENSITIVITY, 1f),
        cursorSpeed = clampFinite(cursorSpeed, MIN_SENSITIVITY, MAX_SENSITIVITY, 1f),
        ballX = clampFinite(ballX, 0f, 1f, 0.93f),
        ballY = clampFinite(ballY, 0f, 1f, 0.30f),
    )

    val isFightMode: Boolean
        get() = gestureMode == GESTURE_FIGHT

    companion object {
        const val SCHEMA = 1
        const val GESTURE_BUILD = "build"
        const val GESTURE_FIGHT = "fight"
        val GESTURE_MODES = setOf(GESTURE_BUILD, GESTURE_FIGHT)

        const val LONG_PRESS_ATTACK = "attack"
        const val LONG_PRESS_USE = "use"
        val LONG_PRESS_ACTIONS = setOf(LONG_PRESS_ATTACK, LONG_PRESS_USE)

        const val MIN_SENSITIVITY = 0.2f
        const val MAX_SENSITIVITY = 3f

        /** Long-press gesture threshold from the runtime plan (§6.4). */
        const val LONG_PRESS_MS = 400L

        /**
         * Maps the launcher `[android]` defaults. Fields without an in-game
         * equivalent (runtime id, renderer, resolution scale) stay in the
         * launcher config.
         */
        fun fromCore(core: CoreAndroidSettings?): GameSettings = GameSettings(
            showFps = core?.showFps ?: false,
            showMemory = core?.showMemory ?: false,
            keepScreenOn = core?.keepScreenOn ?: true,
            maxRefreshRate = core?.maxRefreshRate ?: true,
            gestureMode = core?.gestureMode ?: GESTURE_BUILD,
            longPressAction = core?.longPressAction ?: LONG_PRESS_ATTACK,
            mouseSensitivity = core?.mouseSpeed ?: 1f,
            cursorSpeed = core?.cursorSpeed ?: 1f,
        ).normalized()

        private fun clampFinite(value: Float, min: Float, max: Float, fallback: Float): Float {
            if (value.isNaN() || value.isInfinite()) return fallback
            return value.coerceIn(min, max)
        }
    }
}
