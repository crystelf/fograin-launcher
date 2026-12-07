package com.fograin.launcher.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.game_chat_close
import com.fograin.launcher.resources.game_chat_placeholder
import com.fograin.launcher.resources.game_chat_send
import com.fograin.launcher.runtime.InputBridge
import org.jetbrains.compose.resources.stringResource

/**
 * Chat entry with the soft keyboard.
 *
 * The game JVM cannot show an Android IME, so the overlay owns a text field.
 * Every text change is diffed and forwarded as GLFW char/backspace events; the
 * game's own chat screen stays open behind the bar. Enter sends, Escape closes
 * without sending, and the bar floats above the IME without moving the game.
 */
@Composable
fun GameChatBar(ui: GameUiState, modifier: Modifier = Modifier) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var text by remember { mutableStateOf("") }

    fun close(sendEscape: Boolean) {
        if (sendEscape) InputBridge.tapKey(GlfwKeys.ESCAPE)
        text = ""
        keyboard?.hide()
        focusManager.clearFocus()
        ui.closeChat()
    }

    fun send() {
        InputBridge.tapKey(GlfwKeys.ENTER)
        text = ""
        keyboard?.hide()
        focusManager.clearFocus()
        ui.closeChat()
    }

    LaunchedEffect(ui.chatActive) {
        if (ui.chatActive) {
            text = ""
            focusRequester.requestFocus()
            keyboard?.show()
        } else {
            keyboard?.hide()
            focusManager.clearFocus()
            text = ""
        }
    }

    AnimatedVisibility(
        visible = ui.chatActive,
        modifier = modifier,
        enter = fadeIn(tween(120)) + slideInVertically(tween(180)) { it / 2 },
        exit = fadeOut(tween(120)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .widthIn(max = 640.dp)
                    .padding(FograinTokens.Space.s4),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = FograinTokens.Space.s4),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FograinTokens.Space.s2),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            value = text,
                            onValueChange = { next ->
                                sendTextDiff(text, next)
                                text = next
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) {
                                        return@onPreviewKeyEvent false
                                    }
                                    when (event.key) {
                                        Key.Enter, Key.NumPadEnter -> {
                                            send()
                                            true
                                        }

                                        Key.Escape -> {
                                            close(sendEscape = false)
                                            true
                                        }

                                        else -> false
                                    }
                                },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (text.isEmpty()) {
                                        Text(
                                            text = stringResource(
                                                Res.string.game_chat_placeholder,
                                            ),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                    }
                    IconButton(
                        onClick = ::send,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Send,
                            contentDescription = stringResource(Res.string.game_chat_send),
                        )
                    }
                    IconButton(
                        onClick = { close(sendEscape = true) },
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(Res.string.game_chat_close),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Forwards a text-field edit to the game.
 *
 * IMEs usually append or delete at the end (the field is single-line), so the
 * common cases become char/backspace events. A replacement (composition commit
 * over a partial word) falls back to clearing the old text first.
 */
private fun sendTextDiff(old: String, new: String) {
    if (old == new) return
    when {
        new.startsWith(old) -> new.substring(old.length).codePoints().forEach {
            InputBridge.sendChar(it, 0)
        }

        old.startsWith(new) -> repeat(old.length - new.length) {
            InputBridge.tapKey(GlfwKeys.BACKSPACE)
        }

        else -> {
            repeat(old.length) { InputBridge.tapKey(GlfwKeys.BACKSPACE) }
            new.codePoints().forEach { InputBridge.sendChar(it, 0) }
        }
    }
}
