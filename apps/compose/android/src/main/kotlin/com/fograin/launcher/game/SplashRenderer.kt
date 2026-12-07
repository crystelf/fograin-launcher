package com.fograin.launcher.game

import android.view.Surface
import com.fograin.launcher.runtime.GraphicsBridge

/**
 * Draws the boot splash while the JVM starts.
 *
 * EGL contexts are thread-affine, so the loop runs on its own thread and is the
 * only owner of the surface until it stops. When the game's GLFW stub takes
 * over (M2), it will call [GraphicsBridge] from the game render thread after
 * this loop exits.
 */
class SplashRenderer(
    private val onReady: (Array<String>) -> Unit,
    private val onFailure: (String) -> Unit,
) {
    @Volatile
    private var running = false
    private var thread: Thread? = null

    /** Starts clearing [surface] at display rate; safe to call once per surface. */
    fun start(surface: Surface) {
        if (running) return
        running = true
        val worker = Thread({
            try {
                if (!GraphicsBridge.createSurface(surface)) {
                    onFailure("error.game.graphics_unavailable")
                    return@Thread
                }
                onReady(GraphicsBridge.info())
                while (running) {
                    if (!GraphicsBridge.renderClear(SPLASH_RED, SPLASH_GREEN, SPLASH_BLUE, 1f)) {
                        onFailure("error.game.graphics_lost")
                        break
                    }
                    Thread.sleep(FRAME_INTERVAL_MS)
                }
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                // The context is only current on this thread.
                GraphicsBridge.destroySurface()
                running = false
            }
        }, "fograin-splash")
        thread = worker
        worker.start()
    }

    /** Stops the loop; the surface is destroyed by the render thread. */
    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    private companion object {
        const val FRAME_INTERVAL_MS = 33L
        // Deep forest green: matches the launcher's dark surface, so the
        // transition into the game does not flash white.
        const val SPLASH_RED = 0.04f
        const val SPLASH_GREEN = 0.06f
        const val SPLASH_BLUE = 0.08f
    }
}
