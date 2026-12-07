package com.smartstudy.app.ui.quiz

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.app.ui.animation.OptionFeedback
import com.smartstudy.app.ui.animation.SegmentedRunProgress
import com.smartstudy.app.ui.animation.TimerAnnouncements
import com.smartstudy.app.ui.animation.TimerRing
import com.smartstudy.app.ui.animation.animateOptionColors
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SemanticTheme
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.app.ui.theme.enterAnimation
import com.smartstudy.core.model.QuizOption

/**
 * Multiple-choice quiz: one question at a time, grade on tap, explanation after the choice.
 *
 * The answers are real multiple-choice items generated from the subject's own material, not the
 * flashcard self-grading the Review tab uses — which is why this screen exists separately: a
 * self-graded card cannot tell the student they were wrong.
 */
@Composable
fun QuizSessionRoute(
    onBack: () -> Unit,
    onFinished: () -> Unit,
    onOpenSolver: () -> Unit,
    onUpgrade: () -> Unit,
    viewModel: QuizSessionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // The attempt is already complete in the database by the time this fires, so the results
    // screen has a real attempt to read.
    LaunchedEffect(state) {
        if (state is QuizSessionState.Finished) onFinished()
    }

    QuizSessionScreen(
        state = state,
        onBack = onBack,
        onAnswer = viewModel::answer,
        onNext = viewModel::next,
        onFinish = viewModel::finish,
        onRetry = viewModel::restart,
        onToggleFlag = viewModel::toggleFlag,
        onGoTo = viewModel::goTo,
        onAcknowledgeTimeWarning = viewModel::acknowledgeTimeWarning,
        onOpenSolver = onOpenSolver,
        onUpgrade = onUpgrade,
    )
}

@Composable
fun QuizSessionScreen(
    state: QuizSessionState,
    onBack: () -> Unit,
    onAnswer: (String) -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit = {},
    onRetry: () -> Unit,
    onToggleFlag: (String) -> Unit = {},
    onGoTo: (Int) -> Unit = {},
    onAcknowledgeTimeWarning: () -> Unit = {},
    onOpenSolver: () -> Unit,
    onUpgrade: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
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
            Text(
                text = stringResource(R.string.quiz_session_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
        }

        when (state) {
            QuizSessionState.Generating -> GeneratingStep()

            is QuizSessionState.Failed -> FailedStep(
                emptySubject = state.emptySubject,
                onRetry = onRetry,
                onOpenSolver = onOpenSolver,
            )

            is QuizSessionState.QuotaBlocked -> QuotaBlockedStep(
                state = state,
                onUpgrade = onUpgrade,
            )

            is QuizSessionState.Playing -> PlayingStep(
                state = state,
                onAnswer = onAnswer,
                onNext = onNext,
                onFinish = onFinish,
                onToggleFlag = onToggleFlag,
                onGoTo = onGoTo,
                onAcknowledgeTimeWarning = onAcknowledgeTimeWarning,
            )

            // Transient: the route navigates on this state.
            QuizSessionState.Finished -> Spacer(Modifier.height(1.dp))
        }
    }
}

