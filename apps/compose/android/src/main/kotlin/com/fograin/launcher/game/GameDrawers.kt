package com.fograin.launcher.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.platform.CoreLaunchPlan
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_debug_abi
import com.fograin.launcher.resources.game_debug_log_path
import com.fograin.launcher.resources.game_debug_open_log
import com.fograin.launcher.resources.game_debug_renderer
import com.fograin.launcher.resources.game_debug_renderer_hint
import com.fograin.launcher.resources.game_drawer_close
import com.fograin.launcher.resources.game_drawer_controls
import com.fograin.launcher.resources.game_drawer_exit
import com.fograin.launcher.resources.game_drawer_groups
import com.fograin.launcher.resources.game_drawer_open_game_menu
import com.fograin.launcher.resources.game_drawer_reset_layout
import com.fograin.launcher.resources.game_drawer_settings
import com.fograin.launcher.resources.game_drawer_show_log
import com.fograin.launcher.resources.game_group_default
import com.fograin.launcher.resources.game_notice_controls_hidden
import com.fograin.launcher.resources.game_section_actions
import com.fograin.launcher.resources.game_section_diagnostics
import com.fograin.launcher.resources.game_section_display
import com.fograin.launcher.resources.game_section_gesture
import com.fograin.launcher.resources.game_section_mouse
import com.fograin.launcher.resources.game_setting_block_left
import com.fograin.launcher.resources.game_setting_block_left_hint
import com.fograin.launcher.resources.game_setting_cursor_speed
import com.fograin.launcher.resources.game_setting_gesture_build
import com.fograin.launcher.resources.game_setting_gesture_fight
import com.fograin.launcher.resources.game_setting_gesture_hint
import com.fograin.launcher.resources.game_setting_gesture_mode
import com.fograin.launcher.resources.game_setting_keep_screen_on
import com.fograin.launcher.resources.game_setting_keep_screen_on_hint
import com.fograin.launcher.resources.game_setting_log_scroll
import com.fograin.launcher.resources.game_setting_long_press
import com.fograin.launcher.resources.game_setting_long_press_attack
import com.fograin.launcher.resources.game_setting_long_press_use
import com.fograin.launcher.resources.game_setting_look_speed
import com.fograin.launcher.resources.game_setting_max_refresh
import com.fograin.launcher.resources.game_setting_max_refresh_hint
import com.fograin.launcher.resources.game_setting_mouse_hint
import com.fograin.launcher.resources.game_setting_show_controls
import com.fograin.launcher.resources.game_setting_show_controls_hint
import com.fograin.launcher.resources.game_setting_show_fps
import com.fograin.launcher.resources.game_setting_show_memory
import com.fograin.launcher.resources.game_setting_swipe_accel
import com.fograin.launcher.resources.game_setting_swipe_accel_hint
import com.fograin.launcher.resources.game_tab_debug
import com.fograin.launcher.resources.game_tab_game
import com.fograin.launcher.resources.game_tab_mouse
import com.fograin.launcher.resources.game_tab_touch
import com.fograin.launcher.runtime.RuntimeNative
import com.fograin.launcher.ui.components.DropdownField
import com.fograin.launcher.ui.components.SegmentedTabRail
import com.fograin.launcher.ui.settings.SettingsSlider
import org.jetbrains.compose.resources.stringResource
import java.util.Locale

/**
 * Side panels over the running game.
 *
 * Left: control groups and session actions. Right: the four settings pages.
 * Both use the shared segmented rail/slider/dropdown so the in-game surface
 * reads as the same product as the launcher, while the dark translucent panel
 * keeps it legible over a bright world.
 */
