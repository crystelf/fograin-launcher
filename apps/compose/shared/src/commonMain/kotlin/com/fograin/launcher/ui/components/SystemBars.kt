package com.fograin.launcher.ui.components

import androidx.compose.runtime.Composable

/**
 * Draws light (white) status bar icons while a dark full-bleed surface — a
 * profile cover or a media viewer — sits behind the bar.
 *
 * Screens that follow the page surface keep the theme's contrast. Setting
 * [enabled] back to `false`, or leaving the composition, restores it, so the
 * effect must only be used by the screen that currently owns the top edge of
 * the window. No-op where the platform has no system status bar.
 */
@Composable
expect fun LightStatusBarIcons(enabled: Boolean)
