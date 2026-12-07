package com.fograin.launcher.game

import com.fograin.launcher.platform.CoreLaunchPlan

/**
 * Embedded runtime contract used by [com.fograin.launcher.GameActivity].
 *
 * The activity owns the surface and the overlay; the runtime owns the JVM and
 * the graphics context. Keeping them behind this interface means the activity
 * never depends on JNI details and the runtime can be replaced by a test
 * double.
 */
interface GameRuntime {
    /** Starts the runtime on a background thread. */
    fun start(plan: CoreLaunchPlan, listener: Listener)

    /** Requests a normal shutdown; may be called from the UI thread. */
    fun stop()

    interface Listener {
        /** A `game.stage.*` i18n key. */
        fun onStage(stage: String)

        /** The game reached its first frame. */
        fun onReady()

        /** Startup failed; [messageKey] is a stable i18n key. */
        fun onFailure(messageKey: String, detail: String?)

        /** The JVM exited on its own with [exitCode]. */
        fun onExit(exitCode: Int)
    }
}

/**
 * Placeholder used until the native `JLI_Launch` bridge is connected.
 *
 * It reports a specific error instead of pretending a session started, so a
 * build that ships without the Android runtime cannot silently "succeed".
 */
object UnavailableGameRuntime : GameRuntime {
    override fun start(plan: CoreLaunchPlan, listener: GameRuntime.Listener) {
        listener.onFailure("error.game.runtime_unavailable", plan.javaHome)
    }

    override fun stop() = Unit
}
