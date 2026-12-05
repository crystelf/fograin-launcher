package com.fograin.launcher

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.fograin.launcher.game.GameInputRouter
import com.fograin.launcher.game.GameOverlay
import com.fograin.launcher.game.GameRuntime
import com.fograin.launcher.game.GameSettings
import com.fograin.launcher.game.GameStore
import com.fograin.launcher.game.GameUiState
import com.fograin.launcher.game.AndroidKeyMap
import com.fograin.launcher.game.GlfwKeys
import com.fograin.launcher.game.JvmGameRuntime
import com.fograin.launcher.game.NativeGameInputSink
import com.fograin.launcher.game.SplashRenderer
import com.fograin.launcher.platform.AndroidPlatform
import com.fograin.launcher.platform.AppRuntime
import com.fograin.launcher.platform.CoreLaunchPlan
import com.fograin.launcher.platform.CoreLaunchPlanResponse
import com.fograin.launcher.platform.CoreSessionResult
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_log_share
import com.fograin.launcher.resources.game_log_share_failed
import com.fograin.launcher.runtime.InputBridge
import com.fograin.launcher.runtime.PojavBridge
import com.fograin.launcher.settings.AppLanguage
import com.fograin.launcher.settings.ThemeMode
import com.fograin.launcher.ui.locale.AppLocale
import com.fograin.launcher.ui.theme.FograinTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.setResourceReaderAndroidContext
import org.jetbrains.compose.resources.stringResource
import java.io.File

/**
 * Full-screen game activity in the `:game` process, so a game crash cannot
 * take the launcher down. Surface and input lifecycle live in [PojavBridge].
 */
@OptIn(ExperimentalResourceApi::class)
class GameActivity : ComponentActivity() {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var plan: CoreLaunchPlan? = null
    private lateinit var ui: GameUiState
    private lateinit var router: GameInputRouter
    private lateinit var sink: NativeGameInputSink

    private var finished = false
    private var startedAtMs = 0L
    private var runtimeStarted = false
    private var surfacePublished = false
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var startJob: Job? = null
    private var instanceName = ""
    private var versionLine = ""
    private var loaderKind = "vanilla"

    private var lastMouseX = 0f
    private var lastMouseY = 0f
    private var lastMouseButton = GlfwKeys.MOUSE_LEFT
    private var pointerCaptureUnavailable = false

    private val isGamePlan: Boolean
        get() = plan?.mainClass?.startsWith("net.minecraft.") == true

    private val runtime: GameRuntime = JvmGameRuntime()

