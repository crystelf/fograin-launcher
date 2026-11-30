package com.fograin.launcher.game

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * On-screen control layout.
 *
 * Coordinates follow the runtime plan (§6.3): `x`/`y` are thousandths of the
 * safe drawing area's width/height, `w`/`h` are thousandths of its height. That
 * keeps a button's aspect ratio stable across aspect ratios and means the
 * layout JSON can be shared between devices.
 *
 * The model is versioned (`schema`) so an editor (M5) can migrate layouts. The
 * built-in layout uses localized label keys; user layouts may carry literal
 * labels.
 */
@Serializable
data class ControlLayout(
    val schema: Int = SCHEMA,
    val id: String = "default",
    val name: String = "Default",
    val groups: List<ControlGroup> = emptyList(),
    val styles: Map<String, ControlStyle> = emptyMap(),
) {
    fun normalized(): ControlLayout {
        val seen = mutableSetOf<String>()
        val safeGroups = groups.mapNotNull { group ->
            if (group.id.isBlank()) return@mapNotNull null
            val controls = group.controls.mapNotNull { control ->
                if (control.id.isBlank() || !seen.add(control.id)) return@mapNotNull null
                control.normalized()
            }
            group.copy(controls = controls)
        }
        return copy(schema = SCHEMA, id = id.ifBlank { "default" }, groups = safeGroups)
    }

    /** Controls in draw order, with their group and visibility resolved. */
    fun visibleControls(): List<VisibleControl> = buildList {
        groups.forEach { group ->
            if (!group.visible) return@forEach
            group.controls.forEach { control ->
                if (control.visibility != ControlVisibility.HIDDEN) {
                    add(VisibleControl(control, group))
                }
            }
        }
    }

    fun group(id: String): ControlGroup? = groups.firstOrNull { it.id == id }

    fun withGroupVisible(groupId: String, visible: Boolean): ControlLayout = copy(
        groups = groups.map { if (it.id == groupId) it.copy(visible = visible) else it },
    )

    companion object {
        const val SCHEMA = 1

        /** Smallest serialized control size; the renderer still enforces 48 dp. */
        const val MIN_EXTENT = 40
    }
}

/** A control plus the group that owns it, resolved at runtime. */
data class VisibleControl(
    val control: Control,
    val group: ControlGroup,
)

@Serializable
data class ControlGroup(
    val id: String,
    val name: String,
    val visible: Boolean = true,
    val controls: List<Control> = emptyList(),
)

/** Visual style; M3 renders the built-in glass style from theme tokens. */
@Serializable
data class ControlStyle(
    val fill: String = "#66000000",
    val stroke: String = "#CCFFFFFF",
    val text: String = "#FFFFFFFF",
    val corner: Int = 16,
)

@Serializable
sealed class Control {
    abstract val id: String
    abstract val x: Int
    abstract val y: Int
    abstract val w: Int
    abstract val h: Int
    abstract val style: String
    abstract val visibility: ControlVisibility
    abstract val events: ControlEvents
    abstract val label: String
    abstract val labelKey: String?

    abstract fun withBounds(x: Int, y: Int, w: Int, h: Int): Control

    fun normalized(): Control = withBounds(
        x = x.coerceIn(0, 1000),
        y = y.coerceIn(0, 1000),
        w = w.coerceIn(ControlLayout.MIN_EXTENT, 1000),
        h = h.coerceIn(ControlLayout.MIN_EXTENT, 1000),
    )
}

@Serializable
@SerialName("button")
data class ControlButton(
    override val id: String,
    override val x: Int,
    override val y: Int,
    override val w: Int,
    override val h: Int,
    override val style: String = "default",
    override val visibility: ControlVisibility = ControlVisibility.IN_GAME,
    override val events: ControlEvents = ControlEvents(),
    override val label: String = "",
    override val labelKey: String? = null,
) : Control() {
    override fun withBounds(x: Int, y: Int, w: Int, h: Int): Control =
        copy(x = x, y = y, w = w, h = h)
}

@Serializable
@SerialName("direction")
data class ControlDirection(
    override val id: String,
    override val x: Int,
    override val y: Int,
    override val w: Int,
    override val h: Int,
    override val style: String = "default",
    override val visibility: ControlVisibility = ControlVisibility.IN_GAME,
    override val events: ControlEvents = ControlEvents(),
    override val label: String = "",
    override val labelKey: String? = null,
    val deadZone: Int = 12,
) : Control() {
    override fun withBounds(x: Int, y: Int, w: Int, h: Int): Control =
        copy(x = x, y = y, w = w, h = h)
}

@Serializable
enum class ControlVisibility {
    @SerialName("in_game")
    IN_GAME,

    @SerialName("always")
    ALWAYS,

    @SerialName("hidden")
    HIDDEN,
}

@Serializable
data class ControlEvents(
    val press: List<ControlAction> = emptyList(),
    val release: List<ControlAction> = emptyList(),
    val longPress: List<ControlAction> = emptyList(),
    val doubleTap: List<ControlAction> = emptyList(),
)

@Serializable
sealed interface ControlAction

@Serializable
@SerialName("key")
data class KeyAction(val key: String, val modifier: String? = null) : ControlAction

@Serializable
@SerialName("mouse")
data class MouseAction(val button: String) : ControlAction

@Serializable
@SerialName("text")
data class TextAction(val text: String) : ControlAction

@Serializable
@SerialName("open_menu")
data object OpenMenuAction : ControlAction

@Serializable
@SerialName("open_chat")
data object OpenChatAction : ControlAction

@Serializable
@SerialName("toggle_cursor")
data object ToggleCursorAction : ControlAction

@Serializable
@SerialName("toggle_group")
data class ToggleGroupAction(val groupId: String) : ControlAction
