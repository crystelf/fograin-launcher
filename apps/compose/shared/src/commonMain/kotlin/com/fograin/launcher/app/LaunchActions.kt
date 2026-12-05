package com.fograin.launcher.app

import com.fograin.launcher.model.Instance
import com.fograin.launcher.model.InstanceFormat
import com.fograin.launcher.platform.CoreEvent
import com.fograin.launcher.platform.GameSessionState
import com.fograin.launcher.platform.GameStartRequest
import com.fograin.launcher.platform.coreErrorCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * One game session at a time: launch, stop, and the session updates that keep
 * [AppUiState.sessionRunning] honest.
 *
 * The platform-specific work happens behind [AppModel.gameHost]; this class
 * only owns the UI state and the user-facing notices. Desktop additionally
 * receives the core's `game.*` events through [onEvent], while Android
 * reports a `GameActivity` result through [onSessionState].
 *
 * `install.start` for an incomplete instance is delegated to
 * [DownloadsActions.beginCompletion] so the download bookkeeping stays in one
 * place.
 */
class LaunchActions(private val model: AppModel) {

    private var stopRequested = false

    fun start(instance: Instance) {
        model.setState { it.copy(currentInstanceId = instance.id) }
        if (!instance.isInstalled) {
            if (model.downloads.isDownloading(instance)) {
                model.showNotice("“${instance.name}”的资源仍在下载，请稍候再启动")
            } else {
                model.downloads.beginCompletion(instance)
            }
            return
        }
        if (model.state.value.sessionRunning) {
            model.showError("无法启动游戏", "已经有一个游戏在运行了。")
            return
        }
        if (model.state.value.isSessionLoading) return
        val accountId = model.selectedAccountId
        if (accountId == null) {
            model.showNotice("请先添加一个账户")
            model.account.open()
            return
        }
        launch(instance, accountId)
    }

    private fun launch(instance: Instance, accountId: String) {
        model.setState {
            it.copy(
                isSessionLoading = true,
                gameStage = STAGE_PLAN,
            )
        }
        model.scope.launch {
            try {
                model.gameHost.start(
                    GameStartRequest(
                        instanceId = instance.id,
                        accountId = accountId,
                        instanceName = instance.name,
                        versionLine = instance.versionLine,
                        loaderKind = instance.loader.name.lowercase(),
                    ),
                )
                // Keep the spinner until `game.started` (desktop) or
                // `GameSessionState.Running` (Android) arrives.
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                model.setState { it.copy(isSessionLoading = false, gameStage = null) }
                model.showError("无法启动“${instance.name}”", error)
            }
        }
    }

