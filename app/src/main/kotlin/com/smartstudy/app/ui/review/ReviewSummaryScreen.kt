package com.smartstudy.app.ui.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.app.ui.ads.AdSlot
import com.smartstudy.core.ads.AdPlacement

/**
 * Session summary shown after a review session ends.
 *
 * ### This is the one ad placement that is *earned*
 * The student has just finished reviewing. They are between tasks, nothing is interrupted, and the
 * placement is `REVIEW_SUMMARY_BANNER` — never `REVIEW_CARD`, which the policy forbids and a test
 * pins. The distinction matters: an ad between two flashcards breaks the loop that the entire
 * spaced-repetition engine exists to create.
 *
 * ### The numbers shown are the ones that motivate a second session
 * Cards reviewed, accuracy, cards mastered this session, and the new streak. `Again` counts are
 * shown without judgement: failing cards is how the schedule learns.
 */
sealed interface ReviewSummaryState {
    data class Content(
        val cardsReviewed: Int,
        val correctRecalls: Int,
        val masteredThisSession: Int,
        val streakDays: Int,
    ) : ReviewSummaryState

    data class Failed(val retryable: Boolean) : ReviewSummaryState
}

@Composable
fun ReviewSummaryRoute(onStudyMore: () -> Unit) {
    ReviewSummaryScreen(
        state = ReviewSummaryState.Content(
            cardsReviewed = 0,
            correctRecalls = 0,
            masteredThisSession = 0,
            streakDays = 0,
        ),
        onStudyMore = onStudyMore,
    )
}

@Composable
fun ReviewSummaryScreen(
    state: ReviewSummaryState,
    onStudyMore: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.review_summary_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        when (state) {
            is ReviewSummaryState.Failed -> Text(stringResource(R.string.error_provider_title))

            is ReviewSummaryState.Content -> {
                Text(stringResource(R.string.review_summary_count, state.cardsReviewed))
                Text(stringResource(R.string.dashboard_streak, state.streakDays))
                if (state.masteredThisSession > 0) {
                    Text(
                        stringResource(R.string.review_summary_mastered, state.masteredThisSession),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                Button(onClick = onStudyMore, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.review_summary_again))
                }

                // The session is over: this is the only place in the review flow where an ad is
                // allowed, and it stays below the outcome.
                AdSlot(placement = AdPlacement.REVIEW_SUMMARY_BANNER)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ReviewSummaryPreview() {
    SmartStudyTheme {
        ReviewSummaryScreen(
            state = ReviewSummaryState.Content(
                cardsReviewed = 24,
                correctRecalls = 19,
                masteredThisSession = 3,
                streakDays = 7,
            ),
            onStudyMore = {},
        )
    }
}
