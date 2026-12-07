package com.smartstudy.app.ui.tutor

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.smartstudy.app.data.subject.StudySubject
import com.smartstudy.app.data.subject.Subjects
import com.smartstudy.app.ui.animation.FollowStreamAtBottom
import com.smartstudy.app.ui.animation.floatIn
import com.smartstudy.app.ui.animation.pressable
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SemanticTheme
import com.smartstudy.app.ui.theme.enterAnimation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Tutor chat: pick a subject, then ask. Answers are grounded in the student's material.
 *
 * Trust rules baked into the UI:
 *  - every tutor bubble shows where the answer came from (verbatim quote cards), or
 *  - an explicit banner when the answer was **not** found in the material — the honest fallback,
 *    because a confident-sounding hallucination is worse than an admitted general answer.
 *
 * A chat now belongs to one subject and one thread. Past threads are one tap away in the history
 * sheet, so switching from Chemistry to Government no longer buries yesterday's questions.
 */
@Composable
fun TutorRoute(
    onUpgrade: () -> Unit = {},
    viewModel: TutorViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // A gated send emits once; opening the paywall consumes it so returning does not loop.
    val paywallRequest by viewModel.paywallRequest.collectAsStateWithLifecycle()
    LaunchedEffect(paywallRequest) {
        if (paywallRequest) {
            viewModel.acknowledgePaywall()
            onUpgrade()
        }
    }

    TutorScreen(
        state = state,
        onSend = viewModel::send,
        onDraftChange = viewModel::updateDraft,
        onRetryMessage = viewModel::retryLast,
        onNewChat = viewModel::newChat,
        onChooseSubject = viewModel::chooseSubject,
        onChangeSubject = viewModel::changeSubject,
        onOpenChat = viewModel::openChat,
        onDeleteChat = viewModel::deleteChat,
        onToggleHistory = viewModel::toggleHistory,
        onCloseHistory = viewModel::closeHistory,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TutorScreen(
    state: TutorViewModel.UiState,
    onSend: (String) -> Unit,
    onDraftChange: (String) -> Unit = {},
    onRetryMessage: () -> Unit = {},
    onNewChat: () -> Unit = {},
    onChooseSubject: (StudySubject) -> Unit = {},
    onChangeSubject: () -> Unit = {},
    onOpenChat: (String) -> Unit = {},
    onDeleteChat: (String) -> Unit = {},
    onToggleHistory: () -> Unit = {},
    onCloseHistory: () -> Unit = {},
) {
    Box(modifier = Modifier.fillMaxSize()) {
        val subject = state.subject
        if (subject == null) {
            SubjectPicker(
                chats = state.chats,
                onChooseSubject = onChooseSubject,
                onOpenChat = onOpenChat,
                onDeleteChat = onDeleteChat,
            )
        } else {
            ChatView(
                state = state,
                subject = subject,
                onSend = onSend,
                onDraftChange = onDraftChange,
                onRetryMessage = onRetryMessage,
                onNewChat = onNewChat,
                onChangeSubject = onChangeSubject,
                onToggleHistory = onToggleHistory,
            )
        }
    }

    if (state.historyOpen) {
        ModalBottomSheet(onDismissRequest = onCloseHistory) {
            HistorySheet(
                chats = state.chats,
                activeId = state.conversationId,
                onOpenChat = onOpenChat,
                onDeleteChat = onDeleteChat,
            )
        }
    }
}

/** First screen of the tab: the student must say what they are studying. */
@Composable
private fun SubjectPicker(
    chats: List<TutorViewModel.ChatSummary>,
    onChooseSubject: (StudySubject) -> Unit,
    onOpenChat: (String) -> Unit,
    onDeleteChat: (String) -> Unit,
) {
    var custom by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.size(12.dp))
        Text(
            text = stringResource(R.string.chat_subject_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.chat_subject_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = custom,
            onValueChange = { custom = it },
            label = { Text(stringResource(R.string.chat_subject_custom_hint)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_subject_custom"),
        )
        GradientButton(
            text = stringResource(R.string.chat_subject_start),
            icon = Icons.Outlined.AutoAwesome,
            onClick = { onChooseSubject(Subjects.custom(custom)) },
            enabled = custom.trim().length >= 2,
            modifier = Modifier.testTag("chat_subject_start"),
        )

        Text(
            text = stringResource(R.string.chat_subject_popular),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
        // Chips wrap in a simple column-of-rows layout: no experimental FlowRow dependency.
        Subjects.ALL.chunked(2).forEachIndexed { rowIndex, pair ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .floatIn(index = rowIndex % 4),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pair.forEach { subject ->
                    AssistChip(
                        onClick = { onChooseSubject(subject) },
                        label = { Text(subject.name) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        if (chats.isNotEmpty()) {
            Text(
                text = stringResource(R.string.chat_history_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .semantics { heading() },
            )
            chats.take(6).forEach { chat ->
                ChatHistoryRow(
                    chat = chat,
                    active = false,
                    onOpen = { onOpenChat(chat.id) },
                    onDelete = { onDeleteChat(chat.id) },
                )
            }
        }

        Spacer(Modifier.size(24.dp))
    }
}

@Composable
private fun ChatView(
    state: TutorViewModel.UiState,
    subject: StudySubject,
    onSend: (String) -> Unit,
    onDraftChange: (String) -> Unit,
    onRetryMessage: () -> Unit,
    onNewChat: () -> Unit,
    onChangeSubject: () -> Unit,
    onToggleHistory: () -> Unit,
) {
    // The draft is ViewModel-owned: a send that hits the Premium gate keeps the question.
    val input = state.draft
    val listState = rememberLazyListState()
    val messages = state.messages
    val busy = state.busy
    // Bumped for every revealed word so the list can follow the streaming bubble as it grows.
    var streamTick by remember { mutableIntStateOf(0) }

    // Stay pinned to the newest message, but stop following as soon as the student scrolls away.
    FollowStreamAtBottom(
        listState = listState,
        streamKey = messages.size * 10_000 + streamTick + if (busy) 1 else 0,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // The subject chip is the way back to the picker — one tap, no hidden menu.
            AssistChip(
                onClick = onChangeSubject,
                label = { Text(subject.name, fontWeight = FontWeight.SemiBold) },
                modifier = Modifier
                    .weight(1f, fill = false)
                    .testTag("chat_subject_chip"),
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onToggleHistory, modifier = Modifier.testTag("chat_history")) {
                Icon(
                    Icons.Outlined.History,
                    contentDescription = stringResource(R.string.chat_history_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // "New chat": same subject, empty thread. Disabled mid-turn so a landing answer
            // cannot resurrect rows the student just left behind.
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
                subjectName = subject.name,
                suggestions = listOf(
                    stringResource(R.string.chat_suggested_1),
                    stringResource(R.string.chat_suggested_2),
                    stringResource(R.string.chat_suggested_3),
                ),
                onSuggestion = onDraftChange,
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
                    MessageBubble(
                        message = message,
                        onRetry = onRetryMessage,
                        onRevealTick = { streamTick++ },
                    )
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
            onValueChange = onDraftChange,
            onSend = { onSend(input) },
            enabled = !busy,
            modifier = Modifier.padding(vertical = 10.dp),
        )
    }
}

@Composable
private fun EmptyChat(
    modifier: Modifier = Modifier,
    subjectName: String,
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
            text = stringResource(R.string.chat_empty_title, subjectName),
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
                    .floatIn(index = index)
                    .padding(vertical = 4.dp)
                    .enterAnimation(3 + index),
            )
        }
    }
}

/** History sheet: every thread, newest first, with its subject and size. */
@Composable
private fun HistorySheet(
    chats: List<TutorViewModel.ChatSummary>,
    activeId: String,
    onOpenChat: (String) -> Unit,
    onDeleteChat: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.chat_history_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.chat_history_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        if (chats.isEmpty()) {
            Text(
                text = stringResource(R.string.chat_history_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        } else {
            chats.forEachIndexed { index, chat ->
                if (index > 0) HorizontalDivider()
                ChatHistoryRow(
                    chat = chat,
                    active = chat.id == activeId,
                    onOpen = { onOpenChat(chat.id) },
                    onDelete = { onDeleteChat(chat.id) },
                )
            }
        }
    }
}

@Composable
private fun ChatHistoryRow(
    chat: TutorViewModel.ChatSummary,
    active: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = chat.subject.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(
                    R.string.chat_history_meta,
                    chat.messageCount,
                    formatDay(chat.lastAtMillis),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Outlined.DeleteOutline,
                contentDescription = stringResource(R.string.chat_history_delete),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun formatDay(epochMillis: Long): String =
    DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
        .format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))

@Composable
private fun MessageBubble(
    message: TutorViewModel.Message,
    onRetry: () -> Unit,
    onRevealTick: () -> Unit = {},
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
                // New tutor answers type themselves in — reads as a live stream.
                if (message.isNew) {
                    WordByWordReveal(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        onRevealTick = onRevealTick,
                    )
                } else {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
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
    TypingIndicator()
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
                .pressable(enabled = value.isNotBlank() && enabled) { onSend() }
                .clip(RoundedCornerShape(18.dp))
                .let { m ->
                    if (value.isNotBlank() && enabled) {
                        m.background(MaterialTheme.colorScheme.primary)
                    } else {
                        m.background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    }
                }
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
