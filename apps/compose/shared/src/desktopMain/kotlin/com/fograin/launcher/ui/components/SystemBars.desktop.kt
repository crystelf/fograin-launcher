package com.fograin.launcher.ui.components

import androidx.compose.runtime.Composable

/** Desktop windows draw no system status bar; the theme already owns the chrome. */
@Composable
actual fun LightStatusBarIcons(enabled: Boolean) = Unit
