package com.fograin.launcher.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * The bar is drawn by the activity window, so the override is applied there.
 * The theme's value is re-derived from the scheme rather than cached: the
 * composable may first appear after the theme settled, and the status bar must
 * return to exactly what [com.fograin.launcher.ui.theme.FograinTheme] asked for.
 */
@Composable
actual fun LightStatusBarIcons(enabled: Boolean) {
    val view = LocalView.current
    val context = LocalContext.current
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    DisposableEffect(view, context, enabled, darkTheme) {
        val window = context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.isAppearanceLightStatusBars = !enabled && !darkTheme
        onDispose {
            controller?.isAppearanceLightStatusBars = !darkTheme
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
