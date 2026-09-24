package com.smartstudy.app.ui.tutor

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SemanticTheme
import com.smartstudy.app.ui.theme.enterAnimation

/**
 * Tutor chat: the student asks, the answers must come from their own material.
 *
 * Trust rules baked into the UI:
 *  - every tutor bubble shows where the answer came from (verbatim quote cards), or
 *  - an explicit banner when the answer was **not** found in the material — the honest fallback,
 *    because a confident-sounding hallucination is worse than an admitted general answer.
 */
@Composable
fun TutorRoute(viewModel: TutorViewModel = hiltViewModel()) {
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    TutorScreen(
        messages = messages,
        busy = busy,
        onSend = viewModel::send,
        onRetryMessage = viewModel::retryLast,
        onNewChat = viewModel::newChat,
    )
}

@Composable
fun TutorScreen(
    messages: List<TutorViewModel.Message>,
    busy: Boolean,
    onSend: (String) -> Unit,
    onRetryMessage: () -> Unit = {},
    onNewChat: () -> Unit = {},
) {
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Stick to the newest message as the conversation grows.
    LaunchedEffect(messages.size, busy) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.chat_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            // "New chat": clears the persisted thread and starts fresh. Disabled mid-turn so a
            // landing answer cannot resurrect rows the student just wiped.
            IconButton(
                onClick = onNewChat,
                enabled = !busy && messages.isNotEmpty(),
                modifier = Modifier.testTag("chat_new_chat"),
            ) {
                Icon(
                    Icons.Outlined.AddComment,
                    contentDescription = stringResource(R.string.chat_new_chat),
                    tint = if (busy || messages.isEmpty()) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }

        if (messages.isEmpty()) {
            EmptyChat(
                modifier = Modifier.weight(1f),
                suggestions = listOf(
                    stringResource(R.string.chat_suggested_1),
                    stringResource(R.string.chat_suggested_2),
                    stringResource(R.string.chat_suggested_3),
                ),
                onSuggestion = { input = it },
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(messages, key = { it.id }) { message ->
                    MessageBubble(message, onRetry = onRetryMessage)
                }
                if (busy) {
                    item {
                        TypingBubble()
                    }
                }
            }
        }

        ChatInputRow(
            value = input,
            onValueChange = { input = it },
            onSend = {
                onSend(input)
                input = ""
            },
            enabled = !busy,
            modifier = Modifier.padding(vertical = 10.dp),
        )
    }
}

@Composable
private fun EmptyChat(
    modifier: Modifier = Modifier,
    suggestions: List<String>,
    onSuggestion: (String) -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.Chat,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(36.dp)
                    .enterAnimation(0),
            )
        }
        Spacer(Modifier.size(14.dp))
        Text(
            text = stringResource(R.string.chat_empty_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.enterAnimation(1),
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.chat_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .enterAnimation(2),
        )
        Spacer(Modifier.size(18.dp))
        suggestions.forEachIndexed { index, suggestion ->
            AssistChip(
                onClick = { onSuggestion(suggestion) },
                label = { Text(suggestion) },
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .enterAnimation(3 + index),
            )
        }
    }
}

@Composable
private fun MessageBubble(
    message: TutorViewModel.Message,
    onRetry: () -> Unit,
) {
    val corner = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (message.fromStudent) 18.dp else 4.dp,
        bottomEnd = if (message.fromStudent) 4.dp else 18.dp,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .enterAnimation(0),
        horizontalAlignment = if (message.fromStudent) Alignment.End else Alignment.Start,
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(corner)
                .background(
                    when {
                        message.fromStudent -> MaterialTheme.colorScheme.primaryContainer
                        message.failed -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surfaceContainer
                    },
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .then(
                    if (message.fromStudent) {
                        Modifier.testTag("chat_student_bubble")
                    } else {
                        Modifier.testTag("chat_tutor_bubble")
                    },
                ),
        ) {
            if (message.failed) {
                Column {
                    Text(
                        text = stringResource(
                            when (message.errorKey) {
                                com.smartstudy.core.common.ErrorKey.AI_PROVIDER_UNAVAILABLE -> R.string.chat_error_ai_unavailable
                                com.smartstudy.core.common.ErrorKey.NETWORK_UNAVAILABLE,
                                com.smartstudy.core.common.ErrorKey.NETWORK_TIMEOUT,
                                -> R.string.chat_error_network
                                com.smartstudy.core.common.ErrorKey.RATE_LIMITED -> R.string.chat_error_rate_limited
                                else -> R.string.chat_error_title
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    if (message.canRetry) {
                        TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.error_retry))
                        }
                        // All copy is string resources, localized in the 7 locales.
                    }
                }
            } else {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (message.fromStudent) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        if (!message.fromStudent && message.unsourced) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = stringResource(R.string.chat_unsourced_banner),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }

        if (!message.fromStudent && message.sourceQuotes.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SemanticTheme.colors.successContainer)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        Icons.Outlined.MenuBook,
                        contentDescription = null,
                        tint = SemanticTheme.colors.success,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = stringResource(R.string.chat_sources_label),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SemanticTheme.colors.success,
                    )
                }
                message.sourceQuotes.forEach { quote ->
                    Text(
                        text = stringResource(R.string.chat_source_quote, quote),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

/** Three bouncing dots — reads as "reading your notes" without any words. */
@Composable
private fun TypingBubble() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp).copy(topStart = RoundedCornerShape(4.dp).topStart))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        repeat(3) { index ->
            val transition = rememberInfiniteTransition(label = "typing")
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 600, delayMillis = index * 180),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot$index",
            )
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(alpha)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

@Composable
private fun ChatInputRow(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(stringResource(R.string.chat_input_hint)) },
            modifier = Modifier
                .weight(1f)
                .testTag("chat_input"),
            shape = RoundedCornerShape(18.dp),
            maxLines = 4,
        )
        Box(
            modifier = Modifier
                .padding(bottom = 4.dp)
                .size(52.dp)
                .clip(RoundedCornerShape(18.dp))
                .let { m ->
                    if (value.isNotBlank() && enabled) {
                        m.background(MaterialTheme.colorScheme.primary)
                    } else {
                        m.background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    }
                }
                .clickable(enabled = value.isNotBlank() && enabled, onClick = onSend)
                .testTag("chat_send"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = stringResource(R.string.cd_chat_send),
                tint = if (value.isNotBlank() && enabled) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

