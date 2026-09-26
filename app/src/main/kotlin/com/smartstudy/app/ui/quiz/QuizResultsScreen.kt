package com.smartstudy.app.ui.quiz

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import com.smartstudy.app.ui.animation.floatIn
import com.smartstudy.app.ui.animation.successCheck
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.app.ui.ads.AdSlot
import com.smartstudy.core.ads.AdPlacement

/**
 * Quiz results.
 *
 * ### Why the ad and the score are ordered this way
 * The score, the missed-question breakdown and the retake action come **first**; the ad sits below
 * them. An ad above the fold on a results screen competes with the one piece of feedback the student
 * is actually looking for, and mis-click risk on a results screen is real (Play's "unexpected click"
 * policies are strict about ad proximity to interactive content).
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
        // A perfect score bursts confetti over the results (keyed on the score so a
        // retake that lands on 100 again replays it).
        val celebrateSeed = (state as? QuizResultsState.Content)
            ?.takeIf { it.scorePercent == 100 && it.totalQuestions > 0 }
            ?.let { it.scorePercent + it.totalQuestions }
        if (celebrateSeed != null) {
            com.smartstudy.app.ui.animation.confettiBurst(seed = celebrateSeed)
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
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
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
                Text(
                    text = stringResource(R.string.quiz_results_score, state.scorePercent),
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.floatIn(index = 0),
                )
                if (state.scorePercent == 100 && state.totalQuestions > 0) {
                    successCheck(visible = true, size = 40.dp)
                }
                Text(
                    text = stringResource(R.string.review_progress, state.totalQuestions - state.missedQuestionIds.size, state.totalQuestions),
                    style = MaterialTheme.typography.bodyMedium,
                )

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

@Preview(showBackground = true)
@Composable
private fun QuizResultsPreview() {
    SmartStudyTheme {
        QuizResultsScreen(
            state = QuizResultsState.Content(
                attemptId = "attempt-1",
                scorePercent = 80,
                totalQuestions = 5,
                missedQuestionIds = listOf("q3"),
                sentToVault = false,
            ),
            onRetake = {},
            onReviewMissed = {},
        )
    }
}