@Composable
fun GameDrawers(
    ui: GameUiState,
    plan: CoreLaunchPlan?,
    onOpenLog: () -> Unit,
    onOpenGameMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val panelWidth = minOf(400.dp, maxWidth * 0.56f)
        AnimatedVisibility(
            visible = ui.drawer != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(140)),
        ) {
            val scrimInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.52f))
                    .clickable(
                        interactionSource = scrimInteraction,
                        indication = null,
                        onClick = ui::closeDrawer,
                    ),
            )
        }
        AnimatedVisibility(
            visible = ui.drawer == GameDrawer.LEFT,
            modifier = Modifier.align(Alignment.CenterStart),
            enter = slideInHorizontally(tween(200)) { -it } + fadeIn(tween(120)),
            exit = slideOutHorizontally(tween(170)) { -it } + fadeOut(tween(120)),
        ) {
            DrawerSurface(
                width = panelWidth,
                side = GameDrawer.LEFT,
                onClose = ui::closeDrawer,
                title = stringResource(Res.string.game_drawer_controls),
                footer = {
                    GameActionRow(
                        icon = Icons.AutoMirrored.Outlined.Logout,
                        title = stringResource(Res.string.game_drawer_exit),
                        destructive = true,
                        onClick = ui::requestExit,
                    )
                },
            ) {
                ControlsDrawerContent(
                    ui = ui,
                    onOpenLog = onOpenLog,
                    onOpenGameMenu = onOpenGameMenu,
                )
            }
        }
        AnimatedVisibility(
            visible = ui.drawer == GameDrawer.RIGHT,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(tween(200)) { it } + fadeIn(tween(120)),
            exit = slideOutHorizontally(tween(170)) { it } + fadeOut(tween(120)),
        ) {
            DrawerSurface(
                width = panelWidth,
                side = GameDrawer.RIGHT,
                onClose = ui::closeDrawer,
                title = stringResource(Res.string.game_drawer_settings),
                footer = {
                    GameActionRow(
                        icon = Icons.AutoMirrored.Outlined.Logout,
                        title = stringResource(Res.string.game_drawer_exit),
                        destructive = true,
                        onClick = ui::requestExit,
                    )
                },
            ) {
                SettingsDrawerContent(
                    ui = ui,
                    plan = plan,
                    onOpenLog = onOpenLog,
                    onOpenGameMenu = onOpenGameMenu,
                )
            }
        }
    }
}

@Composable
private fun DrawerSurface(
    width: Dp,
    side: GameDrawer,
    onClose: () -> Unit,
    title: String,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val panelInteraction = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .fillMaxHeight()
            .width(width)
            // Consume taps on the panel so they cannot fall through to the
            // scrim and close the drawer.
            .clickable(
                interactionSource = panelInteraction,
                indication = null,
                onClick = {},
            ),
        shape = if (side == GameDrawer.LEFT) {
            RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp)
        } else {
            RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp)
        },
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = FograinTokens.Space.s8, vertical = FograinTokens.Space.s6),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(Res.string.game_drawer_close),
                    )
                }
            }
            Spacer(Modifier.height(FograinTokens.Space.s2))
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                content()
            }
            if (footer != null) {
                Hairline()
                footer()
            }
        }
    }
}

@Composable
private fun ControlsDrawerContent(
    ui: GameUiState,
    onOpenLog: () -> Unit,
    onOpenGameMenu: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SectionLabel(stringResource(Res.string.game_drawer_groups))
        ui.layout.groups.forEach { group ->
            GameToggleRow(
                title = if (group.id == DefaultControls.GROUP_DEFAULT) {
                    stringResource(Res.string.game_group_default)
                } else {
                    group.name
                },
                checked = group.visible,
                onCheckedChange = { visible ->
                    ui.updateLayout { it.withGroupVisible(group.id, visible) }
                },
            )
        }

        GameToggleRow(
            title = stringResource(Res.string.game_setting_show_controls),
            subtitle = stringResource(Res.string.game_setting_show_controls_hint),
            checked = ui.settings.showTouchControls,
            onCheckedChange = { visible -> setControlsVisible(ui, visible) },
        )

        SectionLabel(stringResource(Res.string.game_section_actions))
        GameActionRow(
            icon = Icons.Outlined.RestartAlt,
            title = stringResource(Res.string.game_drawer_reset_layout),
            onClick = ui::requestReset,
        )
        GameActionRow(
            icon = Icons.Outlined.SportsEsports,
            title = stringResource(Res.string.game_drawer_open_game_menu),
            onClick = {
                ui.closeDrawer()
                onOpenGameMenu()
            },
        )
        GameActionRow(
            icon = Icons.AutoMirrored.Outlined.Article,
            title = stringResource(Res.string.game_drawer_show_log),
            onClick = onOpenLog,
        )
    }
}

@Composable
private fun SettingsDrawerContent(
    ui: GameUiState,
    plan: CoreLaunchPlan?,
    onOpenLog: () -> Unit,
    onOpenGameMenu: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        SegmentedTabRail(
            options = GameSettingsTab.entries,
            selected = ui.settingsTab,
            onSelect = { ui.settingsTab = it },
            label = { tabLabel(it) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(FograinTokens.Space.s4))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            when (ui.settingsTab) {
                GameSettingsTab.GAME -> GameTabContent(ui, onOpenLog, onOpenGameMenu)
                GameSettingsTab.TOUCH -> TouchTabContent(ui)
                GameSettingsTab.MOUSE -> MouseTabContent(ui)
                GameSettingsTab.DEBUG -> DebugTabContent(ui, plan, onOpenLog)
            }
        }
    }
}

