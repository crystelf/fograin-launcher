package com.fograin.launcher.ui.tutorial

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fograin.launcher.resources.Res
import com.fograin.launcher.resources.action_close
import com.fograin.launcher.resources.tutorial_finish
import com.fograin.launcher.resources.tutorial_login
import com.fograin.launcher.resources.tutorial_step_account_body
import com.fograin.launcher.resources.tutorial_step_account_tip
import com.fograin.launcher.resources.tutorial_step_account_title
import com.fograin.launcher.resources.tutorial_step_content_body
import com.fograin.launcher.resources.tutorial_step_content_tip
import com.fograin.launcher.resources.tutorial_step_content_title
import com.fograin.launcher.resources.tutorial_step_download_body
import com.fograin.launcher.resources.tutorial_step_download_tip
import com.fograin.launcher.resources.tutorial_step_download_title
import com.fograin.launcher.resources.tutorial_step_help_body
import com.fograin.launcher.resources.tutorial_step_help_tip
import com.fograin.launcher.resources.tutorial_step_help_title
import com.fograin.launcher.resources.tutorial_step_java_body
import com.fograin.launcher.resources.tutorial_step_java_tip
import com.fograin.launcher.resources.tutorial_step_java_title
import com.fograin.launcher.resources.tutorial_step_launch_body
import com.fograin.launcher.resources.tutorial_step_launch_tip
import com.fograin.launcher.resources.tutorial_step_launch_title
import com.fograin.launcher.resources.tutorial_subtitle
import com.fograin.launcher.resources.tutorial_title
import org.jetbrains.compose.resources.stringResource

const val TutorialSheetTag: String = "tutorial-sheet"

private data class TutorialStep(
    val id: String,
    val title: String,
    val body: String,
    val tip: String,
    val actionLabel: String? = null,
)

/**
 * Beginner guide rendered from the localized step resources.
 *
 * The sheet owns its copy in Compose resources so every locale stays in the
 * same translation workflow as the rest of the launcher. Closing it marks the
 * guide as completed in the core.
 */
@Composable
fun TutorialSheet(
    onClose: () -> Unit,
    onLogin: () -> Unit,
) {
    val steps = tutorialSteps()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // Leave room for the header, finish button and drag handle; the list
        // still scrolls on a phone in landscape instead of pushing the
        // button off the bottom of the sheet.
        val listMaxHeight = if (maxHeight < 610.dp) {
            (maxHeight - 180.dp).coerceAtLeast(120.dp)
        } else {
            430.dp
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(TutorialSheetTag)
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.tutorial_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = stringResource(Res.string.tutorial_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(Res.string.action_close),
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = listMaxHeight)
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(
                    items = steps,
                    key = { _, step -> step.id },
                ) { index, step ->
                    TutorialStepCard(
                        number = index + 1,
                        step = step,
                        onLogin = onLogin,
                    )
                }
            }

            Spacer(Modifier.size(14.dp))
            Button(
                onClick = onClose,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(Res.string.tutorial_finish))
            }
        }
    }
}

@Composable
private fun tutorialSteps(): List<TutorialStep> = listOf(
    TutorialStep(
        id = "download",
        title = stringResource(Res.string.tutorial_step_download_title),
        body = stringResource(Res.string.tutorial_step_download_body),
        tip = stringResource(Res.string.tutorial_step_download_tip),
    ),
    TutorialStep(
        id = "java",
        title = stringResource(Res.string.tutorial_step_java_title),
        body = stringResource(Res.string.tutorial_step_java_body),
        tip = stringResource(Res.string.tutorial_step_java_tip),
    ),
    TutorialStep(
        id = "account",
        title = stringResource(Res.string.tutorial_step_account_title),
        body = stringResource(Res.string.tutorial_step_account_body),
        tip = stringResource(Res.string.tutorial_step_account_tip),
        actionLabel = stringResource(Res.string.tutorial_login),
    ),
    TutorialStep(
        id = "launch",
        title = stringResource(Res.string.tutorial_step_launch_title),
        body = stringResource(Res.string.tutorial_step_launch_body),
        tip = stringResource(Res.string.tutorial_step_launch_tip),
    ),
    TutorialStep(
        id = "content",
        title = stringResource(Res.string.tutorial_step_content_title),
        body = stringResource(Res.string.tutorial_step_content_body),
        tip = stringResource(Res.string.tutorial_step_content_tip),
    ),
    TutorialStep(
        id = "help",
        title = stringResource(Res.string.tutorial_step_help_title),
        body = stringResource(Res.string.tutorial_step_help_body),
        tip = stringResource(Res.string.tutorial_step_help_tip),
    ),
)

@Composable
private fun TutorialStepCard(number: Int, step: TutorialStep, onLogin: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(
                        modifier = Modifier.size(30.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = number.toString(),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Text(
                    text = step.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = step.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (step.tip.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text(
                        text = step.tip,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
            }
            step.actionLabel?.let { label ->
                TextButton(
                    onClick = onLogin,
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text(label)
                }
            }
        }
    }
}
