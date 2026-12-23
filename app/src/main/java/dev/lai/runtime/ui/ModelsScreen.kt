package dev.lai.runtime.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.lai.runtime.R
import dev.lai.runtime.inference.InstalledModel
import dev.lai.runtime.model.ArtifactReviewState
import dev.lai.runtime.model.ReviewedModel
import dev.lai.runtime.ui.components.InfoCard
import dev.lai.runtime.ui.components.PageHeader
import dev.lai.runtime.ui.components.SectionLabel
import dev.lai.runtime.ui.components.StatusPill
import dev.lai.runtime.ui.components.Tone
import java.util.Locale

/** Processor families a model can run on. Backend ids match the native runtime's descriptors. */
enum class ProcessorClass(val backendIds: List<String>, val label: Int, val summary: Int) {
    CPU(listOf("llama-cpu"), R.string.processor_cpu, R.string.processor_cpu_summary),
    GPU(listOf("llama-vulkan", "llama-opencl"), R.string.processor_gpu, R.string.processor_gpu_summary),
    NPU(listOf("llama-hexagon"), R.string.processor_npu, R.string.processor_npu_summary),
}

/** First backend of [processor] that this build compiled, the phone accepted, and has not crashed. */
fun MainUiState.usableBackend(processor: ProcessorClass): String? =
    processor.backendIds.firstOrNull { it in availableBackends && it !in blockedAccelerators }

private fun ReviewedModel.supports(processor: ProcessorClass): Boolean =
    compatibleBackendIds.any { it in processor.backendIds }

/** Parameter count in billions, read from the published model name (for example "1.5B"). */
private fun parameterBillions(name: String): String? =
    Regex("(\\d+(?:\\.\\d+)?)\\s*[Bb]\\b").find(name)?.groupValues?.get(1)

