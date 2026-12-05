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
 * A control with resolved pixel bounds.
 * [bounds] is the touch target; [visual] is the drawn rect.
 */
data class ResolvedControl(
    val control: Control,
    val bounds: Rect,
    val visual: Rect = bounds,
) {
    val id: String get() = control.id

    fun contains(position: Offset): Boolean = bounds.contains(position)
}

/** Digital movement produced by a directional movement pad. */
data class DirectionKeys(
    val up: Boolean = false,
    val down: Boolean = false,
    val left: Boolean = false,
    val right: Boolean = false,
)

/** Converts the dp layout into pixel bounds for the current viewport. */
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

    /** Stick axes in `[-1, 1]`, scaled by the pad dead zone. */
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

    /** Fraction of the pad covered by each arrow cap. */
    const val CAP_FRACTION = 0.33f

    /**
     * Directions for a finger on a movement pad.
     * Caps snap to a cardinal; gaps fall back to the radial stick for diagonals.
     */
    fun directionKeys(
        control: ControlDirection,
        bounds: Rect,
        position: Offset,
    ): DirectionKeys = capDirection(bounds, position)
        ?: directionKeys(axes(control, bounds, position))

    /** Cardinal direction of the visible cap under [position], if any. */
    fun capDirection(bounds: Rect, position: Offset): DirectionKeys? {
        val cap = min(bounds.width, bounds.height) * CAP_FRACTION
        if (cap <= 0f) return null
        val center = bounds.center
        val up = Rect(center.x - cap / 2f, bounds.top, center.x + cap / 2f, bounds.top + cap)
        val down = Rect(
            center.x - cap / 2f,
            bounds.bottom - cap,
            center.x + cap / 2f,
            bounds.bottom,
        )
        val left = Rect(bounds.left, center.y - cap / 2f, bounds.left + cap, center.y + cap / 2f)
        val right = Rect(
            bounds.right - cap,
            center.y - cap / 2f,
            bounds.right,
            center.y + cap / 2f,
        )
        return when {
            up.contains(position) -> DirectionKeys(up = true)
            down.contains(position) -> DirectionKeys(down = true)
            left.contains(position) -> DirectionKeys(left = true)
            right.contains(position) -> DirectionKeys(right = true)
            else -> null
        }
    }

    fun directionKeys(axes: Offset): DirectionKeys = DirectionKeys(
        up = axes.y < -AXIS_THRESHOLD,
        down = axes.y > AXIS_THRESHOLD,
        left = axes.x < -AXIS_THRESHOLD,
        right = axes.x > AXIS_THRESHOLD,
    )
}
