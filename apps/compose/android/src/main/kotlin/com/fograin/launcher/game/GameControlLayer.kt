package com.fograin.launcher.game

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_control_attack
import com.fograin.launcher.resources.game_control_chat
import com.fograin.launcher.resources.game_control_inventory
import com.fograin.launcher.resources.game_control_jump
import com.fograin.launcher.resources.game_control_menu
import com.fograin.launcher.resources.game_control_move
import com.fograin.launcher.resources.game_control_sneak
import com.fograin.launcher.resources.game_control_use
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * Draws the on-screen controls; hit testing lives in [GameInputRouter].
 * Caps show the bound key so the layer stays language-neutral.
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
                val width = with(density) { resolved.visual.width.toDp() }
                val height = with(density) { resolved.visual.height.toDp() }
                Box(
                    modifier = Modifier
                        .offsetPx(resolved.visual.left, resolved.visual.top)
                        .size(width, height),
                ) {
                    when (val control = resolved.control) {
                        is ControlButton -> GameKey(control, resolved.id, router)
                        is ControlDirection -> GameDirectionPad(control, resolved.id, router)
                    }
                }
            }
        }
    }
}

@Composable
private fun GameKey(control: ControlButton, id: String, router: GameInputRouter) {
    val held = router.pressed[id] == true
    val latched = control.toggle && router.toggled[id] == true
    val active = held || latched
    val description = controlDescription(control)
    val label = keycapLabel(control)
    val scale by animateFloatAsState(
        targetValue = if (held) 0.94f else 1f,
        animationSpec = tween(90),
        label = "keycap-scale",
    )
    val fill by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.surface.copy(
            alpha = when {
                held -> 0.82f
                latched -> 0.62f
                else -> 0.40f
            },
        ),
        animationSpec = tween(110),
        label = "keycap-fill",
    )
    val stroke by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.95f)
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f)
        },
        animationSpec = tween(110),
        label = "keycap-stroke",
    )
    val text by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f)
        },
        animationSpec = tween(110),
        label = "keycap-text",
    )
    val shape = RoundedCornerShape(
        if (control.w >= 56) FograinTokens.Radius.card else FograinTokens.Radius.control,
    )
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics {
                contentDescription = description
                role = Role.Button
            },
        shape = shape,
        color = fill,
        border = BorderStroke(if (latched) 1.5.dp else 1.dp, stroke),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontSize = keycapFontSize(label),
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp,
                textAlign = TextAlign.Center,
                color = text,
                maxLines = 1,
                overflow = TextOverflow.Clip,
                modifier = Modifier.padding(horizontal = FograinTokens.Space.s2),
            )
            if (control.toggle) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(FograinTokens.Space.s3)
                        .size(5.dp)
                        .background(
                            color = if (latched) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                            },
                            shape = CircleShape,
                        ),
                )
            }
        }
    }
}

@Composable
private fun GameDirectionPad(control: ControlDirection, id: String, router: GameInputRouter) {
    val keys = router.directions[id] ?: DirectionKeys()
    val description = controlDescription(control)
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .semantics { contentDescription = description },
    ) {
        // Four caps form one D-pad and share a single pointer target.
        val extent = minOf(maxWidth, maxHeight)
        val cap = extent * ControlLayoutResolver.CAP_FRACTION
        DirectionCap(
            icon = Icons.Filled.KeyboardArrowUp,
            active = keys.up,
            size = cap,
            alignment = Alignment.TopCenter,
        )
        DirectionCap(
            icon = Icons.Filled.KeyboardArrowDown,
            active = keys.down,
            size = cap,
            alignment = Alignment.BottomCenter,
        )
        DirectionCap(
            icon = Icons.Filled.ChevronLeft,
            active = keys.left,
            size = cap,
            alignment = Alignment.CenterStart,
        )
        DirectionCap(
            icon = Icons.Filled.ChevronRight,
            active = keys.right,
            size = cap,
            alignment = Alignment.CenterEnd,
        )
    }
}

/** One arrow cap of the movement pad, styled like the action keycaps. */
@Composable
private fun BoxScope.DirectionCap(
    icon: ImageVector,
    active: Boolean,
    size: Dp,
    alignment: Alignment,
) {
    val scale by animateFloatAsState(
        targetValue = if (active) 0.94f else 1f,
        animationSpec = tween(90),
        label = "direction-cap-scale",
    )
    val fill by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.surface.copy(
            alpha = if (active) 0.82f else 0.40f,
        ),
        animationSpec = tween(110),
        label = "direction-cap-fill",
    )
    val stroke by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.95f)
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f)
        },
        animationSpec = tween(110),
        label = "direction-cap-stroke",
    )
    val tint by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f)
        },
        animationSpec = tween(110),
        label = "direction-cap-tint",
    )
    Surface(
        modifier = Modifier
            .align(alignment)
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = RoundedCornerShape(FograinTokens.Radius.control),
        color = fill,
        border = BorderStroke(1.dp, stroke),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(size * 0.52f),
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

private fun keycapFontSize(label: String) = when {
    label.length <= 1 -> FograinTokens.Type.heading
    label.length <= 3 -> FograinTokens.Type.body
    else -> FograinTokens.Type.caption
}

/** The bound key rendered on the cap, never a translated verb. */
private fun keycapLabel(control: ControlButton): String {
    mouseKeyLabel(control)?.let { return it }
    val bound = control.events.press.filterIsInstance<KeyAction>().firstOrNull()?.key
    if (bound != null) return readableKey(bound)
    return when (control.labelKey) {
        "chat" -> "T"
        "menu" -> "ESC"
        "inventory" -> "E"
        "jump" -> "SPACE"
        "sneak" -> "SHIFT"
        else -> control.label.ifBlank { "•" }
    }
}

/** Mouse caps use a short, language-neutral label. */
private fun mouseKeyLabel(control: ControlButton): String? {
    if (control.labelKey == "attack") return "LMB"
    if (control.labelKey == "use") return "RMB"
    val mouse = control.events.press.filterIsInstance<MouseAction>().firstOrNull() ?: return null
    return when (mouse.button.lowercase()) {
        "left" -> "LMB"
        "right" -> "RMB"
        "middle" -> "MMB"
        else -> null
    }
}

private fun readableKey(name: String): String = when (name) {
    "LEFT_SHIFT", "RIGHT_SHIFT" -> "SHIFT"
    "LEFT_CONTROL", "RIGHT_CONTROL" -> "CTRL"
    "LEFT_ALT", "RIGHT_ALT" -> "ALT"
    "ESCAPE" -> "ESC"
    "BACKSPACE" -> "⌫"
    "ENTER" -> "ENTER"
    else -> name
}

@Composable
private fun controlDescription(control: Control): String = when (control.labelKey) {
    "move" -> stringResource(Res.string.game_control_move)
    "jump" -> stringResource(Res.string.game_control_jump)
    "sneak" -> stringResource(Res.string.game_control_sneak)
    "attack" -> stringResource(Res.string.game_control_attack)
    "use" -> stringResource(Res.string.game_control_use)
    "inventory" -> stringResource(Res.string.game_control_inventory)
    "chat" -> stringResource(Res.string.game_control_chat)
    "menu" -> stringResource(Res.string.game_control_menu)
    else -> control.label
}
