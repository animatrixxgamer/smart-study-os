package com.smartstudy.app.ui.solver

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.onboarding.OnboardingStore
import com.smartstudy.core.ai.AiClient
import com.smartstudy.core.ai.Chunker
import com.smartstudy.core.ai.ExtractedDocument
import com.smartstudy.core.ai.ExtractedPage
import com.smartstudy.core.ai.FlashcardGenerationPipeline
import com.smartstudy.core.ai.ProblemImage
import com.smartstudy.core.ai.SolveRequest
import com.smartstudy.core.ai.SolvedProblem
import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.common.onFailure
import com.smartstudy.core.common.onSuccess
import com.smartstudy.core.entitlement.EntitlementRepository
import com.smartstudy.core.entitlement.QuotaDecision
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.entitlement.ScanQuotaPolicy
import com.smartstudy.core.model.DeckId
import com.smartstudy.core.model.Flashcard
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.RequestIds
import com.smartstudy.core.model.ScanQuotaState
import com.smartstudy.core.model.SubjectId
import com.smartstudy.core.model.UserId
import com.smartstudy.core.network.ServerPurchaseVerifier
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Solver state machine.
 *
 * The photo goes to the model as an image — there is no OCR step and no "detected text" screen.
 * That is a product decision, not an implementation shortcut: the questions this feature exists for
 * (word problems, multiple-choice items, diagrams, charts, chemical equations, a whole worksheet)
 * are unanswerable from extracted characters alone, which is exactly the ceiling of Google-Lens-style
 * scan tools.
 *
 * Order of operations:
 *  1. **Reserve** locally (`ScanQuotaPolicy.reserve`) — a denial never reaches the network.
 *  2. **Consume** server-side (`POST /v1/usage/scan`), the same allowance every generation shares.
 *  3. **Solve** through [AiClient] — photo, typed question, or both.
 *  4. **Roll back** the local reservation when nothing usable came back, so a provider outage never
 *     costs the student a solve.
 */
