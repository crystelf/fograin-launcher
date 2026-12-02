package com.fograin.launcher.ui.game

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_launch_cancel
import com.fograin.launcher.resources.game_stage_graphics
import com.fograin.launcher.resources.game_stage_jvm
import com.fograin.launcher.resources.game_stage_plan
import com.fograin.launcher.resources.game_stage_running
import org.jetbrains.compose.resources.stringResource

/**
 * Opaque launch screen over the game surface.
 *
 * The embedded JVM takes a few seconds to boot before Minecraft draws its own
 * window. A quiet, centered status with one moving progress line tells the
 * player the launch is alive without turning the wait into a dashboard; the
 * only action is leaving the launch.
 */
@Composable
fun GameLaunchScreen(
    instanceName: String,
    versionLine: String,
    stage: String,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.surfaceContainerLowest,
                        MaterialTheme.colorScheme.surface,
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        // A soft accent glow keeps the empty background from reading as a
        // crash screen without introducing a second visual language.
        val glow = MaterialTheme.colorScheme.primary
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glow.copy(alpha = 0.14f), glow.copy(alpha = 0f)),
                    center = center,
                    radius = size.minDimension * 0.62f,
                ),
                radius = size.minDimension * 0.62f,
                center = center,
            )
        }

        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .padding(horizontal = FograinTokens.Space.s10),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                modifier = Modifier.size(64.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.SportsEsports,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Spacer(Modifier.height(FograinTokens.Space.s6))
            Text(
                text = instanceName.ifBlank { "Minecraft" },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (versionLine.isNotBlank()) {
                Spacer(Modifier.height(FograinTokens.Space.s1))
                Text(
                    text = versionLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(FograinTokens.Space.s11))
            LaunchProgress()
            Spacer(Modifier.height(FograinTokens.Space.s4))
            Text(
                text = stageText(stage),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(FograinTokens.Space.s4))
            TextButton(
                onClick = onExit,
                modifier = Modifier.height(48.dp),
            ) {
                Text(
                    text = stringResource(Res.string.game_launch_cancel),
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/** A thin indeterminate line: one moving highlight on a muted track. */
@Composable
private fun LaunchProgress() {
    val transition = rememberInfiniteTransition(label = "launch-progress")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "launch-progress-shift",
    )
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Canvas(
        modifier = Modifier
            .width(168.dp)
            .height(3.dp),
    ) {
        val radius = CornerRadius(size.height / 2f)
        drawRoundRect(color = track, cornerRadius = radius)
        val segment = size.width * 0.42f
        // Keep the highlight on the track for the whole cycle: it slides
        // between the ends instead of disappearing off-screen.
        val start = (size.width - segment) * shift
        clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height) {
            drawRoundRect(
                color = accent,
                topLeft = Offset(start, 0f),
                size = Size(segment, size.height),
                cornerRadius = radius,
            )
        }
    }
}

@Composable
private fun stageText(stage: String): String = when (stage) {
    "game.stage.jvm" -> stringResource(Res.string.game_stage_jvm)
    "game.stage.graphics" -> stringResource(Res.string.game_stage_graphics)
    "game.stage.running" -> stringResource(Res.string.game_stage_running)
    else -> stringResource(Res.string.game_stage_plan)
}