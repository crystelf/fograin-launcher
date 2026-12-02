package com.fograin.launcher.game

import com.fograin.launcher.platform.CoreAndroidSettings
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * In-game settings owned by the `:game` process.
 *
 * The overlay deliberately exposes only two controls: the FPS readout and the
 * look sensitivity. Touch input itself has no modes — dragging empty space
 * turns the camera, and the on-screen left/right mouse keys are held for
 * mining and placing.
 *
 * The launcher's `[android]` config seeds this on first launch; after that the
 * file is authoritative so dragging a slider does not write `launcher.toml`
 * from a second process. Renderer/runtime selection stays a launcher setting.
 */
@Serializable
data class GameSettings(
    val schema: Int = SCHEMA,
    val showFps: Boolean = false,
    val showTouchControls: Boolean = true,
    /** Camera sensitivity for finger drags (and the on-screen mouse keys). */
    @SerialName("mouseSensitivity")
    val lookSensitivity: Float = 1f,
    /** Floating ball centre, normalized to the safe drawing area. */
    val ballX: Float = 0.93f,
    val ballY: Float = 0.30f,
) {
    /** Applies ranges and the same clamps as the Rust config. */
    fun normalized(): GameSettings = copy(
        schema = SCHEMA,
        lookSensitivity = clampFinite(
            lookSensitivity,
            MIN_SENSITIVITY,
            MAX_SENSITIVITY,
            1f,
        ),
        ballX = clampFinite(ballX, 0f, 1f, 0.93f),
        ballY = clampFinite(ballY, 0f, 1f, 0.30f),
    )

    companion object {
        const val SCHEMA = 3

        const val MIN_SENSITIVITY = 0.2f
        const val MAX_SENSITIVITY = 3f

        /**
         * Maps the launcher `[android]` defaults. Fields that no longer exist
         * in game (gesture mode, cursor speed, memory readout) are ignored.
         */
        fun fromCore(core: CoreAndroidSettings?): GameSettings = GameSettings(
            showFps = core?.showFps ?: false,
            lookSensitivity = core?.mouseSpeed ?: 1f,
        ).normalized()

        private fun clampFinite(value: Float, min: Float, max: Float, fallback: Float): Float {
            if (value.isNaN() || value.isInfinite()) return fallback
            return value.coerceIn(min, max)
        }
    }
}