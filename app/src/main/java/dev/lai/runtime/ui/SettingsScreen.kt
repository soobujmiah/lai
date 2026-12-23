package dev.lai.runtime.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.lai.runtime.BuildConfig
import dev.lai.runtime.R
import dev.lai.runtime.ui.components.GroupDivider
import dev.lai.runtime.ui.components.PageHeader
import dev.lai.runtime.ui.components.SectionLabel
import dev.lai.runtime.ui.components.SettingRow
import dev.lai.runtime.ui.components.SettingsGroup
import dev.lai.runtime.ui.components.StatusPill
import dev.lai.runtime.ui.components.SwitchRow
import dev.lai.runtime.ui.components.Tone
import dev.lai.runtime.ui.theme.ThemeMode
import dev.lai.runtime.workspace.WorkspaceGrantState

@Composable
fun SettingsScreen(state: MainUiState, viewModel: MainViewModel) {
    val diagnosticsExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let(viewModel::exportDiagnostics) }
    val logExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri -> uri?.let(viewModel::exportLogFile) }
    val workspacePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> uri?.let(viewModel::grantWorkspace) }

    var showAppearance by rememberSaveable { mutableStateOf(false) }
    val activity = LocalActivity.current
    if (showAppearance) {
        AppearanceSheet(state = state, viewModel = viewModel, onDismiss = { showAppearance = false })
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item { PageHeader(stringResource(R.string.settings), stringResource(R.string.settings_subtitle)) }

        // Appearance and language
        item { SectionLabel(stringResource(R.string.section_appearance)) }
        item {
            SettingsGroup {
                SettingRow(
                    title = stringResource(R.string.theme_title),
                    summary = stringResource(R.string.theme_summary),
                    icon = Icons.Filled.Star,
                )
                ThemeSelector(state.themeMode, viewModel::setThemeMode)
                GroupDivider()
                SettingRow(
                    title = stringResource(R.string.appearance_title),
                    summary = stringResource(R.string.appearance_summary),
                    icon = Icons.Filled.Create,
                    onClick = { showAppearance = true },
                ) { Chevron() }
                GroupDivider()
                SettingRow(
                    title = stringResource(R.string.language_title),
                    summary = stringResource(R.string.language_summary),
                    icon = Icons.Filled.Place,
                )
                LanguageSelector(state.appLanguage) { language ->
                    if (viewModel.setAppLanguage(language)) activity?.recreate()
                }
            }
        }

        // Replies
        item { SectionLabel(stringResource(R.string.section_replies)) }
        item {
            SettingsGroup {
                SettingRow(
                    title = stringResource(R.string.quick_settings_title),
                    summary = settingsSourceLabel(state.workspace),
                    icon = Icons.Filled.Edit,
                    onClick = viewModel::showQuickSettings,
                ) { Chevron() }
            }
        }

        // Privacy and safety
        item { SectionLabel(stringResource(R.string.section_privacy)) }
        item {
            SettingsGroup {
                SettingRow(
                    title = stringResource(R.string.privacy_title),
                    summary = stringResource(R.string.privacy_body),
                    icon = Icons.Filled.Lock,
                    iconTone = Tone.POSITIVE,
                )
                GroupDivider()
                SwitchRow(
                    title = stringResource(R.string.local_action_proposals),
                    summary = stringResource(R.string.local_action_proposals_summary),
                    checked = state.toolProposalsEnabled,
                    onCheckedChange = viewModel::setToolProposalsEnabled,
                    icon = Icons.Filled.Build,
                    enabled = !state.busy && state.pendingToolProposal == null && state.toolAuditIntegrityValid,
                )
                GroupDivider()
                SettingRow(
                    title = stringResource(R.string.audit_title),
                    summary = stringResource(
                        if (state.toolAuditIntegrityValid) R.string.audit_ok_body else R.string.audit_failed_body,
                        state.toolAuditHistory.size,
                    ),
                    icon = if (state.toolAuditIntegrityValid) Icons.Filled.AccountBox else Icons.Filled.Warning,
                    iconTone = if (state.toolAuditIntegrityValid) Tone.NEUTRAL else Tone.DANGER,
                ) {
                    StatusPill(
                        stringResource(if (state.toolAuditIntegrityValid) R.string.status_ok else R.string.status_problem),
                        if (state.toolAuditIntegrityValid) Tone.POSITIVE else Tone.DANGER,
                    )
                }
            }
        }

        // Workspace folder
        item { SectionLabel(stringResource(R.string.workspace_title)) }
        item {
            val workspace = state.workspace
            SettingsGroup {
                SettingRow(
                    title = stringResource(
                        when (workspace.grantState) {
                            WorkspaceGrantState.GRANTED -> R.string.workspace_connected
                            WorkspaceGrantState.REVOKED -> R.string.workspace_revoked
                            WorkspaceGrantState.NOT_GRANTED -> R.string.workspace_not_connected
                        },
                    ),
                    summary = stringResource(R.string.workspace_summary),
                    icon = Icons.Filled.Create,
                    iconTone = if (workspace.granted) Tone.POSITIVE else Tone.NEUTRAL,
                )
                GroupDivider()
                if (workspace.granted) {
                    SettingRow(
                        title = stringResource(
                            if (workspace.discovering) R.string.workspace_scanning else R.string.workspace_scan,
                        ),
                        summary = stringResource(
                            R.string.workspace_counts,
                            workspace.reviewedModelCount,
                            workspace.localUnreviewedModelCount,
                        ),
                        icon = Icons.Filled.Refresh,
                        enabled = !state.busy && !workspace.discovering,
                        onClick = viewModel::scanWorkspaceModels,
                    )
                    GroupDivider()
                    SettingRow(
                        title = stringResource(R.string.workspace_disconnect),
                        summary = stringResource(R.string.workspace_disconnect_body),
                        enabled = !state.busy,
                        onClick = viewModel::revokeWorkspace,
                    )
                } else {
                    SettingRow(
                        title = stringResource(R.string.workspace_connect),
                        summary = stringResource(R.string.workspace_connect_body),
                        enabled = !state.busy,
                        onClick = { workspacePicker.launch(null) },
                    ) { Chevron() }
                }
            }
        }

        // Support
        item { SectionLabel(stringResource(R.string.section_support)) }
        item {
            SettingsGroup {
                SettingRow(
                    title = stringResource(R.string.export_diagnostics),
                    summary = stringResource(R.string.export_diagnostics_body),
                    icon = Icons.Filled.Share,
                    enabled = !state.busy,
                    onClick = { diagnosticsExporter.launch("lai-diagnostics-v1.json") },
                )
                GroupDivider()
                SettingRow(
                    title = stringResource(R.string.export_log),
                    summary = stringResource(R.string.export_log_body),
                    icon = Icons.Filled.Share,
                    enabled = !state.busy,
                    onClick = { logExporter.launch("lai-diagnostic-log.txt") },
                )
            }
        }

        // Advanced
        item { SectionLabel(stringResource(R.string.section_advanced)) }
        item {
            SettingsGroup {
                SwitchRow(
                    title = stringResource(R.string.developer_mode),
                    summary = stringResource(R.string.developer_mode_summary),
                    checked = state.developerMode,
                    onCheckedChange = viewModel::setDeveloperMode,
                    icon = Icons.Filled.Build,
                )
                if (state.developerMode) {
                    GroupDivider()
                    DeveloperDetails(state, onRunGpuProbe = viewModel::runGpuQualificationProbe)
                }
            }
        }

        // About
        item { SectionLabel(stringResource(R.string.section_about)) }
        item {
            SettingsGroup {
                SettingRow(
                    title = stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                    summary = stringResource(R.string.about_body),
                    icon = Icons.Filled.Info,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeSelector(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val options = listOf(
        ThemeMode.SYSTEM to R.string.theme_system,
        ThemeMode.LIGHT to R.string.theme_light,
        ThemeMode.DARK to R.string.theme_dark,
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        options.forEachIndexed { index, (mode, label) ->
            SegmentedButton(
                selected = selected == mode,
                onClick = { onSelect(mode) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(stringResource(label)) }
        }
    }
}

@Composable
private fun LanguageSelector(selected: AppLanguage, onSelect: (AppLanguage) -> Unit) {
    val options = listOf(
        AppLanguage.SYSTEM to R.string.language_system,
        AppLanguage.BANGLA to R.string.language_bangla,
        AppLanguage.ENGLISH to R.string.language_english,
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        options.forEachIndexed { index, (language, label) ->
            SegmentedButton(
                selected = selected == language,
                onClick = { if (selected != language) onSelect(language) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(stringResource(label)) }
        }
    }
}

@Composable
private fun Chevron() {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Technical runtime facts for developers. Values keep their technical identifiers on purpose. */
@Composable
private fun DeveloperDetails(state: MainUiState, onRunGpuProbe: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val metrics = state.lastGenerationMetrics
    val counters = state.toolProposalCounters
    val rows = buildList {
        add(stringResource(R.string.dev_runtime) to state.runtimeDetail)
        add(stringResource(R.string.dev_scheduler) to state.schedulerDetail)
        add(stringResource(R.string.dev_device) to state.environmentDetail)
        state.estimatedPeakBytes?.let { add(stringResource(R.string.dev_peak_memory) to formatBytes(it)) }
        state.lastModelLoadMs?.let { add(stringResource(R.string.dev_load_time) to stringResource(R.string.unit_ms, it)) }
        if (metrics != null) {
            add(
                stringResource(R.string.dev_last_reply) to stringResource(
                    R.string.dev_metrics,
                    metrics.promptTokens,
                    metrics.generatedTokens,
                    metrics.timeToFirstTokenMs,
                    String.format(locale, "%.1f", metrics.promptTokensPerSecond),
                    String.format(locale, "%.1f", metrics.decodeTokensPerSecond),
                ),
            )
        }
        add(
            stringResource(R.string.dev_proposals) to stringResource(
                R.string.dev_proposal_counts,
                counters.responsesExamined,
                counters.accepted,
                counters.rejected,
            ),
        )
        add(stringResource(R.string.audit_title) to state.toolAuditStatus)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // GPU qualification probes (issue #17): explicit tap only, JSON shown verbatim.
        SettingRow(
            title = stringResource(R.string.gpu_probe_run),
            summary = stringResource(
                if (state.gpuProbeRunning) R.string.gpu_probe_running else R.string.gpu_probe_run_body,
            ),
            icon = Icons.Filled.Build,
            enabled = !state.gpuProbeRunning && !state.busy,
            onClick = onRunGpuProbe,
        )
        state.gpuProbeResult?.let { result ->
            Column {
                Text(stringResource(R.string.gpu_probe_result), style = MaterialTheme.typography.labelLarge)
                Text(result, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        rows.forEach { (label, value) ->
            Column {
                Text(label, style = MaterialTheme.typography.labelLarge)
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
