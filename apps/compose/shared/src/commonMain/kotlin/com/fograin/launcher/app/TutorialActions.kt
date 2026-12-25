package com.fograin.launcher.app

import com.fograin.launcher.platform.CoreTutorialState
import com.fograin.launcher.platform.decode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Owns the beginner guide sheet visibility.
 *
 * The guide copy lives in Compose string resources so it follows the selected
 * UI language and translators. The core only remembers completion, which is
 * checked once on startup and written when the sheet closes.
 */
class TutorialActions(private val model: AppModel) {
    /** Opens the guide on demand from the Home menu or another entry point. */
    fun open() {
        model.setState { current ->
            current.copy(tutorial = current.tutorial.copy(open = true))
        }
    }

    /**
     * Shows the guide once for a new data root. The completion marker is
     * written when the sheet closes, so a user who dismisses it is not asked
     * again unless they reopen it from the menu.
     */
    suspend fun openOnFirstRun() {
        if (!model.isCoreAvailable) return
        val completed = try {
            model.core.rpc("tutorial.get").decode<CoreTutorialState>().completed
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            return
        }
        if (!completed) {
            model.setState { current ->
                current.copy(tutorial = current.tutorial.copy(open = true))
            }
        }
    }

    /** Closes the sheet and persists that the guide has been seen. */
    fun close() {
        if (!model.state.value.tutorial.open) return
        model.setState { current ->
            current.copy(tutorial = current.tutorial.copy(open = false))
        }
        model.scope.launch {
            runCatching { model.core.rpc("tutorial.complete") }
        }
    }
}