@Composable
private fun GameTabContent(
    ui: GameUiState,
    onOpenLog: () -> Unit,
    onOpenGameMenu: () -> Unit,
) {
    SectionLabel(stringResource(Res.string.game_section_display))
    GameToggleRow(
        title = stringResource(Res.string.game_setting_show_fps),
        checked = ui.settings.showFps,
        onCheckedChange = { value -> ui.updateSettings { it.copy(showFps = value) } },
    )
    GameToggleRow(
        title = stringResource(Res.string.game_setting_show_memory),
        checked = ui.settings.showMemory,
        onCheckedChange = { value -> ui.updateSettings { it.copy(showMemory = value) } },
    )
    GameToggleRow(
        title = stringResource(Res.string.game_setting_keep_screen_on),
        subtitle = stringResource(Res.string.game_setting_keep_screen_on_hint),
        checked = ui.settings.keepScreenOn,
        onCheckedChange = { value -> ui.updateSettings { it.copy(keepScreenOn = value) } },
    )
    GameToggleRow(
        title = stringResource(Res.string.game_setting_max_refresh),
        subtitle = stringResource(Res.string.game_setting_max_refresh_hint),
        checked = ui.settings.maxRefreshRate,
        onCheckedChange = { value -> ui.updateSettings { it.copy(maxRefreshRate = value) } },
    )

    SectionLabel(stringResource(Res.string.game_section_actions))
    GameActionRow(
        icon = Icons.Outlined.SportsEsports,
        title = stringResource(Res.string.game_drawer_open_game_menu),
        onClick = {
            ui.closeDrawer()
            onOpenGameMenu()
        },
    )
    GameActionRow(
        icon = Icons.AutoMirrored.Outlined.Article,
        title = stringResource(Res.string.game_drawer_show_log),
        onClick = onOpenLog,
    )
    GameToggleRow(
        title = stringResource(Res.string.game_setting_log_scroll),
        checked = ui.settings.logAutoScroll,
        onCheckedChange = { value -> ui.updateSettings { it.copy(logAutoScroll = value) } },
    )
}

