package com.fograin.launcher.game

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pointer state machine for the in-game touch layer.
 *
 * One router owns every finger on screen. Controls are hit-tested explicitly
 * here instead of each button using its own gesture detector, so multi-touch
 * (stick + jump + look) and two-finger scrolling have a single owner per
 * pointer and cannot fight each other.
 *
 * The class is deliberately free of Android/Compose UI dependencies apart from
 * `Offset` and observable maps, which makes the gesture rules unit-testable.
 * All methods must be called on the UI thread.
 */
class GameInputRouter(
    private val sink: GameInputSink,
    private val settings: () -> GameSettings,
    private val isCursorCaptured: () -> Boolean,
    private val now: () -> Long,
    private val touchSlopPx: Float,
) {
    /** Button/control pressed state, read by the visuals. */
    val pressed = mutableStateMapOf<String, Boolean>()

    /** Joystick knob offset per control, read by the visuals. */
    val knobs = mutableStateMapOf<String, Offset>()

    /** Set by the overlay from `BoxWithConstraints`; used for left-half blocking. */
    var viewportWidth: Float = 0f

    private var controls: List<ResolvedControl> = emptyList()
    private val pointers = LinkedHashMap<Long, PointerState>()

    private var scrollLastY = 0f
    private var scrollAccum = 0f

    fun setControls(value: List<ResolvedControl>) {
        controls = value
    }

    fun onDown(id: Long, position: Offset) {
        if (pointers.containsKey(id)) return
        val timestamp = now()
        val hit = ControlLayoutResolver.hitTest(controls, position)
        if (hit != null) {
            val state = PointerState(
                id = id,
                owner = Owner.CONTROL,
                start = position,
                last = position,
                downAt = timestamp,
                control = hit,
            )
            pointers[id] = state
            pressed[hit.id] = true
            if (hit.control is ControlDirection) {
                knobs[hit.id] = Offset.Zero
            } else {
                executeActions(hit.control.events.press, pressed = true, pointer = state)
            }
            if (hit.control.events.longPress.isNotEmpty()) {
                state.longPressDeadline = timestamp + GameSettings.LONG_PRESS_MS
            }
            return
        }

        val freePointers = pointers.values.filter {
            it.owner == Owner.LOOK || it.owner == Owner.SCROLL
        }
        if (freePointers.isEmpty()) {
            val state = PointerState(
                id = id,
                owner = Owner.LOOK,
                start = position,
                last = position,
                downAt = timestamp,
                tapEligible = true,
                blockLook = settings().blockLeftHalf && position.x < viewportWidth / 2f,
            )
            if (isCursorCaptured()) {
                state.longPressDeadline = timestamp + GameSettings.LONG_PRESS_MS
            } else {
                // Menu mode: the touch position is the cursor position.
                sink.cursor(position.x, position.y)
            }
            pointers[id] = state
            return
        }

        // A second free finger turns the gesture into scrolling. Controls are
        // deliberately untouched: stick + jump + a scroll gesture can coexist.
        freePointers.forEach { existing ->
            cancelLongPress(existing)
            releaseLongPress(existing)
            existing.owner = Owner.SCROLL
            existing.tapEligible = false
            releaseTracked(existing)
        }
        val state = PointerState(
            id = id,
            owner = Owner.SCROLL,
            start = position,
            last = position,
            downAt = timestamp,
            tapEligible = false,
        )
        pointers[id] = state
        scrollLastY = scrollCentroidY()
        scrollAccum = 0f
    }

    fun onMove(id: Long, position: Offset) {
        val state = pointers[id] ?: return
        val previous = state.last
        state.last = position
        when (state.owner) {
            Owner.CONTROL -> handleControlMove(state, position)
            Owner.LOOK -> handleLookMove(state, position, previous)
            Owner.SCROLL -> handleScrollMove()
        }
    }

    fun onUp(id: Long, position: Offset) {
        val state = pointers.remove(id) ?: return
        state.last = position
        when (state.owner) {
            Owner.CONTROL -> {
                releaseControl(state)
                // A direction stick holds WASD indirectly: release whatever
                // this pointer pressed before the state is dropped.
                releaseTracked(state)
            }

            Owner.LOOK -> {
                if (state.longPressFired) {
                    releaseLongPress(state)
                } else if (state.tapEligible && !state.moved) {
                    tap(state, position)
                }
                cancelLongPress(state)
                releaseTracked(state)
            }

            Owner.SCROLL -> {
                if (pointers.values.none { it.owner == Owner.SCROLL }) {
                    scrollAccum = 0f
                } else {
                    scrollLastY = scrollCentroidY()
                }
            }
        }
        pressed.remove(state.control?.id)
        state.control?.let { knobs.remove(it.id) }
    }

    fun onCancel(id: Long) {
        val state = pointers.remove(id) ?: return
        if (state.owner == Owner.CONTROL) {
            releaseControl(state)
        } else {
            cancelLongPress(state)
            releaseLongPress(state)
        }
        releaseTracked(state)
        pressed.remove(state.control?.id)
        state.control?.let { knobs.remove(it.id) }
        if (pointers.values.none { it.owner == Owner.SCROLL }) {
            scrollAccum = 0f
        }
    }

    /**
     * Fires time-based gestures. Call every frame (about 16 ms) from a
     * `LaunchedEffect`; doing it here instead of with per-pointer timers keeps
     * cancellation race-free when a second finger lands.
     */
    fun tick() {
        val timestamp = now()
        pointers.values.forEach { state ->
            val deadline = state.longPressDeadline ?: return@forEach
            if (timestamp < deadline || state.moved) return@forEach
            state.longPressDeadline = null
            if (state.owner == Owner.LOOK && isCursorCaptured()) {
                val button = if (settings().longPressAction == GameSettings.LONG_PRESS_USE) {
                    GlfwKeys.MOUSE_RIGHT
                } else {
                    GlfwKeys.MOUSE_LEFT
                }
                if (state.longPressButton == null) {
                    state.longPressButton = button
                    state.longPressFired = true
                    sink.mouse(button, true)
                }
            } else if (state.owner == Owner.CONTROL) {
                val control = state.control ?: return@forEach
                executeActions(control.control.events.longPress, pressed = true, pointer = state)
                state.longPressFired = true
            }
        }
    }

    /**
     * Releases every key/button held by the router and by the native queue.
     * Called when a drawer opens, the activity pauses or focus is lost.
     */
    fun releaseAll() {
        pointers.values.forEach { state ->
            if (state.owner == Owner.CONTROL) {
                executeActions(state.control?.control?.events?.release.orEmpty(), false, state)
            }
            cancelLongPress(state)
            releaseLongPress(state)
            releaseTracked(state)
        }
        pointers.clear()
        pressed.clear()
        knobs.clear()
        scrollAccum = 0f
        sink.releaseAll()
    }

    // --- Look / tap ---------------------------------------------------------

    private fun handleLookMove(state: PointerState, position: Offset, previous: Offset) {
        val distance = (position - state.start).getDistance()
        val wasMoved = state.moved
        if (!wasMoved && distance > touchSlopPx) {
            state.moved = true
            cancelLongPress(state)
        }
        if (!state.moved) {
            if (!isCursorCaptured() && !state.blockLook) {
                sink.cursor(position.x, position.y)
            }
            return
        }
        if (state.blockLook) return
        if (!isCursorCaptured()) {
            sink.cursor(position.x, position.y)
            return
        }
        // First movement after the slop sends the whole accumulated delta so
        // the view does not lose the initial few pixels.
        val delta = if (!wasMoved) position - state.start else position - previous
        val distanceNow = delta.getDistance()
        val factor = ControlLayoutResolver.lookFactor(
            distancePx = distanceNow,
            sensitivity = settings().mouseSensitivity,
            accelerate = settings().swipeAcceleration,
        )
        sink.look(delta.x * factor, delta.y * factor)
    }

    private fun tap(state: PointerState, position: Offset) {
        if (!isCursorCaptured()) {
            sink.cursor(position.x, position.y)
        }
        // Menus always use the primary button; gameplay taps follow the
        // chosen gesture mode (build = place/right, fight = attack/left).
        val button = if (!isCursorCaptured() || settings().isFightMode) {
            GlfwKeys.MOUSE_LEFT
        } else {
            GlfwKeys.MOUSE_RIGHT
        }
        sink.mouse(button, true)
        sink.mouse(button, false)
    }

    private fun releaseLongPress(state: PointerState) {
        val button = state.longPressButton ?: return
        state.longPressButton = null
        sink.mouse(button, false)
    }

    private fun cancelLongPress(state: PointerState) {
        state.longPressDeadline = null
    }

    // --- Controls -----------------------------------------------------------

    private fun handleControlMove(state: PointerState, position: Offset) {
        val hit = state.control ?: return
        val control = hit.control as? ControlDirection ?: return
        val knob = ControlLayoutResolver.knobOffset(control, hit.bounds, position)
        knobs[hit.id] = knob
        val axes = ControlLayoutResolver.axes(control, hit.bounds, position)
        val keys = ControlLayoutResolver.directionKeys(axes)
        applyDirectionKeys(state, keys)
    }

    private fun applyDirectionKeys(state: PointerState, keys: DirectionKeys) {
        val previous = state.directionKeys
        applyDirectionKey(state, previous.up, keys.up, GlfwKeys.NAME_W)
        applyDirectionKey(state, previous.down, keys.down, GlfwKeys.NAME_S)
        applyDirectionKey(state, previous.left, keys.left, GlfwKeys.NAME_A)
        applyDirectionKey(state, previous.right, keys.right, GlfwKeys.NAME_D)
        state.directionKeys = keys
    }

    private fun applyDirectionKey(
        state: PointerState,
        wasDown: Boolean,
        isDown: Boolean,
        name: String,
    ) {
        if (wasDown == isDown) return
        val key = GlfwKeys.key(name) ?: return
        if (isDown) {
            pressKey(state, key, 0)
        } else {
            releaseKey(state, key)
        }
    }

    private fun releaseControl(state: PointerState) {
        val control = state.control ?: return
        if (control.control is ControlDirection) {
            state.directionKeys = DirectionKeys()
        } else {
            executeActions(control.control.events.release, pressed = false, pointer = state)
        }
        releaseLongPress(state)
    }

    // --- Actions ------------------------------------------------------------

    private fun executeActions(
        actions: List<ControlAction>,
        pressed: Boolean,
        pointer: PointerState,
    ) {
        actions.forEach { action ->
            when (action) {
                is KeyAction -> {
                    val key = GlfwKeys.key(action.key) ?: return@forEach
                    val modifier = action.modifier?.let(GlfwKeys::key)
                    if (pressed) {
                        modifier?.let { pressKey(pointer, it, 0) }
                        pressKey(pointer, key, 0)
                    } else {
                        releaseKey(pointer, key)
                        modifier?.let { releaseKey(pointer, it) }
                    }
                }

                is MouseAction -> {
                    val button = GlfwKeys.mouseButton(action.button) ?: return@forEach
                    if (pressed) {
                        if (pointer.heldMouse.add(button)) sink.mouse(button, true)
                    } else {
                        if (pointer.heldMouse.remove(button)) sink.mouse(button, false)
                    }
                }

                is TextAction -> if (pressed) {
                    action.text.codePoints().forEach { sink.char(it) }
                }

                OpenChatAction -> if (pressed) sink.openChat()
                OpenMenuAction -> if (pressed) sink.openMenu()
                is ToggleGroupAction -> if (pressed) sink.toggleGroup(action.groupId)
                // Toggling GLFW's cursor mode is the game's decision; the
                // control format keeps the action for M5 but M3 has nothing
                // to bind it to.
                ToggleCursorAction -> Unit
            }
        }
    }

    private fun pressKey(pointer: PointerState, key: Int, mods: Int) {
        if (pointer.heldKeys.add(key)) {
            sink.key(key, true, mods)
        }
    }

    private fun releaseKey(pointer: PointerState, key: Int, mods: Int = 0) {
        if (pointer.heldKeys.remove(key)) {
            sink.key(key, false, mods)
        }
    }

    private fun releaseTracked(pointer: PointerState) {
        pointer.heldKeys.toList().forEach { key ->
            pointer.heldKeys.remove(key)
            sink.key(key, false)
        }
        pointer.heldMouse.toList().forEach { button ->
            pointer.heldMouse.remove(button)
            sink.mouse(button, false)
        }
        pointer.directionKeys = DirectionKeys()
    }

    // --- Two-finger scroll --------------------------------------------------

    private fun handleScrollMove() {
        val centroid = scrollCentroidY()
        val delta = scrollLastY - centroid
        scrollLastY = centroid
        if (delta == 0f) return
        scrollAccum += delta
        val threshold = SCROLL_THRESHOLD_PX
        while (abs(scrollAccum) >= threshold) {
            val step = if (scrollAccum > 0f) 1f else -1f
            sink.scroll(0f, step)
            scrollAccum -= step * threshold
        }
    }

    private fun scrollCentroidY(): Float {
        val scrollPointers = pointers.values.filter { it.owner == Owner.SCROLL }
        if (scrollPointers.isEmpty()) return 0f
        return scrollPointers.sumOf { it.last.y.toDouble() }.toFloat() / scrollPointers.size
    }

    private enum class Owner { LOOK, SCROLL, CONTROL }

    private class PointerState(
        val id: Long,
        var owner: Owner,
        val start: Offset,
        var last: Offset,
        val downAt: Long,
        var moved: Boolean = false,
        var tapEligible: Boolean = false,
        var blockLook: Boolean = false,
        var longPressDeadline: Long? = null,
        var longPressFired: Boolean = false,
        var longPressButton: Int? = null,
        var control: ResolvedControl? = null,
        var directionKeys: DirectionKeys = DirectionKeys(),
        val heldKeys: MutableSet<Int> = LinkedHashSet(),
        val heldMouse: MutableSet<Int> = LinkedHashSet(),
    )

    private companion object {
        // Two-finger scrolling fires one wheel step per ~28 px of travel; the
        // remainder is carried into the next event so slow drags are smooth.
        const val SCROLL_THRESHOLD_PX = 28f
    }
}
