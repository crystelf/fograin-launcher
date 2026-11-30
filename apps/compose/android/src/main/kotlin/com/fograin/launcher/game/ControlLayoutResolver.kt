package com.fograin.launcher.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/** Safe drawing insets in pixels (status/nav/cutout), applied to controls. */
data class GameInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
)

/** A control with its pixel bounds for one viewport. */
data class ResolvedControl(
    val control: Control,
    val bounds: Rect,
) {
    val id: String get() = control.id

    fun contains(position: Offset): Boolean = bounds.contains(position)
}

/** Digital movement produced by a direction stick. */
data class DirectionKeys(
    val up: Boolean = false,
    val down: Boolean = false,
    val left: Boolean = false,
    val right: Boolean = false,
)

/**
 * Converts the thousandths-based layout into pixels.
 *
 * `w`/`h` are relative to the usable height (not width) so a round button stays
 * round on every aspect ratio. Bounds are clamped inside the safe area and
 * grown to the 48 dp minimum touch target before hit testing.
 */
object ControlLayoutResolver {

    const val AXIS_THRESHOLD = 0.35f

    fun resolve(
        layout: ControlLayout,
        viewportWidth: Float,
        viewportHeight: Float,
        insets: GameInsets,
        minTouchPx: Float,
    ): List<ResolvedControl> {
        if (viewportWidth <= 0f || viewportHeight <= 0f) return emptyList()
        val safeLeft = insets.left.coerceIn(0f, viewportWidth)
        val safeTop = insets.top.coerceIn(0f, viewportHeight)
        val usableWidth = (viewportWidth - safeLeft - insets.right).coerceAtLeast(1f)
        val usableHeight = (viewportHeight - safeTop - insets.bottom).coerceAtLeast(1f)
        return layout.visibleControls().mapNotNull { visible ->
            val control = visible.control
            val width = (control.w / 1000f * usableHeight).coerceAtLeast(minTouchPx)
            val height = (control.h / 1000f * usableHeight).coerceAtLeast(minTouchPx)
            val maxLeft = (safeLeft + usableWidth - width).coerceAtLeast(safeLeft)
            val maxTop = (safeTop + usableHeight - height).coerceAtLeast(safeTop)
            val left = (safeLeft + control.x / 1000f * usableWidth).coerceIn(safeLeft, maxLeft)
            val top = (safeTop + control.y / 1000f * usableHeight).coerceIn(safeTop, maxTop)
            ResolvedControl(control, Rect(left, top, left + width, top + height))
        }
    }

    /** Topmost control under [position]; draw order is list order. */
    fun hitTest(controls: List<ResolvedControl>, position: Offset): ResolvedControl? =
        controls.asReversed().firstOrNull { it.contains(position) }

    /** Clamped knob offset from the stick centre, for drawing. */
    fun knobOffset(control: ControlDirection, bounds: Rect, position: Offset): Offset {
        val radius = min(bounds.width, bounds.height) / 2f
        val delta = position - bounds.center
        val distance = sqrt(delta.x * delta.x + delta.y * delta.y)
        if (distance <= radius || distance == 0f) return delta
        return delta / distance * radius
    }

    /**
     * Dead-zone-scaled axes in `[-1, 1]`.
     *
     * The dead zone is a fraction of the radius; outside it the remaining
     * travel is rescaled to 0..1 so the first responsive pixel is still slow.
     */
    fun axes(control: ControlDirection, bounds: Rect, position: Offset): Offset {
        val radius = min(bounds.width, bounds.height) / 2f
        if (radius <= 0f) return Offset.Zero
        val delta = position - bounds.center
        val magnitude = sqrt(delta.x * delta.x + delta.y * delta.y)
        if (magnitude == 0f) return Offset.Zero
        val deadZone = (control.deadZone.coerceIn(0, 90)) / 100f
        val normalized = delta / radius
        val unit = delta / magnitude
        if (magnitude / radius <= deadZone) return Offset.Zero
        val scaled = ((magnitude / radius - deadZone) / (1f - deadZone)).coerceIn(0f, 1f)
        return unit * scaled
    }

    fun directionKeys(axes: Offset): DirectionKeys = DirectionKeys(
        up = axes.y < -AXIS_THRESHOLD,
        down = axes.y > AXIS_THRESHOLD,
        left = axes.x < -AXIS_THRESHOLD,
        right = axes.x > AXIS_THRESHOLD,
    )

    /**
     * Applies swipe acceleration for the look gesture.
     *
     * A long, fast swipe produces a larger delta per event than a slow one; a
     * small speed-dependent boost keeps turning workable without making the
     * first few pixels jumpy.
     */
    fun lookFactor(distancePx: Float, sensitivity: Float, accelerate: Boolean): Float {
        val base = sensitivity.coerceIn(
            GameSettings.MIN_SENSITIVITY,
            GameSettings.MAX_SENSITIVITY,
        )
        if (!accelerate) return base
        val speed = (abs(distancePx) / 24f).coerceIn(0f, 1.5f)
        return base * (1f + speed * 0.35f)
    }
}