@HiltViewModel
class SolverViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val aiClient: AiClient,
    private val flashcardsPipeline: FlashcardGenerationPipeline,
    private val practiseContent: com.smartstudy.app.data.repo.PractiseContentRepository,
    private val server: ServerPurchaseVerifier,
    private val entitlementRepository: EntitlementRepository,
    private val timeProvider: TimeProvider,
    private val onboardingStore: OnboardingStore,
    private val zone: ZoneId,
) : ViewModel() {

    /** Local identity until sign-in lands; quota is enforced per server account either way. */
    private val userId = UserId("local-user")

    /**
     * General by default: a pasted past-question paper is not always "a subject", and blocking
     * a solve until one is picked would be a worse trade than a useful default. The picker in
     * the input step changes it, and the choice travels with the request (and the flashcards).
     */
    private var subject: com.smartstudy.app.data.subject.StudySubject =
        com.smartstudy.app.data.subject.Subjects.GENERAL

    private val subjectId: SubjectId get() = SubjectId(subject.id)

    /**
     * Last resolved entitlement, seeded as free so a cold start can never grant premium access.
     * It only decides whether the *client* bothers to reserve a scan — the server re-checks
     * entitlement on every generation call. Reading the real value matters because a subscriber
     * has no daily limit, and the old hardcoded free entitlement denied them anyway.
     */
    private var entitlement: ResolvedEntitlement = ResolvedEntitlement.free(userId)

    private val _state = MutableStateFlow<SolverUiState>(SolverUiState.Input(text = ""))
    val state: StateFlow<SolverUiState> = _state.asStateFlow()

    private var quotaState: ScanQuotaState? = null
    private var lastRequest: PendingSolve? = null

    /** Kept outside the state so a quota/failure screen can return the question the student typed. */
    private var draftText = ""
    private var busy = false

    init {
        // Live from the cached snapshot, so a purchase (or a revoke) takes effect without a restart.
        viewModelScope.launch {
            entitlementRepository.observe().collect { resolved ->
                entitlement = resolved
                // Buying premium while blocked must release the solver, not leave the student
                // staring at a paywall they just paid through.
                if (resolved.has(PremiumFeature.UNLIMITED_SCANS) && _state.value is SolverUiState.QuotaBlocked) {
                    _state.value = SolverUiState.Input(
                        text = currentText(),
                        subject = subject,
                        quotaBanner = quotaBannerText(),
                    )
                }
            }
        }
        // No refresh() here: SolverRoute does it on resume, so entering the screen costs one call
        // rather than two, and returning from the paywall still revalidates.
        refreshQuota()
    }

    /** Re-reads the server's snapshot; called on resume so returning from the paywall is enough. */
    fun refreshEntitlement() {
        viewModelScope.launch { entitlementRepository.refresh() }
    }

    /** Pulls the authoritative counter without consuming anything (also used after rewarded ads). */
    fun refreshQuota() {
        viewModelScope.launch {
            server.fetchQuota(zone).onSuccess { snapshot ->
                val base = quotaState
                    ?: ScanQuotaPolicy.initial(timeProvider.now(), zone, limit = snapshot.limit)
                quotaState = ScanQuotaPolicy.reconcile(
                    local = ScanQuotaPolicy.rolloverIfNeeded(base, timeProvider.now(), zone),
                    serverConsumed = snapshot.consumed,
                    serverLimit = snapshot.limit,
                    syncedAt = timeProvider.now(),
                    inFlightReservations = if (busy) 1 else 0,
                )
                // A rewarded ad (or a fresh subscription) shows up here as a higher effective
                // limit. Release the blocked screen the moment there is room again — otherwise
                // a student who just earned a scan would still be looking at "that's all for
                // today" until they left the tab and came back.
                releaseQuotaBlock()
                renderBanner()
            }
            // Silent on failure: the next successful call heals any drift.
        }
    }

    fun updateText(text: String) {
        draftText = text
        val current = _state.value
        if (current is SolverUiState.Input) _state.value = current.copy(text = text)
    }

    /** Subject for this solve; "General" keeps the old behaviour but is now an explicit choice. */
    fun chooseSubject(chosen: com.smartstudy.app.data.subject.StudySubject) {
        subject = chosen
        val current = _state.value
        if (current is SolverUiState.Input) _state.value = current.copy(subject = chosen)
    }

    /** Photo path: solve the page itself. No OCR, no intermediate text screen. */
    fun solvePhoto(uri: Uri) {
        if (busy) return
        busy = true
        _state.value = SolverUiState.Solving(fromPhoto = true)
        viewModelScope.launch {
            val image = try {
                ProblemPhoto.read(appContext, uri)
            } catch (_: Throwable) {
                busy = false
                // Nothing was sent, so there is no request to retry — only a new photo to pick.
                lastRequest = null
                _state.value = SolverUiState.Failed(retryable = false, photoFailed = true)
                return@launch
            }
            runSolve(PendingSolve(question = null, image = image))
        }
    }

    /** Typed path: a pasted question, an MCQ stem, or a word problem. */
    fun solveText() {
        val text = currentText().trim()
        draftText = text
        if (busy) return
        if (text.length < MIN_QUESTION_CHARS) {
            _state.value = SolverUiState.Failed(
                retryable = false,
                tooLittleText = text.isNotEmpty(),
            )
            return
        }
        runDetached(PendingSolve(question = text, image = null))
    }

    /** Retries the last request (never after a quota denial — that would just fail again). */
    fun retry() {
        val pending = lastRequest ?: return
        if (busy) return
        runDetached(pending)
    }

    /**
     * Turns the solution into flashcards. Grounded in the solution text, so the cards restate what
     * the student just worked through — the retention step after the answer.
     */
    fun makeFlashcards() {
        val result = _state.value as? SolverUiState.Result ?: return
        if (result.cardsGenerating) return
        _state.value = result.copy(cardsGenerating = true, cardsFailed = false)
        viewModelScope.launch {
            val materialId = MaterialId(RequestIds.new("mat").value)
            val text = result.problems.joinToString("\n\n") { problem ->
                listOf(problem.statement, problem.answer, problem.working)
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
            }
            val document = ExtractedDocument(
                materialId = materialId,
                userId = userId,
                pages = listOf(ExtractedPage(pageNumber = 1, text = text)),
            )
            val chunks = Chunker.chunk(document, Chunker.Config.COMPACT)
            val cards = if (chunks.isEmpty()) {
                emptyList()
            } else {
                val outcome = flashcardsPipeline.generate(
                    FlashcardGenerationPipeline.Request(
                        userId = userId,
                        subjectId = subjectId,
                        materialId = materialId,
                        deckId = DeckId(RequestIds.new("deck").value),
                        deckName = result.problems.firstOrNull()?.statement?.take(40) ?: "Solved problems",
                        languageTag = Locale.getDefault().toLanguageTag(),
                        requestedCardCount = REQUESTED_CARDS,
                        candidates = chunks.map { it to 1.0 },
                    ),
                )
                (outcome as? Outcome.Success)?.value?.cards.orEmpty()
            }
            // Persist before showing: a card the student can see but the queue cannot serve is
            // the bug this path exists to fix. A failed write keeps the preview on screen but
            // says so, rather than implying the cards are in Practice.
            val saved = if (cards.isEmpty()) {
                0
            } else {
                runCatching {
                    practiseContent.saveSolvedCards(
                        subject = subject,
                        materialId = materialId,
                        title = result.problems.firstOrNull()?.statement?.take(60) ?: "Solved problems",
                        document = document,
                        chunks = chunks,
                        cards = cards,
                    )
                }.getOrDefault(0)
            }
            val current = _state.value as? SolverUiState.Result ?: return@launch
            _state.value = current.copy(
                cards = cards,
                cardsGenerating = false,
                cardsFailed = cards.isEmpty(),
                cardsSaved = saved,
                cardsSaveFailed = cards.isNotEmpty() && saved == 0,
            )
        }
    }

    /** Clears the result and returns to the input step. */
    fun solveAnother() {
        lastRequest = null
        draftText = ""
        _state.value = SolverUiState.Input(text = "", subject = subject, quotaBanner = quotaBannerText())
    }

    /**
     * Returns from [SolverUiState.QuotaBlocked] to the input step once the refreshed quota has
     * room again. Only a successful server sync can call this, so it never grants a scan on a
     * guess — the server has already counted the bonus into `limit`.
     */
    private fun releaseQuotaBlock() {
        if (_state.value !is SolverUiState.QuotaBlocked) return
        val quota = quotaState ?: return
        val remaining = quota.limit - quota.consumed - quota.pendingReservations
        if (remaining > 0) {
            _state.value = SolverUiState.Input(
                text = currentText(),
                subject = subject,
                quotaBanner = quotaBannerText(),
            )
        }
    }

    /** Leaves the quota-blocked / failure screens without losing the typed question. */
    fun dismissError() {
        _state.value = SolverUiState.Input(
            text = currentText(),
            subject = subject,
            quotaBanner = quotaBannerText(),
        )
    }

    private fun runDetached(pending: PendingSolve) {
        busy = true
        lastRequest = pending
        _state.value = SolverUiState.Solving(fromPhoto = pending.image != null)
        viewModelScope.launch { runSolve(pending) }
    }

    private suspend fun runSolve(pending: PendingSolve) {
        lastRequest = pending
        val now = timeProvider.now()
        val base = ScanQuotaPolicy.rolloverIfNeeded(
            quotaState ?: ScanQuotaPolicy.initial(now, zone),
            now,
            zone,
        )
        val requestId = RequestIds.new("solve")

        // 1 — local reservation (advisory; the server is the authority)
        val reservation = when (val decision = ScanQuotaPolicy.reserve(
            state = base,
            entitlement = entitlement,
            now = now,
            requestId = requestId,
        )) {
            is QuotaDecision.Deny -> {
                busy = false
                _state.value = SolverUiState.QuotaBlocked(
                    resetsAtEpochMillis = decision.resetsAt.toEpochMilli(),
                    limit = base.limit,
                )
                return
            }

            is QuotaDecision.Allow -> decision.reservation
        }
        quotaState = ScanQuotaPolicy.onReserved(base, reservation)

        // 2 — consume server-side before spending the student's time
        var consumedRemotely = false
        server.consumeScan(
            clientRequestId = requestId.value,
            studyDayKey = StudyDay.key(base.studyDay.date),
            zone = zone,
        ).onSuccess { snapshot ->
            consumedRemotely = true
            quotaState = ScanQuotaPolicy.commit(quotaState ?: base, timeProvider.now())
            quotaState = quotaState?.let {
                ScanQuotaPolicy.reconcile(
                    it,
                    snapshot.consumed,
                    snapshot.limit,
                    timeProvider.now(),
                    inFlightReservations = 1,
                )
            }
        }.onFailure { error ->
            if (error is AppError.QuotaExceeded) {
                quotaState = ScanQuotaPolicy.rollback(quotaState ?: base)
                busy = false
                refreshQuota()
                _state.value = SolverUiState.QuotaBlocked(
                    resetsAtEpochMillis = error.resetsAtEpochMillis,
                    limit = base.limit,
                )
                return
            }
            // Offline / server blip: proceed. The generation routes re-check quota server-side,
            // so this can never grant anything the server refuses.
        }

        // 3 — one multimodal request: the photo (if any) plus the typed question (if any)
        val outcome = aiClient.solveProblem(
            SolveRequest(
                userId = userId,
                subjectId = subjectId,
                question = pending.question,
                image = pending.image,
                languageTag = Locale.getDefault().toLanguageTag(),
                clientRequestId = RequestIds.new("solve").value,
            ),
        )

        busy = false
        when (outcome) {
            is Outcome.Success -> {
                val problems = outcome.value.problems
                if (problems.isEmpty()) {
                    rollbackUnlessConsumed(consumedRemotely)
                    renderBanner()
                    _state.value = SolverUiState.Failed(retryable = true)
                    return
                }
                renderBanner()
                onboardingStore.markFirstScanComplete()
                _state.value = SolverUiState.Result(problems = problems)
                // Cards are made without being asked for: a solved problem is exactly the moment
                // the student has the material in front of them, and Practice/Review had nothing
                // to serve until someone found the button. The button stays as the retry when
                // generation comes back empty.
                makeFlashcards()
            }

            is Outcome.Failure -> {
                rollbackUnlessConsumed(consumedRemotely)
                renderBanner()
                _state.value = when (val error = outcome.error) {
                    is AppError.QuotaExceeded -> SolverUiState.QuotaBlocked(
                        resetsAtEpochMillis = error.resetsAtEpochMillis,
                        limit = quotaState?.limit ?: base.limit,
                    )
                    else -> SolverUiState.Failed(retryable = true)
                }
            }
        }
    }

    private fun rollbackUnlessConsumed(consumedRemotely: Boolean) {
        if (!consumedRemotely) {
            quotaState?.let { quotaState = ScanQuotaPolicy.rollback(it) }
        }
    }

    private fun currentText(): String = (_state.value as? SolverUiState.Input)?.text ?: draftText

    private fun renderBanner() {
        val current = _state.value
        if (current is SolverUiState.Input) {
            _state.value = current.copy(quotaBanner = quotaBannerText())
        }
    }

    private fun quotaBannerText(): String? {
        val state = quotaState ?: return null
        val remaining = (state.limit - state.consumed - state.pendingReservations).coerceAtLeast(0)
        return if (state.limit <= 0) null else "$remaining/${state.limit}"
    }

    private data class PendingSolve(
        val question: String?,
        val image: ProblemImage?,
    )

    private companion object {
        /** Two characters ("5!)" style is rare but possible) — anything shorter is a mis-tap. */
        const val MIN_QUESTION_CHARS = 2
        const val REQUESTED_CARDS = 8
    }
}

/** Every state the Solver can be in; the screen renders each one deliberately. */
sealed interface SolverUiState {
    data class Input(
        val text: String,
        val subject: com.smartstudy.app.data.subject.StudySubject =
            com.smartstudy.app.data.subject.Subjects.GENERAL,
        val quotaBanner: String? = null,
    ) : SolverUiState

    /** [fromPhoto] picks the copy: reading a page vs working through a typed question. */
    data class Solving(val fromPhoto: Boolean) : SolverUiState

    data class Result(
        val problems: List<SolvedProblem>,
        val cards: List<Flashcard> = emptyList(),
        val cardsGenerating: Boolean = false,
        val cardsFailed: Boolean = false,
        /** Cards written to the review queue by the last generation; they are due now. */
        val cardsSaved: Int = 0,
        val cardsSaveFailed: Boolean = false,
    ) : SolverUiState

    /** [limit] is the day's allowance, so the blocked screen can say how many scans ran out. */
    data class QuotaBlocked(
        val resetsAtEpochMillis: Long,
        val limit: Int = 0,
    ) : SolverUiState

    data class Failed(
        val retryable: Boolean,
        val photoFailed: Boolean = false,
        val tooLittleText: Boolean = false,
    ) : SolverUiState
}
