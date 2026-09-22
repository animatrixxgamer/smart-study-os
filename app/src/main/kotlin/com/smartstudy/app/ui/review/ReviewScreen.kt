package com.smartstudy.app.ui.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.R
import com.smartstudy.app.SmartStudyTheme
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.model.FlashcardId
import com.smartstudy.core.model.Rating
import com.smartstudy.core.model.SchedulingConfig
import com.smartstudy.core.model.SchedulingState
import com.smartstudy.core.model.SupportLevel
import com.smartstudy.core.model.UserId
import com.smartstudy.core.srs.FlashcardScheduler
import com.smartstudy.core.srs.ScheduleResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

/**
 * Review screen — the payoff of the SM-2 work.
 *
 * What this file demonstrates for the rest of the app:
 *  1. **State is a sealed interface, not a bag of booleans.** Loading / Empty / Card / Failed are
 *     mutually exclusive, so the UI cannot render a spinner over a card or an empty state with an
 *     error simultaneously.
 *  2. **The interval preview is computed by the same pure scheduler that will be applied**
 *     ([FlashcardScheduler.previewIntervals]), so the button label can never lie.
 *  3. **Grounding is visible.** [SupportLevel] drives a badge with a content description, so a
 *     student (and a screen reader) always knows whether the card is backed by their material.
 *  4. **Failures are recoverable.** A failed grade shows an inline retry instead of dropping the
 *     card, and reviews are queued offline rather than lost.
 */
sealed interface ReviewUiState {
    data object Loading : ReviewUiState

    data class Empty(val nextDueAt: Instant) : ReviewUiState

    data class Reviewing(
        val card: ReviewCardUi,
        val index: Int,
        val total: Int,
        val showingAnswer: Boolean,
    ) : ReviewUiState

    data class Failed(val messageRes: Int, val retryable: Boolean) : ReviewUiState
}

data class ReviewCardUi(
    val flashcardId: FlashcardId,
    val front: String,
    val back: String,
    val support: SupportLevel,
    val subjectId: String,
    val subjectName: String,
    /** The live SM-2 state: what the interval preview promises is applied on rate(). */
    val scheduling: SchedulingState,
    /** True while the card sits in the Mistake Vault (served first, gates new content). */
    val inMistakeVault: Boolean,
    /** Pre-computed labels per rating, e.g. GOOD -> "6 d". */
    val intervalLabels: Map<Rating, String>,
)

/** Minimal port; implemented over Room + sync queue in `:core:data`. */
interface ReviewRepository {
    suspend fun nextCard(subjectId: String?): Outcome<ReviewCardUi?>
    suspend fun applyRating(flashcardId: FlashcardId, result: ScheduleResult, durationMs: Long): Outcome<Unit>
    suspend fun nextDueAt(): Instant?
}