    private val splash = SplashRenderer(
        onReady = { info ->
            runOnUiThread {
                ui.glInfo = info.toList()
                ui.markRunning()
            }
        },
        onFailure = { messageKey ->
            runOnUiThread { ui.fail(messageKey, null) }
        },
    )

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_STOP) {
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

        val envelope = readPlan(
            intent.getStringExtra(EXTRA_PLAN_JSON),
            intent.getStringExtra(EXTRA_PLAN_PATH),
        )
        plan = envelope?.plan
        // Pojav's backend owns the game surface and input queue. The bridge
        // must be loaded in this VM before the surface arrives so its
        // `JNI_OnLoad` can register the ART-side natives.
        PojavBridge.install(this)
        // Krypton/GL4ES initialize EGL in their constructors, so map the
        // renderer before Compose creates HWUI's display.
        val initialPlan = plan
        if (initialPlan != null && initialPlan.platform == "android") {
            // Krypton needs SPIRV-Cross before its shader translation starts.
            if (initialPlan.renderer == "krypton") {
                PojavBridge.preloadRenderer(
                    File(applicationInfo.nativeLibraryDir, "libspirv-cross-c-shared.so").absolutePath,
                )
            }
            // GL4ES initializes EGL in an unsafe constructor; load it after
            // the context exists instead of preloading it here.
            val rendererLibrary = if (initialPlan.renderer == "gl4es") {
                null
            } else {
                initialPlan.env["FOGRAIN_GL_LIB"]
            }
            if (rendererLibrary != null) {
                val path = File(applicationInfo.nativeLibraryDir, rendererLibrary).absolutePath
                if (!PojavBridge.preloadRenderer(path)) {
                    Log.w("GameActivity", "renderer preload failed: $path")
                }
            }
        }
        instanceName = intent.getStringExtra(EXTRA_INSTANCE_NAME).orEmpty()
        versionLine = intent.getStringExtra(EXTRA_VERSION_LINE).orEmpty()
        loaderKind = intent.getStringExtra(EXTRA_LOADER_KIND).orEmpty().ifBlank { "vanilla" }
        val seed = GameSettings.fromCore(envelope?.android)
        val accent = intent.getStringExtra(EXTRA_ACCENT) ?: "auto"
        val language = AppLanguage.fromWire(intent.getStringExtra(EXTRA_LANGUAGE))

        ui = GameUiState(
            store = GameStore(filesDir),
            scope = scope,
        )
        sink = NativeGameInputSink(
            onChat = ::openChat,
            onMenu = ::openGameMenu,
            onToggleGroup = ui::toggleGroup,
        )
        router = GameInputRouter(
            sink = sink,
            settings = { ui.settings },
            isCursorCaptured = {
                InputBridge.cursorMode() == InputBridge.CURSOR_DISABLED
            },
            touchSlopPx = ViewConfiguration.get(this).scaledTouchSlop.toFloat(),
        )
        ui.attachInputRelease(::releaseGameInput)
        ui.load(seed, accent)

        window.decorView.setOnCapturedPointerListener { _, event ->
            if (!ui.gameInputEnabled) {
                releasePointerCapture()
                false
            } else {
                handleCapturedPointer(event)
                true
            }
        }

        if (plan == null) {
            ui.fail(
                "error.launch.plan_missing",
                intent.getStringExtra(EXTRA_PLAN_PATH),
            )
        }

        setContent {
            FograinTheme(themeMode = ThemeMode.DARK, accent = ui.accent) {
                // The `:game` process has no AppModel, but the overlay must
                // still use the language chosen in the launcher.
                AppLocale(language = language) {
                    val shareTitle = stringResource(Res.string.game_log_share)
                    val shareFailure = stringResource(Res.string.game_log_share_failed)
                    BackHandler { handleBack() }
                    GameOverlay(
                        plan = plan,
                        ui = ui,
                        router = router,
                        instanceName = instanceName,
                        versionLine = versionLine,
                        loaderKind = loaderKind,
                        onSurfaceAvailable = ::onSurfaceAvailable,
                        onSurfaceSizeChanged = ::onSurfaceSizeChanged,
                        onSurfaceDestroyed = ::onSurfaceDestroyed,
                        onOpenGameMenu = ::openGameMenu,
                        onShareLog = { shareLog(shareTitle, shareFailure) },
                        onConfirmExit = { confirmExit() },
                    )
                }
            }
        }

        if (plan != null && !isGamePlan) {
            // Non-graphic JVM smoke (HelloJvm): no surface is required.
            startRuntime()
        }
    }

    /** Starts the embedded JVM once the game surface is published. */
    private fun startRuntime() {
        if (runtimeStarted) return
        startJob = null
        val current = plan ?: return
        val game = isGamePlan
        if (game && !surfacePublished) return
        val env = HashMap(current.env)
        // JNA, LWJGL and Netty extract helper libraries at runtime. The game
        // directory is on external storage, and Android's linker namespace
        // cannot dlopen a library from there. Use the app's private files
        // directory instead; these options come last and replace the versions
        // the plan inherited from the version JSON.
        val privateTmp = File(filesDir, "game/tmp").apply { mkdirs() }
        val privateTmpPath = privateTmp.absolutePath
        val jvmArgs = current.jvmArgs + listOf(
            "-Djava.io.tmpdir=$privateTmpPath",
            "-Djna.tmpdir=$privateTmpPath",
            "-Dorg.lwjgl.system.SharedLibraryExtractPath=$privateTmpPath",
            "-Dio.netty.native.workdir=$privateTmpPath",
        )
        runtimeStarted = true
        runtime.start(
            plan = current.copy(env = env, jvmArgs = jvmArgs),
            listener = object : GameRuntime.Listener {
                override fun onStage(stage: String) {
                    runOnUiThread { ui.stage = stage }
                }

                override fun onReady() {
                    runOnUiThread { ui.markRunning() }
                }

                override fun onFailure(messageKey: String, detail: String?) {
                    runOnUiThread { ui.fail(messageKey, detail) }
                }

                override fun onExit(exitCode: Int) {
                    runOnUiThread {
                        if (exitCode == 0) {
                            finishGame()
                        } else {
                            ui.fail("error.launch.exit_code", "exit code $exitCode")
                        }
                    }
                }
            },
        )
        // Readiness is the first GLFW poll; the overlay polls
        // `InputBridge.isReady()` before showing controls.
    }

    private fun onSurfaceAvailable(surface: Surface) {
        if (!isGamePlan) {
            splash.start(surface)
            return
        }
        if (!publishSurface(surface)) return
        maybeStartRuntime()
    }

    /** Waits for a stable landscape surface before starting the JVM. */
    private fun maybeStartRuntime() {
        if (runtimeStarted) return
        if (!isGamePlan) {
            startRuntime()
            return
        }
        if (!surfacePublished || surfaceWidth <= 0 || surfaceHeight <= 0) return
        if (surfaceWidth <= surfaceHeight) return
        if (startJob?.isActive == true) return
        // System bars and the display cutout settle after the orientation
        // change. Krypton caches the framebuffer size when the context is
        // created; starting on that transient size leaves its first FBO
        // incomplete on some Adreno drivers. Wait for a quiet layout pass.
        startJob = scope.launch {
            delay(SURFACE_SETTLE_MS)
            if (!runtimeStarted) startRuntime()
        }
    }

    /** Publishes a `TextureView` surface to the Pojav bridge. */
    private fun publishSurface(surface: Surface): Boolean {
        runCatching { PojavBridge.setupBridgeWindow(surface) }
            .onFailure {
                ui.fail("error.game.graphics_unavailable", it.message)
                return false
            }
        surfacePublished = true
        if (surfaceWidth > 0 && surfaceHeight > 0) {
            InputBridge.setWindowSize(surfaceWidth, surfaceHeight)
        }
        return true
    }

    private fun onSurfaceSizeChanged(width: Int, height: Int) {
        if (!isGamePlan || width <= 0 || height <= 0) return
        surfaceWidth = width
        surfaceHeight = height
        InputBridge.setWindowSize(width, height)
        if (!runtimeStarted) {
            startJob?.cancel()
            startJob = null
        }
        maybeStartRuntime()
    }

    private fun onSurfaceDestroyed() {
        if (!isGamePlan) {
            splash.stop()
            return
        }
        // Tell the game thread to drop its EGL surface. The context stays, so
        // the next publication resumes rendering without restarting the JVM.
        surfacePublished = false
        surfaceWidth = 0
        surfaceHeight = 0
        startJob?.cancel()
        startJob = null
        runCatching { PojavBridge.releaseBridgeWindow() }
            .onFailure { Log.w("GameActivity", "releaseBridgeWindow failed", it) }
        android.util.Log.i("GameActivity", "game surface destroyed; waiting for a new one")
    }

    // --- Input --------------------------------------------------------------

    private fun openChat() {
        if (!ui.ready || !ui.gameInputEnabled) return
        ui.openChat()
        // Opening chat is the one key press the overlay performs on the
        // player's behalf; the text is forwarded character by character.
        InputBridge.tapKey(GlfwKeys.T)
    }

    private fun openGameMenu() {
        if (!ui.ready) return
        InputBridge.tapKey(GlfwKeys.ESCAPE)
    }

    private fun handleBack() {
        when {
            ui.exitRequested -> ui.cancelExit()
            ui.resetRequested -> ui.cancelReset()
            ui.logOpen -> ui.closeLog()
            ui.chatActive -> {
                // Leave the game's chat screen, not just our input bar.
                InputBridge.tapKey(GlfwKeys.ESCAPE)
                ui.closeChat()
            }

            ui.drawer != null -> ui.closeDrawer()
            ui.failureKey != null -> confirmExit()
            else -> ui.requestExit()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::ui.isInitialized) return super.dispatchKeyEvent(event)

        // Escape closes the topmost overlay while the game is not receiving
        // input; the chat field handles its own Escape in a preview listener.
        if (event.action == KeyEvent.ACTION_DOWN &&
            event.keyCode == KeyEvent.KEYCODE_ESCAPE &&
            !ui.chatActive &&
            (ui.drawer != null || ui.logOpen || ui.exitRequested || ui.resetRequested)
        ) {
            handleBack()
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            return super.dispatchKeyEvent(event)
        }
        if (ui.chatActive || !ui.gameInputEnabled || !ui.ready) {
            return super.dispatchKeyEvent(event)
        }
        val glfwKey = AndroidKeyMap.toGlfw(event.keyCode) ?: return super.dispatchKeyEvent(event)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                val mods = AndroidKeyMap.mods(event.metaState)
                val action = if (event.repeatCount > 0) {
                    InputBridge.ACTION_REPEAT
                } else {
                    InputBridge.ACTION_PRESS
                }
                InputBridge.sendKey(glfwKey, 0, action, mods)
                val unicode = event.getUnicodeChar(event.metaState)
                val shortcut = event.isCtrlPressed && !event.isAltPressed
                if (unicode >= 32 && !shortcut &&
                    !AndroidKeyMap.isModifier(event.keyCode) &&
                    event.repeatCount == 0
                ) {
                    InputBridge.sendChar(unicode, mods)
                }
                return true
            }

            KeyEvent.ACTION_UP -> {
                InputBridge.sendKey(
                    glfwKey,
                    0,
                    InputBridge.ACTION_RELEASE,
                    AndroidKeyMap.mods(event.metaState),
                )
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!::ui.isInitialized || !ui.gameInputEnabled || !ui.ready) {
            return super.dispatchGenericMotionEvent(event)
        }
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            return super.dispatchGenericMotionEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE -> {
                if (ui.ready) ensurePointerCapture()
                if (InputBridge.cursorMode() == InputBridge.CURSOR_NORMAL) {
                    InputBridge.setCursorPos(event.x, event.y)
                }
                lastMouseX = event.x
                lastMouseY = event.y
                return true
            }

            MotionEvent.ACTION_SCROLL -> {
                val vertical = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val horizontal = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
                if (vertical != 0f || horizontal != 0f) {
                    InputBridge.sendScroll(horizontal, vertical)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                // Fallback for devices where pointer capture is unavailable:
                // the absolute pointer delta still drives the view.
                val dx = event.x - lastMouseX
                val dy = event.y - lastMouseY
                lastMouseX = event.x
                lastMouseY = event.y
                if (InputBridge.cursorMode() == InputBridge.CURSOR_DISABLED) {
                    val sensitivity = ui.settings.lookSensitivity
                    InputBridge.addLookDelta(dx * sensitivity, dy * sensitivity)
                } else {
                    InputBridge.setCursorPos(event.x, event.y)
                }
                return true
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!::ui.isInitialized || !ui.gameInputEnabled || !ui.ready ||
            !event.isFromSource(InputDevice.SOURCE_MOUSE)
        ) {
            return super.dispatchTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastMouseButton = mouseButton(event.actionButton)
                if (InputBridge.cursorMode() == InputBridge.CURSOR_NORMAL) {
                    InputBridge.setCursorPos(event.x, event.y)
                }
                lastMouseX = event.x
                lastMouseY = event.y
                InputBridge.sendMouseButton(lastMouseButton, InputBridge.ACTION_PRESS, 0)
                return true
            }

            MotionEvent.ACTION_UP -> {
                InputBridge.sendMouseButton(lastMouseButton, InputBridge.ACTION_RELEASE, 0)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                InputBridge.releaseAll()
                return true
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun handleCapturedPointer(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> {
                val dx = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
                val dy = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
                if (dx == 0f && dy == 0f) return
                if (InputBridge.cursorMode() == InputBridge.CURSOR_DISABLED) {
                    val sensitivity = ui.settings.lookSensitivity
                    InputBridge.addLookDelta(dx * sensitivity, dy * sensitivity)
                } else {
                    // Captured pointers only report deltas; one pixel of
                    // mouse movement is one pixel of cursor movement.
                    InputBridge.setCursorPos(
                        InputBridge.cursorX() + dx,
                        InputBridge.cursorY() + dy,
                    )
                }
            }

            MotionEvent.ACTION_DOWN -> {
                lastMouseButton = mouseButton(event.actionButton)
                InputBridge.sendMouseButton(lastMouseButton, InputBridge.ACTION_PRESS, 0)
            }

            MotionEvent.ACTION_UP -> {
                InputBridge.sendMouseButton(lastMouseButton, InputBridge.ACTION_RELEASE, 0)
            }

            MotionEvent.ACTION_SCROLL -> {
                val vertical = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val horizontal = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
                if (vertical != 0f || horizontal != 0f) {
                    InputBridge.sendScroll(horizontal, vertical)
                }
            }
        }
    }

    private fun mouseButton(actionButton: Int): Int = when (actionButton) {
        MotionEvent.BUTTON_SECONDARY -> GlfwKeys.MOUSE_RIGHT
        MotionEvent.BUTTON_TERTIARY -> GlfwKeys.MOUSE_MIDDLE
        else -> GlfwKeys.MOUSE_LEFT
    }

    private fun ensurePointerCapture() {
        if (pointerCaptureUnavailable) return
        val view = window.decorView
        if (view.hasPointerCapture()) return
        runCatching { view.requestPointerCapture() }
            .onFailure {
                pointerCaptureUnavailable = true
                android.util.Log.w("GameActivity", "pointer capture unavailable", it)
            }
    }

    private fun releasePointerCapture() {
        runCatching {
            val view = window.decorView
            if (view.hasPointerCapture()) view.releasePointerCapture()
        }
    }

    private fun releaseGameInput() {
        if (::router.isInitialized) router.releaseAll()
        releasePointerCapture()
    }

    // --- Lifecycle ----------------------------------------------------------

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            stopReceiver,
            IntentFilter(ACTION_STOP),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    override fun onPause() {
        releaseGameInput()
        super.onPause()
    }

    override fun onStop() {
        releaseGameInput()
        ui.flushSettings()
        try {
            unregisterReceiver(stopReceiver)
        } catch (error: IllegalArgumentException) {
            // Already unregistered by a duplicate stop; binding is idempotent.
        }
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        } else {
            releaseGameInput()
        }
    }

    override fun onDestroy() {
        splash.stop()
        // Pojav owns the published window; release it if the activity is
        // destroyed before `surfaceDestroyed` arrives.
        runCatching { PojavBridge.releaseBridgeWindow() }
        surfacePublished = false
        releasePointerCapture()
        // `JvmGameRuntime.stop` waits for the result to be delivered before it
        // kills `:game`; calling it here (not before `finish()`) keeps the
        // play-time report intact.
        if (runtimeStarted) runtime.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun configureWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    // --- Session result -----------------------------------------------------

    private fun readPlan(rawJson: String?, path: String?): CoreLaunchPlanResponse? {
        // Prefer the intent extra; the file fallback is kept for older plans
        // and for `adb`-driven debugging.
        val raw = rawJson ?: path?.let(::File)?.takeIf(File::isFile)?.readText()
        if (raw == null) {
            android.util.Log.e("GameActivity", "plan missing (path=${path ?: "-"})")
            return null
        }
        return try {
            val response = json.decodeFromString<CoreLaunchPlanResponse>(raw)
            android.util.Log.i(
                "GameActivity",
                "plan read: main=${response.plan.mainClass} jvm=${response.plan.jvmLibrary}",
            )
            response
        } catch (error: Throwable) {
            android.util.Log.e("GameActivity", "plan decode failed", error)
            null
        } finally {
            // The plan contains the account token; it is single-use.
            path?.let(::File)?.delete()
        }
    }

    private fun shareLog(chooserTitle: String, failureText: String) {
        val path = plan?.logFile ?: return
        val file = File(path)
        if (!file.isFile) {
            ui.showNotice(failureText)
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                // The chooser previews the stream before a target is picked;
                // without the clip data it has no read grant and logs a
                // provider permission denial.
                clipData = ClipData.newRawUri("fograin-log", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(
                Intent.createChooser(intent, chooserTitle).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
            )
        }.onFailure {
            ui.showNotice(failureText)
        }
    }

    private fun confirmExit() {
        if (finished) return
        ui.flushSettings()
        // The process is stopped from `onDestroy`: finishing the activity first
        // lets the Activity Result (which carries the result-file path) reach
        // the launcher before the JVM process disappears.
        finishGame()
    }

    private fun finishGame() {
        if (finished) return
        finished = true
        ui.cancelExit()
        splash.stop()
        runCatching { PojavBridge.releaseBridgeWindow() }
        surfacePublished = false
        val instanceId = intent.getStringExtra(EXTRA_INSTANCE_ID)
            ?: plan?.instanceId
            ?: ""
        val failureKey = ui.failureKey
        // Leaving before the first poll means nothing was played; the launcher
        // should say "launch canceled", not "game exited after 0 minutes".
        val canceled = failureKey == null && !ui.ready
        val result = CoreSessionResult(
            instanceId = instanceId,
            exitCode = if (failureKey == null) 0 else -1,
            playSeconds = ((System.currentTimeMillis() - startedAtMs) / 1000).coerceAtLeast(0),
            logPath = plan?.logFile,
            renderer = plan?.renderer,
            messageKey = failureKey,
            detail = ui.failureDetail,
            canceled = canceled,
        )
        android.util.Log.i(
            "GameActivity",
            "finishGame: instance=$instanceId code=${result.exitCode} " +
                "key=$failureKey play=${result.playSeconds}",
        )
        val file = File(filesDir, RESULT_FILE)
        runCatching { file.writeText(json.encodeToString(result)) }
            .onFailure { android.util.Log.e("GameActivity", "cannot write session result", it) }
        setResult(
            RESULT_OK,
            Intent().putExtra(EXTRA_RESULT_PATH, file.absolutePath),
        )
        finish()
    }

    companion object {
        private const val SURFACE_SETTLE_MS = 700L
        const val EXTRA_PLAN_PATH = "com.fograin.launcher.extra.PLAN_PATH"
        const val EXTRA_PLAN_JSON = "com.fograin.launcher.extra.PLAN_JSON"
        const val EXTRA_INSTANCE_ID = "com.fograin.launcher.extra.INSTANCE_ID"
        const val EXTRA_RESULT_PATH = "com.fograin.launcher.extra.RESULT_PATH"
        const val EXTRA_ACCENT = "com.fograin.launcher.extra.ACCENT"
        const val EXTRA_LANGUAGE = "com.fograin.launcher.extra.LANGUAGE"
        const val EXTRA_INSTANCE_NAME = "com.fograin.launcher.extra.INSTANCE_NAME"
        const val EXTRA_VERSION_LINE = "com.fograin.launcher.extra.VERSION_LINE"
        const val EXTRA_LOADER_KIND = "com.fograin.launcher.extra.LOADER_KIND"
        const val ACTION_STOP = "com.fograin.launcher.action.STOP_GAME"
        private const val PLAN_FILE = "game-plan.json"
        private const val RESULT_FILE = "game-session-result.json"
    }
}
