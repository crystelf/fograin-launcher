package com.fograin.launcher.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Safe drawing insets in pixels (status/nav/cutout), applied to controls. */
data class GameInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
)

/**
 * A control with its pixel bounds for one viewport.
 *
 * [bounds] is the touch target; [visual] is what is drawn. They differ when a
 * small keycap (44 dp) is grown to the 48 dp minimum target so a fingertip
 * still hits it without the button looking oversized.
 */
data class ResolvedControl(
    val control: Control,
    val bounds: Rect,
    val visual: Rect = bounds,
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
 * Converts the dp layout into pixels for the current viewport.
 *
 * Controls are anchored to a corner of the safe area, so the action cluster
 * keeps a constant margin from the right edge at any aspect ratio, and its
 * vertical stack keeps its 10 dp rhythm.
 */
object ControlLayoutResolver {

    const val AXIS_THRESHOLD = 0.35f

    fun resolve(
        layout: ControlLayout,
        viewportWidth: Float,
        viewportHeight: Float,
        insets: GameInsets,
        minTouchPx: Float,
        density: Float = 1f,
    ): List<ResolvedControl> {
        if (viewportWidth <= 0f || viewportHeight <= 0f) return emptyList()
        val scale = if (density.isFinite() && density > 0f) density else 1f
        val safeLeft = insets.left.coerceIn(0f, viewportWidth)
        val safeTop = insets.top.coerceIn(0f, viewportHeight)
        val usableWidth = (viewportWidth - safeLeft - insets.right).coerceAtLeast(1f)
        val usableHeight = (viewportHeight - safeTop - insets.bottom).coerceAtLeast(1f)
        val minTarget = max(minTouchPx, 1f)
        return layout.visibleControls().mapNotNull { visible ->
            val control = visible.control
            val visualWidth = control.w * scale
            val visualHeight = control.h * scale
            if (visualWidth <= 0f || visualHeight <= 0f) return@mapNotNull null
            val horizontalMargin = control.x * scale
            val verticalMargin = control.y * scale
            val rawLeft = when (control.anchor) {
                ControlAnchor.TOP_LEFT, ControlAnchor.BOTTOM_LEFT ->
                    safeLeft + horizontalMargin

                ControlAnchor.TOP_RIGHT, ControlAnchor.BOTTOM_RIGHT ->
                    safeLeft + usableWidth - horizontalMargin - visualWidth
            }
            val rawTop = when (control.anchor) {
                ControlAnchor.TOP_LEFT, ControlAnchor.TOP_RIGHT ->
                    safeTop + verticalMargin

                ControlAnchor.BOTTOM_LEFT, ControlAnchor.BOTTOM_RIGHT ->
                    safeTop + usableHeight - verticalMargin - visualHeight
            }
            val maxLeft = (safeLeft + usableWidth - visualWidth).coerceAtLeast(safeLeft)
            val maxTop = (safeTop + usableHeight - visualHeight).coerceAtLeast(safeTop)
            val left = rawLeft.coerceIn(safeLeft, maxLeft)
            val top = rawTop.coerceIn(safeTop, maxTop)
            val visual = Rect(left, top, left + visualWidth, top + visualHeight)

            // The finger target is centred on the visual so the drawn margins
            // stay symmetric; it is clamped inside the safe area.
            val targetWidth = max(visualWidth, minTarget)
            val targetHeight = max(visualHeight, minTarget)
            val targetLeft = (visual.center.x - targetWidth / 2f)
                .coerceIn(safeLeft, (safeLeft + usableWidth - targetWidth).coerceAtLeast(safeLeft))
            val targetTop = (visual.center.y - targetHeight / 2f)
                .coerceIn(safeTop, (safeTop + usableHeight - targetHeight).coerceAtLeast(safeTop))
            ResolvedControl(
                control = control,
                bounds = Rect(
                    targetLeft,
                    targetTop,
                    targetLeft + targetWidth,
                    targetTop + targetHeight,
                ),
                visual = visual,
            )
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
        if (normalized.getDistance() <= deadZone) return Offset.Zero
        val scaled = ((magnitude / radius - deadZone) / (1f - deadZone)).coerceIn(0f, 1f)
        return unit * scaled
    }

    fun directionKeys(axes: Offset): DirectionKeys = DirectionKeys(
        up = axes.y < -AXIS_THRESHOLD,
        down = axes.y > AXIS_THRESHOLD,
        left = axes.x < -AXIS_THRESHOLD,
        right = axes.x > AXIS_THRESHOLD,
    )
}
