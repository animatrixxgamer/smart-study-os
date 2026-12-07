package com.smartstudy.app.ui.quiz

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.core.database.QuizHistoryRow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Past quiz runs for one subject: each score, how many were right, and a retake.
 *
 * A retake starts a **new** quiz written from the subject's current material rather than replaying
 * the stored questions — the score that matters is the one on today's material, and the old
 * attempt stays in this list as its own record.
 */
@Composable
fun QuizHistoryRoute(
    onBack: () -> Unit,
    onRetake: (com.smartstudy.app.data.study.StudyMode) -> Unit,
    viewModel: QuizHistoryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    QuizHistoryScreen(
        state = state,
        onBack = onBack,
        onRetake = onRetake,
        onRetry = viewModel::load,
    )
}

@Composable
fun QuizHistoryScreen(
    state: QuizHistoryState,
    onBack: () -> Unit,
    onRetake: (com.smartstudy.app.data.study.StudyMode) -> Unit,
    onRetry: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                )
            }
            Column {
                Text(
                    text = stringResource(R.string.quiz_history_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                val subjectName = (state as? QuizHistoryState.Content)?.subjectName.orEmpty()
                if (subjectName.isNotBlank()) {
                    Text(
                        text = subjectName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        when (state) {
            QuizHistoryState.Loading -> CircularProgressIndicator()

            QuizHistoryState.Empty -> Text(
                text = stringResource(R.string.quiz_history_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            is QuizHistoryState.Content -> {
                if (state.attempts.isEmpty()) {
                    Text(
                        text = stringResource(R.string.quiz_history_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = { onRetake(com.smartstudy.app.data.study.StudyMode.QUIZ) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.quiz_history_start))
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.attempts, key = { it.attemptId }) { attempt ->
                            AttemptCard(attempt = attempt, onRetake = onRetake)
                        }
                        item {
                            // Also available from the list header area: one tap to a fresh
                            // quiz, not only from an individual row.
                            OutlinedButton(
                                onClick = { onRetake(com.smartstudy.app.data.study.StudyMode.QUIZ) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                            ) {
                                Text(stringResource(R.string.quiz_history_start))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttemptCard(attempt: QuizHistoryRow, onRetake: (com.smartstudy.app.data.study.StudyMode) -> Unit) {
    val completedAt = remember(attempt.completedAt) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(Locale.getDefault())
            .format(Instant.ofEpochMilli(attempt.completedAt).atZone(ZoneId.systemDefault()))
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Outlined.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.quiz_history_score, attempt.scorePercent.toInt()),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(
                        R.string.quiz_history_correct,
                        attempt.correctAnswers,
                        attempt.totalQuestions,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = completedAt,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = {
                val mode = com.smartstudy.app.data.study.StudyMode.entries.firstOrNull { it.name == attempt.mode }
                    ?: com.smartstudy.app.data.study.StudyMode.QUIZ
                onRetake(mode)
            }) {
                Text(stringResource(R.string.quiz_history_retake))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun QuizHistoryPreview() {
    SmartStudyTheme {
        QuizHistoryScreen(
            state = QuizHistoryState.Content(
                subjectName = "Biology",
                attempts = listOf(
                    QuizHistoryRow(
                        attemptId = "a1",
                        quizId = "q1",
                        scorePercent = 78.0,
                        totalQuestions = 9,
                        correctAnswers = 7,
                        completedAt = 1_733_000_000_000L,
                    ),
                    QuizHistoryRow(
                        attemptId = "a2",
                        quizId = "q2",
                        scorePercent = 50.0,
                        totalQuestions = 8,
                        correctAnswers = 4,
                        completedAt = 1_732_000_000_000L,
                    ),
                ),
            ),
            onBack = {},
            onRetake = {},
        )
    }
}
