package com.fograin.launcher.ui.components

import androidx.compose.runtime.Composable

/**
 * A full-window dialog whose content draws behind the system bars.
 *
 * The media viewers own the whole window. A platform dialog otherwise stops at
 * the status and navigation bars, so the dimmed activity shows through those
 * strips as a light band above the black viewer. The Android implementation
 * turns off the decor's system-window fitting; Compose then receives the real
 * bar insets, so each viewer pads its own chrome. Desktop dialogs have no
 * system bars, so that implementation keeps the plain dialog.
 */
@Composable
expect fun EdgeToEdgeDialog(
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
)
