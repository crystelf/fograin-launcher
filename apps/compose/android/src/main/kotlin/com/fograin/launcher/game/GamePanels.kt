package com.fograin.launcher.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_cancel
import com.fograin.launcher.resources.game_drawer_reset_confirm
import com.fograin.launcher.resources.game_drawer_reset_hint
import com.fograin.launcher.resources.game_drawer_reset_title
import com.fograin.launcher.resources.game_exit_cancel
import com.fograin.launcher.resources.game_exit_confirm
import com.fograin.launcher.resources.game_exit_message
import com.fograin.launcher.resources.game_exit_title
import com.fograin.launcher.resources.game_failure_back
import com.fograin.launcher.resources.game_failure_detail
import com.fograin.launcher.resources.game_failure_hide_detail
import com.fograin.launcher.resources.game_failure_view_log
import com.fograin.launcher.resources.game_start_failed
import org.jetbrains.compose.resources.stringResource

@Composable
fun GameExitDialog(ui: GameUiState, onConfirm: () -> Unit) {
    GameModal(
        visible = ui.exitRequested,
        onDismiss = ui::cancelExit,
    ) {
        Text(
            text = stringResource(Res.string.game_exit_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(FograinTokens.Space.s4))
        Text(
            text = stringResource(Res.string.game_exit_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(FograinTokens.Space.s8))
        Row(
            modifier = Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(FograinTokens.Space.s2),
        ) {
            TextButton(
                onClick = ui::cancelExit,
                modifier = Modifier.height(48.dp),
            ) {
                Text(stringResource(Res.string.game_exit_cancel))
            }
            Button(
                onClick = onConfirm,
                modifier = Modifier.height(48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(Res.string.game_exit_confirm))
            }
        }
    }
}

@Composable
fun GameResetDialog(ui: GameUiState) {
    GameModal(
        visible = ui.resetRequested,
        onDismiss = ui::cancelReset,
    ) {
        Text(
            text = stringResource(Res.string.game_drawer_reset_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(FograinTokens.Space.s4))
        Text(
            text = stringResource(Res.string.game_drawer_reset_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(FograinTokens.Space.s8))
        Row(
            modifier = Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(FograinTokens.Space.s2),
        ) {
            TextButton(onClick = ui::cancelReset, modifier = Modifier.height(48.dp)) {
                Text(stringResource(Res.string.game_cancel))
            }
            Button(
                onClick = ui::resetLayout,
                modifier = Modifier.height(48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(Res.string.game_drawer_reset_confirm))
            }
        }
    }
}

/**
 * Startup failure with a recoverable action.
 *
 * The technical detail is collapsed by default; the primary action opens the
 * log, and returning to the launcher writes a failed session result so the
 * launcher records the attempt instead of silently dropping it.
 */
@Composable
fun GameFailurePanel(
    ui: GameUiState,
    onOpenLog: () -> Unit,
    onExit: () -> Unit,
) {
    val failureKey = ui.failureKey ?: return
    var detailExpanded by remember(failureKey) { mutableStateOf(false) }
    GameModal(
        visible = ui.failureKey != null && !ui.logOpen,
        onDismiss = null,
    ) {
        Text(
            text = stringResource(Res.string.game_start_failed),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.height(FograinTokens.Space.s4))
        Text(
            text = failureMessage(failureKey),
            style = MaterialTheme.typography.bodyMedium,
        )
        val detail = ui.failureDetail
        if (!detail.isNullOrBlank()) {
            Spacer(Modifier.height(FograinTokens.Space.s2))
            TextButton(
                onClick = { detailExpanded = !detailExpanded },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = FograinTokens.Space.s2,
                    vertical = 0.dp,
                ),
            ) {
                Text(
                    text = stringResource(
                        if (detailExpanded) {
                            Res.string.game_failure_hide_detail
                        } else {
                            Res.string.game_failure_detail
                        },
                    ),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            if (detailExpanded) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp),
                    shape = RoundedCornerShape(FograinTokens.Radius.control),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    SelectionContainer {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(FograinTokens.Space.s4),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(FograinTokens.Space.s8))
        Row(
            modifier = Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(FograinTokens.Space.s2),
        ) {
            TextButton(onClick = onOpenLog, modifier = Modifier.height(48.dp)) {
                Text(stringResource(Res.string.game_failure_view_log))
            }
            Button(
                onClick = onExit,
                modifier = Modifier.height(48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(Res.string.game_failure_back))
            }
        }
    }
}

@Composable
private fun GameModal(
    visible: Boolean,
    onDismiss: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(120)),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.56f))
                .then(
                    if (onDismiss != null) {
                        Modifier.clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = onDismiss,
                        )
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            // `fillMaxWidth` then `widthIn` cannot shrink a fixed-width box:
            // measure the cap from the current window instead.
            val panelWidth = minOf(460.dp, maxWidth * 0.92f)
            Surface(
                modifier = Modifier
                    .width(panelWidth)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = {},
                    )
                    .padding(FograinTokens.Space.s10),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 8.dp,
            ) {
                Column(content = content)
            }
        }
    }
}