@HiltViewModel
class ReviewViewModel @Inject constructor(
    private val repository: ReviewRepository,
    private val scheduler: FlashcardScheduler,
    private val timeProvider: TimeProvider,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {

    private val _state = MutableStateFlow<ReviewUiState>(ReviewUiState.Loading)
    val state: StateFlow<ReviewUiState> = _state.asStateFlow()

    private var cardStartedAt: Instant = timeProvider.now()

    /**
     * Premium gets load-spreading fuzz and a longer maximum interval; the free tier runs canonical
     * SM-2 with fully predictable intervals. The tier comes from an entitlement check the caller
     * performs once per session — not from this screen, which must not re-ask on every card.
     */
    private fun config(advanced: Boolean): SchedulingConfig =
        if (advanced) SchedulingConfig.ADVANCED else SchedulingConfig.BASIC

    fun load(subjectId: String? = null, advanced: Boolean = false) {
        viewModelScope.launch {
            _state.value = ReviewUiState.Loading
            when (val result = repository.nextCard(subjectId)) {
                is Outcome.Failure -> _state.value = ReviewUiState.Failed(
                    messageRes = result.error.toMessageRes(),
                    retryable = result.error.isRetryable,
                )

                is Outcome.Success -> {
                    val card = result.value
                    if (card == null) {
                        _state.value = ReviewUiState.Empty(
                            nextDueAt = repository.nextDueAt() ?: timeProvider.now(),
                        )
                    } else {
                        cardStartedAt = timeProvider.now()
                        // Preview with the REAL scheduler and the card's REAL state, so the
                        // button labels and the applied intervals can never disagree. Computed
                        // through the FlashcardScheduler port (same pure function the object
                        // exposes as previewIntervals).
                        val previews = Rating.entries.associateWith { rating ->
                            scheduler.review(card.scheduling, rating, cardStartedAt, config(advanced))
                        }
                        _state.value = ReviewUiState.Reviewing(
                            card.copy(intervalLabels = previews.mapValues { (_, r) -> formatInterval(r) }),
                            index = 0,
                            total = 1,
                            showingAnswer = false,
                        )
                    }
                }
            }
        }
    }

    fun revealAnswer() {
        val current = _state.value
        if (current is ReviewUiState.Reviewing) {
            _state.value = current.copy(showingAnswer = true)
        }
    }

    fun rate(rating: Rating, advanced: Boolean = false) {
        val current = _state.value as? ReviewUiState.Reviewing ?: return
        val now = timeProvider.now()
        // Same state object the preview used: the applied interval equals the shown one.
        val result = scheduler.review(current.card.scheduling, rating, now, config(advanced))
        viewModelScope.launch {
            when (val applied = repository.applyRating(current.card.flashcardId, result, durationMsSince(now))) {
                is Outcome.Success -> load(advanced = advanced)
                is Outcome.Failure -> _state.value = ReviewUiState.Failed(
                    messageRes = applied.error.toMessageRes(),
                    retryable = applied.error.isRetryable,
                )
            }
        }
    }

    /** Review duration feeds difficulty analytics only — never used to grade or shame. */
    private fun durationMsSince(now: Instant): Long =
        (now.toEpochMilli() - cardStartedAt.toEpochMilli()).coerceAtLeast(0)

    /** "10 min" for learning steps, "6 d" once intervals are day-scale. */
    private fun formatInterval(result: ScheduleResult): String {
        val minutes = java.time.temporal.ChronoUnit.MINUTES.between(timeProvider.now(), result.next.dueAt)
        return if (minutes < 60) "${minutes.coerceAtLeast(1)} min" else "${result.next.intervalDays.coerceAtLeast(1)} d"
    }

    private fun com.smartstudy.core.common.AppError.toMessageRes(): Int = when (key) {
        com.smartstudy.core.common.ErrorKey.NETWORK_UNAVAILABLE,
        com.smartstudy.core.common.ErrorKey.NETWORK_TIMEOUT,
        -> R.string.error_network_title

        com.smartstudy.core.common.ErrorKey.QUOTA_EXCEEDED -> R.string.error_quota_title
        com.smartstudy.core.common.ErrorKey.AI_UNGROUNDED_OUTPUT -> R.string.error_ungrounded_title
        com.smartstudy.core.common.ErrorKey.UNAUTHENTICATED -> R.string.error_auth_expired
        else -> R.string.error_provider_title
    }
}

@Composable
fun ReviewRoute(viewModel: ReviewViewModel = hiltViewModel()) {
    // Lifecycle-aware collection: stops collecting when the screen is not visible, so an
    // in-flight review stream does not keep the ViewModel busy in the background.
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.load() }

    ReviewScreen(
        state = state,
        onReveal = viewModel::revealAnswer,
        onRate = { rating -> viewModel.rate(rating) },
        onReviewAhead = { viewModel.load() },
    )
}

@Composable
fun ReviewScreen(
    state: ReviewUiState,
    onReveal: () -> Unit,
    onRate: (Rating) -> Unit,
    onReviewAhead: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (state) {
            ReviewUiState.Loading -> {
                CircularProgressIndicator()
                Text(stringResource(R.string.review_loading))
            }

            is ReviewUiState.Empty -> {
                Text(
                    stringResource(R.string.review_empty_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    stringResource(R.string.review_empty_body, state.nextDueAt.toString()),
                    style = MaterialTheme.typography.bodyLarge,
                )
                OutlinedButton(onClick = onReviewAhead) {
                    Text(stringResource(R.string.review_review_ahead))
                }
            }

            is ReviewUiState.Reviewing -> {
                LinearProgressIndicator(
                    progress = { state.index.toFloat() / state.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.review_progress, state.index + 1, state.total))

                Text(
                    text = state.card.front,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.testTag("review_front").semantics { heading() },
                )

                if (!state.showingAnswer) {
                    Button(onClick = onReveal, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.review_show_answer))
                    }
                } else {
                    Text(
                        text = state.card.back,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.testTag("review_back"),
                    )
                    GroundingBadge(state.card.support)
                    RatingButtons(labels = state.card.intervalLabels, onRate = onRate)
                }
            }

            is ReviewUiState.Failed -> {
                Text(stringResource(state.messageRes), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.error_network_body))
                if (state.retryable) {
                    Button(onClick = onReviewAhead) { Text(stringResource(R.string.error_retry)) }
                }
            }
        }
    }
}

