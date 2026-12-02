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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
 * Draws the on-screen controls. This layer is purely visual: the single
 * pointer router in [GameInputRouter] owns hit testing, so a button never
 * fights the look gesture for a pointer.
 *
 * Caps show the key they press (`SPACE`, `SHIFT`, `E`, …) instead of a
 * translated verb, which keeps the surface language-neutral and readable while
 * looking at the game. The localized purpose is still the accessibility label.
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
                        is ControlDirection -> GameStick(control, resolved.id, router)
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
private fun GameStick(control: ControlDirection, id: String, router: GameInputRouter) {
    val pressed = router.pressed[id] == true
    val knob = router.knobs[id] ?: androidx.compose.ui.geometry.Offset.Zero
    val description = controlDescription(control)
    val density = LocalDensity.current.density
    val knobSize = 0.42f
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .semantics { contentDescription = description },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (pressed) 0.34f else 0.22f),
        border = BorderStroke(
            1.dp,
            if (pressed) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f)
            },
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            // 42 % of the stick reads as a thumb without hiding the travel
            // range; it is measured from the resolved control size.
            Box(
                modifier = Modifier
                    .offsetPx(knob.x, knob.y)
                    .size(minOf(maxWidth, maxHeight) * knobSize)
                    .clip(CircleShape)
                    .background(
                        MaterialTheme.colorScheme.onSurface.copy(
                            alpha = if (pressed) 0.46f else 0.26f,
                        ),
                    ),
            )
            val travel = minOf(maxWidth, maxHeight)
            val hintColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
            val activeColor = MaterialTheme.colorScheme.primary
            val deadZone = 6.dp.value * density
            val up = knob.y < -deadZone
            val down = knob.y > deadZone
            val left = knob.x < -deadZone
            val right = knob.x > deadZone
            StickLetter(
                text = "W",
                active = up,
                color = if (up) activeColor else hintColor,
                size = travel,
                alignment = Alignment.TopCenter,
            )
            StickLetter(
                text = "S",
                active = down,
                color = if (down) activeColor else hintColor,
                size = travel,
                alignment = Alignment.BottomCenter,
            )
            StickLetter(
                text = "A",
                active = left,
                color = if (left) activeColor else hintColor,
                size = travel,
                alignment = Alignment.CenterStart,
            )
            StickLetter(
                text = "D",
                active = right,
                color = if (right) activeColor else hintColor,
                size = travel,
                alignment = Alignment.CenterEnd,
            )
        }
    }
}

@Composable
private fun BoxScope.StickLetter(
    text: String,
    active: Boolean,
    color: Color,
    size: Dp,
    alignment: Alignment,
) {
    Text(
        text = text,
        color = color,
        fontFamily = FontFamily.Monospace,
        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
        fontSize = if (size >= 120.dp) 11.sp else 9.sp,
        modifier = Modifier
            .align(alignment)
            .padding(FograinTokens.Space.s4),
    )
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
