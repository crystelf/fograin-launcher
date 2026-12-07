package com.fograin.launcher.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_ball_settings
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * Draggable menu ball.
 *
 * Tap opens the game settings drawer, long-press the controls drawer, drag
 * moves it and snaps to the nearest horizontal edge. The position is persisted
 * in the game settings file, so it survives the process boundary.
 */
@Composable
fun GameMenuBall(
    ui: GameUiState,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!ui.ready || ui.failureKey != null || ui.chatActive || ui.logOpen ||
        ui.drawer != null
    ) {
        return
    }
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val ballSize = 56.dp
    val ballPx = with(density) { ballSize.toPx() }
    val margin = with(density) { 10.dp.toPx() }
    val description = stringResource(Res.string.game_ball_settings)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val areaWidth = constraints.maxWidth.toFloat() - ballPx - margin * 2f
        val areaHeight = constraints.maxHeight.toFloat() - ballPx - margin * 2f
        if (areaWidth <= 0f || areaHeight <= 0f) return@BoxWithConstraints

        val base = Offset(
            margin + ui.settings.ballX.coerceIn(0f, 1f) * areaWidth,
            margin + ui.settings.ballY.coerceIn(0f, 1f) * areaHeight,
        )
        val viewportWidthPx = constraints.maxWidth.toFloat()
        var position by remember { mutableStateOf(base) }
        var dragging by remember { mutableStateOf(false) }

        LaunchedEffect(base) {
            if (!dragging) position = base
        }

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(position.x.roundToInt(), position.y.roundToInt())
                }
                .size(ballSize)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                    onClick {
                        onTap()
                        true
                    }
                },
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { onTap() },
                            onLongPress = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongPress()
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { dragging = true },
                            onDragEnd = {
                                dragging = false
                                val snappedX = if (position.x + ballPx / 2f <
                                    viewportWidthPx / 2f
                                ) {
                                    margin
                                } else {
                                    margin + areaWidth
                                }
                                val snappedY =
                                    position.y.coerceIn(margin, margin + areaHeight)
                                position = Offset(snappedX, snappedY)
                                ui.updateSettings {
                                    it.copy(
                                        ballX = ((snappedX - margin) / areaWidth).coerceIn(0f, 1f),
                                        ballY = ((snappedY - margin) / areaHeight).coerceIn(0f, 1f),
                                    )
                                }
                            },
                            onDragCancel = {
                                dragging = false
                                position = base
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                position = Offset(
                                    (position.x + dragAmount.x)
                                        .coerceIn(margin, margin + areaWidth),
                                    (position.y + dragAmount.y)
                                        .coerceIn(margin, margin + areaHeight),
                                )
                            },
                        )
                    },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.64f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
                ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.SportsEsports,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}
