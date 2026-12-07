package com.smartstudy.app.ui.review

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.smartstudy.app.data.study.StudyMode
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import com.smartstudy.app.ui.animation.confettiBurst
import com.smartstudy.app.ui.animation.xpFloatUp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Help
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.South
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.stateIn
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SemanticTheme
import com.smartstudy.app.ui.theme.ShimmerBox
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.app.ui.theme.enterAnimation
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.model.FlashcardId
import com.smartstudy.app.ui.animation.bounceClick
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
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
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
    private val progressStore: com.smartstudy.app.data.progress.ProgressStore,
    private val shareRenderer: com.smartstudy.app.ui.share.FlashcardShareRenderer,
    private val entitlementRepository: com.smartstudy.core.entitlement.EntitlementRepository,
    private val studyModeStore: com.smartstudy.app.data.study.StudyModeStore,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {

    private val _state = MutableStateFlow<ReviewUiState>(ReviewUiState.Loading)
    val state: StateFlow<ReviewUiState> = _state.asStateFlow()

    /**
     * Quiz / Reading / Exam / CBT. The scheduler is identical in all four — only the way each
     * card is presented changes, so switching mode never changes what is due tomorrow.
     */
    val mode: StateFlow<com.smartstudy.app.data.study.StudyMode> = studyModeStore.mode
        .stateIn(
            scope = viewModelScope,
            started = kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000),
            initialValue = com.smartstudy.app.data.study.StudyMode.QUIZ,
        )

    fun setMode(newMode: com.smartstudy.app.data.study.StudyMode) {
        viewModelScope.launch { studyModeStore.setMode(newMode) }
    }

    private var cardStartedAt: Instant = timeProvider.now()

    /**
     * The subject the session was opened for (Practice hub), or null for the whole library.
     * Kept so rating a card and tapping "Review ahead" reload within the same subject instead
     * of silently widening a Physics session to every subject after the first card.
     */
    private var subjectFilter: String? = null

    /**
     * Premium gets load-spreading fuzz and a longer maximum interval; the free tier runs canonical
     * SM-2 with fully predictable intervals. The tier comes from an entitlement check the caller
     * performs once per session — not from this screen, which must not re-ask on every card.
     */
    private fun config(advanced: Boolean): SchedulingConfig =
        if (advanced) SchedulingConfig.ADVANCED else SchedulingConfig.BASIC

    fun load(subjectId: String? = null, advanced: Boolean = false) {
        subjectFilter = subjectId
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

    private val _levelUp = MutableStateFlow<com.smartstudy.core.progress.ProgressEngine.State?>(null)
    /** Non-null exactly once per level crossing; the screen celebrates and acknowledges. */
    val levelUp: StateFlow<com.smartstudy.core.progress.ProgressEngine.State?> = _levelUp.asStateFlow()

    /** XP granted by the most recent successful rating; 0 once the float-up has played. */
    private val _lastXpGain = MutableStateFlow(0)
    val lastXpGain: StateFlow<Int> = _lastXpGain.asStateFlow()

    fun acknowledgeXpFloat() {
        _lastXpGain.value = 0
    }

    fun acknowledgeLevelUp() {
        _levelUp.value = null
    }

    /** Rating-weighted XP (see [ProgressEngine.XpRewards]); Again still earns — effort is rewarded. */
    private fun xpFor(rating: Rating): Int = when (rating) {
        Rating.AGAIN -> com.smartstudy.core.progress.ProgressEngine.XpRewards.AGAIN
        Rating.HARD -> com.smartstudy.core.progress.ProgressEngine.XpRewards.HARD
        Rating.GOOD -> com.smartstudy.core.progress.ProgressEngine.XpRewards.GOOD
        Rating.EASY -> com.smartstudy.core.progress.ProgressEngine.XpRewards.EASY
    }

    /** The rendered share image, consumed by the route which starts the system chooser. */
    private val _shareIntent = MutableStateFlow<android.content.Intent?>(null)
    val shareIntent: StateFlow<android.content.Intent?> = _shareIntent.asStateFlow()

    /** True once an export was tapped without Premium; the route opens the paywall and clears it. */
    private val _paywallRequest = MutableStateFlow(false)
    val paywallRequest: StateFlow<Boolean> = _paywallRequest.asStateFlow()

    fun acknowledgePaywall() {
        _paywallRequest.value = false
    }

    /**
     * Card export is Premium ([com.smartstudy.core.model.PremiumFeature.FLASHCARD_EXPORT]). The
     * gate is checked before rendering, so a free student gets a paywall that names the feature
     * instead of a chooser that silently does nothing for them.
     */
    fun shareCard() {
        val current = _state.value as? ReviewUiState.Reviewing ?: return
        viewModelScope.launch {
            if (!hasAccess(com.smartstudy.core.model.PremiumFeature.FLASHCARD_EXPORT)) {
                _paywallRequest.value = true
                return@launch
            }
            _shareIntent.value = shareRenderer.shareIntent(
                context = appContext,
                subject = current.card.subjectName,
                front = current.card.front,
                back = current.card.back,
            )
        }
    }

    fun acknowledgeShare() {
        _shareIntent.value = null
    }

    /** Advisory only; the backend re-checks entitlement before it serves premium data. */
    private suspend fun hasAccess(feature: com.smartstudy.core.model.PremiumFeature): Boolean {
        val cache = entitlementRepository.localCache()
        val resolved = com.smartstudy.core.entitlement.EntitlementResolver.resolve(cache, timeProvider.now())
        return com.smartstudy.core.entitlement.EntitlementResolver
            .decideWithPending(resolved, feature, cache.pendingTokens) is
            com.smartstudy.core.entitlement.AccessDecision.Allowed
    }

    fun rate(rating: Rating, advanced: Boolean = false) {
        val current = _state.value as? ReviewUiState.Reviewing ?: return
        val now = timeProvider.now()
        // Same state object the preview used: the applied interval equals the shown one.
        val result = scheduler.review(current.card.scheduling, rating, now, config(advanced))
        viewModelScope.launch {
            when (val applied = repository.applyRating(current.card.flashcardId, result, durationMsSince(now))) {
                is Outcome.Success -> {
                    val (before, after) = progressStore.addXp(xpFor(rating))
                    if (after.level > before.level) _levelUp.value = after
                    _lastXpGain.value = xpFor(rating)
                    load(subjectId = subjectFilter, advanced = advanced)
                }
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
fun ReviewRoute(
    onUpgrade: () -> Unit = {},
    /** Set when the session was started from the Practice hub; null reviews everything due. */
    subjectId: String? = null,
    viewModel: ReviewViewModel = hiltViewModel(),
) {
    // Lifecycle-aware collection: stops collecting when the screen is not visible, so an
    // in-flight review stream does not keep the ViewModel busy in the background.
    val state by viewModel.state.collectAsStateWithLifecycle()
    val mode by viewModel.mode.collectAsStateWithLifecycle()
    LaunchedEffect(subjectId) { viewModel.load(subjectId = subjectId) }

    // A gated export emits once; opening the paywall consumes it so returning does not loop.
    val paywallRequest by viewModel.paywallRequest.collectAsStateWithLifecycle()
    LaunchedEffect(paywallRequest) {
        if (paywallRequest) {
            viewModel.acknowledgePaywall()
            onUpgrade()
        }
    }

    // Micro-reward: a "+N XP" label floats up after each successful grade. Version-keyed so
    // back-to-back ratings each play their own float, even with the same XP value.
    var xpFloatVersion by remember { mutableIntStateOf(0) }
    val xpAmount by viewModel.lastXpGain.collectAsStateWithLifecycle()

    Box(modifier = Modifier.fillMaxSize()) {
        ReviewScreen(
            state = state,
            mode = mode,
            onModeChange = viewModel::setMode,
            onReveal = viewModel::revealAnswer,
            onRate = { rating ->
                xpFloatVersion++
                viewModel.rate(rating)
            },
            onReviewAhead = { viewModel.load(subjectId = subjectId) },
            onShare = viewModel::shareCard,
        )

        if (xpFloatVersion > 0 && xpAmount > 0) {
            Box(modifier = Modifier.align(Alignment.Center)) {
                xpFloatUp(amount = xpAmount) { viewModel.acknowledgeXpFloat() }
            }
        }

        val levelUpState by viewModel.levelUp.collectAsStateWithLifecycle()
        levelUpState?.let { achieved ->
            // Keyed on the level, so each level-up replays the burst.
            confettiBurst(seed = achieved.level)
            com.smartstudy.app.ui.theme.LevelUpOverlay(
                newLevel = achieved.level,
                onDismiss = viewModel::acknowledgeLevelUp,
            )
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val shareIntent by viewModel.shareIntent.collectAsStateWithLifecycle()
    LaunchedEffect(shareIntent) {
        shareIntent?.let { intent ->
            context.startActivity(
                android.content.Intent.createChooser(intent, context.getString(R.string.share_card)),
            )
            viewModel.acknowledgeShare()
        }
    }

}

@Composable
fun ReviewScreen(
    state: ReviewUiState,
    onReveal: () -> Unit,
    onRate: (Rating) -> Unit,
    onReviewAhead: () -> Unit,
    onShare: () -> Unit = {},
    mode: com.smartstudy.app.data.study.StudyMode = com.smartstudy.app.data.study.StudyMode.QUIZ,
    onModeChange: (com.smartstudy.app.data.study.StudyMode) -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ModeSelector(mode = mode, onModeChange = onModeChange)

        when (state) {
            ReviewUiState.Loading -> {
                Spacer(Modifier.height(16.dp))
                ShimmerBox(Modifier.fillMaxWidth().height(280.dp))
                ShimmerBox(Modifier.fillMaxWidth().height(72.dp))
            }

            is ReviewUiState.Empty -> EmptyReview(state, onReviewAhead)

            is ReviewUiState.Reviewing -> ReviewingCard(
                state = state,
                mode = mode,
                onReveal = onReveal,
                onRate = onRate,
                onShare = onShare,
            )

            is ReviewUiState.Failed -> FailedReview(state, onReviewAhead)
        }
    }
}

@Composable
private fun EmptyReview(state: ReviewUiState.Empty, onReviewAhead: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Event,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(40.dp)
                    .enterAnimation(0),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.review_empty_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .enterAnimation(1)
                .semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = humanizedNextDue(state.nextDueAt),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.enterAnimation(2),
        )
        Spacer(Modifier.height(24.dp))
        GradientButton(
            text = stringResource(R.string.review_review_ahead),
            icon = Icons.Outlined.Bolt,
            onClick = onReviewAhead,
            modifier = Modifier.enterAnimation(3),
        )
    }
}

/**
 * The raw `2026-09-22T15:12:44.780737Z` students saw is gone: "today at 3:12 PM", "tomorrow at
 * 9:00 AM", or "on Mon, 24 Sept at 9:00 AM" — computed for the device's zone and locale.
 */
@Composable
private fun humanizedNextDue(due: Instant): String {
    val resources = LocalContext.current.resources
    fun text(resId: Int, vararg args: Any) = resources.getString(resId, *args)
    val zone = ZoneId.systemDefault()
    val dueLocal = due.atZone(zone)
    val nowLocal = Instant.now().atZone(zone)
    val time = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()).format(dueLocal)
    val today = nowLocal.toLocalDate()
    val dueDate = dueLocal.toLocalDate()
    return when {
        dueDate == today -> text(R.string.review_empty_next_today, time)
        dueDate == today.plusDays(1) -> text(R.string.review_empty_next_tomorrow, time)
        else -> text(
            R.string.review_empty_next_later,
            time,
            DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault()).format(dueDate),
        )
    }
}

/**
 * The four study modes as one scrollable chip row. Quiz is the default so nothing changes for a
 * student who never touches it; Reading, Exam and CBT are opt-in pacing, not a different app.
 */
@Composable
private fun ModeSelector(
    mode: com.smartstudy.app.data.study.StudyMode,
    onModeChange: (com.smartstudy.app.data.study.StudyMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(
            com.smartstudy.app.data.study.StudyMode.QUIZ,
            com.smartstudy.app.data.study.StudyMode.READING,
        ).forEach { candidate ->
            FilterChip(
                selected = candidate == mode,
                onClick = { onModeChange(candidate) },
                label = {
                    Text(
                        stringResource(
                            when (candidate) {
                                com.smartstudy.app.data.study.StudyMode.QUIZ -> R.string.review_mode_quiz
                                com.smartstudy.app.data.study.StudyMode.READING -> R.string.review_mode_reading
                                com.smartstudy.app.data.study.StudyMode.EXAM -> R.string.review_mode_exam
                                com.smartstudy.app.data.study.StudyMode.CBT -> R.string.review_mode_cbt
                            },
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun ReviewingCard(
    state: ReviewUiState.Reviewing,
    mode: com.smartstudy.app.data.study.StudyMode,
    onReveal: () -> Unit,
    onRate: (Rating) -> Unit,
    onShare: () -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = (state.index + 1).toFloat() / state.total.coerceAtLeast(1),
        animationSpec = tween(300),
        label = "reviewProgress",
    )
    LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp)),
        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.review_progress, state.index + 1, state.total),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onShare, modifier = Modifier.size(34.dp)) {
            Icon(
                Icons.Outlined.Share,
                contentDescription = stringResource(R.string.cd_share_card),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }

    // Exam and CBT are timed per card; the badge auto-marks the card for review when time runs
    // out, which is what an unanswered exam question deserves (it comes back sooner).
    if (mode.isTimed) {
        TimedBadge(
            totalSeconds = mode.secondsPerCard,
            cardKey = state.card.flashcardId.toString(),
            onExpire = { onRate(Rating.AGAIN) },
        )
    }

    if (mode == com.smartstudy.app.data.study.StudyMode.READING) {
        // Reading mode: no testing, no grading decision — read both sides, move on. The card is
        // still rescheduled (Good), because a card you read is a card you have seen.
        QuestionFace(
            label = stringResource(R.string.review_question_label),
            text = state.card.front,
            onReveal = {},
            showReveal = false,
        )
        AnswerFace(
            label = stringResource(R.string.review_answer_label),
            text = state.card.back,
            support = state.card.support,
        )
        GradientButton(
            text = stringResource(R.string.review_reading_next),
            icon = Icons.Outlined.South,
            onClick = { onRate(Rating.GOOD) },
            modifier = Modifier.enterAnimation(2),
        )
    } else {
        FlipCard(
            showingBack = state.showingAnswer,
            front = {
                QuestionFace(
                    label = stringResource(R.string.review_question_label),
                    text = state.card.front,
                    onReveal = onReveal,
                )
            },
            back = {
                AnswerFace(
                    label = stringResource(R.string.review_answer_label),
                    text = state.card.back,
                    support = state.card.support,
                )
            },
        )

        if (state.showingAnswer) {
            RatingButtons(
                labels = if (mode.showsIntervalHints) state.card.intervalLabels else emptyMap(),
                onRate = onRate,
            )
        }
    }
}

/**
 * Countdown for exam/CBT pacing. Keyed on the card so each new card gets a fresh clock, and
 * [onExpire] fires at most once per card even if the student taps at the same moment.
 */
@Composable
private fun TimedBadge(
    totalSeconds: Int,
    cardKey: String,
    onExpire: () -> Unit,
) {
    var remaining by remember(cardKey) { mutableIntStateOf(totalSeconds) }
    var expired by remember(cardKey) { mutableStateOf(false) }
    LaunchedEffect(cardKey) {
        while (remaining > 0) {
            kotlinx.coroutines.delay(1_000)
            remaining -= 1
        }
        if (!expired) {
            expired = true
            onExpire()
        }
    }
    val label = String.format(
        java.util.Locale.getDefault(),
        "%d:%02d",
        remaining / 60,
        remaining % 60,
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (remaining <= 10) MaterialTheme.colorScheme.errorContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Icon(
            Icons.Outlined.Timer,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.review_time_left, label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * A two-phase card flip: the container rotates 0°→180°; the question face is visible below 90°
 * and the answer face above it (counter-rotated so its text is never mirrored). Perspective comes
 * from an enlarged camera distance. Reverting (a new card loads) animates the flip back.
 */
@Composable
private fun FlipCard(
    showingBack: Boolean,
    front: @Composable () -> Unit,
    back: @Composable () -> Unit,
) {
    val rotation by animateFloatAsState(
        targetValue = if (showingBack) 180f else 0f,
        animationSpec = tween(420),
        label = "cardFlip",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { cameraDistance = 12f * density },
    ) {
        if (rotation <= 90f) {
            Box(Modifier.graphicsLayer { rotationY = rotation }) { front() }
        } else {
            Box(Modifier.graphicsLayer { rotationY = rotation - 180f }) { back() }
        }
    }
}

@Composable
private fun QuestionFace(
    label: String,
    text: String,
    onReveal: () -> Unit,
    showReveal: Boolean = true,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(24.dp)
            .testTag("review_front"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        if (showReveal) {
            Spacer(Modifier.height(8.dp))
            GradientButton(
                text = stringResource(R.string.review_show_answer),
                icon = Icons.AutoMirrored.Outlined.Help,
                onClick = onReveal,
            )
        }
    }
}

@Composable
private fun AnswerFace(label: String, text: String, support: SupportLevel) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(24.dp)
            .testTag("review_back"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.Bold,
        )
        Text(text = text, style = MaterialTheme.typography.titleLarge)
        GroundingBadge(support)
    }
}

@Composable
private fun FailedReview(state: ReviewUiState.Failed, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Outlined.CloudOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(44.dp)
                .enterAnimation(0),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(state.messageRes),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.enterAnimation(1),
        )
        Text(
            stringResource(R.string.error_network_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.enterAnimation(2),
        )
        Spacer(Modifier.height(20.dp))
        if (state.retryable) {
            GradientButton(
                text = stringResource(R.string.error_retry),
                icon = Icons.Outlined.Refresh,
                onClick = onRetry,
                modifier = Modifier.enterAnimation(3),
            )
        }
    }
}

/**
 * Makes grounding visible — and now colour-coded: green pill for verified support, amber for
 * partial, red for unsupported. A screen reader gets the same information a sighted student sees
 * from the colour, which is the accessibility requirement most often missed on "AI answer" UIs.
 */
@Composable
private fun GroundingBadge(support: SupportLevel) {
    val semantic = SemanticTheme.colors
    val (labelRes, descriptionRes, tint) = when (support) {
        SupportLevel.VERIFIED_QUOTE ->
            Triple(R.string.support_verified_quote, R.string.cd_citation_verified, semantic.success)
        SupportLevel.SUPPORTED_PARAPHRASE ->
            Triple(R.string.support_supported, R.string.cd_citation_verified, semantic.success)
        SupportLevel.PARTIAL ->
            Triple(R.string.support_partial, R.string.cd_citation_unsupported, MaterialTheme.colorScheme.tertiary)
        SupportLevel.UNSUPPORTED ->
            Triple(R.string.support_unsupported, R.string.cd_citation_unsupported, MaterialTheme.colorScheme.error)
    }
    val verified = support == SupportLevel.VERIFIED_QUOTE || support == SupportLevel.SUPPORTED_PARAPHRASE

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(
            imageVector = if (verified) Icons.Outlined.CheckCircle else Icons.Outlined.ReportProblem,
            contentDescription = stringResource(descriptionRes),
            modifier = Modifier.size(16.dp),
            tint = tint,
        )
        Text(
            stringResource(labelRes),
            style = MaterialTheme.typography.labelMedium,
            color = tint,
            fontWeight = FontWeight.SemiBold,
        )
        TextButton(onClick = { /* open source sheet */ }) {
            Text(stringResource(R.string.source_button), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * Four-button grading with interval previews, colour-mapped by outcome:
 * red = again, orange = hard, blue = good, green = easy. The colour is a second channel —
 * every button still carries its text label, so colour-blind students lose nothing.
 *
 * Layout notes that matter for real students:
 *  - buttons are a `Row` of equal width so muscle memory works one-handed on a phone,
 *  - each button's label is the *outcome* ("6 d"), the single most requested feature in
 *    spaced-repetition apps,
 *  - "Again" is visually distinct but not an alarm; failing a card is normal.
 */
@Composable
private fun RatingButtons(labels: Map<Rating, String>, onRate: (Rating) -> Unit) {
    val semantic = SemanticTheme.colors
    Row(Modifier.fillMaxWidth().enterAnimation(2), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Rating.entries.forEach { rating ->
            val (background, foreground) = when (rating) {
                Rating.AGAIN -> semantic.ratingAgain to semantic.onRatingAgain
                Rating.HARD -> semantic.ratingHard to semantic.onRatingHard
                Rating.GOOD -> semantic.ratingGood to semantic.onRatingGood
                Rating.EASY -> semantic.ratingEasy to semantic.onRatingEasy
            }
            val label = when (rating) {
                Rating.AGAIN -> stringResource(R.string.review_button_again)
                Rating.HARD -> stringResource(R.string.review_button_hard)
                Rating.GOOD -> stringResource(R.string.review_button_good)
                Rating.EASY -> stringResource(R.string.review_button_easy)
            }
            val icon = when (rating) {
                Rating.AGAIN -> Icons.Outlined.Refresh
                Rating.HARD -> Icons.Outlined.South
                Rating.GOOD -> Icons.Outlined.ThumbUp
                Rating.EASY -> Icons.Outlined.Bolt
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .bounceClick { onRate(rating) }
                    .clip(RoundedCornerShape(16.dp))
                    .background(background)
                    .testTag("rate_${rating.name.lowercase()}")
                    .semantics { contentDescription = "$label, ${labels[rating] ?: ""}" }
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(18.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = foreground, fontWeight = FontWeight.SemiBold)
                labels[rating]?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = foreground.copy(alpha = 0.8f))
                }
            }
        }
    }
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
