package dev.lai.runtime.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lai.runtime.R
import dev.lai.runtime.agent.ToolRisk
import dev.lai.runtime.ui.components.InfoCard
import dev.lai.runtime.ui.components.StatusPill
import dev.lai.runtime.ui.components.Tone

private data class Destination(val mode: UiMode, val label: Int, val icon: ImageVector)

private val destinations = listOf(
    Destination(UiMode.CHAT, R.string.nav_chat, Icons.Filled.Face),
    Destination(UiMode.MODELS, R.string.nav_models, Icons.AutoMirrored.Filled.List),
    Destination(UiMode.ASSIST, R.string.nav_assist, Icons.Filled.Build),
    Destination(UiMode.SETTINGS, R.string.nav_settings, Icons.Filled.Settings),
)

/**
 * Product shell: four destinations in a bottom bar (Chat, Models, Phone assist, Settings).
 *
 * Every visible string comes from resources so the Bangla and English builds stay complete and
 * unmixed. Runtime state stays in [MainViewModel]; screens only render it and send intents back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LaiApp(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    // Short status messages surface once as a snackbar instead of a permanent card.
    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(notice, withDismissAction = true, duration = SnackbarDuration.Short)
        viewModel.dismissNotice()
    }

    // The bar follows where the keyboard is GOING (imeAnimationTarget), so it hides as soon as the
    // keyboard starts opening and returns as soon as it starts closing, without a layout jump.
    val imeVisible = WindowInsets.imeAnimationTarget.getBottom(LocalDensity.current) > 0

    Scaffold(
        // imePadding on the Scaffold lifts content and bar together above the keyboard. The IME
        // must not also be part of contentWindowInsets, or it would be counted twice.
        modifier = Modifier.imePadding(),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        // On Chat the snackbar is drawn inside the screen, just above the message box, so it never
        // covers what the user is typing; other screens use the standard position.
        snackbarHost = { if (state.mode != UiMode.CHAT) SnackbarHost(snackbar) },
        bottomBar = {
            if (!imeVisible) {
                NavigationBar {
                    destinations.forEach { destination ->
                        NavigationBarItem(
                            selected = state.mode == destination.mode,
                            onClick = { viewModel.setMode(destination.mode) },
                            icon = { Icon(destination.icon, contentDescription = null) },
                            label = {
                                Text(
                                    stringResource(destination.label),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (state.mode) {
                UiMode.CHAT -> ChatScreen(state, viewModel, snackbar)
                UiMode.MODELS -> ModelsScreen(state, viewModel)
                UiMode.ASSIST -> AssistScreen(state, viewModel)
                UiMode.SETTINGS -> SettingsScreen(state, viewModel)
            }
        }
    }

    if (state.workspace.quickSettingsVisible) {
        QuickSettingsSheet(
            current = state.workspace.effectiveLlm,
            maxNewTokensCeiling = viewModel.maxNewTokensCeiling(),
            statusLine = settingsSourceLabel(state.workspace),
            overrideArmed = state.workspace.overrideArmed,
            saving = state.workspace.savingSettings,
            onApplyOnce = viewModel::applyQuickSettings,
            onSaveDefault = { llm ->
                viewModel.saveDefaultSettings(state.workspace.session.saved.copy(llm = llm))
            },
            onReset = viewModel::resetSettings,
            onDismiss = viewModel::hideQuickSettings,
        )
    }
    state.pendingToolProposal?.let { proposal ->
        ToolConfirmationDialog(
            proposal = proposal,
            onApprove = viewModel::approvePendingTool,
            onDeny = viewModel::denyPendingTool,
        )
    }
}

/** Localized description of where the reply settings come from. */
@Composable
fun settingsSourceLabel(workspace: WorkspaceUiState): String = stringResource(
    when {
        workspace.overrideArmed -> R.string.settings_source_once
        !workspace.granted -> R.string.settings_source_builtin
        workspace.session.fellBackToDefaults && workspace.session.loadedFromFile -> R.string.settings_source_unreadable
        workspace.session.loadedFromFile -> R.string.settings_source_folder
        else -> R.string.settings_source_builtin
    },
)