@Composable
private fun GeneratingStep() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
        Text(
            text = stringResource(R.string.quiz_generating),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.quiz_generating_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PlayingStep(
    state: QuizSessionState.Playing,
    onAnswer: (String) -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit,
    onToggleFlag: (String) -> Unit = {},
    onGoTo: (Int) -> Unit = {},
    onAcknowledgeTimeWarning: () -> Unit = {},
) {
    if (state.questions.isEmpty()) {
        // Transient: an expired run being closed has no questions to render.
        Spacer(Modifier.height(1.dp))
        return
    }
    val question = state.current
    if (state.timeWarning != TimeWarning.NONE) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = onAcknowledgeTimeWarning,
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = onAcknowledgeTimeWarning) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            title = {
                Text(
                    stringResource(
                        if (state.timeWarning == TimeWarning.FIVE_MIN) R.string.exam_time_low else R.string.exam_time_almost_up,
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        if (state.timeWarning == TimeWarning.FIVE_MIN) R.string.exam_time_warning_five else R.string.exam_time_warning_one,
                    ),
                )
            },
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        R.string.quiz_question_progress,
                        state.index + 1,
                        state.questions.size,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.paperLabel?.let { paper ->
                    Text(
                        text = paper,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.isExam) {
                // The clock is the point of an exam run, so it is the loudest thing on the row.
                // Warning uses the streak/amber token; critical and expired come from the ring.
                TimerRing(
                    remainingSeconds = state.remainingSeconds,
                    totalSeconds = state.totalSeconds,
                    timedOut = state.timedOut,
                    warningColor = SemanticTheme.colors.streak,
                    announcements = TimerAnnouncements(
                        running = stringResource(R.string.exam_time_remaining),
                        low = stringResource(R.string.exam_time_low),
                        almostUp = stringResource(R.string.exam_time_almost_up),
                        expired = stringResource(R.string.exam_time_up),
                        minutesShort = stringResource(R.string.exam_time_minutes_short),
                    ),
                )
            } else {
                Text(
                    text = "${state.answers.count { it.correct }}/${state.answers.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (state.isExam) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = { onToggleFlag(question.id) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        stringResource(
                            if (question.id in state.flagged) R.string.exam_unflag else R.string.exam_flag,
                        ),
                    )
                }
                TextButton(onClick = onFinish, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.quiz_finish_exam))
                }
            }
        }
        SegmentedRunProgress(
            filled = state.index + 1,
            total = state.questions.size,
            modifier = Modifier.fillMaxWidth(),
        )

        // Question palette: tap a number to jump; colour shows answered/flagged/current.
        if (state.isExam) {
            androidx.compose.foundation.layout.Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                state.questions.forEachIndexed { i, q ->
                    val answered = state.answers.any { it.questionId == q.id }
                    val flagged = q.id in state.flagged
                    val isCurrent = i == state.index
                    androidx.compose.material3.FilterChip(
                        selected = isCurrent,
                        onClick = { onGoTo(i) },
                        label = { Text((i + 1).toString()) },
                        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            containerColor = if (flagged) MaterialTheme.colorScheme.tertiaryContainer
                            else if (answered) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceContainer,
                        ),
                    )
                }
            }
        }

        Text(
            text = question.stem,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .enterAnimation(0)
                .semantics { heading() },
        )

        question.options.forEachIndexed { index, option ->
            OptionCard(
                option = option,
                index = index,
                revealed = state.revealed,
                // In an exam the tap is recorded, not graded: colour would give the answer away.
                showResult = state.revealed && !state.isExam,
                selected = option.id == state.selectedOptionId,
                correct = option.id == question.correctOptionId,
                enabled = !state.revealed,
                onClick = { onAnswer(option.id) },
            )
        }

        // Exam runs show no correctness, no correct option and no explanation until the end.
        if (state.revealed && state.isExam) {
            GradientButton(
                text = stringResource(
                    if (state.isLast) R.string.quiz_finish_exam else R.string.quiz_next_question,
                ),
                onClick = onNext,
                modifier = Modifier.enterAnimation(3),
            )
        }

        if (state.revealed && !state.isExam) {
            val wasCorrect = state.selectedOptionId == question.correctOptionId
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.enterAnimation(1),
            ) {
                Icon(
                    imageVector = if (wasCorrect) Icons.Outlined.CheckCircle else Icons.Outlined.Close,
                    contentDescription = null,
                    tint = if (wasCorrect) SemanticTheme.colors.success else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(if (wasCorrect) R.string.quiz_correct else R.string.quiz_incorrect),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (wasCorrect) SemanticTheme.colors.success else MaterialTheme.colorScheme.error,
                )
            }

            val correctText = question.options
                .firstOrNull { it.id == question.correctOptionId }
                ?.text
            if (!wasCorrect && correctText != null) {
                Text(
                    text = stringResource(R.string.quiz_correct_answer, correctText),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.enterAnimation(1),
                )
            }

            if (question.explanation.isNotBlank()) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .enterAnimation(2),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Text(
                        text = question.explanation,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            GradientButton(
                text = stringResource(
                    if (state.isLast) R.string.quiz_see_results else R.string.quiz_next,
                ),
                onClick = onNext,
                modifier = Modifier.enterAnimation(3),
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

/**
 * One option. After the reveal the correct option is always shown green and the wrong pick red,
 * so a student who guessed right still sees which answer actually held. [showResult] is false
 * during an exam, where only the chosen option is marked.
 */
@Composable
private fun OptionCard(
    option: QuizOption,
    index: Int,
    revealed: Boolean,
    showResult: Boolean,
    selected: Boolean,
    correct: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val feedback = when {
        showResult && correct -> OptionFeedback.Correct
        showResult && selected && !correct -> OptionFeedback.Wrong
        selected -> OptionFeedback.Selected
        else -> OptionFeedback.Idle
    }
    val colors = animateOptionColors(
        feedback = feedback,
        correct = SemanticTheme.colors.success,
        surface = MaterialTheme.colorScheme.surfaceContainer,
    )
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .enterAnimation(1 + index % 3),
        colors = CardDefaults.cardColors(containerColor = colors.container),
        border = BorderStroke(1.dp, colors.border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = ('A' + index).toString(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(18.dp),
            )
            Text(
                text = option.text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            if (showResult && correct) {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = SemanticTheme.colors.success,
                    modifier = Modifier.size(20.dp),
                )
            } else if (showResult && selected) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
            } else if (revealed && selected) {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun FailedStep(
    emptySubject: Boolean,
    onRetry: () -> Unit,
    onOpenSolver: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp),
        )
        Text(
            text = stringResource(
                if (emptySubject) R.string.quiz_no_material_title else R.string.quiz_failed_title,
            ),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(
                if (emptySubject) R.string.quiz_no_material_body else R.string.quiz_failed_body,
            ),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (emptySubject) {
            GradientButton(
                text = stringResource(R.string.quiz_open_solver),
                icon = Icons.Outlined.PhotoCamera,
                onClick = onOpenSolver,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            GradientButton(
                text = stringResource(R.string.quiz_retry),
                onClick = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = onOpenSolver, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.quiz_open_solver))
            }
        }
    }
}

/**
 * Same allowance as the Solver, so the same blocked screen: name the limit, when it resets, and
 * the one action that removes it.
 */
@Composable
private fun QuotaBlockedStep(
    state: QuizSessionState.QuotaBlocked,
    onUpgrade: () -> Unit,
) {
    val resetsAt = remember(state.resetsAtEpochMillis) {
        java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
            .withLocale(java.util.Locale.getDefault())
            .format(
                java.time.Instant.ofEpochMilli(state.resetsAtEpochMillis)
                    .atZone(java.time.ZoneId.systemDefault()),
            )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.error_quota_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.error_quota_body, state.limit, resetsAt),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        GradientButton(
            text = stringResource(R.string.solver_go_premium),
            icon = Icons.Outlined.WorkspacePremium,
            onClick = onUpgrade,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.quiz_quota_body),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun QuizSessionPreview() {
    SmartStudyTheme {
        QuizSessionScreen(
            state = QuizSessionState.Playing(
                questions = listOf(
                    QuizQuestionUi(
                        id = "q1",
                        stem = "Which organelle produces ATP in a eukaryotic cell?",
                        options = listOf(
                            QuizOption("o0", "Ribosome"),
                            QuizOption("o1", "Mitochondrion"),
                            QuizOption("o2", "Golgi apparatus"),
                            QuizOption("o3", "Lysosome"),
                        ),
                        correctOptionId = "o1",
                        explanation = "The mitochondrion generates ATP through oxidative phosphorylation.",
                    ),
                ),
                index = 0,
                selectedOptionId = "o0",
                revealed = true,
            ),
            onBack = {},
            onAnswer = {},
            onNext = {},
            onFinish = {},
            onRetry = {},
            onOpenSolver = {},
            onUpgrade = {},
        )
    }
}
