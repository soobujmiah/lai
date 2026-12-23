package dev.lai.runtime.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.lai.runtime.R
import dev.lai.runtime.ui.theme.Appearance
import dev.lai.runtime.ui.theme.BackgroundStyle
import dev.lai.runtime.ui.theme.BubbleStyle
import dev.lai.runtime.ui.theme.CornerStyle
import dev.lai.runtime.ui.theme.PaletteSource
import java.text.NumberFormat
import java.util.Locale

/**
 * The theme engine's editor: colour source, accent, surfaces, bubbles, corners, text size and a
 * chat background picture, with a live preview, export, import and reset. Every change applies
 * at once and is stored; nothing here needs a storage permission or the network.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppearanceSheet(state: MainUiState, viewModel: MainViewModel, onDismiss: () -> Unit) {
    val look = state.appearance
    val update: (Appearance) -> Unit = viewModel::setAppearance
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(viewModel::importChatBackground)
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(viewModel::exportTheme)
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::importTheme)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.appearance_title), style = MaterialTheme.typography.titleLarge)
            AppearancePreview()

            Label(R.string.appearance_colors)
            Choice(
                options = listOf(
                    PaletteSource.LAI to R.string.palette_lai,
                    PaletteSource.WALLPAPER to R.string.palette_wallpaper,
                    PaletteSource.CUSTOM to R.string.palette_custom,
                ),
                selected = look.palette,
                enabled = { it != PaletteSource.WALLPAPER || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S },
                onSelect = { update(look.copy(palette = it)) },
            )
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                Hint(R.string.palette_wallpaper_unavailable)
            }
            AnimatedVisibility(visible = look.palette == PaletteSource.CUSTOM) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Appearance.SWATCHES.forEach { swatch ->
                            Swatch(
                                color = Color(swatch.toInt()),
                                selected = look.seedArgb == swatch,
                                onClick = { update(look.copy(seedArgb = swatch)) },
                            )
                        }
                    }
                    Hint(R.string.appearance_hue)
                    Slider(
                        value = hueOf(look.seedArgb),
                        onValueChange = { hue ->
                            update(look.copy(seedArgb = Color.hsl(hue, 0.62f, 0.42f).toArgbLong()))
                        },
                        valueRange = 0f..359f,
                    )
                }
            }

            Label(R.string.appearance_surfaces)
            Choice(
                options = listOf(BackgroundStyle.PLAIN to R.string.surfaces_plain, BackgroundStyle.TINTED to R.string.surfaces_tinted),
                selected = look.background,
                onSelect = { update(look.copy(background = it)) },
            )

            Label(R.string.appearance_bubbles)
            Choice(
                options = listOf(
                    BubbleStyle.STRONG to R.string.bubbles_strong,
                    BubbleStyle.SOFT to R.string.bubbles_soft,
                    BubbleStyle.NEUTRAL to R.string.bubbles_neutral,
                ),
                selected = look.bubbles,
                onSelect = { update(look.copy(bubbles = it)) },
            )

            Label(R.string.appearance_corners)
            Choice(
                options = listOf(
                    CornerStyle.COMPACT to R.string.corners_compact,
                    CornerStyle.STANDARD to R.string.corners_standard,
                    CornerStyle.ROUND to R.string.corners_round,
                ),
                selected = look.corners,
                onSelect = { update(look.copy(corners = it)) },
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(R.string.appearance_text_size, Modifier.weight(1f))
                Text(percent(look.textScale, LocalConfiguration.current.locales[0]), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = look.textScale,
                onValueChange = { update(look.copy(textScale = (it * 20).toInt() / 20f)) },
                valueRange = Appearance.MIN_TEXT_SCALE..Appearance.MAX_TEXT_SCALE,
                steps = 10,
            )

            Label(R.string.appearance_chat_background)
            Hint(R.string.appearance_chat_background_body)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(stringResource(R.string.appearance_choose_picture)) }
                if (look.chatBackground != null) {
                    OutlinedButton(onClick = viewModel::removeChatBackground) { Text(stringResource(R.string.appearance_remove_picture)) }
                }
            }
            AnimatedVisibility(visible = look.chatBackground != null) {
                Column {
                    Hint(R.string.appearance_dim)
                    Slider(
                        value = look.chatBackgroundDim,
                        onValueChange = { update(look.copy(chatBackgroundDim = it)) },
                        valueRange = Appearance.MIN_DIM..Appearance.MAX_DIM,
                    )
                }
            }

            Label(R.string.appearance_theme_file)
            Hint(R.string.appearance_theme_file_body)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { exporter.launch("lai-theme.json") }) { Text(stringResource(R.string.appearance_export)) }
                OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
                    Text(stringResource(R.string.appearance_import))
                }
            }

            TextButton(onClick = viewModel::resetAppearance, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.appearance_reset))
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** A small chat sample drawn with the live theme, so every change is visible at once. */
@Composable
private fun AppearancePreview() {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                val (fill, content) = userBubbleColors()
                Surface(color = fill, contentColor = content, shape = MaterialTheme.shapes.large, modifier = Modifier.widthIn(max = 240.dp)) {
                    Text(stringResource(R.string.appearance_preview_question), Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                }
            }
            Surface(color = colors.surfaceContainerHigh, shape = MaterialTheme.shapes.large, modifier = Modifier.widthIn(max = 260.dp)) {
                Text(stringResource(R.string.appearance_preview_answer), Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
            }
        }
    }
}

@Composable
private fun <T> Choice(
    options: List<Pair<T, Int>>,
    selected: T,
    onSelect: (T) -> Unit,
    enabled: (T) -> Boolean = { true },
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = selected == value,
                onClick = { onSelect(value) },
                enabled = enabled(value),
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(stringResource(label), maxLines = 1) }
        }
    }
}

@Composable
private fun Swatch(color: Color, selected: Boolean, onClick: () -> Unit) {
    val ring by animateColorAsState(if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent, label = "swatch-ring")
    val inset by animateDpAsState(if (selected) 4.dp else 0.dp, label = "swatch-inset")
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .border(2.dp, ring, CircleShape)
            .clickable(onClick = onClick)
            .padding(inset),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun Label(id: Int, modifier: Modifier = Modifier) {
    Text(stringResource(id), style = MaterialTheme.typography.titleSmall, modifier = modifier)
}

@Composable
private fun Hint(id: Int) {
    Text(stringResource(id), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun percent(scale: Float, locale: Locale): String =
    NumberFormat.getPercentInstance(locale).format(scale.toDouble())

private fun hueOf(argb: Long): Float {
    val c = Color(argb.toInt())
    val max = maxOf(c.red, c.green, c.blue)
    val min = minOf(c.red, c.green, c.blue)
    val d = max - min
    if (d == 0f) return 0f
    val h = when (max) {
        c.red -> 60f * (((c.green - c.blue) / d) % 6f)
        c.green -> 60f * (((c.blue - c.red) / d) + 2f)
        else -> 60f * (((c.red - c.green) / d) + 4f)
    }
    return ((h + 360f) % 360f).coerceIn(0f, 359f)
}

private fun Color.toArgbLong(): Long {
    val a = (alpha * 255f + 0.5f).toInt()
    val r = (red * 255f + 0.5f).toInt()
    val g = (green * 255f + 0.5f).toInt()
    val b = (blue * 255f + 0.5f).toInt()
    return (a.toLong() shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
}
