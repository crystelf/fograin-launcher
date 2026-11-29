package com.fograin.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.Surface
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.fograin.launcher.game.GameOverlay
import com.fograin.launcher.game.GameRuntime
import com.fograin.launcher.game.JvmGameRuntime
import com.fograin.launcher.game.SplashRenderer
import com.fograin.launcher.platform.AndroidPlatform
import com.fograin.launcher.platform.AppRuntime
import com.fograin.launcher.platform.CoreLaunchPlan
import com.fograin.launcher.platform.CoreLaunchPlanResponse
import com.fograin.launcher.platform.CoreSessionResult
import com.fograin.launcher.runtime.GraphicsBridge
import com.fograin.launcher.settings.ThemeMode
import com.fograin.launcher.ui.theme.FograinTheme
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.setResourceReaderAndroidContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Full-screen game surface, hosted in its own `:game` process.
 *
 * The process boundary is deliberate: a `System.exit`, native crash or OOM in
 * the embedded JVM kills only this process, while the launcher (and its
 * downloads, tasks and settings) keeps running. The activity reads the plan
 * file written by `AndroidGameHost`, deletes it, and writes
 * `game-session-result.json` before finishing.
 */
@OptIn(ExperimentalResourceApi::class)
class GameActivity : ComponentActivity() {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private var plan: CoreLaunchPlan? = null
    private var stage by mutableStateOf(STAGE_PLAN)
    private var failureKey by mutableStateOf<String?>(null)
    private var failureDetail by mutableStateOf<String?>(null)
    private var ready by mutableStateOf(false)
    private var glInfo: List<String> = emptyList()
    private var finished = false
    private var startedAtMs = 0L
    private var runtimeStarted = false
    private var pendingSurface: Surface? = null
    private var nativeWindowHandle: Long? = null
    private val isGamePlan: Boolean
        get() = plan?.mainClass?.startsWith("net.minecraft.") == true
    private val runtime: GameRuntime = JvmGameRuntime()
    private val splash = SplashRenderer(
        onReady = { info ->
            runOnUiThread {
                glInfo = info.toList()
                ready = true
                stage = STAGE_GRAPHICS
            }
        },
        onFailure = { messageKey ->
            runOnUiThread {
                failureKey = messageKey
                failureDetail = null
            }
        },
    )

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_STOP) {
                runtime.stop()
                finishGame()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // `:game` is a separate process; the platform context and data root
        // must be installed before any shared component reads them.
        AndroidPlatform.install(this)
        // Compose resources resolve their assets through a ContentProvider that
        // Android only creates in the main process. Without this the overlay's
        // `stringResource` throws `MissingResourceException` in `:game`.
        setResourceReaderAndroidContext(applicationContext)
        AppRuntime.dataRoot = AndroidPlatform.installedDataRootOverride()
            ?: (getExternalFilesDir(null) ?: filesDir).absolutePath
        configureWindow()
        startedAtMs = System.currentTimeMillis()
        plan = readPlan(
            intent.getStringExtra(EXTRA_PLAN_JSON),
            intent.getStringExtra(EXTRA_PLAN_PATH),
        )

        setContent {
            FograinTheme(themeMode = ThemeMode.DARK, accent = "auto") {
                BackHandler { if (!finished) showExitRequested = true }
                GameOverlay(
                    plan = plan,
                    stage = stage,
                    failureKey = failureKey,
                    failureDetail = failureDetail,
                    ready = ready,
                    exitRequested = showExitRequested,
                    onCancelExit = { showExitRequested = false },
                    onConfirmExit = {
                        showExitRequested = false
                        runtime.stop()
                        finishGame()
                    },
                    onSurfaceAvailable = { surface ->
                        pendingSurface = surface
                        if (isGamePlan) {
                            startRuntime()
                        } else {
                            splash.start(surface)
                        }
                    },
                    onSurfaceDestroyed = {
                        pendingSurface = null
                        if (!isGamePlan) splash.stop()
                    },
                    glInfo = glInfo,
                )
            }
        }

        // A plan that cannot be read is a launcher bug, not a game crash; the
        // error is reported through the same result file so the host can show
        // it with a recovery action.
        if (plan == null) {
            failureKey = "error.launch.plan_missing"
            failureDetail = intent.getStringExtra(EXTRA_PLAN_PATH)
        } else if (!isGamePlan) {
            // Non-graphic JVM smoke (HelloJvm): no surface is required.
            startRuntime()
        }
    }

    /**
     * Starts the embedded JVM once, handing the current Surface to the game's
     * GLFW shim as `ANativeWindow*`. The shim creates its own EGL window
     * surface, so the splash renderer must not own an EGL context for the same
     * surface; game plans skip the splash entirely.
     */
    private fun startRuntime() {
        if (runtimeStarted) return
        val current = plan ?: return
        val game = isGamePlan
        val surface = pendingSurface
        if (game && surface == null) return
        val env = HashMap(current.env)
        if (game && surface != null) {
            val handle = GraphicsBridge.acquireWindow(surface)
            if (handle == 0L) {
                failureKey = "error.game.graphics_unavailable"
                failureDetail = "ANativeWindow_fromSurface returned NULL"
                return
            }
            nativeWindowHandle = handle
            env["FOGRAIN_NATIVE_WINDOW"] = handle.toString()
        }
        runtimeStarted = true
        runtime.start(
            plan = current.copy(env = env),
            listener = object : GameRuntime.Listener {
                override fun onStage(stage: String) {
                    runOnUiThread { this@GameActivity.stage = stage }
                }

                override fun onReady() {
                    runOnUiThread {
                        ready = true
                        stage = STAGE_RUNNING
                    }
                }

                override fun onFailure(messageKey: String, detail: String?) {
                    runOnUiThread {
                        failureKey = messageKey
                        failureDetail = detail
                    }
                }

                override fun onExit(exitCode: Int) {
                    runOnUiThread {
                        if (exitCode == 0) {
                            finishGame()
                        } else {
                            failureKey = "error.launch.exit_code"
                            failureDetail = "exit code $exitCode"
                        }
                    }
                }
            },
        )
        if (game) {
            // JvmGameRuntime.start only spawns the JVM thread; the game window
            // appears asynchronously. Hide the startup pill now so it does not
            // sit on top of Minecraft's loading screen.
            ready = true
            stage = STAGE_RUNNING
        }
    }

    /** Set by [BackHandler]; kept outside composition to avoid local state. */
    private var showExitRequested by mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            stopReceiver,
            IntentFilter(ACTION_STOP),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onDestroy() {
        splash.stop()
        nativeWindowHandle?.let { GraphicsBridge.releaseWindow(it) }
        nativeWindowHandle = null
        super.onDestroy()
    }

    override fun onStop() {
        try {
            unregisterReceiver(stopReceiver)
        } catch (error: IllegalArgumentException) {
            // Already unregistered by a duplicate stop; binding is idempotent.
        }
        super.onStop()
    }

    private fun configureWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun readPlan(rawJson: String?, path: String?): CoreLaunchPlan? {
        // Prefer the intent extra; the file fallback is kept for older plans
        // and for `adb`-driven debugging.
        val raw = rawJson ?: path?.let(::File)?.takeIf(File::isFile)?.readText()
        if (raw == null) {
            android.util.Log.e("GameActivity", "plan missing (path=${path ?: "-"})")
            return null
        }
        return try {
            val response = json.decodeFromString<CoreLaunchPlanResponse>(raw)
            android.util.Log.i("GameActivity", "plan read: main=${response.plan.mainClass} jvm=${response.plan.jvmLibrary}")
            response.plan
        } catch (error: Throwable) {
            android.util.Log.e("GameActivity", "plan decode failed", error)
            null
        } finally {
            // The plan contains the account token; it is single-use.
            path?.let(::File)?.delete()
        }
    }

    private fun finishGame() {
        if (finished) return
        finished = true
        splash.stop()
        nativeWindowHandle?.let { GraphicsBridge.releaseWindow(it) }
        nativeWindowHandle = null
        val instanceId = intent.getStringExtra(EXTRA_INSTANCE_ID)
            ?: plan?.instanceId
            ?: ""
        val result = CoreSessionResult(
            instanceId = instanceId,
            exitCode = if (failureKey == null) 0 else -1,
            playSeconds = ((System.currentTimeMillis() - startedAtMs) / 1000).coerceAtLeast(0),
            logPath = plan?.logFile,
            renderer = plan?.renderer,
            messageKey = failureKey,
            detail = failureDetail,
        )
        val file = File(filesDir, RESULT_FILE)
        file.writeText(json.encodeToString(result))
        setResult(
            RESULT_OK,
            Intent().putExtra(EXTRA_RESULT_PATH, file.absolutePath),
        )
        finish()
    }

    companion object {
        const val EXTRA_PLAN_PATH = "com.fograin.launcher.extra.PLAN_PATH"
        const val EXTRA_PLAN_JSON = "com.fograin.launcher.extra.PLAN_JSON"
        const val EXTRA_INSTANCE_ID = "com.fograin.launcher.extra.INSTANCE_ID"
        const val EXTRA_RESULT_PATH = "com.fograin.launcher.extra.RESULT_PATH"
        const val ACTION_STOP = "com.fograin.launcher.action.STOP_GAME"
        private const val PLAN_FILE = "game-plan.json"
        private const val RESULT_FILE = "game-session-result.json"

        internal const val STAGE_PLAN = "game.stage.plan"
        internal const val STAGE_GRAPHICS = "game.stage.graphics"
        internal const val STAGE_RUNNING = "game.stage.running"
    }
}
