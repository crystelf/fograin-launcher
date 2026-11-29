package com.fograin.launcher.ui.components

import android.os.Build
import android.view.View
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * `decorFitsSystemWindows = false` also switches Compose to the floating
 * dialog theme and asks the window manager to lay the window out across the
 * cutout and both bar strips, so the whole screen belongs to the content.
 */
@Composable
actual fun EdgeToEdgeDialog(
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        DialogWindowChrome()
        content()
    }
}

/**
 * Keeps the dialog's own bars legible over a dark full-bleed surface.
 *
 * Appearance flags are per window: the activity's theme-driven value does not
 * follow the dialog, and the navigation-bar contrast scrim would paint a light
 * haze over the black viewer on gesture navigation. Nothing needs restoring —
 * the whole window is torn down with the dialog.
 */
@Composable
private fun DialogWindowChrome() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.findDialogWindow()
        if (window != null) {
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
        }
        onDispose {}
    }
}

/**
 * Compose attaches the composition as a child view of the dialog layout, which
 * implements [DialogWindowProvider]; some versions host the composition on the
 * provider itself. Walk up instead of assuming one level.
 */
private fun View.findDialogWindow(): Window? {
    var node: View? = this
    while (node != null) {
        if (node is DialogWindowProvider) return node.window
        node = node.parent as? View
    }
    return null
}
