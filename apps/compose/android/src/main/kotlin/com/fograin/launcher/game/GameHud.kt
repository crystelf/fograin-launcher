package com.fograin.launcher.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_graphics_failed
import com.fograin.launcher.resources.game_hud_fps
import com.fograin.launcher.resources.game_jvm_failed
import com.fograin.launcher.resources.game_notice_controls_hidden
import com.fograin.launcher.resources.game_process_died
import com.fograin.launcher.resources.game_runtime_unavailable
import com.fograin.launcher.resources.game_start_failed
import com.fograin.launcher.resources.notice_layout_reset
import com.fograin.launcher.ui.components.StatusPill
import com.fograin.launcher.ui.components.StatusTone
import org.jetbrains.compose.resources.stringResource

/** Optional FPS readout. Startup, controls and the log live elsewhere. */
@Composable
fun GameHud(ui: GameUiState, modifier: Modifier = Modifier) {
    if (!ui.ready || !ui.settings.showFps) return
    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = FograinTokens.Space.s8, vertical = FograinTokens.Space.s6),
    ) {
        Surface(
            modifier = Modifier.align(Alignment.TopEnd),
            shape = RoundedCornerShape(FograinTokens.Radius.control),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.52f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Text(
                text = stringResource(Res.string.game_hud_fps, ui.fps ?: 0),
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(
                    horizontal = FograinTokens.Space.s4,
                    vertical = FograinTokens.Space.s2,
                ),
            )
        }
    }
}

/** Virtual mouse cursor drawn while the game has released the pointer. */
@Composable
fun GameCursor(visible: Boolean, position: Offset, modifier: Modifier = Modifier) {
    if (!visible) return
    val fill = MaterialTheme.colorScheme.inverseSurface
    val outline = MaterialTheme.colorScheme.inverseOnSurface
    Canvas(modifier = modifier.fillMaxSize()) {
        if (position.x < 0f || position.y < 0f) return@Canvas
        val unit = 1.15.dp.toPx()
        val arrow = Path().apply {
            moveTo(position.x, position.y)
            lineTo(position.x, position.y + 16f * unit)
            lineTo(position.x + 4.4f * unit, position.y + 11.6f * unit)
            lineTo(position.x + 7.2f * unit, position.y + 17.2f * unit)
            lineTo(position.x + 10.2f * unit, position.y + 15.8f * unit)
            lineTo(position.x + 7.4f * unit, position.y + 10.3f * unit)
            lineTo(position.x + 12.6f * unit, position.y + 10.3f * unit)
            close()
        }
        drawPath(arrow, fill)
        drawPath(arrow, outline, style = Stroke(width = 1.2.dp.toPx()))
    }
}

/** Transient confirmation (layout reset, log share failure, …). */
@Composable
fun GameNotice(notice: String?, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = notice != null,
        modifier = modifier,
        enter = fadeIn(tween(120)) + expandIn(expandFrom = Alignment.TopCenter),
        exit = fadeOut(tween(140)) + shrinkOut(shrinkTowards = Alignment.TopCenter),
    ) {
        StatusPill(
            text = noticeText(notice.orEmpty()),
            tone = StatusTone.NEUTRAL,
        )
    }
}

@Composable
private fun noticeText(notice: String): String = when (notice) {
    GameUiState.NOTICE_LAYOUT_RESET -> stringResource(Res.string.notice_layout_reset)
    GameUiState.NOTICE_CONTROLS_HIDDEN ->
        stringResource(Res.string.game_notice_controls_hidden)
    else -> notice
}

@Composable
fun failureMessage(key: String): String = when (key) {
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
