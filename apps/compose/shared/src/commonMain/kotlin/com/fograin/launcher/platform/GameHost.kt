package com.fograin.launcher.platform

import kotlinx.coroutines.flow.StateFlow

/**
 * Platform-independent game session entry point.
 *
 * The launcher UI only ever starts a game through this interface, so
 * `commonMain` never needs to know whether the platform spawns a `java` child
 * (desktop) or boots an embedded JVM in the `:game` process (Android).
 *
 * Implementations are injected from the shell:
 * - desktop `Main.kt` creates [com.fograin.launcher.platform.DesktopGameHost];
 * - Android `MainActivity` creates `AndroidGameHost`.
 */
interface GameHost {
    /** What the current platform can do; the settings surface reads this. */
    val capabilities: GameCapabilities

    /**
     * Session lifecycle. Desktop stays [GameSessionState.Idle] and keeps using
     * the core's `game.*` events; Android drives this flow from
     * `GameActivity`'s result.
     */
    val sessions: StateFlow<GameSessionState>

    /**
     * Starts a session.
     *
     * Throws [CoreException] for a user-visible failure (and the implementation
     * also publishes [GameSessionState.Failed] so a caller that loses the
     * exception still shows the error).
     */
    suspend fun start(request: GameStartRequest)

    /**
     * Requests a stop.
     *
     * @return `true` when a session was running and a stop was requested.
     */
    suspend fun stop(): Boolean

    /** Clears a terminal [GameSessionState] after the UI showed it. */
    fun acknowledgeResult()
}

/** Capabilities of the shell that hosts the game. */
data class GameCapabilities(
    /** The JVM runs inside the app process instead of as a child process. */
    val embeddedRuntime: Boolean = false,
    // TODO(android): add a renderer capability again when Krypton and
    // Vulkan (Zink) pass device validation. 0.2.0 always uses GL4ES.
    /** Touch controls and the in-game overlay exist. */
    val touchControls: Boolean = false,
    /** The in-game settings drawer exists. */
    val inGameSettings: Boolean = false,
)

/** Everything the launcher knows before a plan is built. */
data class GameStartRequest(
    val instanceId: String,
    val accountId: String? = null,
    /** Renderer id from `[android] renderer`; `null` uses the config. */
    val renderer: String? = null,
    /** Display name for the launch screen; empty falls back to a generic title. */
    val instanceName: String = "",
    /** `1.21.1 · Fabric 0.16.9`, shown under the name while the JVM boots. */
    val versionLine: String = "",
    /** Wire name of the instance loader (`fabric`, `neoforge`, …). */
    val loaderKind: String = "vanilla",
)

/**
 * Session state shared by both shells.
 *
 * `stage` values are i18n keys (`game.stage.*`), never user-visible text.
 */
sealed interface GameSessionState {
    data object Idle : GameSessionState

    /** Resolving the runtime or writing the launch plan. */
    data class Preparing(
        val instanceId: String,
        val stage: String,
    ) : GameSessionState

    /** The JVM/graphics is coming up. */
    data class Starting(
        val instanceId: String,
        val stage: String,
        val logPath: String? = null,
    ) : GameSessionState

    data class Running(
        val instanceId: String,
        val startedAtMs: Long,
        val logPath: String? = null,
    ) : GameSessionState

    data class Exited(
        val instanceId: String,
        val code: Int?,
        val playSeconds: Long,
        val logPath: String? = null,
        /** The launch was canceled before the game became playable. */
        val canceled: Boolean = false,
    ) : GameSessionState

    data class Failed(
        val instanceId: String,
        val messageKey: String,
        val detail: String? = null,
        val logPath: String? = null,
    ) : GameSessionState
}

/**
 * Host used by previews and tests: starting a game is a programming error
 * because both real shells inject their own implementation.
 */
object NoopGameHost : GameHost {
    override val capabilities: GameCapabilities = GameCapabilities()
    private val state = kotlinx.coroutines.flow.MutableStateFlow<GameSessionState>(GameSessionState.Idle)
    override val sessions: StateFlow<GameSessionState> = state

    override suspend fun start(request: GameStartRequest) {
        throw UnsupportedOperationException("no game host was injected for ${request.instanceId}")
    }

    override suspend fun stop(): Boolean = false

    override fun acknowledgeResult() = Unit
}
