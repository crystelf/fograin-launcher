package com.fograin.launcher.game

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import com.fograin.launcher.GameActivity
import com.fograin.launcher.platform.CoreClient
import com.fograin.launcher.platform.CoreException
import com.fograin.launcher.platform.CoreLaunchPlanResponse
import com.fograin.launcher.platform.CoreLauncherSettings
import com.fograin.launcher.platform.CoreSessionResult
import com.fograin.launcher.platform.GameCapabilities
import com.fograin.launcher.platform.GameHost
import com.fograin.launcher.platform.GameSessionState
import com.fograin.launcher.platform.GameStartRequest
import com.fograin.launcher.platform.decode
import com.fograin.launcher.runtime.BundledRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Android game host.
 *
 * Builds a launch plan in the launcher process, writes it to a private file
 * (`MODE_PRIVATE`, i.e. `0600`), and starts [GameActivity] in the `:game`
 * process. The activity deletes the plan after reading it and writes
 * `game-session-result.json`; the launcher reports that result with
 * `session.report` and clears the file.
 *
 * The plan file is the process boundary: no Binder, no `CoreClient` in
 * `:game`, and a JVM crash cannot take the launcher down with it.
 */
class AndroidGameHost(
    private val context: Context,
    private val core: CoreClient,
) : GameHost {
    override val capabilities: GameCapabilities = GameCapabilities(
        embeddedRuntime = true,
        // 0.2.0 ships GL4ES only; the picker returns when the other backends
        // are validated again.
        rendererSelection = false,
        touchControls = true,
        inGameSettings = true,
    )

    private val mutableSessions = MutableStateFlow<GameSessionState>(GameSessionState.Idle)
    override val sessions: StateFlow<GameSessionState> = mutableSessions.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var launcher: ActivityResultLauncher<Intent>? = null
    private var runningInstanceId: String? = null
    private var startedAtMs: Long = 0
    private var planFile: File? = null

    /** Registers the Activity Result launcher owned by `MainActivity`. */
    fun attachLauncher(launcher: ActivityResultLauncher<Intent>) {
        this.launcher = launcher
    }

    /** Drops the launcher when the activity is destroyed. */
    fun detachLauncher() {
        launcher = null
    }

    override suspend fun start(request: GameStartRequest) {
        if (runningInstanceId != null) {
            throw CoreException(
                "conflict",
                "error.launch.already_running",
                "a game session is already running",
            )
        }
        // The Android LWJGL jars are APK assets (never committed as binaries);
        // copy them into the private classpath directory before `launch.plan`
        // enumerates it. The JRE is likewise bundled and extracted on first
        // use; passing its path keeps `launch.plan` offline.
        // A result left by a session whose callback never arrived must not be
        // attributed to this new one; `recoverPendingResult` runs on resume.
        File(context.filesDir, RESULT_FILE).delete()
        seedGameClasspath()
        val bundledRuntimes = withContext(Dispatchers.IO) { BundledRuntime.ensureAll(context) }
        // The launcher owns the `[android]` config; the `:game` process has no
        // CoreClient, so the effective defaults travel with the plan and seed
        // the in-game settings store on first launch.
        val launcherSettings = runCatching {
            core.rpc("settings.get").decode<CoreLauncherSettings>()
        }.onFailure { Log.w(TAG, "settings.get failed; using defaults", it) }.getOrNull()
        val renderer = request.renderer
            ?: launcherSettings?.android?.renderer
            ?: "gl4es"
        if (renderer == "zink" && !supportsZink()) {
            // Mesa's EGL links against private platform libraries that are
            // only reachable through Turnip's namespace hook on Adreno. On
            // other GPUs a failure here kills the HWUI thread, so stop before
            // the game process starts.
            throw CoreException(
                "unsupported",
                "error.game.zink_unsupported",
                "Vulkan/Zink needs an Adreno GPU with a system Vulkan loader",
            )
        }
        mutableSessions.value = GameSessionState.Preparing(request.instanceId, STAGE_PLAN)
        val response = try {
            val payload = core.rpc(
                "launch.plan",
                buildJsonObject {
                    put("instanceId", request.instanceId)
                    request.accountId?.let { put("accountId", it) }
                    request.renderer?.let { put("renderer", it) }
                    put("apiLevel", Build.VERSION.SDK_INT)
                    put("arch", deviceArch())
                    put("nativeLibraryDir", context.applicationInfo.nativeLibraryDir)
                    // Every runtime the device can offer. The core chooses the
                    // smallest that satisfies the version's required Java
                    // major (17 for 1.20.1 Forge, 21 for 1.20.5+).
                    // Downloaded packs live under the external data root.
                    // Scan locally instead of calling `runtime.pack.list`: the
                    // list RPC also refreshes the network index and would make
                    // pressing Play wait on a slow GitHub request.
                    val installed = installedPackHomes()
                    put(
                        "javaHomes",
                        buildJsonArray {
                            val seen = mutableSetOf<String>()
                            bundledRuntimes.forEach { home ->
                                if (seen.add(home.absolutePath)) {
                                    add(
                                        buildJsonObject {
                                            put("home", home.absolutePath)
                                            put("major", bundledMajor(home))
                                        },
                                    )
                                }
                            }
                            installed.forEach { (home, major) ->
                                if (seen.add(home.absolutePath)) {
                                    add(
                                        buildJsonObject {
                                            put("home", home.absolutePath)
                                            put("major", major)
                                        },
                                    )
                                }
                            }
                        },
                    )
                    // LWJGL Android / authlib-injector jars installed under
                    // `filesDir/game-classpath/`; the core puts them on the
                    // classpath after the resolved libraries.
                    val extra = runtimeClasspath()
                    if (extra.isNotEmpty()) {
                        put(
                            "extraClasspath",
                            buildJsonArray { extra.forEach { add(JsonPrimitive(it)) } },
                        )
                    }
                },
            )
            payload.decode<CoreLaunchPlanResponse>()
        } catch (error: Throwable) {
            val payload = (error as? CoreException)?.payload
            Log.e(TAG, "launch.plan failed: ${payload?.kind} ${payload?.messageKey} ${payload?.detail}", error)
            val messageKey = payload?.messageKey
                ?: "error.launch.plan_failed"
            mutableSessions.value = GameSessionState.Failed(
                instanceId = request.instanceId,
                messageKey = messageKey,
                detail = error.message,
            )
            throw error
        }
        val enriched = response.copy(android = launcherSettings?.android)
        val file = writePlan(enriched)
        Log.i(TAG, "plan written: ${file.absolutePath} (${file.length()} bytes, main=${response.plan.mainClass})")
        planFile = file
        runningInstanceId = request.instanceId
        startedAtMs = System.currentTimeMillis()
        mutableSessions.value = GameSessionState.Starting(
            instanceId = request.instanceId,
            stage = STAGE_JVM,
            logPath = response.plan.logFile,
        )
        val intent = Intent(context, GameActivity::class.java).apply {
            // The JSON is also passed in the intent: the `:game` process can
            // race a second activity instance reading/deleting the file, and
            // the plan is small enough (tens of KiB) for a Binder extra.
            putExtra(GameActivity.EXTRA_PLAN_JSON, json.encodeToString(enriched))
            putExtra(GameActivity.EXTRA_PLAN_PATH, file.absolutePath)
            putExtra(GameActivity.EXTRA_INSTANCE_ID, request.instanceId)
            putExtra(GameActivity.EXTRA_ACCENT, launcherSettings?.accent ?: "auto")
            putExtra(GameActivity.EXTRA_LANGUAGE, launcherSettings?.language ?: "system")
            putExtra(GameActivity.EXTRA_INSTANCE_NAME, request.instanceName)
            putExtra(GameActivity.EXTRA_VERSION_LINE, request.versionLine)
            putExtra(GameActivity.EXTRA_LOADER_KIND, request.loaderKind)
        }
        val attached = launcher
        if (attached != null) {
            // No `FLAG_ACTIVITY_NEW_TASK`: `ActivityResultLauncher` uses
            // `startActivityForResult`, and NEW_TASK makes the system cancel
            // the request immediately with a fake RESULT_CANCELED.
            attached.launch(intent)
        } else {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override suspend fun stop(): Boolean {
        if (runningInstanceId == null) return false
        context.sendBroadcast(
            Intent(GameActivity.ACTION_STOP).setPackage(context.packageName),
        )
        return true
    }

    /** The major is encoded in the bundled directory name (`jre21`). */
    private fun bundledMajor(home: File): Int =
        home.name.removePrefix("jre").toIntOrNull() ?: 21

    /** Zink only makes sense on Adreno + a system Vulkan loader. */
    private fun supportsZink(): Boolean {
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else ""
        val hardware = (Build.HARDWARE + " " + soc).lowercase()
        val adreno = hardware.contains("qcom") || hardware.contains("adreno")
        val loader = File("/system/lib64/libvulkan.so").isFile ||
            File("/system/lib/libvulkan.so").isFile
        return adreno && loader
    }

    /** Installed packs under `<external files>/runtimes/jreNN`. */
    private fun installedPackHomes(): List<Pair<File, Int>> {
        val root = context.getExternalFilesDir(null) ?: context.filesDir
        return File(root, "runtimes").listFiles().orEmpty().mapNotNull { home ->
            val major = home.name.removePrefix("jre").toIntOrNull() ?: return@mapNotNull null
            if (File(home, "lib/server/libjvm.so").isFile) home to major else null
        }
    }

    override fun acknowledgeResult() {
        mutableSessions.value = GameSessionState.Idle
    }

    /**
     * Called from the Activity Result callback.
     *
     * A missing result file means the `:game` process was killed (OOM, native
     * crash, user swipe); that is reported as a failure instead of a silent
     * exit so the launcher can offer the log.
     */
    fun onSessionResult(resultCode: Int, data: Intent?) {
        val instanceId = runningInstanceId
            ?: data?.getStringExtra(GameActivity.EXTRA_INSTANCE_ID)
            ?: return
        val resultPath = data?.getStringExtra(GameActivity.EXTRA_RESULT_PATH)
        val result = readResult(resultPath)
        val playSeconds = result?.playSeconds
            ?: ((System.currentTimeMillis() - startedAtMs) / 1000).coerceAtLeast(0)
        Log.i(
            TAG,
            "session result: resultCode=$resultCode path=$resultPath " +
                "code=${result?.exitCode} key=${result?.messageKey} play=$playSeconds",
        )
        clearLocalSession()
        if (resultPath != null) {
            File(resultPath).delete()
        }
        reportSession(instanceId, result, playSeconds, resultCode)
    }

    /**
     * Reports a session that finished while the launcher was in the background
     * and whose Activity Result never arrived.
     *
     * The `:game` process can be killed by the system before the result reaches
     * `MainActivity` (or the launcher itself can be recreated). The result file
     * is written before `finish()`, so any file still on disk represents an
     * unreported session. Called from `MainActivity.onResume`.
     */
    fun recoverPendingResult() {
        val file = File(context.filesDir, RESULT_FILE)
        if (!file.isFile) return
        val result = readResult(file.absolutePath)
        if (result == null) {
            file.delete()
            return
        }
        val instanceId = result.instanceId.ifBlank { runningInstanceId ?: run { file.delete(); return } }
        Log.i(
            TAG,
            "recover result: instance=$instanceId code=${result.exitCode} " +
                "key=${result.messageKey} play=${result.playSeconds}",
        )
        clearLocalSession()
        file.delete()
        reportSession(instanceId, result, result.playSeconds, Activity.RESULT_OK)
    }

    private fun clearLocalSession() {
        runningInstanceId = null
        startedAtMs = 0
        planFile?.delete()
        planFile = null
        File(context.filesDir, RESULT_FILE).delete()
    }

    private fun reportSession(
        instanceId: String,
        result: CoreSessionResult?,
        playSeconds: Long,
        resultCode: Int,
    ) {
        scope.launch {
            val reportedCode = result?.exitCode
                ?: if (resultCode == Activity.RESULT_OK) 0 else -1
            Log.i(
                TAG,
                "report session: instance=$instanceId code=$reportedCode play=$playSeconds",
            )
            try {
                core.rpc(
                    "session.report",
                    buildJsonObject {
                        put("instanceId", instanceId)
                        put(
                            "exitCode",
                            result?.exitCode
                                ?: if (resultCode == Activity.RESULT_OK) 0 else -1,
                        )
                        put("playSeconds", playSeconds)
                        result?.logPath?.let { put("logPath", it) }
                        result?.renderer?.let { put("renderer", it) }
                    },
                )
            } catch (error: Throwable) {
                // Recording is best-effort; the session state below still
                // updates the UI and the log stays on disk.
            }
            val failureKey = result?.messageKey
            mutableSessions.value = when {
                failureKey != null -> GameSessionState.Failed(
                    instanceId = instanceId,
                    messageKey = failureKey,
                    detail = result.detail,
                    logPath = result.logPath,
                )
                result == null -> GameSessionState.Failed(
                    instanceId = instanceId,
                    messageKey = "error.launch.game_process_died",
                    detail = "game-session-result.json was not written",
                )
                else -> GameSessionState.Exited(
                    instanceId = instanceId,
                    code = result.exitCode,
                    playSeconds = playSeconds,
                    logPath = result.logPath,
                    canceled = result.canceled,
                )
            }
        }
    }

    private fun writePlan(response: CoreLaunchPlanResponse): File {
        val file = File(context.filesDir, PLAN_FILE)
        // `MODE_PRIVATE` creates the file with 0600: it contains the account
        // access token and must not be world-readable.
        context.openFileOutput(PLAN_FILE, Context.MODE_PRIVATE).use { output ->
            output.write(json.encodeToString(response).toByteArray(Charsets.UTF_8))
        }
        return file
    }

    private fun readResult(path: String?): CoreSessionResult? {
        val file = path?.let(::File) ?: File(context.filesDir, RESULT_FILE)
        return try {
            if (!file.isFile) return null
            json.decodeFromString<CoreSessionResult>(file.readText())
        } catch (error: Throwable) {
            null
        }
    }

    /** Copies the bundled game jars from assets into `filesDir/game-classpath`. */
    private fun seedGameClasspath() {
        val target = File(context.filesDir, CLASSPATH_DIR).apply { mkdirs() }
        val names = context.assets.list(ASSET_CLASSPATH_DIR)?.toList().orEmpty()
        // Jars change between releases; a revision marker forces a clean copy.
        val stamp = File(target, CLASSPATH_REVISION_FILE)
        if (stamp.isFile && stamp.readText().trim() == CLASSPATH_REVISION.toString()) {
            return
        }
        target.listFiles()
            ?.filter { it.isFile && it.extension.equals("jar", ignoreCase = true) }
            ?.forEach { it.delete() }
        for (name in names) {
            if (!name.endsWith(".jar", ignoreCase = true)) continue
            val output = File(target, name)
            runCatching {
                context.assets.open("$ASSET_CLASSPATH_DIR/$name").use { input ->
                    output.outputStream().use { stream -> input.copyTo(stream) }
                }
            }
        }
        stamp.writeText(CLASSPATH_REVISION.toString())
    }

    /** Jars the runtime pack/user installed for the embedded JVM. */
    private fun runtimeClasspath(): List<String> {
        val directory = File(context.filesDir, CLASSPATH_DIR)
        return directory
            .listFiles()
            ?.filter { it.isFile && it.extension.equals("jar", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.map { it.absolutePath }
            .orEmpty()
    }

    /** Rust `JavaArch::parse` spelling, not the Play Store ABI name. */
    private fun deviceArch(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: return "unknown"
        return when (abi) {
            "arm64-v8a" -> "arm64"
            "x86_64" -> "x86_64"
            "armeabi-v7a" -> "arm"
            "x86" -> "x86"
            else -> abi
        }
    }

    companion object {
        /** Plan file inside the app's private `filesDir`. */
        const val PLAN_FILE = "game-plan.json"
        /** Result file written by `GameActivity` before it finishes. */
        const val RESULT_FILE = "game-session-result.json"
        const val CLASSPATH_DIR = "game-classpath"
        /** Bundled Android LWJGL jars (`android-runtime` assets). */
        private const val ASSET_CLASSPATH_DIR = "runtime/game-classpath"
        /** Bump when the bundled game jars change. */
        private const val CLASSPATH_REVISION = 4
        private const val CLASSPATH_REVISION_FILE = ".classpath-revision"
        const val STAGE_PLAN = "game.stage.plan"
        const val STAGE_JVM = "game.stage.jvm"
        private const val TAG = "AndroidGameHost"
    }
}