@Composable
private fun ToolConfirmationDialog(
    proposal: PendingToolProposal,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    val elevated = proposal.risk == ToolRisk.SENSITIVE || proposal.risk == ToolRisk.ELEVATED
    AlertDialog(
        onDismissRequest = onDeny,
        icon = { Icon(Icons.Filled.Warning, contentDescription = null) },
        title = { Text(stringResource(R.string.review_local_action)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InfoCard(
                    title = toolTitle(proposal.call.name),
                    body = toolSummary(proposal),
                    tone = if (elevated) Tone.WARNING else Tone.NEUTRAL,
                )
                StatusPill(
                    text = stringResource(R.string.risk_label_value, toolRiskLabel(proposal.risk)),
                    tone = if (elevated) Tone.DANGER else Tone.NEUTRAL,
                )
                Text(
                    stringResource(R.string.tool_review_explanation),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onApprove,
                colors = if (elevated) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) { Text(stringResource(R.string.approve_once), fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDeny) { Text(stringResource(R.string.do_not_run)) } },
    )
}

@Composable
fun toolRiskLabel(risk: ToolRisk): String = stringResource(
    when (risk) {
        ToolRisk.READ_ONLY -> R.string.risk_read_only
        ToolRisk.INTERACTION -> R.string.risk_interaction
        ToolRisk.SENSITIVE -> R.string.risk_sensitive
        ToolRisk.ELEVATED -> R.string.risk_elevated
    },
)

@Composable
fun toolTitle(name: String): String = stringResource(
    when (name) {
        "screen.snapshot" -> R.string.tool_snapshot_title
        "ocr.current_screen" -> R.string.tool_ocr_title
        "screen.click" -> R.string.tool_click_title
        "screen.type" -> R.string.tool_type_title
        "screen.scroll" -> R.string.tool_scroll_title
        "system.global_action" -> R.string.tool_global_title
        "app.launch" -> R.string.tool_launch_title
        "shell.operation" -> R.string.tool_shell_title
        "device.status" -> R.string.tool_status_title
        "settings.open" -> R.string.tool_settings_title
        "timer.set" -> R.string.tool_timer_title
        "alarm.set" -> R.string.tool_alarm_title
        "torch.set" -> R.string.tool_torch_title
        "volume.set" -> R.string.tool_volume_title
        "media.control" -> R.string.tool_media_title
        else -> R.string.tool_unknown_title
    },
)

/** Localized one-line summary of exactly what the reviewed call would do. */
@Composable
private fun toolSummary(proposal: PendingToolProposal): String {
    val target = proposal.reviewTarget
    return when (proposal.call.name) {
        "screen.snapshot" -> stringResource(R.string.tool_snapshot_summary)
        "ocr.current_screen" -> stringResource(R.string.tool_ocr_summary)
        "screen.click" -> if (target != null) {
            stringResource(R.string.tool_click_summary, target)
        } else {
            stringResource(R.string.tool_click_summary_path)
        }
        "screen.type" -> stringResource(R.string.tool_type_summary, target ?: "")
        "screen.scroll" -> stringResource(R.string.tool_scroll_summary)
        "system.global_action" -> stringResource(R.string.tool_global_summary, globalActionLabel(target))
        "app.launch" -> stringResource(R.string.tool_launch_summary, target ?: "")
        "shell.operation" -> stringResource(R.string.tool_shell_summary, shellOperationLabel(target))
        "device.status" -> stringResource(R.string.tool_status_summary)
        "settings.open" -> stringResource(R.string.tool_settings_summary, settingsPageLabel(target))
        "timer.set" -> {
            val total = target?.toIntOrNull() ?: 0
            stringResource(R.string.tool_timer_summary, total / 60, total % 60)
        }
        "alarm.set" -> stringResource(R.string.tool_alarm_summary, alarmTimeLabel(target, LocalConfiguration.current.locales[0]))
        "torch.set" -> stringResource(if (target == "on") R.string.tool_torch_on_summary else R.string.tool_torch_off_summary)
        "volume.set" -> {
            val stream = target?.substringBefore(':')
            val percent = target?.substringAfter(':')?.toIntOrNull() ?: 0
            stringResource(R.string.tool_volume_summary, volumeStreamLabel(stream), percent)
        }
        "media.control" -> stringResource(
            when (target) {
                "play" -> R.string.tool_media_play
                "pause" -> R.string.tool_media_pause
                "next" -> R.string.tool_media_next
                "previous" -> R.string.tool_media_previous
                else -> R.string.tool_media_play_pause
            },
        )
        else -> proposal.summary
    }
}

@Composable
private fun settingsPageLabel(page: String?): String = stringResource(
    when (page) {
        "wifi" -> R.string.settings_page_wifi
        "bluetooth" -> R.string.settings_page_bluetooth
        "display" -> R.string.settings_page_display
        "sound" -> R.string.settings_page_sound
        "battery" -> R.string.settings_page_battery
        "location" -> R.string.settings_page_location
        "apps" -> R.string.settings_page_apps
        "notifications" -> R.string.settings_page_notifications
        "accessibility" -> R.string.settings_page_accessibility
        "date" -> R.string.settings_page_date
        "language" -> R.string.settings_page_language
        "storage" -> R.string.settings_page_storage
        else -> R.string.settings_page_security
    },
)

@Composable
private fun volumeStreamLabel(stream: String?): String = stringResource(
    when (stream) {
        "ring" -> R.string.volume_ring
        "alarm" -> R.string.volume_alarm
        "notification" -> R.string.volume_notification
        else -> R.string.volume_media
    },
)

/** Formats the validated "HH:MM" review value in the phone's own clock style and digits. */
private fun alarmTimeLabel(value: String?, locale: java.util.Locale): String {
    val hour = value?.substringBefore(':')?.toIntOrNull() ?: 0
    val minute = value?.substringAfter(':')?.toIntOrNull() ?: 0
    val calendar = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, hour)
        set(java.util.Calendar.MINUTE, minute)
    }
    return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale).format(calendar.time)
}

@Composable
private fun globalActionLabel(action: String?): String = stringResource(
    when (action) {
        "back" -> R.string.global_back
        "home" -> R.string.global_home
        "recents" -> R.string.global_recents
        "notifications" -> R.string.global_notifications
        else -> R.string.global_unknown
    },
)

@Composable
private fun shellOperationLabel(operation: String?): String = stringResource(
    when (operation) {
        "device.info" -> R.string.shell_device_info
        "package.list_user" -> R.string.shell_list_apps
        "package.force_stop" -> R.string.shell_force_stop
        "package.install_existing" -> R.string.shell_enable_app
        "settings.get" -> R.string.shell_read_setting
        "settings.put" -> R.string.shell_change_setting
        "input.keyevent" -> R.string.shell_key_event
        else -> R.string.global_unknown
    },
)
