package com.fograin.launcher.game

import android.os.Process
import com.fograin.launcher.platform.CoreLaunchPlan
import com.fograin.launcher.runtime.VMLauncher

/**
 * Embedded JVM runtime.
 *
 * `JLI_Launch` blocks until the JVM exits, so it runs on a dedicated thread
 * with a large stack (the JVM's launcher code uses several hundred KiB before
 * the main thread is created). The activity's main thread only renders.
 *
 * Stopping is process-level: the launcher process cannot call `System.exit`
 * inside the embedded JVM, and killing `:game` is the documented behaviour of
 * the separate process. The 400 ms delay lets `GameActivity` write
 * `game-session-result.json` first.
 */
class JvmGameRuntime : GameRuntime {
    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var stopping = false

    override fun start(plan: CoreLaunchPlan, listener: GameRuntime.Listener) {
        if (worker != null) {
            listener.onFailure("error.launch.already_running", "a JVM is already running")
            return
        }
        val jvmLibrary = plan.jvmLibrary
        if (jvmLibrary.isNullOrBlank()) {
            listener.onFailure("error.launch.jvm_library", plan.javaHome)
            return
        }
        listener.onStage(STAGE_JVM)
        val body = Runnable {
            try {
                val exitCode = VMLauncher.launch(
                    jvmLibrary = jvmLibrary,
                    jliLibrary = plan.jliLibrary,
                    workingDirectory = plan.gameDir,
                    logFile = plan.logFile,
                    jvmArgs = plan.jvmArgs.toTypedArray(),
                    mainClass = plan.mainClass,
                    gameArgs = plan.gameArgs.toTypedArray(),
                    environment = plan.env,
                )
                if (!stopping) {
                    listener.onExit(exitCode)
                }
            } catch (error: Throwable) {
                if (!stopping) {
                    listener.onFailure("error.launch.jvm_launch", error.message)
                }
            }
        }
        // A large stack is required by the JVM launcher before it creates its
        // own threads; the platform default (1 MiB) is not enough.
        val thread = Thread(null, body, "fograin-jvm", JVM_STACK_BYTES)
        worker = thread
        thread.start()
    }

    override fun stop() {
        if (stopping) return
        stopping = true
        Thread({
            try {
                Thread.sleep(RESULT_GRACE_MS)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            Process.killProcess(Process.myPid())
        }, "fograin-jvm-stop").start()
    }

    private companion object {
        const val STAGE_JVM = "game.stage.jvm"
        const val RESULT_GRACE_MS = 1_200L
        const val JVM_STACK_BYTES = 16L * 1024 * 1024
    }
}
