package com.fograin.launcher.game

/**
 * Built-in touch layout for landscape phones.
 *
 * The cluster mirrors the familiar Android launcher arrangement: movement
 * stick bottom-left, jump bottom-right, the left mouse key beside jump, the
 * right mouse key above it, sneak below it, and the menu shortcuts along the
 * top-left edge. Attack/use keys follow the finger so mining and placing can
 * be aimed without lifting them.
 *
 * Labels are localization keys: the drawing layer shows the bound key on the
 * cap and uses the key for `contentDescription`.
 */
object DefaultControls {

    const val GROUP_DEFAULT = "default"

    /** Corner margin shared by the two bottom clusters. */
    private const val EDGE_DP = 20

    /** Gap between two stacked keys. */
    private const val GAP_DP = 10

    fun layout(): ControlLayout = ControlLayout(
        id = "default",
        name = "Default",
        groups = listOf(
            ControlGroup(
                id = GROUP_DEFAULT,
                name = "Default",
                controls = listOf(
                    ControlDirection(
                        id = "move",
                        anchor = ControlAnchor.BOTTOM_LEFT,
                        x = EDGE_DP,
                        y = EDGE_DP,
                        w = 140,
                        h = 140,
                        labelKey = "move",
                        deadZone = 14,
                    ),
                    ControlButton(
                        id = "sneak",
                        anchor = ControlAnchor.BOTTOM_RIGHT,
                        x = EDGE_DP,
                        y = EDGE_DP,
                        w = 56,
                        h = 56,
                        labelKey = "sneak",
                        toggle = true,
                        events = ControlEvents(
                            press = listOf(KeyAction(GlfwKeys.NAME_LEFT_SHIFT)),
                            release = listOf(KeyAction(GlfwKeys.NAME_LEFT_SHIFT)),
                        ),
                    ),
                    ControlButton(
                        id = "jump",
                        anchor = ControlAnchor.BOTTOM_RIGHT,
                        x = EDGE_DP,
                        y = EDGE_DP + 56 + 8,
                        w = 64,
                        h = 64,
                        labelKey = "jump",
                        events = ControlEvents(
                            press = listOf(KeyAction(GlfwKeys.NAME_SPACE)),
                            release = listOf(KeyAction(GlfwKeys.NAME_SPACE)),
                        ),
                    ),
                    ControlButton(
                        id = "attack",
                        anchor = ControlAnchor.BOTTOM_RIGHT,
                        x = EDGE_DP + 64 + GAP_DP,
                        y = EDGE_DP + 56 + 8,
                        w = 64,
                        h = 64,
                        labelKey = "attack",
                        pointerFollow = true,
                        events = ControlEvents(
                            press = listOf(MouseAction("left")),
                            release = listOf(MouseAction("left")),
                        ),
                    ),
                    ControlButton(
                        id = "use",
                        anchor = ControlAnchor.BOTTOM_RIGHT,
                        x = EDGE_DP,
                        y = EDGE_DP + 56 + 8 + 64 + GAP_DP,
                        w = 64,
                        h = 64,
                        labelKey = "use",
                        pointerFollow = true,
                        events = ControlEvents(
                            press = listOf(MouseAction("right")),
                            release = listOf(MouseAction("right")),
                        ),
                    ),
                    ControlButton(
                        id = "menu",
                        anchor = ControlAnchor.TOP_LEFT,
                        x = EDGE_DP,
                        y = 16,
                        w = 44,
                        h = 44,
                        labelKey = "menu",
                        events = ControlEvents(press = listOf(OpenMenuAction)),
                    ),
                    ControlButton(
                        id = "chat",
                        anchor = ControlAnchor.TOP_LEFT,
                        x = EDGE_DP + 44 + 8,
                        y = 16,
                        w = 44,
                        h = 44,
                        labelKey = "chat",
                        events = ControlEvents(press = listOf(OpenChatAction)),
                    ),
                    ControlButton(
                        id = "inventory",
                        anchor = ControlAnchor.TOP_LEFT,
                        x = EDGE_DP + (44 + 8) * 2,
                        y = 16,
                        w = 44,
                        h = 44,
                        labelKey = "inventory",
                        events = ControlEvents(
                            press = listOf(KeyAction(GlfwKeys.NAME_E)),
                            release = listOf(KeyAction(GlfwKeys.NAME_E)),
                        ),
                    ),
                ),
            ),
        ),
    )
}