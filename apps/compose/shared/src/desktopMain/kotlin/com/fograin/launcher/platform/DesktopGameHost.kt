package com.fograin.launcher.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Desktop game host: the process model is the core's (`launch.start` spawns a
 * `java` child), so this class only forwards the intent.
 *
 * Session state stays [GameSessionState.Idle] because the shell observes the
 * core's `game.*` events directly; publishing a second copy here would make
 * every notice appear twice.
 */
class DesktopGameHost(private val core: CoreClient) : GameHost {
    override val capabilities: GameCapabilities = GameCapabilities()

    private val idle = MutableStateFlow<GameSessionState>(GameSessionState.Idle)
    override val sessions: StateFlow<GameSessionState> = idle

    override suspend fun start(request: GameStartRequest) {
        core.rpc(
            "launch.start",
            buildJsonObject {
                put("instanceId", request.instanceId)
                request.accountId?.let { put("accountId", it) }
                request.renderer?.let { put("renderer", it) }
            },
        )
    }

    override suspend fun stop(): Boolean =
        core.rpc("session.stop").booleanOrNull("stopped") == true

    override fun acknowledgeResult() = Unit
}
