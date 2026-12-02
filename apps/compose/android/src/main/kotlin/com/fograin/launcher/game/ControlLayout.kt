package com.fograin.launcher.game

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * On-screen control layout.
 *
 * Schema 2 stores sizes and margins in density-independent pixels instead of
 * fractions of the screen. A 64 dp jump key is the same physical size on a
 * phone and on a tablet, and an edge anchor keeps the right-hand cluster
 * aligned no matter how wide the window is.
 *
 * Every control is anchored to one corner of the safe area:
 *
 * ```text
 * TOP_LEFT      x →, y ↓          TOP_RIGHT       ← x, y ↓
 * BOTTOM_LEFT   x →, y ↑          BOTTOM_RIGHT    ← x, y ↑
 * ```
 *
 * [Control.x] and [Control.y] are the margin from the anchored edges, [width]
 * and [height] are the control's own size, all in dp.
 *
 * The model is versioned (`schema`) so an editor can migrate layouts: older
 * schemas are replaced by the built-in layout on load (group visibility is
 * preserved by the store).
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
        /** Layout schema; schema 1 (viewport fractions) is no longer accepted. */
        const val SCHEMA = 3

        /** Smallest control extent in dp; the renderer still enforces 48 dp. */
        const val MIN_EXTENT = 40

        /** Largest control extent in dp; guards a corrupt or edited file. */
        const val MAX_EXTENT = 400

        /** Largest anchor margin in dp. */
        const val MAX_MARGIN = 4000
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

/** Visual style; the built-in glass style comes from the theme tokens. */
@Serializable
data class ControlStyle(
    val fill: String = "#66000000",
    val stroke: String = "#CCFFFFFF",
    val text: String = "#FFFFFFFF",
    val corner: Int = 16,
)

/** Corner of the safe area a control is positioned from. */
@Serializable
enum class ControlAnchor {
    @SerialName("top_left")
    TOP_LEFT,

    @SerialName("top_right")
    TOP_RIGHT,

    @SerialName("bottom_left")
    BOTTOM_LEFT,

    @SerialName("bottom_right")
    BOTTOM_RIGHT,
}

@Serializable
sealed class Control {
    abstract val id: String

    /** Margin from the anchored horizontal edge, in dp. */
    abstract val x: Int

    /** Margin from the anchored vertical edge, in dp. */
    abstract val y: Int
    abstract val w: Int
    abstract val h: Int
    abstract val anchor: ControlAnchor
    abstract val style: String
    abstract val visibility: ControlVisibility
    abstract val events: ControlEvents

    /** Fallback text for user layouts; built-in controls render their key. */
    abstract val label: String

    /** Localization key for the control's purpose (read by screen readers). */
    abstract val labelKey: String?

    abstract fun withBounds(x: Int, y: Int, w: Int, h: Int): Control

    fun normalized(): Control = withBounds(
        x = x.coerceIn(0, ControlLayout.MAX_MARGIN),
        y = y.coerceIn(0, ControlLayout.MAX_MARGIN),
        w = w.coerceIn(ControlLayout.MIN_EXTENT, ControlLayout.MAX_EXTENT),
        h = h.coerceIn(ControlLayout.MIN_EXTENT, ControlLayout.MAX_EXTENT),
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
    override val anchor: ControlAnchor = ControlAnchor.TOP_LEFT,
    override val style: String = "default",
    override val visibility: ControlVisibility = ControlVisibility.IN_GAME,
    override val events: ControlEvents = ControlEvents(),
    override val label: String = "",
    override val labelKey: String? = null,
    /** Tap toggles the bound key instead of pressing it only while held. */
    val toggle: Boolean = false,
    /**
     * Dragging past the touch slop turns the camera while the bound mouse
     * button stays held, so mining or placing can be aimed in one gesture.
     */
    val pointerFollow: Boolean = false,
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
    override val anchor: ControlAnchor = ControlAnchor.BOTTOM_LEFT,
    override val style: String = "default",
    override val visibility: ControlVisibility = ControlVisibility.IN_GAME,
    override val events: ControlEvents = ControlEvents(),
    override val label: String = "",
    override val labelKey: String? = null,
    /** Dead zone as a percentage of the stick radius. */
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
