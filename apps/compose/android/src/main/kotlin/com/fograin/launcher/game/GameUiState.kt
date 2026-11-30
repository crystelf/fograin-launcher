package com.fograin.launcher.game

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.fograin.launcher.runtime.InputBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class GameDrawer { LEFT, RIGHT }

enum class GameSettingsTab { GAME, TOUCH, MOUSE, DEBUG }

/**
 * Observable state of the in-game overlay, owned by [GameActivity].
 *
 * It also owns persistence: settings are debounced (a slider drag writes once)
 * and layouts are saved immediately because they change rarely. Opening any
 * overlay releases held inputs through [onInputSuspended], so a drawer can
 * never leave W pressed.
 */
class GameUiState(
    private val store: GameStore,
    private val scope: CoroutineScope,
    private var onInputSuspended: () -> Unit = {},
) {
    var stage by mutableStateOf("game.stage.plan")
    var ready by mutableStateOf(false)
    var failureKey by mutableStateOf<String?>(null)
    var failureDetail by mutableStateOf<String?>(null)
    var glInfo by mutableStateOf<List<String>>(emptyList())

    var settings by mutableStateOf(GameSettings())
        private set
    var layout by mutableStateOf(DefaultControls.layout())
        private set

    var drawer by mutableStateOf<GameDrawer?>(null)
    var settingsTab by mutableStateOf(GameSettingsTab.GAME)
    var chatActive by mutableStateOf(false)
    var logOpen by mutableStateOf(false)
    var exitRequested by mutableStateOf(false)
    var resetRequested by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)

    var cursorMode by mutableStateOf(InputBridge.CURSOR_DISABLED)
    var cursorPosition by mutableStateOf(Offset.Zero)
    var fps by mutableStateOf<Int?>(null)
    var memoryMb by mutableStateOf<Int?>(null)

    private var saveJob: Job? = null
    private var settingsTouched = false

    /** True when touches and physical keys should reach the game. */
    val gameInputEnabled: Boolean
        get() = drawer == null && !chatActive && !logOpen && !exitRequested &&
            !resetRequested && failureKey == null

    val cursorVisible: Boolean
        get() = ready && cursorMode == InputBridge.CURSOR_NORMAL

    /** The last loaded-accent value, applied by the activity's theme. */
    var accent by mutableStateOf("auto")

    fun attachInputRelease(block: () -> Unit) {
        onInputSuspended = block
    }

    /** Loads the private store; called off the UI thread result boundary. */
    fun load(seed: GameSettings, accentValue: String) {
        accent = accentValue
        val initial = seed.normalized()
        scope.launch {
            val loadedSettings = withContext(Dispatchers.IO) { store.loadSettings(initial) }
            val loadedLayout = withContext(Dispatchers.IO) { store.loadLayout() }
            if (!settingsTouched) settings = loadedSettings
            layout = loadedLayout
        }
    }

    fun updateSettings(transform: (GameSettings) -> GameSettings) {
        val next = transform(settings).normalized()
        if (next == settings) return
        settingsTouched = true
        settings = next
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) {
            delay(SAVE_DEBOUNCE_MS)
            store.saveSettings(next)
        }
    }

    /**
     * Writes the latest settings now.
     *
     * Called from `onStop`/`confirmExit`, where the debounced writer may still
     * be pending and the activity scope is about to be cancelled. The file is
     * tiny and this is a teardown path, not composition.
     */
    fun flushSettings() {
        saveJob?.cancel()
        runCatching { store.saveSettings(settings) }
    }

    fun updateLayout(transform: (ControlLayout) -> ControlLayout) {
        val next = transform(layout).normalized()
        if (next == layout) return
        layout = next
        scope.launch(Dispatchers.IO) { store.saveLayout(next) }
    }

    fun toggleGroup(groupId: String) {
        val group = layout.group(groupId) ?: return
        updateLayout { it.withGroupVisible(groupId, !group.visible) }
    }

    fun resetLayout() {
        resetRequested = false
        scope.launch {
            val default = withContext(Dispatchers.IO) { store.resetLayout() }
            layout = default
            showNotice(NOTICE_LAYOUT_RESET)
        }
    }

    fun suspendInput() {
        onInputSuspended()
    }

    fun openDrawer(drawerSide: GameDrawer) {
        if (!gameInputEnabled) return
        suspendInput()
        drawer = drawerSide
        if (drawerSide == GameDrawer.RIGHT) settingsTab = GameSettingsTab.GAME
    }

    fun closeDrawer() {
        drawer = null
    }

    fun openChat() {
        if (chatActive || failureKey != null) return
        drawer = null
        suspendInput()
        chatActive = true
    }

    fun closeChat() {
        chatActive = false
    }

    fun openLog() {
        if (logOpen) return
        drawer = null
        chatActive = false
        suspendInput()
        logOpen = true
    }

    fun closeLog() {
        logOpen = false
    }

    fun requestExit() {
        if (exitRequested) return
        drawer = null
        chatActive = false
        logOpen = false
        suspendInput()
        exitRequested = true
    }

    fun cancelExit() {
        exitRequested = false
    }

    fun requestReset() {
        resetRequested = true
    }

    fun cancelReset() {
        resetRequested = false
    }

    fun showNotice(message: String) {
        notice = message
    }

    fun clearNotice() {
        notice = null
    }

    fun fail(messageKey: String, detail: String?) {
        failureKey = messageKey
        failureDetail = detail
        ready = false
    }

    fun markRunning() {
        ready = true
        stage = "game.stage.running"
    }

    companion object {
        const val NOTICE_LAYOUT_RESET = "notice.layout_reset"
        const val NOTICE_CONTROLS_HIDDEN = "notice.controls_hidden"
        private const val SAVE_DEBOUNCE_MS = 180L
    }
}
