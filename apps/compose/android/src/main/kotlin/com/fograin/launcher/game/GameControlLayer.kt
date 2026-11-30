package com.fograin.launcher.game

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_control_chat
import com.fograin.launcher.resources.game_control_inventory
import com.fograin.launcher.resources.game_control_jump
import com.fograin.launcher.resources.game_control_menu
import com.fograin.launcher.resources.game_control_move
import com.fograin.launcher.resources.game_control_sneak
import com.fograin.launcher.resources.game_control_sprint
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * Draws the on-screen controls. This layer is purely visual: the single
 * pointer router in [GameInputRouter] owns hit testing, so a button never
 * fights the look gesture for a pointer.
 */
@Composable
fun GameControlLayer(
    controls: List<ResolvedControl>,
    router: GameInputRouter,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val density = LocalDensity.current
    Box(modifier = modifier.fillMaxSize()) {
        controls.forEach { resolved ->
            key(resolved.id) {
                val width = with(density) { resolved.bounds.width.toDp() }
                val height = with(density) { resolved.bounds.height.toDp() }
                Box(
                    modifier = Modifier
                        .offsetPx(resolved.bounds.left, resolved.bounds.top)
                        .size(width, height),
                ) {
                    when (val control = resolved.control) {
                        is ControlButton -> GameButton(control, router)
                        is ControlDirection -> GameDirectionStick(control, router)
                    }
                }
            }
        }
    }
}

@Composable
private fun GameButton(control: ControlButton, router: GameInputRouter) {
    val pressed = router.pressed[control.id] == true
    val label = controlLabel(control)
    val icon = controlIcon(control.labelKey)
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = tween(90),
        label = "control-scale",
    )
    val fill by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.surface.copy(
            alpha = if (pressed) 0.68f else 0.34f,
        ),
        animationSpec = tween(110),
        label = "control-fill",
    )
    val border by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.onSurface.copy(
            alpha = if (pressed) 0.78f else 0.42f,
        ),
        animationSpec = tween(110),
        label = "control-border",
    )
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics {
                contentDescription = label
                role = Role.Button
            },
        shape = CircleShape,
        color = fill,
        border = BorderStroke(1.dp, border),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = FograinTokens.Space.s2),
                )
            }
        }
    }
}

@Composable
private fun GameDirectionStick(control: ControlDirection, router: GameInputRouter) {
    val pressed = router.pressed[control.id] == true
    val knob = router.knobs[control.id] ?: androidx.compose.ui.geometry.Offset.Zero
    val label = controlLabel(control)
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .semantics { contentDescription = label },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (pressed) 0.30f else 0.22f),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.onSurface.copy(alpha = if (pressed) 0.55f else 0.35f),
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            // 44 % of the stick reads as a thumb without hiding the travel
            // range; it is measured from the resolved control size, never from
            // a hard-coded dp value.
            val knobSize = minOf(maxWidth, maxHeight) * 0.44f
            Box(
                modifier = Modifier
                    .offsetPx(knob.x, knob.y)
                    .size(knobSize)
                    .clip(CircleShape)
                    .background(
                        MaterialTheme.colorScheme.onSurface.copy(
                            alpha = if (pressed) 0.42f else 0.24f,
                        ),
                    ),
            )
        }
    }
}

/** Pixel offset without a dp rounding step; layout math is already in pixels. */
private fun Modifier.offsetPx(x: Float, y: Float): Modifier =
    this.then(
        Modifier.offset {
            IntOffset(x.roundToInt(), y.roundToInt())
        },
    )

@Composable
private fun controlLabel(control: Control): String = when (control.labelKey) {
    "move" -> stringResource(Res.string.game_control_move)
    "jump" -> stringResource(Res.string.game_control_jump)
    "sneak" -> stringResource(Res.string.game_control_sneak)
    "sprint" -> stringResource(Res.string.game_control_sprint)
    "inventory" -> stringResource(Res.string.game_control_inventory)
    "chat" -> stringResource(Res.string.game_control_chat)
    "menu" -> stringResource(Res.string.game_control_menu)
    else -> control.label
}

private fun controlIcon(labelKey: String?): ImageVector? = when (labelKey) {
    "inventory" -> Icons.Outlined.Inventory2
    "chat" -> Icons.Outlined.ChatBubbleOutline
    "menu" -> Icons.Outlined.Menu
    else -> null
}