@Composable
private fun TouchTabContent(ui: GameUiState) {
    SectionLabel(stringResource(Res.string.game_section_gesture))
    Text(
        text = stringResource(Res.string.game_setting_gesture_mode),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = FograinTokens.Space.s2),
    )
    Spacer(Modifier.height(FograinTokens.Space.s3))
    SegmentedTabRail(
        options = listOf(GameSettings.GESTURE_BUILD, GameSettings.GESTURE_FIGHT),
        selected = ui.settings.gestureMode,
        onSelect = { mode -> ui.updateSettings { it.copy(gestureMode = mode) } },
        label = { mode ->
            if (mode == GameSettings.GESTURE_FIGHT) {
                stringResource(Res.string.game_setting_gesture_fight)
            } else {
                stringResource(Res.string.game_setting_gesture_build)
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        text = stringResource(Res.string.game_setting_gesture_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = FograinTokens.Space.s3),
    )

    GameChoiceRow(
        title = stringResource(Res.string.game_setting_long_press),
        value = if (ui.settings.longPressAction == GameSettings.LONG_PRESS_USE) {
            stringResource(Res.string.game_setting_long_press_use)
        } else {
            stringResource(Res.string.game_setting_long_press_attack)
        },
        options = listOf(
            stringResource(Res.string.game_setting_long_press_attack) to {
                ui.updateSettings { it.copy(longPressAction = GameSettings.LONG_PRESS_ATTACK) }
            },
            stringResource(Res.string.game_setting_long_press_use) to {
                ui.updateSettings { it.copy(longPressAction = GameSettings.LONG_PRESS_USE) }
            },
        ),
    )

    GameToggleRow(
        title = stringResource(Res.string.game_setting_block_left),
        subtitle = stringResource(Res.string.game_setting_block_left_hint),
        checked = ui.settings.blockLeftHalf,
        onCheckedChange = { value -> ui.updateSettings { it.copy(blockLeftHalf = value) } },
    )
    GameToggleRow(
        title = stringResource(Res.string.game_setting_swipe_accel),
        subtitle = stringResource(Res.string.game_setting_swipe_accel_hint),
        checked = ui.settings.swipeAcceleration,
        onCheckedChange = { value -> ui.updateSettings { it.copy(swipeAcceleration = value) } },
    )
    GameToggleRow(
        title = stringResource(Res.string.game_setting_show_controls),
        subtitle = stringResource(Res.string.game_setting_show_controls_hint),
        checked = ui.settings.showTouchControls,
        onCheckedChange = { value -> setControlsVisible(ui, value) },
    )
}

@Composable
private fun MouseTabContent(ui: GameUiState) {
    SectionLabel(stringResource(Res.string.game_section_mouse))
    GameSliderRow(
        title = stringResource(Res.string.game_setting_look_speed),
        value = ui.settings.mouseSensitivity,
        onValueChange = { value -> ui.updateSettings { it.copy(mouseSensitivity = value) } },
    )
    GameSliderRow(
        title = stringResource(Res.string.game_setting_cursor_speed),
        value = ui.settings.cursorSpeed,
        onValueChange = { value -> ui.updateSettings { it.copy(cursorSpeed = value) } },
    )
    Text(
        text = stringResource(Res.string.game_setting_mouse_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = FograinTokens.Space.s4),
    )
}

@Composable
private fun DebugTabContent(ui: GameUiState, plan: CoreLaunchPlan?, onOpenLog: () -> Unit) {
    SectionLabel(stringResource(Res.string.game_section_diagnostics))
    GameReadOnlyRow(
        title = stringResource(Res.string.game_debug_renderer),
        value = rendererLabel(plan?.renderer),
    )
    GameReadOnlyRow(
        title = stringResource(Res.string.game_debug_abi),
        value = "${RuntimeNative.abiName()} · ${RuntimeNative.abiVersion()}",
    )
    GameReadOnlyRow(
        title = stringResource(Res.string.game_debug_log_path),
        value = plan?.logFile.orEmpty().ifEmpty { "—" },
        monospace = true,
    )
    Text(
        text = stringResource(Res.string.game_debug_renderer_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = FograinTokens.Space.s2),
    )
    GameActionRow(
        icon = Icons.AutoMirrored.Outlined.Article,
        title = stringResource(Res.string.game_debug_open_log),
        onClick = onOpenLog,
    )
    Spacer(Modifier.height(FograinTokens.Space.s4))
}

private fun setControlsVisible(ui: GameUiState, visible: Boolean) {
    if (visible == ui.settings.showTouchControls) return
    ui.updateSettings { it.copy(showTouchControls = visible) }
    if (!visible) ui.showNotice(GameUiState.NOTICE_CONTROLS_HIDDEN)
}

@Composable
private fun tabLabel(tab: GameSettingsTab): String = when (tab) {
    GameSettingsTab.GAME -> stringResource(Res.string.game_tab_game)
    GameSettingsTab.TOUCH -> stringResource(Res.string.game_tab_touch)
    GameSettingsTab.MOUSE -> stringResource(Res.string.game_tab_mouse)
    GameSettingsTab.DEBUG -> stringResource(Res.string.game_tab_debug)
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(
            top = FograinTokens.Space.s7,
            bottom = FograinTokens.Space.s2,
        ),
    )
}

@Composable
private fun GameToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = FograinTokens.Space.s3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FograinTokens.Space.s4),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
    Hairline()
}

@Composable
private fun GameActionRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = FograinTokens.Space.s5),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FograinTokens.Space.s4),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (destructive) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (destructive) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
    Hairline()
}

@Composable
private fun GameChoiceRow(
    title: String,
    value: String,
    options: List<Pair<String, () -> Unit>>,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = FograinTokens.Space.s4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FograinTokens.Space.s4),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        DropdownField(value = value, options = options, enabled = true)
    }
    Hairline()
}

@Composable
private fun GameSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = FograinTokens.Space.s3)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = String.format(Locale.ROOT, "%.2f×", value),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SettingsSlider(
            value = value,
            valueRange = GameSettings.MIN_SENSITIVITY..GameSettings.MAX_SENSITIVITY,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChange,
        )
    }
}

@Composable
private fun GameReadOnlyRow(
    title: String,
    value: String,
    monospace: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = FograinTokens.Space.s4)) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (monospace) FontFamily.Monospace else null,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Hairline()
}

@Composable
private fun Hairline() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        thickness = 0.6.dp,
    )
}

private fun rendererLabel(id: String?): String = when (id?.lowercase()) {
    "gl4es" -> "GL4ES"
    "angle" -> "ANGLE"
    "zink" -> "Zink"
    "virgl" -> "VirGL"
    null, "" -> "—"
    else -> id
}