/** Weight precision in bits from a GGUF quantization label (Q4_K_M → 4, IQ4_NL → 4, Q8_0 → 8). */
private fun quantizationBits(quantization: String): Int? =
    Regex("^I?Q(\\d)", RegexOption.IGNORE_CASE).find(quantization)?.groupValues?.get(1)?.toIntOrNull()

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
    var selectedTab by rememberSaveable { mutableStateOf(ProcessorClass.CPU) }
    val processor = selectedTab
    val catalog = state.supportedModels.filter { it.supports(processor) }
    val catalogIds = state.supportedModels.map { it.id }.toSet()
    // Local models outside the verified list run on the CPU only.
    val localOnly = if (processor == ProcessorClass.CPU) state.installedModels.filterNot { it.id in catalogIds } else emptyList()

    Column(Modifier.fillMaxSize()) {
        PageHeader(
            stringResource(R.string.models_title),
            stringResource(R.string.models_subtitle),
            Modifier.padding(horizontal = 16.dp).padding(top = 12.dp),
        )
        TabRow(selectedTabIndex = processor.ordinal) {
            ProcessorClass.entries.forEach { option ->
                Tab(
                    selected = option == processor,
                    onClick = { selectedTab = option },
                    text = { Text(stringResource(option.label)) },
                )
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { ProcessorStatusCard(state, processor) }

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
                            Text(stringResource(R.string.download_background_hint), style = MaterialTheme.typography.bodySmall)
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
                    Text(
                        stringResource(R.string.models_installed_total, formatBytes(state.installedModels.sumOf { it.bytes })),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel(stringResource(R.string.models_for_processor, stringResource(processor.label)), Modifier.weight(1f))
                    IconButton(onClick = viewModel::refreshSupportedModels, enabled = !state.catalogRefreshing && !state.busy) {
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
            if (catalog.isEmpty() && localOnly.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.models_none_for_processor),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(4.dp),
                    )
                }
            }
            items(catalog, key = { processor.name + it.id }) { model ->
                val installed = state.installedModels.firstOrNull { it.id == model.id }
                ModelCard(
                    model = model,
                    installed = installed,
                    processor = processor,
                    state = state,
                    onDownload = {
                        askForNotifications()
                        viewModel.installSupportedModel(model.id)
                    },
                    onImport = { modelPicker.launch(arrayOf("*/*")) },
                    onRun = { backend -> installed?.let { viewModel.loadModelOn(it.id, backend) } },
                    onStop = viewModel::unloadModel,
                    onKeepCopy = {
                        installed?.let {
                            pendingExportId = it.id
                            modelExporter.launch(it.fileName)
                        }
                    },
                    onDelete = { deleteCandidate = installed },
                )
            }
            items(localOnly, key = { "local-" + it.id }) { model ->
                LocalModelCard(
                    model = model,
                    active = model.id == state.activeModelId,
                    busy = state.busy,
                    onRun = { viewModel.loadModelOn(model.id, MainViewModel.CPU_BACKEND) },
                    onStop = viewModel::unloadModel,
                    onDelete = { deleteCandidate = model },
                )
            }
            if (state.installedModels.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.keep_copy_explainer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            if (state.developerMode) {
                if (state.blockedAccelerators.isNotEmpty()) {
                    item {
                        OutlinedButton(onClick = viewModel::resetBlockedAccelerators) {
                            Text(stringResource(R.string.accelerators_reset))
                        }
                    }
                }
                item { SectionLabel(stringResource(R.string.manual_model_title)) }
                item {
                    ManualModelCard(state, viewModel) {
                        askForNotifications()
                        viewModel.downloadModel()
                    }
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

/** What this processor family means and whether this phone can use it right now. */
@Composable
private fun ProcessorStatusCard(state: MainUiState, processor: ProcessorClass) {
    val usable = state.usableBackend(processor)
    val blocked = processor.backendIds.any { it in state.blockedAccelerators }
    val (tone, status) = when {
        processor == ProcessorClass.CPU && usable != null -> Tone.POSITIVE to R.string.processor_status_ready
        processor == ProcessorClass.CPU -> Tone.DANGER to R.string.processor_status_cpu_missing
        usable != null -> Tone.WARNING to R.string.processor_status_experimental
        blocked -> Tone.DANGER to R.string.processor_status_blocked
        else -> Tone.NEUTRAL to R.string.processor_status_unavailable
    }
    InfoCard(
        title = stringResource(processor.label),
        body = stringResource(processor.summary) + "\n\n" + stringResource(status),
        tone = tone,
        icon = if (tone == Tone.DANGER) Icons.Filled.Warning else Icons.Filled.Info,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(
    model: ReviewedModel,
    installed: InstalledModel?,
    processor: ProcessorClass,
    state: MainUiState,
    onDownload: () -> Unit,
    onImport: () -> Unit,
    onRun: (String) -> Unit,
    onStop: () -> Unit,
    onKeepCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by rememberSaveable(model.id) { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val recommended = model.id == state.recommendedModel.id
    val active = installed != null && installed.id == state.activeModelId
    val activeHere = active && state.activeBackendId in processor.backendIds
    val backend = state.usableBackend(processor)
    val busy = state.busy
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (activeHere) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (activeHere) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                Text(model.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (installed != null) {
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
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (recommended) StatusPill(stringResource(R.string.model_recommended), Tone.WARNING)
                if (activeHere) StatusPill(stringResource(R.string.model_active), Tone.POSITIVE)
                else if (installed != null) StatusPill(stringResource(R.string.model_installed), Tone.NEUTRAL)
                parameterBillions(model.displayName)?.let { value ->
                    StatusPill(stringResource(R.string.model_params_short, localizedNumber(value, LocalConfiguration.current.locales[0])), Tone.NEUTRAL)
                }
                quantizationBits(model.quantization)?.let { bits ->
                    StatusPill(stringResource(R.string.model_bits_short, bits), Tone.NEUTRAL)
                }
                StatusPill(formatBytes(model.bytes), Tone.NEUTRAL)
            }
            Text(
                stringResource(
                    when {
                        processor == ProcessorClass.CPU && ArtifactReviewState.DEVICE_VALIDATED in model.reviewState ->
                            R.string.model_validated_cpu
                        processor == ProcessorClass.CPU -> R.string.model_unvalidated
                        else -> R.string.model_unvalidated_accelerator
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { expanded = !expanded }) {
                Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
                Text(stringResource(if (expanded) R.string.show_less else R.string.model_details))
            }
            AnimatedVisibility(visible = expanded) {
                ModelFacts(model, state.developerMode)
            }
            when {
                installed == null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onDownload, enabled = !busy) { Text(stringResource(R.string.download)) }
                    if (recommended) {
                        FilledTonalButton(onClick = onImport, enabled = !busy) { Text(stringResource(R.string.import_file)) }
                    }
                }
                activeHere -> OutlinedButton(onClick = onStop, enabled = !busy) { Text(stringResource(R.string.model_unload)) }
                backend != null -> Button(onClick = { onRun(backend) }, enabled = !busy) {
                    Text(
                        if (state.operation == RuntimeOperation.LOADING) {
                            stringResource(R.string.model_status_loading)
                        } else {
                            stringResource(R.string.model_run_on, stringResource(processor.label))
                        },
                    )
                }
                else -> Text(
                    stringResource(R.string.model_processor_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Plain-language facts about a model, as a two-column list. */
@Composable
private fun ModelFacts(model: ReviewedModel, developerMode: Boolean) {
    val processors = ProcessorClass.entries.filter { model.supports(it) }.map { stringResource(it.label) }
    val rows = buildList {
        parameterBillions(model.displayName)?.let {
            add(stringResource(R.string.fact_parameters) to stringResource(R.string.model_params_long, localizedNumber(it, LocalConfiguration.current.locales[0])))
        }
        quantizationBits(model.quantization)?.let {
            add(stringResource(R.string.fact_precision) to stringResource(R.string.model_bits_long, it))
        }
        add(stringResource(R.string.fact_download_size) to formatBytes(model.bytes))
        add(stringResource(R.string.fact_memory) to formatBytes(model.estimatedPeakBytes))
        add(stringResource(R.string.fact_context) to stringResource(R.string.model_context_value, model.contextSize))
        add(stringResource(R.string.fact_processors) to processors.joinToString(" · "))
        add(stringResource(R.string.fact_runtime) to stringResource(R.string.model_runtime_value))
        add(stringResource(R.string.fact_license) to licenseLabel(model.license))
        add(
            stringResource(R.string.fact_bangla) to stringResource(
                if (model.banglaQualityValidated) R.string.fact_bangla_validated else R.string.fact_bangla_pending,
            ),
        )
        add(stringResource(R.string.fact_integrity) to stringResource(R.string.fact_integrity_value))
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (label, value) ->
            Row {
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(0.45f),
                )
                Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(0.55f))
            }
        }
        if (developerMode) {
            // Developer details intentionally keep the catalog's technical identifiers.
            Text(
                "${model.architecture} · ${model.quantization} · ${model.sourceRepository}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LocalModelCard(
    model: InstalledModel,
    active: Boolean,
    busy: Boolean,
    onRun: () -> Unit,
    onStop: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(model.displayName, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(stringResource(R.string.model_local_unreviewed), Tone.WARNING)
                StatusPill(formatBytes(model.bytes), Tone.NEUTRAL)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) {
                    OutlinedButton(onClick = onStop, enabled = !busy) { Text(stringResource(R.string.model_unload)) }
                } else {
                    Button(onClick = onRun, enabled = !busy) {
                        Text(stringResource(R.string.model_run_on, stringResource(R.string.processor_cpu)))
                    }
                    TextButton(onClick = onDelete, enabled = !busy) { Text(stringResource(R.string.delete)) }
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

@Composable
private fun licenseLabel(license: String): String = when (license.lowercase()) {
    "apache-2.0" -> stringResource(R.string.license_apache2)
    "mit" -> stringResource(R.string.license_mit)
    else -> license
}

/** Re-renders a plain decimal ("1.5") with the current locale's digits ("১.৫"). */
private fun localizedNumber(value: String, locale: Locale): String {
    val number = value.toDoubleOrNull() ?: return value
    val decimals = value.substringAfter('.', "").length
    return String.format(locale, "%.${decimals}f", number)
}

/** Human-readable size in the current locale's digits ("১.২ জিবি" / "1.2 GB"). */
@Composable
fun formatBytes(bytes: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return when {
        bytes >= 1_073_741_824L -> stringResource(R.string.size_gb, String.format(locale, "%.1f", bytes / 1_073_741_824.0))
        bytes >= 1_048_576L -> stringResource(R.string.size_mb, String.format(locale, "%.0f", bytes / 1_048_576.0))
        else -> stringResource(R.string.size_kb, String.format(locale, "%.0f", bytes / 1024.0))
    }
}
