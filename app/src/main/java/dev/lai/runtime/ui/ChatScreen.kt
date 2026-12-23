package dev.lai.runtime.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import dev.lai.runtime.ui.components.PulseDot
import dev.lai.runtime.ui.components.ShimmerText
import dev.lai.runtime.ui.components.TypingDots
import dev.lai.runtime.ui.components.pressScale
import dev.lai.runtime.ui.theme.BubbleStyle
import dev.lai.runtime.ui.theme.LocalAppearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.animateContentSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lai.runtime.R
import dev.lai.runtime.ui.components.InfoCard
import dev.lai.runtime.ui.components.Tone
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(state: MainUiState, viewModel: MainViewModel, snackbar: SnackbarHostState) {
    // The first message is a fixed greeting kept for history compatibility; the screen shows a
    // richer welcome instead, so only real conversation turns are rendered as bubbles.
    val visible = state.messages.drop(1)
    val generating = state.operation == RuntimeOperation.GENERATING || state.operation == RuntimeOperation.CANCELLING
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            title = {
                Column {
                    Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold)
                    StatusLine(state, visible.lastOrNull())
                }
            },
            actions = {
                IconButton(onClick = viewModel::showQuickSettings) {
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.quick_settings_title))
                }
                IconButton(
                    onClick = viewModel::toggleChatHistory,
                    enabled = state.pendingToolProposal == null,
                ) {
                    Icon(Icons.AutoMirrored.Filled.List, contentDescription = stringResource(R.string.chat_history))
                }
                IconButton(
                    onClick = viewModel::clearConversation,
                    enabled = !state.busy && state.pendingToolProposal == null && visible.isNotEmpty(),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_chat))
                }
            },
        )
        ModelReadinessBanner(state, viewModel)
        // The list is laid out bottom-up (reverseLayout): the newest message is item 0 and stays
        // anchored to the bottom while it grows, so streamed text scrolls smoothly without issuing a
        // scroll command per token. Reading older messages is never interrupted by new tokens.
        val listState = rememberLazyListState()
        val newestFirst = visible.asReversed()
        LaunchedEffect(visible.size) {
            if (visible.isNotEmpty() && listState.firstVisibleItemIndex <= 1) listState.animateScrollToItem(0)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ChatBackground(state.appearance.chatBackground, state.appearance.chatBackgroundDim, viewModel)
            if (visible.isEmpty()) {
                WelcomeState(onSuggestion = viewModel::setInput)
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    reverseLayout = true,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(newestFirst, key = { it.id }) { message ->
                        val live = generating && message === visible.last()
                        MessageBubble(
                            message,
                            thinking = live && message.text.isEmpty(),
                            writing = live && message.text.isNotEmpty(),
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
        Composer(state, viewModel, generating)
    }
    if (state.chatHistoryVisible) ChatHistorySheet(state, viewModel)
}

@Composable
private fun modelStatusLine(state: MainUiState): String {
    val active = state.installedModels.firstOrNull { it.id == state.activeModelId }
    return when {
        state.operation == RuntimeOperation.LOADING -> stringResource(R.string.model_status_loading)
        state.operation == RuntimeOperation.GENERATING -> stringResource(R.string.model_status_writing)
        active != null -> stringResource(R.string.model_status_ready, active.displayName)
        state.installedModels.isNotEmpty() -> stringResource(R.string.model_status_not_loaded)
        else -> stringResource(R.string.model_status_none)
    }
}

/** Explains, in one card, what is missing before chat can work, with the single next step. */
@Composable
private fun ModelReadinessBanner(state: MainUiState, viewModel: MainViewModel) {
    if (state.activeModelId != null || state.operation == RuntimeOperation.LOADING) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        if (state.installedModels.isEmpty()) {
            InfoCard(
                title = stringResource(R.string.banner_no_model_title),
                body = stringResource(R.string.banner_no_model_body),
                tone = Tone.WARNING,
                icon = Icons.Filled.Info,
            ) {
                Button(onClick = { viewModel.setMode(UiMode.MODELS) }) {
                    Text(stringResource(R.string.banner_no_model_action))
                }
            }
        } else {
            val first = state.installedModels.first()
            InfoCard(
                title = stringResource(R.string.banner_not_loaded_title),
                body = stringResource(R.string.banner_not_loaded_body, first.displayName),
                tone = Tone.NEUTRAL,
                icon = Icons.Filled.Info,
            ) {
                Button(onClick = { viewModel.loadModel(first.id) }, enabled = !state.busy) {
                    Text(stringResource(R.string.banner_not_loaded_action))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WelcomeState(onSuggestion: (String) -> Unit) {
    val suggestions = stringArrayResource(R.array.chat_suggestions)
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(64.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.welcome_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.welcome_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            suggestions.forEach { suggestion ->
                SuggestionChip(onClick = { onSuggestion(suggestion) }, label = { Text(suggestion) })
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, thinking: Boolean, writing: Boolean, modifier: Modifier = Modifier) {
    val fromUser = message.fromUser
    // Notes written by LAI itself (tool results, "no model" hints) are not model replies; they are
    // shown as quiet centered notes so they are never mistaken for model output.
    val systemNote = !fromUser && !message.contextEligible
    if (systemNote) {
        Text(
            message.text,
            modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        return
    }
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 320.dp),
            color = if (fromUser) userBubbleColors().first else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (fromUser) userBubbleColors().second else MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (fromUser) 20.dp else 6.dp,
                bottomEnd = if (fromUser) 6.dp else 20.dp,
            ),
        ) {
            if (thinking) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TypingDots()
                    ShimmerText(
                        stringResource(R.string.thinking),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Column {
                    SelectionContainer {
                        Text(
                            message.text,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = if (writing) 4.dp else 11.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    AnimatedVisibility(visible = writing, enter = fadeIn(), exit = fadeOut() + shrinkVertically()) {
                        TypingDots(dotSize = 5.dp, modifier = Modifier.padding(start = 16.dp, bottom = 11.dp, top = 2.dp))
                    }
                }
            }
        }
    }
}

/** Fill and text colours of the user's own bubbles, following the chosen bubble style. */
@Composable
internal fun userBubbleColors(): Pair<Color, Color> {
    val colors = MaterialTheme.colorScheme
    return when (LocalAppearance.current.bubbles) {
        BubbleStyle.STRONG -> colors.primary to colors.onPrimary
        BubbleStyle.SOFT -> colors.primaryContainer to colors.onPrimaryContainer
        BubbleStyle.NEUTRAL -> colors.surfaceContainerHighest to colors.onSurface
    }
}

private enum class LiveStatus { IDLE, LOADING, THINKING, WRITING, STOPPING }

/**
 * The line under the app name. Changes between states slide and fade; live states get a pulsing
 * dot and a shimmering label so it is clear at a glance that LAI is working.
 */
@Composable
private fun StatusLine(state: MainUiState, last: ChatMessage?) {
    val status = when (state.operation) {
        RuntimeOperation.LOADING -> LiveStatus.LOADING
        RuntimeOperation.CANCELLING -> LiveStatus.STOPPING
        RuntimeOperation.GENERATING -> if (last?.text.isNullOrEmpty()) LiveStatus.THINKING else LiveStatus.WRITING
        else -> LiveStatus.IDLE
    }
    val idleText = modelStatusLine(state)
    AnimatedContent(
        targetState = status,
        transitionSpec = {
            (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 2 }) togetherWith
                (fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 2 })
        },
        label = "status-line",
    ) { current ->
        val style = MaterialTheme.typography.labelMedium
        if (current == LiveStatus.IDLE) {
            Text(
                idleText,
                style = style,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            val label = when (current) {
                LiveStatus.LOADING -> R.string.model_status_loading
                LiveStatus.THINKING -> R.string.status_thinking
                LiveStatus.STOPPING -> R.string.status_stopping
                else -> R.string.model_status_writing
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PulseDot(size = 7.dp)
                ShimmerText(stringResource(label), style = style, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** The user's own chat picture, dimmed so messages stay readable on any image. */
@Composable
private fun ChatBackground(name: String?, dim: Float, viewModel: MainViewModel) {
    if (name == null) return
    val bitmap by produceState<ImageBitmap?>(initialValue = null, name) {
        value = withContext(Dispatchers.IO) {
            viewModel.chatBackgroundFile()?.let { file ->
                runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    val image = bitmap ?: return
    Box(Modifier.fillMaxSize()) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = dim)))
    }
}

@Composable
private fun Composer(state: MainUiState, viewModel: MainViewModel, generating: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = state.input,
            onValueChange = viewModel::setInput,
            modifier = Modifier.weight(1f),
            placeholder = { Text(stringResource(R.string.message_hint)) },
            maxLines = 5,
            shape = RoundedCornerShape(26.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { viewModel.sendMessage() }),
        )
        if (generating) {
            FilledIconButton(
                onClick = viewModel::cancelGeneration,
                enabled = state.operation == RuntimeOperation.GENERATING,
                modifier = Modifier.size(52.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.stop))
            }
        } else {
            val sendInteraction = remember { MutableInteractionSource() }
            FilledIconButton(
                onClick = viewModel::sendMessage,
                enabled = state.input.isNotBlank() && !state.busy && state.pendingToolProposal == null,
                modifier = Modifier.size(52.dp).pressScale(sendInteraction),
                interactionSource = sendInteraction,
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.send))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatHistorySheet(state: MainUiState, viewModel: MainViewModel) {
    ModalBottomSheet(onDismissRequest = viewModel::toggleChatHistory) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.chat_history), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.chat_history_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            AnimatedVisibility(visible = state.chatSessions.isEmpty()) {
                Text(
                    stringResource(R.string.chat_history_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(state.chatSessions, key = { it.id }) { session ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !state.busy) { viewModel.loadChatSession(session.id) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                    .format(Date(session.updatedAtEpochMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { viewModel.deleteChatSession(session.id) }) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.chat_history_delete))
                        }
                    }
                }
            }
        }
    }
}
