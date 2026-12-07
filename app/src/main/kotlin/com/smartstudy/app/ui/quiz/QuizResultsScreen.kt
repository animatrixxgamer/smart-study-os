package com.smartstudy.app.ui.quiz

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.smartstudy.app.ui.ads.AdSlot
import com.smartstudy.app.ui.animation.AccuracyRing
import com.smartstudy.app.ui.animation.CelebrationOnce
import com.smartstudy.app.ui.animation.ResultBeats
import com.smartstudy.app.ui.animation.floatIn
import com.smartstudy.app.ui.animation.successCheck
import com.smartstudy.app.ui.theme.SemanticTheme
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.core.ads.AdPlacement
import com.smartstudy.core.model.QuizOption

/**
 * Quiz results.
 *
 * ### Why the ad and the score are ordered this way
 * The score, the per-question breakdown and the retake action come **first**; the ad sits below
 * them. An ad above the fold on a results screen competes with the one piece of feedback the student
 * is actually looking for, and mis-click risk on a results screen is real (Play's "unexpected click"
 * policies are strict about ad proximity to interactive content).
 *
 * ### Why the breakdown lives here
 * Quizzes grade on tap, but exam and CBT runs deliberately reveal nothing while the clock runs —
 * so this screen is the only place those students ever see which option was correct and why. The
 * breakdown therefore marks every question: the correct option in green, the student's wrong pick
 * in red, and unanswered questions (a run that timed out) explicitly labelled.
 *
 * `QUIZ_RESULTS_BANNER` is the only ad placement allowed anywhere near a quiz. `QUIZ_QUESTION` is
 * forbidden by policy and unit-tested as such — an ad between a question and its answer would both
 * hurt learning and invite accidental clicks.
 */
@Composable
fun QuizResultsRoute(
    onRetake: () -> Unit,
    onReviewMissed: () -> Unit,
    viewModel: QuizResultsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val vaultResult by viewModel.vaultResult.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.load() }

    QuizResultsScreen(
        state = state,
        vaultCreatedCards = vaultResult,
        onRetake = onRetake,
        onReviewMissed = onReviewMissed,
        onSendToVault = viewModel::sendMissesToVault,
        onRetry = viewModel::load,
    )
}

/** UI states live in `QuizResultsViewModel.kt` (`QuizResultsState`), next to the state holder. */

@Composable
fun QuizResultsScreen(
    state: QuizResultsState,
    vaultCreatedCards: Int? = null,
    onRetake: () -> Unit = {},
    onReviewMissed: () -> Unit = {},
    onSendToVault: () -> Unit = {},
    onRetry: () -> Unit = {},
) {
    Box(modifier = Modifier.fillMaxSize()) {
        QuizResultsContent(
            state = state,
            vaultCreatedCards = vaultCreatedCards,
            onRetake = onRetake,
            onReviewMissed = onReviewMissed,
            onSendToVault = onSendToVault,
            onRetry = onRetry,
        )
        // A perfect score bursts confetti once per attempt (the attempt id is the seed, so a
        // retake that lands on 100 again replays it). Reduced motion draws nothing.
        val content = state as? QuizResultsState.Content
        if (content != null) {
            val seed = content.attemptId.hashCode()
            CelebrationOnce(
                seed = seed.toLong(),
                eligible = ResultBeats.shouldCelebrate(
                    timedOut = false,
                    failed = false,
                    newBest = false,
                    streakMilestone = false,
                    firstPerfect = content.scorePercent == 100 && content.totalQuestions > 0,
                ),
            ) {
                com.smartstudy.app.ui.animation.confettiBurst(seed = seed)
            }
        }
    }
}

@Composable
private fun QuizResultsContent(
    state: QuizResultsState,
    vaultCreatedCards: Int?,
    onRetake: () -> Unit,
    onReviewMissed: () -> Unit,
    onSendToVault: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            // A full paper's breakdown is longer than a screen, so the whole page scrolls
            // together rather than trapping the answer list in its own scroll area.
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.quiz_results_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        when (state) {
            QuizResultsState.Loading -> CircularProgressIndicator()

            QuizResultsState.Empty -> {
                Text(stringResource(R.string.quiz_results_empty))
                OutlinedButton(onClick = onRetake, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.quiz_results_retake))
                }
            }

            is QuizResultsState.Failed -> {
                Text(stringResource(R.string.error_provider_title))
                if (state.retryable) {
                    Button(onClick = onRetry) { Text(stringResource(R.string.error_retry)) }
                }
            }

            is QuizResultsState.Content -> {
                val perfect = state.scorePercent == 100 && state.totalQuestions > 0
                AccuracyRing(
                    fraction = state.scorePercent / 100f,
                    modifier = Modifier.floatIn(index = 0),
                    size = 160.dp,
                    color = if (perfect) SemanticTheme.colors.success else MaterialTheme.colorScheme.primary,
                ) {
                    Text(
                        text = stringResource(R.string.quiz_results_score, state.scorePercent),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                    )
                }
                if (perfect) {
                    successCheck(visible = true, size = 40.dp)
                }
                // Count correct from the loaded breakdown (not from total - missed): on a timed-out
                // exam run the unanswered questions are never in missedQuestionIds, so subtracting
                // would claim more correct than were actually answered. The breakdown's `correct`
                // already excludes unanswered, so it matches the score.
                val correctCount = if (state.items.isNotEmpty()) {
                    state.items.count { it.correct }
                } else {
                    state.totalQuestions - state.missedQuestionIds.size
                }
                Text(
                    text = stringResource(R.string.review_progress, correctCount, state.totalQuestions),
                    style = MaterialTheme.typography.bodyMedium,
                )

                // Which option was right, and why — the part an exam run never got to see.
                if (state.items.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.quiz_results_breakdown_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .semantics { heading() },
                    )
                    state.items.forEachIndexed { index, item ->
                        ResultQuestionCard(item = item, index = index)
                    }
                }

                if (state.missedQuestionIds.isNotEmpty()) {
                    OutlinedButton(onClick = onReviewMissed, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.quiz_results_review))
                    }
                    // The Mistake Vault ingest: wrong answers become due-now SM-2 cards that
                    // the review queue serves before anything else until answered correctly.
                    if (!state.sentToVault) {
                        Button(onClick = onSendToVault, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.quiz_results_send_to_vault))
                        }
                    } else {
                        Text(
                            text = stringResource(
                                R.string.quiz_results_sent_to_vault,
                                vaultCreatedCards ?: state.missedQuestionIds.size,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                OutlinedButton(onClick = onRetake, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.quiz_results_retake))
                }

                // Below the outcome and the actions, never above them.
                AdSlot(placement = AdPlacement.QUIZ_RESULTS_BANNER)
            }
        }
    }
}

