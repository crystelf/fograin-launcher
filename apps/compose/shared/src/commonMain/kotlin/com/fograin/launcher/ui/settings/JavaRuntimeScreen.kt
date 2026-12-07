package com.fograin.launcher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fograin.launcher.app.AppModel
import com.fograin.launcher.app.AppUiState
import com.fograin.launcher.model.InstanceFormat
import com.fograin.launcher.platform.CoreAndroidPack
import com.fograin.launcher.platform.CoreAndroidPackMarker
import com.fograin.launcher.platform.CoreJavaCatalogEntry
import com.fograin.launcher.platform.CoreJavaRuntime
import com.fograin.launcher.platform.coreErrorCopy
import com.fograin.launcher.resources.*
import com.fograin.launcher.ui.components.DropdownField
import com.fograin.launcher.ui.components.PageHeader
import com.fograin.launcher.ui.components.ThinProgressBar
import org.jetbrains.compose.resources.stringResource

const val JavaScreenTag: String = "java-screen"
const val JavaAutoDownloadTag: String = "java-auto-download"

fun javaRuntimeTag(id: String): String = "java-runtime-$id"
fun javaCatalogTag(major: Int): String = "java-catalog-$major"
fun javaInstallTag(major: Int): String = "java-install-$major"

/**
 * Settings · Java runtime management.
 *
 * One page for the full lifecycle: installed runtimes (system + managed), the
 * auto-download policy, and the official catalog with per-major download
 * buttons. Progress is read from the shared task rows, so a download started
 * here keeps reporting even if the user navigates away and back.
 */
