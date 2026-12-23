package dev.lai.runtime.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.lai.runtime.R
import dev.lai.runtime.agent.BuiltInToolCatalog
import dev.lai.runtime.agent.ToolRisk
import dev.lai.runtime.shell.ShizukuState
import dev.lai.runtime.ui.components.GroupDivider
import dev.lai.runtime.ui.components.InfoCard
import dev.lai.runtime.ui.components.PageHeader
import dev.lai.runtime.ui.components.SectionLabel
import dev.lai.runtime.ui.components.SettingRow
import dev.lai.runtime.ui.components.SettingsGroup
import dev.lai.runtime.ui.components.StatusPill
import dev.lai.runtime.ui.components.Tone

/**
 * Phone assist: screen reading, OCR and the approval-gated automation tools in one place.
 * Permission status comes first because nothing else works until Android grants it.
 */
@Composable
fun AssistScreen(state: MainUiState, viewModel: MainViewModel) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { PageHeader(stringResource(R.string.assist_title), stringResource(R.string.assist_subtitle)) }

        item { SectionLabel(stringResource(R.string.assist_permissions)) }
        item {
            SettingsGroup {
                SettingRow(
                    title = stringResource(R.string.accessibility_title),
                    summary = stringResource(
                        if (state.accessibilityConnected) R.string.accessibility_on_body else R.string.accessibility_off_body,
                    ),
                    icon = Icons.Filled.Search,
                    iconTone = if (state.accessibilityConnected) Tone.POSITIVE else Tone.WARNING,
                    onClick = viewModel::openAccessibilitySettings,
                ) {
                    StatusPill(
                        stringResource(if (state.accessibilityConnected) R.string.status_on else R.string.status_off),
                        if (state.accessibilityConnected) Tone.POSITIVE else Tone.WARNING,
                    )
                }
                GroupDivider()
                val shizuku = state.shizukuState
                SettingRow(
                    title = stringResource(R.string.shizuku_title),
                    summary = stringResource(
                        when (shizuku) {
                            ShizukuState.Unavailable -> R.string.shizuku_unavailable
                            ShizukuState.PermissionRequired -> R.string.shizuku_permission_required
                            is ShizukuState.Ready -> R.string.shizuku_ready
                            is ShizukuState.Error -> R.string.shizuku_error
                        },
                    ),
                    icon = Icons.Filled.Lock,
                    iconTone = if (shizuku is ShizukuState.Ready) Tone.POSITIVE else Tone.NEUTRAL,
                    onClick = if (shizuku is ShizukuState.PermissionRequired) viewModel::requestShizuku else null,
                ) {
                    StatusPill(
                        stringResource(if (shizuku is ShizukuState.Ready) R.string.status_on else R.string.status_off),
                        if (shizuku is ShizukuState.Ready) Tone.POSITIVE else Tone.NEUTRAL,
                    )
                }
            }
        }

        item { SectionLabel(stringResource(R.string.assist_actions)) }
        item {
            val enabled = state.accessibilityConnected && !state.busy
            SettingsGroup {
                SettingRow(
                    title = stringResource(R.string.read_screen),
                    summary = stringResource(R.string.read_screen_body),
                    icon = Icons.Filled.Star,
                    enabled = enabled,
                    onClick = viewModel::readCurrentScreen,
                ) {
                    if (state.operation == RuntimeOperation.READING_SCREEN) CircularProgressIndicator()
                }
                GroupDivider()
                SettingRow(
                    title = stringResource(R.string.inspect_screen),
                    summary = stringResource(R.string.inspect_screen_body),
                    icon = Icons.Filled.Info,
                    enabled = enabled,
                    onClick = viewModel::inspectScreen,
                ) {
                    if (state.operation == RuntimeOperation.AUTOMATING) CircularProgressIndicator()
                }
            }
            if (!state.accessibilityConnected) {
                Text(
                    stringResource(R.string.assist_needs_accessibility),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state.assistResult?.let { result ->
            item {
                InfoCard(
                    title = stringResource(R.string.assist_result_title),
                    body = result,
                    tone = Tone.POSITIVE,
                    icon = Icons.Filled.Check,
                )
            }
        }

        item {
            InfoCard(
                title = stringResource(R.string.safety_title),
                body = stringResource(R.string.safety_body),
                icon = Icons.Filled.Lock,
            )
        }

        item { SectionLabel(stringResource(R.string.assist_tools_title)) }
        item {
            Text(
                stringResource(R.string.assist_tools_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            SettingsGroup {
                BuiltInToolCatalog.definitions.forEachIndexed { index, tool ->
                    if (index > 0) GroupDivider()
                    SettingRow(
                        title = toolTitle(tool.name),
                        summary = stringResource(
                            if (tool.requiresConfirmation) R.string.tool_needs_approval else R.string.tool_no_approval,
                        ),
                        icon = Icons.Filled.Build,
                        iconTone = when (tool.risk) {
                            ToolRisk.READ_ONLY -> Tone.POSITIVE
                            ToolRisk.INTERACTION -> Tone.NEUTRAL
                            ToolRisk.SENSITIVE, ToolRisk.ELEVATED -> Tone.WARNING
                        },
                    ) {
                        StatusPill(
                            toolRiskLabel(tool.risk),
                            if (tool.risk == ToolRisk.SENSITIVE || tool.risk == ToolRisk.ELEVATED) Tone.DANGER else Tone.NEUTRAL,
                        )
                    }
                }
            }
        }

        if (isXiaomiFamily()) {
            item { XiaomiTip(state, viewModel) }
        }
    }
}

@Composable
private fun XiaomiTip(state: MainUiState, viewModel: MainViewModel) {
    var expanded by rememberSaveable { mutableStateOf(!state.accessibilityConnected) }
    InfoCard(
        title = stringResource(R.string.xiaomi_tip_title),
        body = stringResource(if (expanded) R.string.xiaomi_tip_body else R.string.xiaomi_tip_short),
        tone = Tone.WARNING,
        icon = Icons.Filled.Phone,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalButton(onClick = { expanded = !expanded }) {
                Icon(
                    if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                )
                Text(stringResource(if (expanded) R.string.show_less else R.string.show_steps))
            }
            if (!state.accessibilityConnected) {
                FilledTonalButton(onClick = viewModel::openAccessibilitySettings) {
                    Text(stringResource(R.string.enable_accessibility))
                }
            }
        }
    }
}

private fun isXiaomiFamily(): Boolean {
    val maker = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
    return listOf("xiaomi", "redmi", "poco").any { it in maker }
}