/**
 * One question of the finished paper: the stem, every option with the answer key and the
 * student's pick marked, and the explanation that was withheld during an exam run.
 */
@Composable
private fun ResultQuestionCard(item: QuizResultItem, index: Int) {
    val successColor = SemanticTheme.colors.success
    val statusIcon = when {
        !item.answered -> Icons.Outlined.ErrorOutline
        item.correct -> Icons.Outlined.CheckCircle
        else -> Icons.Outlined.Close
    }
    val statusTint = when {
        !item.answered -> MaterialTheme.colorScheme.onSurfaceVariant
        item.correct -> successColor
        else -> MaterialTheme.colorScheme.error
    }
    val statusLabel = when {
        !item.answered -> R.string.quiz_results_unanswered
        item.correct -> R.string.quiz_correct
        else -> R.string.quiz_incorrect
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .floatIn(index = index + 1),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.quiz_results_question, index + 1),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(statusLabel),
                    style = MaterialTheme.typography.labelLarge,
                    color = statusTint,
                )
            }

            // Blank only for attempts persisted before the stem claim existed; the number above
            // still tells the student which question it was.
            if (item.stem.isNotBlank()) {
                Text(
                    text = item.stem,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
            }

            item.options.forEachIndexed { optionIndex, option ->
                ResultOptionRow(option = option, index = optionIndex, item = item)
            }

            val correctText = item.options
                .firstOrNull { it.id == item.correctOptionId }
                ?.text
            if (!item.correct && correctText != null) {
                Text(
                    text = stringResource(R.string.quiz_correct_answer, correctText),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (item.explanation.isNotBlank()) {
                Text(
                    text = item.explanation,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * One option in the breakdown. The answer key is always green; the student's pick is red when it
 * is wrong. The options are not clickable — nothing here changes the finished attempt.
 */
@Composable
private fun ResultOptionRow(option: QuizOption, index: Int, item: QuizResultItem) {
    val isCorrectOption = option.id == item.correctOptionId
    val isStudentPick = option.id == item.selectedOptionId
    val container = when {
        isCorrectOption -> SemanticTheme.colors.success.copy(alpha = 0.16f)
        isStudentPick -> MaterialTheme.colorScheme.errorContainer
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(container)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = ('A' + index).toString(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(16.dp),
        )
        Text(
            text = option.text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        if (isCorrectOption) {
            Icon(
                Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = SemanticTheme.colors.success,
                modifier = Modifier.size(18.dp),
            )
        } else if (isStudentPick) {
            Icon(
                Icons.Outlined.Close,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun QuizResultsPreview() {
    SmartStudyTheme {
        QuizResultsScreen(
            state = QuizResultsState.Content(
                attemptId = "attempt-1",
                scorePercent = 50,
                totalQuestions = 2,
                missedQuestionIds = listOf("q3"),
                sentToVault = false,
                items = listOf(
                    QuizResultItem(
                        questionId = "q1",
                        stem = "Which organelle generates most of a cell's ATP?",
                        options = listOf(
                            QuizOption("o1", "Mitochondrion"),
                            QuizOption("o2", "Ribosome"),
                            QuizOption("o3", "Golgi apparatus"),
                            QuizOption("o4", "Lysosome"),
                        ),
                        selectedOptionId = "o1",
                        correctOptionId = "o1",
                        explanation = "The mitochondrion generates ATP through oxidative phosphorylation.",
                    ),
                    QuizResultItem(
                        questionId = "q2",
                        stem = "What does an enzyme do to activation energy?",
                        options = listOf(
                            QuizOption("o1", "Raises it"),
                            QuizOption("o2", "Lowers it"),
                            QuizOption("o3", "Leaves it unchanged"),
                            QuizOption("o4", "Removes it entirely"),
                        ),
                        selectedOptionId = null,
                        correctOptionId = "o2",
                        explanation = "",
                    ),
                ),
            ),
            onRetake = {},
            onReviewMissed = {},
        )
    }
}
