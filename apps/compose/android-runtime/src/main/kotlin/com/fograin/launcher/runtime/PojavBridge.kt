package com.fograin.launcher.runtime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.view.Surface

/**
 * ART-side Pojav entry point: surface, input and game state. The game JVM
 * loads the same library, so one component owns the surface and input queue.
 */
object PojavBridge {
    private const val TAG = "PojavBridge"

    /** Clipboard actions used by the native bridge. */
    private const val CLIPBOARD_COPY = 2000
    private const val CLIPBOARD_PASTE = 2001
    private const val CLIPBOARD_OPEN = 2002

    @Volatile
    private var appContext: Context? = null

    init {
        System.loadLibrary("pojavexec")
    }

    /** Installs the application context used for clipboard and URL intents. */
    fun install(context: Context) {
        appContext = context.applicationContext
        // Modern Minecraft polls input; Pojav must enqueue the UI-thread
        // events and deliver them from `glfwPollEvents` on the game thread.
        // Without this the GLFW callbacks would run on the ART UI thread.
        nativeSetUseInputStackQueue(true)
    }

    // --- Surface lifecycle ------------------------------------------------

    /** Publishes [surface] as the game window; ownership moves to the bridge. */
    @JvmStatic
    external fun setupBridgeWindow(surface: Surface)

    /** Releases the published window after `surfaceDestroyed`. */
    @JvmStatic
    external fun releaseBridgeWindow()

    /** Maps a renderer library before the JVM starts. */
    @JvmStatic
    external fun preloadRenderer(path: String): Boolean

    // --- State ------------------------------------------------------------

    /** True once the game called `glfwPollEvents` and consumes input. */
    @JvmStatic
    external fun isInputReady(): Boolean

    /** True while Minecraft grabbed the cursor (in-world look mode). */
    @JvmStatic
    external fun isGrabbing(): Boolean

    /** Frames presented through the Pojav swap chain. */
    @JvmStatic
    external fun frameCount(): Long

    // --- Input ------------------------------------------------------------
    // These names are registered with `RegisterNatives` by the native library
    // in `JNI_OnLoad`; renaming them requires updating `input_bridge_v3.c`.

    @JvmStatic
    external fun nativeSetUseInputStackQueue(useInputStackQueue: Boolean)

    @JvmStatic
    external fun nativeSendChar(codepoint: Char): Boolean

    @JvmStatic
    external fun nativeSendCharMods(codepoint: Char, mods: Int): Boolean

    @JvmStatic
    external fun nativeSendKey(key: Int, scancode: Int, action: Int, mods: Int)

    @JvmStatic
    external fun nativeSendCursorPos(x: Float, y: Float)

    @JvmStatic
    external fun nativeSendMouseButton(button: Int, action: Int, mods: Int)

    @JvmStatic
    external fun nativeSendScroll(xoffset: Double, yoffset: Double)

    @JvmStatic
    external fun nativeSendScreenSize(width: Int, height: Int)

    // --- Callbacks invoked from native ------------------------------------

    /** Clipboard/URL bridge called by the game JVM. */
    @JvmStatic
    fun accessAndroidClipboard(action: Int, text: String?): String? {
        val context = appContext ?: return null
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        return when (action) {
            CLIPBOARD_COPY -> {
                if (text != null) {
                    manager?.setPrimaryClip(ClipData.newPlainText("Minecraft", text))
                }
                null
            }

            CLIPBOARD_PASTE -> manager?.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(context)
                ?.toString()

            CLIPBOARD_OPEN -> {
                if (text != null) {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(text))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.onFailure { Log.w(TAG, "cannot open $text", it) }
                }
                null
            }

            else -> null
        }
    }

    /** Called when Minecraft grabs or releases the cursor. */
    @JvmStatic
    fun onGrabStateChanged(grabbing: Boolean) {
        // The overlay polls `isGrabbing()`.
    }

    /** Called when the SDL gamepad path is enabled; unused. */
    @JvmStatic
    fun onDirectInputEnable() {
    }

    /** SDL/launcher notifications; Fograin does not use the SDL backend. */
    @JvmStatic
    fun notifyLauncher(type: Int, action: IntArray): Boolean = false
}
