package com.fograin.launcher.game

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.fograin.launcher.platform.CoreLaunchPlan
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_menu
import com.fograin.launcher.resources.game_exit
import com.fograin.launcher.resources.game_exit_cancel
import com.fograin.launcher.resources.game_exit_confirm
import com.fograin.launcher.resources.game_exit_message
import com.fograin.launcher.resources.game_exit_title
import com.fograin.launcher.resources.game_gl_info
import com.fograin.launcher.resources.game_graphics_failed
import com.fograin.launcher.resources.game_instance
import com.fograin.launcher.resources.game_jvm_failed
import com.fograin.launcher.resources.game_log
import com.fograin.launcher.resources.game_process_died
import com.fograin.launcher.resources.game_renderer
import com.fograin.launcher.resources.game_runtime_unavailable
import com.fograin.launcher.resources.game_stage_graphics
import com.fograin.launcher.resources.game_stage_jvm
import com.fograin.launcher.resources.game_stage_plan
import com.fograin.launcher.resources.game_stage_running
import com.fograin.launcher.resources.game_start_failed
import com.fograin.launcher.ui.components.StatusPill
import com.fograin.launcher.ui.components.StatusTone
import org.jetbrains.compose.resources.stringResource

/**
 * In-game overlay: the game surface plus the HUD, the menu ball and the exit
 * confirmation.
 *
 * Everything is drawn with the shared theme tokens (dark, translucent panels
 * so the HUD stays readable over a bright world). The surface is a
 * [TextureView] because it can be composited with Compose and rebuilt on
 * rotation without a second window.
 */
@Composable
fun GameOverlay(
    plan: CoreLaunchPlan?,
    stage: String,
    failureKey: String?,
    failureDetail: String?,
    ready: Boolean,
    exitRequested: Boolean,
    onCancelExit: () -> Unit,
    onConfirmExit: () -> Unit,
    onSurfaceAvailable: (Surface) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    glInfo: List<String>,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                TextureView(context).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(
                            surface: SurfaceTexture,
                            width: Int,
                            height: Int,
                        ) {
                            onSurfaceAvailable(Surface(surface))
                        }

                        override fun onSurfaceTextureSizeChanged(
                            surface: SurfaceTexture,
                            width: Int,
                            height: Int,
                        ) = Unit

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                            onSurfaceDestroyed()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                    }
                }
            },
        )

        StatusPill(
            text = stageLabel(stage),
            tone = if (ready) StatusTone.READY else StatusTone.RUNNING,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(16.dp),
        )

        // The ball opens the menu; long-press will open the control editor once
        // the touch layer lands.
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp)
                .size(56.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 2.dp,
        ) {
            IconButton(onClick = { menuOpen = !menuOpen }) {
                Icon(
                    imageVector = Icons.Outlined.Menu,
                    contentDescription = stringResource(Res.string.game_menu),
                )
            }
        }

        AnimatedVisibility(
            visible = menuOpen,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 88.dp),
            enter = fadeIn(tween(140)) + expandIn(expandFrom = Alignment.BottomEnd),
            exit = fadeOut(tween(120)) + shrinkOut(shrinkTowards = Alignment.BottomEnd),
        ) {
            GameMenu(
                plan = plan,
                glInfo = glInfo,
                onExit = {
                    menuOpen = false
                    onConfirmExit()
                },
            )
        }

        if (exitRequested) {
            ExitConfirmation(
                onCancel = onCancelExit,
                onConfirm = onConfirmExit,
            )
        }

        if (failureKey != null) {
            FailurePanel(
                message = failureMessage(failureKey),
                detail = failureDetail,
                onDismiss = onConfirmExit,
            )
        }
    }
}

@Composable
private fun GameMenu(plan: CoreLaunchPlan?, glInfo: List<String>, onExit: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 4.dp,
    ) {
        Column(
            modifier = Modifier
                .width(280.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MenuRow(stringResource(Res.string.game_instance), plan?.instanceId.orEmpty())
            MenuRow(stringResource(Res.string.game_renderer), plan?.renderer.orEmpty())
            if (glInfo.isNotEmpty()) {
                MenuRow(
                    label = stringResource(Res.string.game_gl_info),
                    value = glInfo.joinToString(" · "),
                    monospace = true,
                )
            }
            MenuRow(
                label = stringResource(Res.string.game_log),
                value = plan?.logFile.orEmpty(),
                monospace = true,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onExit,
                modifier = Modifier.height(48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Text(stringResource(Res.string.game_exit))
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, value: String, monospace: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value.ifEmpty { "—" },
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (monospace) FontFamily.Monospace else null,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ExitConfirmation(onCancel: () -> Unit, onConfirm: () -> Unit) {
    ModalPanel(onDismiss = onCancel) {
        Text(
            text = stringResource(Res.string.game_exit_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.game_exit_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onCancel, modifier = Modifier.height(48.dp)) {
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
private fun FailurePanel(message: String, detail: String?, onDismiss: () -> Unit) {
    ModalPanel(onDismiss = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(Res.string.game_start_failed),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (!detail.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.End)
                .height(48.dp),
        ) {
            Text(stringResource(Res.string.game_exit))
        }
    }
}

/** Scrim plus a centered panel; tapping the scrim dismisses. */
@Composable
private fun ModalPanel(onDismiss: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.48f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 420.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(20.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 6.dp,
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun stageLabel(stage: String): String = when (stage) {
    "game.stage.plan" -> stringResource(Res.string.game_stage_plan)
    "game.stage.jvm" -> stringResource(Res.string.game_stage_jvm)
    "game.stage.graphics" -> stringResource(Res.string.game_stage_graphics)
    "game.stage.running" -> stringResource(Res.string.game_stage_running)
    else -> ""
}

@Composable
private fun failureMessage(key: String): String = when (key) {
    "error.game.runtime_unavailable" -> stringResource(Res.string.game_runtime_unavailable)
    "error.launch.game_process_died" -> stringResource(Res.string.game_process_died)
    "error.launch.plan_missing" -> stringResource(Res.string.game_start_failed)
    "error.launch.jvm_launch", "error.launch.jvm_library" ->
        stringResource(Res.string.game_jvm_failed)
    "error.launch.exit_code" -> stringResource(Res.string.game_process_died)
    "error.game.graphics_unavailable", "error.game.graphics_lost" ->
        stringResource(Res.string.game_graphics_failed)
    else -> stringResource(Res.string.game_start_failed)
}
