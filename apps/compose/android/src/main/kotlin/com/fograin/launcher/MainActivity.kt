package com.fograin.launcher

import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import com.fograin.launcher.game.AndroidGameHost
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.platform.AndroidPlatform
import com.fograin.launcher.platform.AppRuntime
import com.fograin.launcher.platform.applyAppLanguage
import com.fograin.launcher.platform.createCoreClient
import com.fograin.launcher.platform.registerPlatformLocale
import com.fograin.launcher.settings.AppLanguage
import com.fograin.launcher.settings.ThemeMode
import java.util.Locale

class MainActivity : ComponentActivity() {

    /**
     * SAF directory tree picker for `.minecraft` import. Registered during
     * construction, as the Activity Result API requires; the shared picker in
     * `commonMain` reaches it through [AndroidPlatform].
     */
    private val treePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            AndroidPlatform.onTreePicked(uri)
        }

    /** SAF file picker for modpack / data pack zips (`.mrpack` included). */
    private val filePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            AndroidPlatform.onFilePicked(uri)
        }

    /** SAF save dialog for exported modpacks and diagnostic bundles. */
    private val savePicker =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            AndroidPlatform.onSavePicked(uri)
        }

    /**
     * Game session launcher. The game runs in the `:game` process, so the
     * launcher only sees the activity result (or its absence when the process
     * was killed) and reports it to the core.
     */
    private lateinit var gameHost: AndroidGameHost

    private val gameLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (::gameHost.isInitialized) {
                gameHost.onSessionResult(result.resultCode, result.data)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Android has no usable $HOME for the `dirs` crate, so the data root is
        // passed before the first RPC call. The platform layer needs the
        // application context for clipboard, device info and preferences.
        AndroidPlatform.install(this)
        AndroidPlatform.attachTreePicker { treePicker.launch(null) }
        AndroidPlatform.attachFilePicker { types -> filePicker.launch(types) }
        AndroidPlatform.attachSavePicker { name -> savePicker.launch(name) }
        AppRuntime.dataRoot = AndroidPlatform.installedDataRootOverride()
            ?: (getExternalFilesDir(null) ?: filesDir).absolutePath
        val core = createCoreClient()
        // From Android 13 the platform owns the per-app locale. Registering it
        // before the first composition keeps display rotations from rewriting
        // the Activity resources to the system language; the Compose resource
        // cache would otherwise keep English labels resolved in the background.
        registerPlatformLocale(AppLanguage.fromWire(core.settings.language))
        gameHost = AndroidGameHost(applicationContext, core).apply {
            attachLauncher(gameLauncher)
        }

        // Paint the starting window with the stored theme so a dark user never
        // sees a white flash before the first Compose frame.
        val darkTheme = when (core.settings.theme) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM ->
                resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
        }
        window.setBackgroundDrawable(
            ColorDrawable(
                (if (darkTheme) FograinTokens.Dark.surface else FograinTokens.Light.surface).toArgb(),
            ),
        )

        enableEdgeToEdge()
        setContent {
            App(
                core = core,
                checkForUpdates = true,
                gameHost = gameHost,
                resourceGeneration = resourceGeneration,
            )
        }
    }

    private var applyingLanguage = false
    private var resourceGeneration by mutableStateOf(0)

    /**
     * The system may replace the app locale with its own when the display
     * rotates back from the game's landscape activity. Re-apply the language
     * the launcher is currently running in so `AppLocale`'s resource switch is
     * not partially undone (which reads as mixed Chinese/English labels).
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncAppLanguage()
    }

    override fun onResume() {
        super.onResume()
        // The display rotates back from the game's landscape activity without
        // necessarily delivering `onConfigurationChanged` to this activity;
        // the Activity resources can still be on the system language while the
        // process locale is the user's choice. Detect that on every resume.
        syncAppLanguage()
        // A session that finished while the launcher was backgrounded may have
        // lost its Activity Result; the result file is still on disk.
        if (::gameHost.isInitialized) {
            gameHost.recoverPendingResult()
        }
    }

    /**
     * Re-applies the app language when the Activity resources disagree with
     * the process locale, then bumps [resourceGeneration] so the whole Compose
     * tree re-reads its strings. Both steps are needed: `stringResource` does
     * not observe the platform locale, and the system rewrites the Activity
     * resources on display rotation.
     */
    private fun syncAppLanguage() {
        if (applyingLanguage) return
        val appLocale = Locale.getDefault()
        val locales = resources.configuration.locales
        val activityLocale = if (locales.isEmpty) appLocale else locales.get(0)
        if (appLocale.toLanguageTag().equals(activityLocale.toLanguageTag(), ignoreCase = true)) {
            return
        }
        applyingLanguage = true
        try {
            applyAppLanguage(AppLanguage.fromSystemTag(appLocale.toLanguageTag()))
        } finally {
            applyingLanguage = false
        }
        resourceGeneration++
    }

    override fun onDestroy() {
        if (::gameHost.isInitialized) {
            gameHost.detachLauncher()
        }
        super.onDestroy()
    }
}
