package dev.lai.runtime.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.lai.runtime.R
import dev.lai.runtime.inference.InstalledModel
import dev.lai.runtime.model.ReviewedModel
import dev.lai.runtime.ui.components.PageHeader
import dev.lai.runtime.ui.components.SectionLabel
import dev.lai.runtime.ui.components.StatusPill
import dev.lai.runtime.ui.components.Tone
import java.util.Locale

@Composable
fun ModelsScreen(state: MainUiState, viewModel: MainViewModel) {
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::importRecommendedModel)
    }
    var pendingExportId by remember { mutableStateOf<String?>(null) }
    val modelExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val id = pendingExportId
        if (uri != null && id != null) viewModel.exportInstalledModel(id, uri)
        pendingExportId = null
    }
    var deleteCandidate by remember { mutableStateOf<InstalledModel?>(null) }
    // Android 13+ hides the download progress notification without this permission. Asking is
    // optional: a refusal only hides the notification, the download itself still runs.
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val askForNotifications = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val installedIds = state.installedModels.map { it.id }.toSet()
    val available = state.supportedModels.filterNot { it.id in installedIds }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { PageHeader(stringResource(R.string.models_title), stringResource(R.string.models_subtitle)) }

        state.downloadProgress?.let { progress ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.download_in_progress), style = MaterialTheme.typography.titleMedium)
                        progress.fraction?.let { fraction ->
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        } ?: LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            progress.totalBytes?.let {
                                stringResource(R.string.download_progress_of, formatBytes(progress.downloadedBytes), formatBytes(it))
                            } ?: formatBytes(progress.downloadedBytes),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            stringResource(R.string.download_background_hint),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = viewModel::pauseModelDownload) { Text(stringResource(R.string.download_pause)) }
                            TextButton(onClick = viewModel::cancelModelDownload) { Text(stringResource(R.string.download_cancel)) }
                        }
                    }
                }
            }
        }

        if (state.installedModels.isNotEmpty()) {
            item {
                SectionLabel(
                    stringResource(
                        R.string.models_installed_total,
                        formatBytes(state.installedModels.sumOf { it.bytes }),
                    ),
                )
            }
            items(state.installedModels, key = { "installed-" + it.id }) { model ->
                InstalledModelCard(
                    model = model,
                    active = model.id == state.activeModelId,
                    busy = state.busy,
                    loading = state.operation == RuntimeOperation.LOADING,
                    onLoad = { viewModel.loadModel(model.id) },
                    onUnload = viewModel::unloadModel,
                    onKeepCopy = {
                        pendingExportId = model.id
                        modelExporter.launch(model.fileName)
                    },
                    onDelete = { deleteCandidate = model },
                )
            }
            item {
                Text(
                    stringResource(R.string.keep_copy_explainer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(stringResource(R.string.models_available), Modifier.weight(1f))
                IconButton(
                    onClick = viewModel::refreshSupportedModels,
                    enabled = !state.catalogRefreshing && !state.busy,
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.catalog_refresh))
                }
            }
            Text(
                state.catalogStatus,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        if (available.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.models_all_installed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(4.dp),
                )
            }
        }
        items(available, key = { "catalog-" + it.id }) { model ->
            CatalogModelCard(
                model = model,
                recommended = model.id == state.recommendedModel.id,
                busy = state.busy,
                showDetails = state.developerMode,
                onDownload = {
                    askForNotifications()
                    viewModel.installSupportedModel(model.id)
                },
                onImport = { modelPicker.launch(arrayOf("*/*")) },
            )
        }

        if (state.developerMode) {
            item { SectionLabel(stringResource(R.string.manual_model_title)) }
            item {
                ManualModelCard(state, viewModel) {
                    askForNotifications()
                    viewModel.downloadModel()
                }
            }
        }
    }

    deleteCandidate?.let { model ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text(stringResource(R.string.delete_model_title)) },
            text = { Text(stringResource(R.string.delete_model_body, model.displayName, formatBytes(model.bytes))) },
            confirmButton = {
                Button(onClick = {
                    viewModel.deleteModel(model.id)
                    deleteCandidate = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { deleteCandidate = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun InstalledModelCard(
    model: InstalledModel,
    active: Boolean,
    busy: Boolean,
    loading: Boolean,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onKeepCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.model_size_on_device, formatBytes(model.bytes)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (active) StatusPill(stringResource(R.string.model_active), Tone.POSITIVE)
                Column {
                    IconButton(onClick = { menuOpen = true }, enabled = !busy) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more_options))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.keep_copy)) },
                            onClick = {
                                menuOpen = false
                                onKeepCopy()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete)) },
                            enabled = !active,
                            onClick = {
                                menuOpen = false
                                onDelete()
                            },
                        )
                    }
                }
            }
            if (active) {
                OutlinedButton(onClick = onUnload, enabled = !busy) { Text(stringResource(R.string.model_unload)) }
            } else {
                Button(onClick = onLoad, enabled = !busy) {
                    Text(stringResource(if (loading) R.string.model_status_loading else R.string.model_load))
                }
            }
        }
    }
}

@Composable
private fun CatalogModelCard(
    model: ReviewedModel,
    recommended: Boolean,
    busy: Boolean,
    showDetails: Boolean,
    onDownload: () -> Unit,
    onImport: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(model.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (recommended) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                        StatusPill(stringResource(R.string.model_recommended), Tone.WARNING)
                    }
                }
            }
            Text(
                stringResource(
                    if (recommended) R.string.model_recommended_body else R.string.model_alternative_body,
                    formatBytes(model.bytes),
                    formatBytes(model.estimatedPeakBytes),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (showDetails) {
                // Developer details intentionally keep the catalog's technical identifiers.
                Text(
                    "${model.architecture} · ${model.quantization} · ${model.license}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onDownload, enabled = !busy) { Text(stringResource(R.string.download)) }
                if (recommended) {
                    FilledTonalButton(onClick = onImport, enabled = !busy) { Text(stringResource(R.string.import_file)) }
                }
            }
        }
    }
}

@Composable
private fun ManualModelCard(state: MainUiState, viewModel: MainViewModel, onDownload: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.manual_model_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = state.modelName,
                onValueChange = viewModel::setModelName,
                label = { Text(stringResource(R.string.model_name)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = state.modelUrl,
                onValueChange = viewModel::setModelUrl,
                label = { Text(stringResource(R.string.model_url)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
            OutlinedTextField(
                value = state.modelSha,
                onValueChange = viewModel::setModelSha,
                label = { Text(stringResource(R.string.model_sha)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Button(
                onClick = onDownload,
                enabled = !state.busy && state.modelName.isNotBlank() && state.modelUrl.isNotBlank() &&
                    state.modelSha.matches(Regex("^[a-fA-F0-9]{64}$")),
            ) { Text(stringResource(R.string.download), fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** Human-readable size in the current locale's digits ("১.২ জিবি" / "1.2 GB"). */
@Composable
fun formatBytes(bytes: Long): String {
    val locale = Locale.getDefault()
    return when {
        bytes >= 1_073_741_824L -> stringResource(R.string.size_gb, String.format(locale, "%.1f", bytes / 1_073_741_824.0))
        bytes >= 1_048_576L -> stringResource(R.string.size_mb, String.format(locale, "%.0f", bytes / 1_048_576.0))
        else -> stringResource(R.string.size_kb, String.format(locale, "%.0f", bytes / 1024.0))
    }
}