    fun stop() {
        if (!model.state.value.sessionRunning) {
            model.showNotice("没有正在运行的游戏")
            return
        }
        stopRequested = true
        model.scope.launch {
            try {
                if (!model.gameHost.stop()) {
                    stopRequested = false
                    model.showNotice("没有正在运行的游戏")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                stopRequested = false
                model.showError("无法停止游戏", error)
            }
        }
    }

    /**
     * Session updates from the injected host.
     *
     * Desktop publishes [GameSessionState.Idle] forever (its session state
     * comes from [onEvent]); Android publishes the `:game` lifecycle here.
     */
    fun onSessionState(session: GameSessionState) {
        when (session) {
            GameSessionState.Idle -> Unit

            is GameSessionState.Preparing -> model.setState {
                it.copy(isSessionLoading = true, gameStage = session.stage)
            }

            is GameSessionState.Starting -> model.setState {
                it.copy(
                    isSessionLoading = true,
                    gameStage = session.stage,
                    gameLogPath = session.logPath,
                )
            }

            is GameSessionState.Running -> {
                stopRequested = false
                model.setState {
                    it.copy(
                        sessionRunning = true,
                        isSessionLoading = false,
                        gameStage = null,
                        gameLogPath = session.logPath,
                    )
                }
                model.showNotice("游戏已启动", Notice.Tone.SUCCESS)
            }

            is GameSessionState.Exited -> {
                val wasStopped = stopRequested
                stopRequested = false
                model.setState {
                    it.copy(
                        sessionRunning = false,
                        isSessionLoading = false,
                        gameStage = null,
                        gameLogPath = session.logPath,
                    )
                }
                if (wasStopped) {
                    model.showNotice("游戏已停止")
                } else if (session.canceled) {
                    model.showNotice("已取消启动")
                } else if (session.code == 0) {
                    val minutes = (session.playSeconds / 60)
                        .coerceAtMost(Int.MAX_VALUE.toLong())
                        .toInt()
                    model.showNotice(
                        "游戏已退出（${InstanceFormat.playTime(minutes)}）",
                        Notice.Tone.SUCCESS,
                    )
                } else {
                    model.showError(
                        "游戏异常退出",
                        "游戏进程以代码 ${session.code ?: "signal"} 结束。",
                        session.logPath?.let { "日志：$it" }
                            ?: "请查看实例目录 logs/ 下的最新日志。",
                    )
                }
                model.gameHost.acknowledgeResult()
                model.scope.launch { model.refreshCoreData() }
            }

            is GameSessionState.Failed -> {
                stopRequested = false
                model.setState {
                    it.copy(
                        sessionRunning = false,
                        isSessionLoading = false,
                        gameStage = null,
                        gameLogPath = session.logPath,
                    )
                }
                model.showError(
                    "游戏启动失败",
                    coreErrorCopy(session.messageKey, session.detail),
                    session.detail ?: session.logPath,
                )
                model.gameHost.acknowledgeResult()
            }
        }
    }

    /** `game.*` events from the 250 ms pump; Android sessions use [onSessionState]. */
    fun onEvent(event: CoreEvent) {
        when (event) {
            is CoreEvent.GameStarted -> {
                stopRequested = false
                model.setState {
                    it.copy(
                        sessionRunning = true,
                        isSessionLoading = false,
                    )
                }
                model.showNotice("游戏已启动，进程 ${event.pid ?: 0}", Notice.Tone.SUCCESS)
            }

            is CoreEvent.GameWindowReady -> Unit

            // Log lines land in the core's recent-log buffer; the diagnostics
            // page renders them.
            is CoreEvent.GameLine -> Unit

            is CoreEvent.GameExited -> {
                val wasStopped = stopRequested
                stopRequested = false
                model.setState {
                    it.copy(
                        sessionRunning = false,
                        isSessionLoading = false,
                    )
                }
                if (wasStopped) {
                    model.showNotice("游戏已停止")
                } else if (event.exitCode == 0) {
                    val minutes = (event.playSeconds / 60).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    model.showNotice(
                        "游戏已退出（${InstanceFormat.playTime(minutes)}）",
                        Notice.Tone.SUCCESS,
                    )
                } else {
                    // Analyze the crash before showing the alert so the
                    // message names a likely cause instead of only a path.
                    model.scope.launch {
                        val analysis = model.diag.prefillCrash(event.instanceId)
                        val finding = analysis?.findings?.firstOrNull()
                        val detail = if (finding != null) {
                            "${finding.title}：${finding.body}\n\n" +
                                "打开实例设置 → 日志与诊断 查看完整分析与日志。"
                        } else {
                            analysis?.summary
                                ?: "请查看实例目录 logs/ 下的最新日志。"
                        }
                        model.showError(
                            "游戏异常退出",
                            "游戏进程以代码 ${event.exitCode ?: "signal"} 结束。",
                            detail,
                        )
                    }
                }
                model.scope.launch { model.refreshCoreData() }
            }

            else -> Unit
        }
    }

    companion object {
        /** Stage keys the UI localizes; keep in sync with `GameHost`. */
        const val STAGE_PLAN = "game.stage.plan"
    }
}