/**
 * Makes grounding visible. A screen reader gets the same information a sighted student sees from
 * the icon, which is the accessibility requirement most often missed on "AI answer" UIs.
 */
@Composable
private fun GroundingBadge(support: SupportLevel) {
    val (labelRes, descriptionRes) = when (support) {
        SupportLevel.VERIFIED_QUOTE -> R.string.support_verified_quote to R.string.cd_citation_verified
        SupportLevel.SUPPORTED_PARAPHRASE -> R.string.support_supported to R.string.cd_citation_verified
        SupportLevel.PARTIAL -> R.string.support_partial to R.string.cd_citation_unsupported
        SupportLevel.UNSUPPORTED -> R.string.support_unsupported to R.string.cd_citation_unsupported
    }
    val verified = support == SupportLevel.VERIFIED_QUOTE || support == SupportLevel.SUPPORTED_PARAPHRASE

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(
            imageVector = if (verified) Icons.Outlined.CheckCircle else Icons.Outlined.ReportProblem,
            contentDescription = stringResource(descriptionRes),
            modifier = Modifier.size(20.dp),
        )
        Text(stringResource(labelRes), style = MaterialTheme.typography.labelMedium)
        TextButton(onClick = { /* open source sheet */ }) {
            Text(stringResource(R.string.source_button))
        }
    }
}

/**
 * Four-button grading with interval previews.
 *
 * Layout notes that matter for real students:
 *  - buttons are a `Row` of equal width so muscle memory works one-handed on a phone,
 *  - each button's label is the *outcome* ("6 d"), which is the single most requested feature in
 *    spaced-repetition apps,
 *  - "Again" is visually distinct but not red-alarm; failing a card is normal.
 */
@Composable
private fun RatingButtons(labels: Map<Rating, String>, onRate: (Rating) -> Unit) {
    var lastRated by remember { mutableStateOf<Rating?>(null) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Rating.entries.forEach { rating ->
            val label = when (rating) {
                Rating.AGAIN -> stringResource(R.string.review_button_again)
                Rating.HARD -> stringResource(R.string.review_button_hard)
                Rating.GOOD -> stringResource(R.string.review_button_good)
                Rating.EASY -> stringResource(R.string.review_button_easy)
            }
            Button(
                onClick = { lastRated = rating; onRate(rating) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("rate_${rating.name.lowercase()}")
                    .semantics {
                        contentDescription = "$label, ${labels[rating] ?: ""}"
                    },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    labels[rating]?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
    lastRated?.let { /* analytics: review_rated, rating + interval only, never card content */ }
}

@Preview(showBackground = true)
@Composable
private fun ReviewPreview() {
    SmartStudyTheme {
        ReviewScreen(
            state = ReviewUiState.Reviewing(
                card = ReviewCardUi(
                    flashcardId = FlashcardId("c1"),
                    front = "What does photosynthesis convert light energy into?",
                    back = "Chemical energy stored in glucose.",
                    support = SupportLevel.VERIFIED_QUOTE,
                    subjectId = "bio",
                    subjectName = "Biology",
                    scheduling = SchedulingState(
                        flashcardId = FlashcardId("c1"),
                        dueAt = Instant.EPOCH,
                        updatedAt = Instant.EPOCH,
                    ),
                    inMistakeVault = false,
                    intervalLabels = mapOf(
                        Rating.AGAIN to "10 min",
                        Rating.HARD to "17 d",
                        Rating.GOOD to "15 d",
                        Rating.EASY to "20 d",
                    ),
                ),
                index = 0,
                total = 12,
                showingAnswer = true,
            ),
            onReveal = {},
            onRate = {},
            onReviewAhead = {},
        )
    }
}
