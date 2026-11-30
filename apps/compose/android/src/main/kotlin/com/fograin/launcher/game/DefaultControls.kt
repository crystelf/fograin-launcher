package com.fograin.launcher.game

/**
 * Built-in touch layout for landscape phones.
 *
 * The layout follows the reference layout in §6.2: a movement stick in the
 * lower-left, action cluster in the lower-right and menu shortcuts along the
 * top-right. Labels are localization keys so the same JSON remains valid in
 * every language.
 */
object DefaultControls {

    const val GROUP_DEFAULT = "default"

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
                        x = 18,
                        y = 600,
                        w = 340,
                        h = 340,
                        labelKey = "move",
                        deadZone = 14,
                    ),
                    ControlButton(
                        id = "jump",
                        x = 848,
                        y = 700,
                        w = 170,
                        h = 170,
                        labelKey = "jump",
                        events = ControlEvents(
                            press = listOf(KeyAction(GlfwKeys.NAME_SPACE)),
                            release = listOf(KeyAction(GlfwKeys.NAME_SPACE)),
                        ),
                    ),
                    ControlButton(
                        id = "sneak",
                        x = 848,
                        y = 510,
                        w = 160,
                        h = 160,
                        labelKey = "sneak",
                        events = ControlEvents(
                            press = listOf(KeyAction(GlfwKeys.NAME_LEFT_SHIFT)),
                            release = listOf(KeyAction(GlfwKeys.NAME_LEFT_SHIFT)),
                        ),
                    ),
                    ControlButton(
                        id = "sprint",
                        x = 690,
                        y = 835,
                        w = 130,
                        h = 130,
                        labelKey = "sprint",
                        events = ControlEvents(
                            press = listOf(KeyAction(GlfwKeys.NAME_LEFT_CONTROL)),
                            release = listOf(KeyAction(GlfwKeys.NAME_LEFT_CONTROL)),
                        ),
                    ),
                    ControlButton(
                        id = "inventory",
                        x = 700,
                        y = 34,
                        w = 115,
                        h = 115,
                        labelKey = "inventory",
                        events = ControlEvents(
                            press = listOf(KeyAction(GlfwKeys.NAME_E)),
                            release = listOf(KeyAction(GlfwKeys.NAME_E)),
                        ),
                    ),
                    ControlButton(
                        id = "chat",
                        x = 568,
                        y = 34,
                        w = 115,
                        h = 115,
                        labelKey = "chat",
                        events = ControlEvents(press = listOf(OpenChatAction)),
                    ),
                    ControlButton(
                        id = "menu",
                        x = 832,
                        y = 34,
                        w = 115,
                        h = 115,
                        labelKey = "menu",
                        events = ControlEvents(press = listOf(OpenMenuAction)),
                    ),
                ),
            ),
        ),
    )
}
