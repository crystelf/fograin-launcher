package com.fograin.launcher.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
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
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_action_log
import com.fograin.launcher.resources.game_action_menu
import com.fograin.launcher.resources.game_action_reset
import com.fograin.launcher.resources.game_drawer_close
import com.fograin.launcher.resources.game_drawer_controls
import com.fograin.launcher.resources.game_drawer_exit
import com.fograin.launcher.resources.game_drawer_groups
import com.fograin.launcher.resources.game_drawer_settings
import com.fograin.launcher.resources.game_group_default
import com.fograin.launcher.resources.game_section_actions
import com.fograin.launcher.resources.game_section_controls
import com.fograin.launcher.resources.game_section_display
import com.fograin.launcher.resources.game_setting_look_speed
import com.fograin.launcher.resources.game_setting_show_controls
import com.fograin.launcher.resources.game_setting_show_controls_hint
import com.fograin.launcher.resources.game_setting_show_fps
import com.fograin.launcher.resources.game_setting_touch_hint
import com.fograin.launcher.ui.settings.SettingsSlider
import org.jetbrains.compose.resources.stringResource
import java.util.Locale

/**
 * Side panels over the running game.
 *
 * Left: control groups and session actions. Right: a single short settings
 * page (FPS, look sensitivity) with the quit action pinned to the bottom.
 * Both reuse the shared surface, slider and switch styles so the in-game
 * surface reads as the same product as the launcher.
 */
@Composable
fun GameDrawers(
    ui: GameUiState,
    onOpenLog: () -> Unit,
    onOpenGameMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val panelWidth = minOf(340.dp, maxWidth * 0.46f)
        AnimatedVisibility(
            visible = ui.drawer != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(140)),
        ) {
            val scrimInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.48f))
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
                footer = { GameExitButton(onClick = ui::requestExit) },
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
                footer = { GameExitButton(onClick = ui::requestExit) },
            ) {
                SettingsDrawerContent(ui = ui)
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
    footer: @Composable () -> Unit,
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
            RoundedCornerShape(topEnd = 22.dp, bottomEnd = 22.dp)
        } else {
            RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp)
        },
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 6.dp,
    ) {
        // Only the inset on the drawer's own edge matters: a cutout on the
        // opposite side must not shrink this panel.
        val insetSides = WindowInsetsSides.Vertical + if (side == GameDrawer.LEFT) {
            WindowInsetsSides.Start
        } else {
            WindowInsetsSides.End
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(insetSides))
                .padding(horizontal = FograinTokens.Space.s6, vertical = FograinTokens.Space.s4),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(Res.string.game_drawer_close),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                content()
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                thickness = 0.6.dp,
            )
            Box(modifier = Modifier.padding(top = FograinTokens.Space.s4)) {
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
        DrawerSection(stringResource(Res.string.game_drawer_groups)) {
            ui.layout.groups.forEach { group ->
                DrawerToggleRow(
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
            DrawerToggleRow(
                title = stringResource(Res.string.game_setting_show_controls),
                subtitle = stringResource(Res.string.game_setting_show_controls_hint),
                checked = ui.settings.showTouchControls,
                onCheckedChange = { visible -> setControlsVisible(ui, visible) },
            )
        }

        DrawerSection(stringResource(Res.string.game_section_actions)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = FograinTokens.Space.s2),
                horizontalArrangement = Arrangement.spacedBy(FograinTokens.Space.s3),
            ) {
                DrawerActionTile(
                    icon = Icons.Outlined.RestartAlt,
                    title = stringResource(Res.string.game_action_reset),
                    onClick = ui::requestReset,
                    modifier = Modifier.weight(1f),
                )
                DrawerActionTile(
                    icon = Icons.Outlined.SportsEsports,
                    title = stringResource(Res.string.game_action_menu),
                    onClick = {
                        ui.closeDrawer()
                        onOpenGameMenu()
                    },
                    modifier = Modifier.weight(1f),
                )
                DrawerActionTile(
                    icon = Icons.AutoMirrored.Outlined.Article,
                    title = stringResource(Res.string.game_action_log),
                    onClick = onOpenLog,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(FograinTokens.Space.s2))
    }
}

@Composable
private fun SettingsDrawerContent(ui: GameUiState) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        DrawerSection(stringResource(Res.string.game_section_display)) {
            DrawerToggleRow(
                title = stringResource(Res.string.game_setting_show_fps),
                checked = ui.settings.showFps,
                onCheckedChange = { value -> ui.updateSettings { it.copy(showFps = value) } },
            )
        }
        DrawerSection(stringResource(Res.string.game_section_controls)) {
            DrawerSliderRow(
                title = stringResource(Res.string.game_setting_look_speed),
                value = ui.settings.lookSensitivity,
                onValueChange = { value ->
                    ui.updateSettings { it.copy(lookSensitivity = value) }
                },
            )
            Text(
                text = stringResource(Res.string.game_setting_touch_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = FograinTokens.Space.s2, bottom = FograinTokens.Space.s3),
            )
        }
        Spacer(Modifier.height(FograinTokens.Space.s2))
    }
}

private fun setControlsVisible(ui: GameUiState, visible: Boolean) {
    if (visible == ui.settings.showTouchControls) return
    ui.updateSettings { it.copy(showTouchControls = visible) }
    if (!visible) ui.showNotice(GameUiState.NOTICE_CONTROLS_HIDDEN)
}

@Composable
private fun DrawerSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(
            start = FograinTokens.Space.s2,
            top = FograinTokens.Space.s6,
            bottom = FograinTokens.Space.s2,
        ),
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(FograinTokens.Radius.card),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FograinTokens.Space.s4, vertical = FograinTokens.Space.s1),
            content = content,
        )
    }
}

@Composable
private fun DrawerToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = FograinTokens.Space.s2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FograinTokens.Space.s3),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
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
}

@Composable
private fun DrawerActionTile(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.height(60.dp),
        shape = RoundedCornerShape(FograinTokens.Radius.control),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onClick)
                .padding(horizontal = FograinTokens.Space.s2, vertical = FograinTokens.Space.s2),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.height(FograinTokens.Space.s1))
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun DrawerSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = FograinTokens.Space.s2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = String.format(Locale.ROOT, "%.2f×", value),
                style = MaterialTheme.typography.bodySmall,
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
private fun GameExitButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        shape = RoundedCornerShape(FograinTokens.Radius.control),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
            contentColor = MaterialTheme.colorScheme.error,
        ),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.Logout,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(FograinTokens.Space.s2))
        Text(
            text = stringResource(Res.string.game_drawer_exit),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}