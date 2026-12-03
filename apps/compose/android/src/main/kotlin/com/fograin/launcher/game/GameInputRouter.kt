package com.fograin.launcher.game

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs

/**
 * Pointer state machine for the in-game touch layer.
 *
 * One router owns every finger on screen. Controls are hit-tested here instead
 * of each cap using its own gesture detector, so multi-touch (stick + jump +
 * camera) has exactly one owner per pointer.
 *
 * Behavior follows the game's cursor mode, not a user-visible mode:
 *
 * | Gesture | Pointer captured (playing) | Cursor released (menu) |
 * | --- | --- | --- |
 * | drag | turn the camera | move the cursor to the finger |
 * | tap | — | left click at the cursor |
 * | two-finger drag | scroll | scroll |
 *
 * Attack/use caps hold their mouse button; dragging past the touch slop turns
 * the camera while the button stays down. The movement stick, jump and sneak
 * caps only act while their finger is inside the cap.
 *
 * The class is free of Android/Compose UI dependencies apart from `Offset` and
 * observable maps, which makes the gesture rules unit-testable. All methods
 * must be called on the UI thread.
 */
class GameInputRouter(
    private val sink: GameInputSink,
    private val settings: () -> GameSettings,
    private val isCursorCaptured: () -> Boolean,
    private val touchSlopPx: Float,
) {
    /** Button/control pressed state, read by the visuals. */
    val pressed = mutableStateMapOf<String, Boolean>()

    /** Joystick knob offset per control, read by the visuals. */
    val knobs = mutableStateMapOf<String, Offset>()

    /** Caps that stay pressed after a tap (sneak). */
    val toggled = mutableStateMapOf<String, Boolean>()

    /** Set by the overlay from `BoxWithConstraints`. */
    var viewportWidth: Float = 0f
    var viewportHeight: Float = 0f

    private var controls: List<ResolvedControl> = emptyList()
    private val pointers = LinkedHashMap<Long, PointerState>()
    private val toggleHeld = HashMap<String, HeldActions>()

    private var scrollLastY = 0f
    private var scrollAccum = 0f

    fun setControls(value: List<ResolvedControl>) {
        controls = value
    }

    // --- Pointer entry points ----------------------------------------------

    fun onDown(id: Long, position: Offset) {
        if (pointers.containsKey(id)) return
        val hit = ControlLayoutResolver.hitTest(controls, position)
        if (hit != null) {
            val control = hit.control
            val state = PointerState(
                id = id,
                owner = Owner.CONTROL,
                start = position,
                last = position,
                captured = isCursorCaptured(),
                control = hit,
                toggleBefore = toggled[control.id] == true,
            )
            pointers[id] = state
            pressed[hit.id] = true
            when (control) {
                is ControlDirection -> knobs[hit.id] = Offset.Zero
                is ControlButton -> if (!control.toggle) {
                    executeActions(control.events.press, down = true, state.held)
                }
            }
            return
        }

        val freePointers = pointers.values.filter {
            it.owner == Owner.LOOK || it.owner == Owner.SCROLL
        }
        if (freePointers.isEmpty()) {
            val captured = isCursorCaptured()
            val state = PointerState(
                id = id,
                owner = Owner.LOOK,
                start = position,
                last = position,
                captured = captured,
            )
            pointers[id] = state
            if (!captured) {
                // Menu: the finger is the cursor and the primary button is
                // held from the first touch. Sliders react to the press and
                // keep following the finger; buttons activate immediately.
                sink.cursor(position.x, position.y)
                if (state.held.mouse.add(GlfwKeys.MOUSE_LEFT)) {
                    sink.mouse(GlfwKeys.MOUSE_LEFT, true)
                }
            }
            return
        }

        // A second free finger turns the gesture into scrolling. Controls are
        // deliberately untouched: stick + attack + a scroll gesture coexist.
        beginScroll(id, position, freePointers)
    }

    fun onMove(id: Long, position: Offset) {
        val state = pointers[id] ?: return
        val previous = state.last
        state.last = position
        when (state.owner) {
            Owner.CONTROL -> handleControlMove(state, position, previous)
            Owner.LOOK -> handleLookMove(state, position, previous)
            Owner.SCROLL -> handleScrollMove()
        }
    }

    fun onUp(id: Long, position: Offset) {
        val state = pointers.remove(id) ?: return
        state.last = position
        when (state.owner) {
            Owner.CONTROL -> {
                releaseControl(state, commit = true)
                releaseHeld(state.held)
            }

            Owner.LOOK -> {
                if (!state.captured) {
                    // Send the final position before lifting so a release over
                    // a slider or widget uses the finger's actual location.
                    sink.cursor(position.x, position.y)
                    releaseHeld(state.held)
                    // If the game grabbed the cursor during the drag (e.g. a
                    // menu item started loading), the synthetic click would
                    // become an in-game attack; skip it.
                    if (state.moved && !isCursorCaptured()) {
                        // A drag that ends on a widget should behave like a
                        // click there: the press started elsewhere, so the
                        // game never received a click for that widget.
                        sink.mouse(GlfwKeys.MOUSE_LEFT, true)
                        sink.mouse(GlfwKeys.MOUSE_LEFT, false)
                    }
                } else {
                    releaseHeld(state.held)
                }
            }

            Owner.SCROLL -> releaseScroll()
        }
        pressed.remove(state.control?.id)
        state.control?.let { knobs.remove(it.id) }
    }

    fun onCancel(id: Long) {
        val state = pointers.remove(id) ?: return
        if (state.owner == Owner.CONTROL) {
            releaseControl(state, commit = false)
        }
        releaseHeld(state.held)
        pressed.remove(state.control?.id)
        state.control?.let { knobs.remove(it.id) }
        if (state.owner == Owner.SCROLL) releaseScroll()
    }

    /**
     * Releases every key/button held by the router and by the native queue.
     * Called when a drawer opens, the activity pauses or focus is lost.
     */
    fun releaseAll() {
        pointers.values.toList().forEach { state ->
            releaseHeld(state.held)
        }
        pointers.clear()
        pressed.clear()
        knobs.clear()
        toggleHeld.keys.toList().forEach { id ->
            val held = toggleHeld.remove(id) ?: return@forEach
            (control(id) as? ControlButton)?.let { control ->
                executeActions(control.events.release, down = false, held)
            }
            releaseHeld(held)
        }
        toggled.clear()
        scrollAccum = 0f
        sink.releaseAll()
        centerCursor()
    }

    /** Places the virtual cursor in the middle of the surface. */
    fun centerCursor() {
        if (viewportWidth <= 0f || viewportHeight <= 0f) return
        if (isCursorCaptured()) return
        sink.cursor(viewportWidth / 2f, viewportHeight / 2f)
    }

    private fun control(id: String): Control? =
        controls.firstOrNull { it.id == id }?.control

    // --- Look / cursor -----------------------------------------------------

    private fun handleLookMove(state: PointerState, position: Offset, previous: Offset) {
        if (!state.captured) {
            // Menu: absolute. The cursor is wherever the finger is and the
            // primary button stays down, so dragging keeps a slider engaged.
            sink.cursor(position.x, position.y)
            if (!state.moved && (position - state.start).getDistance() > touchSlopPx) {
                state.moved = true
            }
            return
        }
        val distance = (position - state.start).getDistance()
        val wasMoved = state.moved
        if (!wasMoved && distance > touchSlopPx) {
            state.moved = true
        }
        if (!state.moved) return
        // First movement after the slop sends the whole accumulated delta so
        // the view does not lose the initial few pixels.
        val delta = if (!wasMoved) position - state.start else position - previous
        sink.look(delta.x * sensitivity(), delta.y * sensitivity())
    }

    // --- Controls ----------------------------------------------------------

    private fun handleControlMove(state: PointerState, position: Offset, previous: Offset) {
        val hit = state.control ?: return
        when (val control = hit.control) {
            is ControlDirection -> {
                val knob = ControlLayoutResolver.knobOffset(control, hit.visual, position)
                knobs[hit.id] = knob
                val axes = ControlLayoutResolver.axes(control, hit.visual, position)
                applyDirectionKeys(state, ControlLayoutResolver.directionKeys(axes))
            }

            is ControlButton -> {
                if (control.pointerFollow && isCursorCaptured()) {
                    // Hold the mouse button and turn with the same finger.
                    val distance = (position - state.start).getDistance()
                    val wasMoved = state.moved
                    if (!wasMoved && distance > touchSlopPx) {
                        state.moved = true
                    }
                    if (!state.moved) return
                    val delta = if (!wasMoved) position - state.start else position - previous
                    sink.look(delta.x * sensitivity(), delta.y * sensitivity())
                    return
                }
                if (!state.exited && !hit.bounds.contains(position)) {
                    exitControl(state)
                }
            }
        }
    }

    private fun exitControl(state: PointerState) {
        if (state.exited) return
        state.exited = true
        val control = state.control?.control as? ControlButton
        if (control != null && !control.toggle) {
            executeActions(control.events.release, down = false, state.held)
        }
        releaseHeld(state.held)
        state.control?.let { pressed[it.id] = false }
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
            pressKey(state.held, key)
        } else {
            releaseKey(state.held, key)
        }
    }

    private fun releaseControl(state: PointerState, commit: Boolean) {
        val control = state.control?.control ?: return
        if (control is ControlDirection) {
            state.directionKeys = DirectionKeys()
            return
        }
        if (control !is ControlButton || state.exited) return
        if (control.toggle) {
            if (commit) setToggle(control, !state.toggleBefore)
        } else {
            executeActions(control.events.release, down = false, state.held)
        }
    }

    private fun setToggle(control: ControlButton, on: Boolean) {
        val held = toggleHeld.getOrPut(control.id) { HeldActions() }
        if (on) {
            executeActions(control.events.press, down = true, held)
        } else {
            executeActions(control.events.release, down = false, held)
            releaseHeld(held)
            toggleHeld.remove(control.id)
        }
        toggled[control.id] = on
    }

    // --- Actions ------------------------------------------------------------

    private fun executeActions(
        actions: List<ControlAction>,
        down: Boolean,
        held: HeldActions,
    ) {
        actions.forEach { action ->
            when (action) {
                is KeyAction -> {
                    val key = GlfwKeys.key(action.key) ?: return@forEach
                    val modifier = action.modifier?.let(GlfwKeys::key)
                    if (down) {
                        modifier?.let { pressKey(held, it) }
                        pressKey(held, key)
                    } else {
                        releaseKey(held, key)
                        modifier?.let { releaseKey(held, it) }
                    }
                }

                is MouseAction -> {
                    val button = GlfwKeys.mouseButton(action.button) ?: return@forEach
                    if (down) {
                        if (held.mouse.add(button)) sink.mouse(button, true)
                    } else {
                        if (held.mouse.remove(button)) sink.mouse(button, false)
                    }
                }

                is TextAction -> if (down) {
                    action.text.codePoints().forEach { sink.char(it) }
                }

                OpenChatAction -> if (down) sink.openChat()
                OpenMenuAction -> if (down) sink.openMenu()
                is ToggleGroupAction -> if (down) sink.toggleGroup(action.groupId)
                ToggleCursorAction -> Unit
            }
        }
    }

    private fun pressKey(held: HeldActions, key: Int) {
        if (held.keys.add(key)) {
            sink.key(key, true)
        }
    }

    private fun releaseKey(held: HeldActions, key: Int) {
        if (held.keys.remove(key)) {
            sink.key(key, false)
        }
    }

    private fun releaseHeld(held: HeldActions) {
        held.keys.toList().forEach { key ->
            held.keys.remove(key)
            sink.key(key, false)
        }
        held.mouse.toList().forEach { button ->
            held.mouse.remove(button)
            sink.mouse(button, false)
        }
    }

    private fun sensitivity(): Float = settings().lookSensitivity.coerceIn(
        GameSettings.MIN_SENSITIVITY,
        GameSettings.MAX_SENSITIVITY,
    )

    // --- Two-finger scroll --------------------------------------------------

    private fun beginScroll(id: Long, position: Offset, freePointers: List<PointerState>) {
        freePointers.forEach { existing ->
            // The first finger may be holding the primary button for a slider
            // press; scrolling is a different gesture, so lift it first.
            releaseHeld(existing.held)
            existing.owner = Owner.SCROLL
        }
        val state = PointerState(
            id = id,
            owner = Owner.SCROLL,
            start = position,
            last = position,
        )
        pointers[id] = state
        scrollAccum = 0f
        scrollLastY = scrollCentroidY()
    }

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

    private fun releaseScroll() {
        if (pointers.values.any { it.owner == Owner.SCROLL }) {
            scrollLastY = scrollCentroidY()
            return
        }
        scrollAccum = 0f
    }

    private fun scrollCentroidY(): Float {
        val scrollPointers = pointers.values.filter { it.owner == Owner.SCROLL }
        if (scrollPointers.isEmpty()) return 0f
        return scrollPointers.sumOf { it.last.y.toDouble() }.toFloat() / scrollPointers.size
    }

    private enum class Owner { LOOK, SCROLL, CONTROL }

    private class HeldActions {
        val keys: MutableSet<Int> = LinkedHashSet()
        val mouse: MutableSet<Int> = LinkedHashSet()
    }

    private class PointerState(
        val id: Long,
        var owner: Owner,
        val start: Offset,
        var last: Offset,
        var moved: Boolean = false,
        var captured: Boolean = false,
        var exited: Boolean = false,
        var toggleBefore: Boolean = false,
        var control: ResolvedControl? = null,
        var directionKeys: DirectionKeys = DirectionKeys(),
        val held: HeldActions = HeldActions(),
    )

    private companion object {
        // Two-finger scrolling fires one wheel step per ~28 px of travel; the
        // remainder is carried into the next event so slow drags are smooth.
        const val SCROLL_THRESHOLD_PX = 28f
    }
}