@Composable
fun JavaRuntimeScreen(
    model: AppModel,
    state: AppUiState,
    embedded: Boolean = false,
    showTitle: Boolean = true,
) {
    val java = state.java
    var deleteTarget by remember { mutableStateOf<CoreJavaRuntime?>(null) }
    var androidDeleteTarget by remember { mutableStateOf<CoreAndroidPackMarker?>(null) }

    LaunchedEffect(Unit) {
        // The inventory is refreshed at startup, so only the network-bound
        // catalog is normally missing when this page opens.
        if (java.catalog.isEmpty() && !java.isLoading) {
            model.java.refresh()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag(JavaScreenTag),
    ) {
        if (!embedded) {
            PageHeader(
                title = stringResource(Res.string.java_title),
                onBack = model.settings::back,
            )
        }
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = if (embedded) {
                PaddingValues(start = 30.dp, end = 30.dp, top = 22.dp, bottom = 36.dp)
            } else {
                PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp)
            },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (embedded && showTitle) {
                item {
                    Column(modifier = Modifier.padding(bottom = 6.dp)) {
                        Text(
                            text = stringResource(Res.string.java_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(Res.string.settings_java_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                JavaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(Res.string.java_auto_download),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = stringResource(Res.string.java_auto_download_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = java.autoDownload,
                            onCheckedChange = model.java::setAutoDownload,
                            modifier = Modifier.testTag(JavaAutoDownloadTag),
                        )
                    }
                }
            }

            if (!java.supported) {
                item {
                    JavaCard {
                        Text(
                            text = stringResource(Res.string.java_unsupported),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (state.gameCapabilities.embeddedRuntime) {
                item {
                    SectionTitle(
                        title = stringResource(Res.string.android_runtime_title),
                        trailing = null,
                    )
                }
                item {
                    JavaCard {
                        Text(
                            text = stringResource(Res.string.android_runtime_java_requirements),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(8.dp))
                        JavaRequirementRow(
                            stringResource(Res.string.android_runtime_req_modern),
                            stringResource(Res.string.android_runtime_req_java, 21),
                        )
                        JavaRequirementRow(
                            stringResource(Res.string.android_runtime_req_legacy),
                            stringResource(Res.string.android_runtime_req_java, 17),
                        )
                        JavaRequirementRow(
                            stringResource(Res.string.android_runtime_req_old),
                            stringResource(Res.string.android_runtime_req_java, 8),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(Res.string.android_runtime_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.android_runtime_renderer),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            if (state.gameCapabilities.rendererSelection) {
                                DropdownField(
                                    value = rendererLabel(state.settingsWindow.android.renderer),
                                    options = listOf(
                                        "Krypton" to { model.settings.setAndroidRenderer("krypton") },
                                        "Vulkan (Zink + Turnip)" to {
                                            model.settings.setAndroidRenderer("zink")
                                        },
                                        "GL4ES" to { model.settings.setAndroidRenderer("gl4es") },
                                    ),
                                    enabled = java.androidPackTaskId == null,
                                )
                            } else {
                                // 0.2.0 pins GL4ES; showing a one-item picker
                                // would imply a choice that does not exist.
                                Text(
                                    text = rendererLabel(state.settingsWindow.android.renderer),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(Res.string.android_runtime_defaults),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                java.androidIndexError?.let { indexError ->
                    item {
                        JavaCard {
                            Text(
                                text = stringResource(
                                    Res.string.android_runtime_index_error,
                                    coreErrorCopy(indexError, null),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            if (java.androidIndexUrl.isBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = stringResource(
                                        Res.string.android_runtime_index_unset,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = model.java::refresh) {
                                Icon(Icons.Outlined.Refresh, contentDescription = null)
                                Spacer(Modifier.size(6.dp))
                                Text(stringResource(Res.string.java_retry))
                            }
                        }
                    }
                }
                if (java.androidInstalled.isEmpty() && java.androidPacks.isEmpty()) {
                    item {
                        JavaCard {
                            Text(
                                text = stringResource(Res.string.android_runtime_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                items(java.androidInstalled.size) { index ->
                    val pack = java.androidInstalled[index]
                    AndroidPackCard(
                        title = "Java ${pack.major} · ${pack.arch}",
                        version = if (pack.bundled && pack.path.isBlank()) {
                            stringResource(Res.string.android_runtime_extracting)
                        } else {
                            stringResource(
                                Res.string.android_runtime_version,
                                pack.version,
                            )
                        },
                        installed = true,
                        installing = false,
                        fraction = null,
                        badge = if (pack.bundled) {
                            stringResource(Res.string.android_runtime_bundled)
                        } else {
                            null
                        },
                        onInstall = null,
                        onRemove = if (pack.bundled) null else {
                            { androidDeleteTarget = pack }
                        },
                    )
                }
                val available = java.androidPacks.filter { !it.installed }
                items(available.size) { index ->
                    val pack = available[index]
                    val installing = java.androidPackTaskId != null &&
                        java.androidPackId == pack.id
                    AndroidPackCard(
                        title = "Java ${pack.major} · ${pack.arch}",
                        version = stringResource(
                            Res.string.android_runtime_version,
                            pack.version,
                        ),
                        installed = false,
                        installing = installing,
                        fraction = if (installing) {
                            java.androidPackFraction(state.downloads)
                        } else {
                            null
                        },
                        onInstall = { model.java.installAndroidPack(pack.id) },
                        onRemove = null,
                    )
                }
                item { Spacer(Modifier.height(8.dp)) }
            }

            val showDesktopRuntimes = !state.gameCapabilities.embeddedRuntime ||
                java.runtimes.isNotEmpty()
            if (showDesktopRuntimes) {
                item {
                    SectionTitle(
                        title = stringResource(Res.string.java_installed_title),
                        trailing = stringResource(
                            Res.string.java_installed_count,
                            java.runtimes.size,
                        ),
                    )
                }
            }
            if (showDesktopRuntimes && java.error != null) {
                item {
                    JavaCard {
                        Text(
                            text = stringResource(Res.string.java_load_error, java.error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = model.java::refresh) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(Res.string.java_retry))
                        }
                    }
                }
            } else if (showDesktopRuntimes && java.isLoading && java.runtimes.isEmpty()) {
                item {
                    JavaCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = stringResource(Res.string.java_loading),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else if (showDesktopRuntimes && java.runtimes.isEmpty()) {
                item {
                    JavaCard {
                        Text(
                            text = stringResource(Res.string.java_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (showDesktopRuntimes) {
                items(java.runtimes.size) { index ->
                    val runtime = java.runtimes[index]
                    JavaRuntimeCard(
                        runtime = runtime,
                        onDelete = if (runtime.managed && runtime.id != null) {
                            { deleteTarget = runtime }
                        } else {
                            null
                        },
                    )
                }
            }

            if (java.supported && !state.gameCapabilities.embeddedRuntime) {
                item {
                    SectionTitle(
                        title = stringResource(Res.string.java_available_title),
                        trailing = if (java.isLoading) {
                            stringResource(Res.string.java_loading)
                        } else {
                            null
                        },
                    )
                }
                if (java.catalogError != null) {
                    item {
                        JavaCard {
                            Text(
                                text = stringResource(
                                    Res.string.java_catalog_error,
                                    java.catalogError,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = model.java::refresh) {
                                Icon(Icons.Outlined.Refresh, contentDescription = null)
                                Spacer(Modifier.size(6.dp))
                                Text(stringResource(Res.string.java_retry))
                            }
                        }
                    }
                } else if (java.isLoading) {
                    item {
                        JavaCard {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = stringResource(Res.string.java_loading),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else if (java.catalog.isEmpty()) {
                    item {
                        JavaCard {
                            Text(
                                text = stringResource(Res.string.java_empty_catalog),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(java.catalog.size) { index ->
                        val entry = java.catalog[index]
                        JavaCatalogCard(
                            entry = entry,
                            installing = java.installingMajor == entry.major,
                            busy = java.installTaskId != null,
                            fraction = java.installFraction(state.downloads),
                            onInstall = { model.java.install(entry.major) },
                        )
                    }
                }
            }
        }
    }

    androidDeleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { androidDeleteTarget = null },
            title = { Text(stringResource(Res.string.android_runtime_delete_title)) },
            text = {
                Text(
                    stringResource(
                        Res.string.android_runtime_delete_body,
                        "Java ${target.major} · ${target.arch}",
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        androidDeleteTarget = null
                        model.java.removeAndroidPack(target.id)
                    },
                ) {
                    Text(stringResource(Res.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { androidDeleteTarget = null }) {
                    Text(stringResource(Res.string.action_cancel))
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(Res.string.java_delete_title)) },
            text = {
                Text(
                    stringResource(
                        Res.string.java_delete_body,
                        "Java ${target.version}",
                        target.arch,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = target.id
                        deleteTarget = null
                        if (id != null) model.java.remove(id)
                    },
                ) {
                    Text(stringResource(Res.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(Res.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun JavaCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            content()
        }
    }
}

@Composable
private fun JavaRequirementRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun SectionTitle(title: String, trailing: String?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Display name of a renderer id; product names stay untranslated. */
private fun rendererLabel(id: String): String = when (id) {
    "gl4es" -> "GL4ES"
    "zink" -> "Vulkan (Zink + Turnip)"
    else -> "Krypton"
}

/** One Android runtime pack row: install or delete, with download progress. */
@Composable
private fun AndroidPackCard(
    title: String,
    version: String,
    installed: Boolean,
    installing: Boolean,
    fraction: Double?,
    badge: String? = null,
    onInstall: (() -> Unit)?,
    onRemove: (() -> Unit)?,
) {
    JavaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Memory,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (badge != null) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = version,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (installing && fraction != null) {
                    Spacer(Modifier.height(6.dp))
                    ThinProgressBar(progress = fraction)
                }
            }
            if (installed) {
                if (onRemove != null) {
                    IconButton(onClick = onRemove) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(Res.string.android_runtime_remove),
                        )
                    }
                }
            } else {
                OutlinedButton(
                    onClick = onInstall ?: {},
                    enabled = !installing,
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text(
                        if (installing) {
                            stringResource(Res.string.android_runtime_installing)
                        } else {
                            stringResource(Res.string.android_runtime_install)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun JavaRuntimeCard(runtime: CoreJavaRuntime, onDelete: (() -> Unit)?) {
    val id = runtime.id ?: runtime.home
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(javaRuntimeTag(id)),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Memory,
                    contentDescription = null,
                    modifier = Modifier.padding(9.dp).size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(
                            Res.string.java_runtime_version,
                            runtime.version,
                            runtime.arch,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    RuntimeBadge(managed = runtime.managed)
                }
                val vendorLabel = if (runtime.vendor == "mojang") "Mojang" else runtime.vendor
                val sourceLabel = if (runtime.source == "Fograin runtimes") {
                    stringResource(Res.string.java_source_managed)
                } else {
                    runtime.source
                }
                Text(
                    text = listOfNotNull(
                        vendorLabel.takeIf { it.isNotBlank() },
                        sourceLabel.takeIf { it.isNotBlank() },
                        runtime.sizeBytes.takeIf { it > 0 }
                            ?.let { stringResource(Res.string.java_size, InstanceFormat.byteSize(it)) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(Res.string.java_runtime_home, runtime.home),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(
                            Res.string.java_runtime_delete,
                            runtime.version,
                        ),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun RuntimeBadge(managed: Boolean) {
    Surface(
        shape = CircleShape,
        color = if (managed) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        contentColor = if (managed) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Text(
            text = stringResource(
                if (managed) Res.string.java_runtime_managed else Res.string.java_runtime_system,
            ),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun JavaCatalogCard(
    entry: CoreJavaCatalogEntry,
    installing: Boolean,
    busy: Boolean,
    fraction: Double?,
    onInstall: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(javaCatalogTag(entry.major)),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Java ${entry.major} · ${entry.version}",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    val compat = if (entry.fallback) {
                        " · " + stringResource(Res.string.java_compat)
                    } else {
                        ""
                    }
                    Text(
                        text = "${entry.component} · ${entry.arch}$compat",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when {
                    entry.installed && !installing -> {
                        Text(
                            text = stringResource(
                                Res.string.java_installed_version,
                                entry.installedVersion ?: entry.version,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    else -> {
                        Button(
                            onClick = onInstall,
                            enabled = !busy,
                            modifier = Modifier.testTag(javaInstallTag(entry.major)),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(Res.string.java_install))
                        }
                    }
                }
            }
            if (installing) {
                val percent = ((fraction ?: 0.0) * 100).toInt().coerceIn(0, 100)
                ThinProgressBar(
                    progress = (fraction ?: 0.0).coerceIn(0.0, 1.0),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = if (fraction == null) {
                        stringResource(Res.string.java_installing_unknown)
                    } else {
                        stringResource(Res.string.java_installing, percent)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
