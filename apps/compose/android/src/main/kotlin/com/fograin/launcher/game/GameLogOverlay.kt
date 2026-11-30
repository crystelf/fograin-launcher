package com.fograin.launcher.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_drawer_close
import com.fograin.launcher.resources.game_log_auto_scroll
import com.fograin.launcher.resources.game_log_empty
import com.fograin.launcher.resources.game_log_missing
import com.fograin.launcher.resources.game_log_share
import com.fograin.launcher.resources.game_log_title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.io.File

/**
 * Full-screen log viewer over the running game.
 *
 * The file is tailed (96 KiB, 300 lines) on a background dispatcher every
 * 700 ms; only the visible text is kept in Compose state. Sharing is delegated
 * to the activity because it owns the FileProvider intent.
 */
@Composable
fun GameLogOverlay(
    ui: GameUiState,
    logFile: String?,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var exists by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scrimInteraction = remember { MutableInteractionSource() }
    val panelInteraction = remember { MutableInteractionSource() }

    LaunchedEffect(ui.logOpen, logFile) {
        if (!ui.logOpen) return@LaunchedEffect
        while (true) {
            val (present, snapshot) = withContext(Dispatchers.IO) {
                val file = logFile?.takeIf(String::isNotBlank)?.let(::File)
                (file?.isFile == true) to LogTail.read(file)
            }
            exists = present
            if (snapshot != lines) lines = snapshot
            delay(700)
        }
    }

    LaunchedEffect(lines.size, ui.settings.logAutoScroll) {
        if (ui.settings.logAutoScroll && lines.isNotEmpty()) {
            listState.scrollToItem(lines.lastIndex)
        }
    }

    AnimatedVisibility(
        visible = ui.logOpen,
        modifier = modifier,
        enter = fadeIn(tween(140)),
        exit = fadeOut(tween(140)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.78f))
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    onClick = ui::closeLog,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(FograinTokens.Space.s5)
                    .clickable(
                        interactionSource = panelInteraction,
                        indication = null,
                        onClick = {},
                    ),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 8.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            horizontal = FograinTokens.Space.s6,
                            vertical = FograinTokens.Space.s4,
                        ),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(Res.string.game_log_title),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onShare, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = stringResource(Res.string.game_log_share),
                            )
                        }
                        IconButton(onClick = ui::closeLog, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(Res.string.game_drawer_close),
                            )
                        }
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        thickness = 0.6.dp,
                    )
                    if (lines.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    if (exists) Res.string.game_log_empty
                                    else Res.string.game_log_missing,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            state = listState,
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            items(lines) { line ->
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        thickness = 0.6.dp,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = FograinTokens.Space.s2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(Res.string.game_log_auto_scroll),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = ui.settings.logAutoScroll,
                            onCheckedChange = { value ->
                                ui.updateSettings { it.copy(logAutoScroll = value) }
                            },
                        )
                    }
                    Text(
                        text = logFile.orEmpty().ifBlank { "—" },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
