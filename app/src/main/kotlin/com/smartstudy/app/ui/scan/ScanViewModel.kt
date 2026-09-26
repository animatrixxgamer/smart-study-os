package com.smartstudy.app.ui.scan

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.core.ai.AiClient
import com.smartstudy.core.ai.Chunker
import com.smartstudy.core.ai.ExtractedDocument
import com.smartstudy.core.ai.ExtractedPage
import com.smartstudy.core.ai.FlashcardGenerationPipeline
import com.smartstudy.core.ai.NotesGenerationPipeline
import com.smartstudy.core.ai.TutorRequest
import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.common.onFailure
import com.smartstudy.core.common.onSuccess
import com.smartstudy.core.entitlement.QuotaDecision
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.entitlement.ScanQuotaPolicy
import com.smartstudy.core.model.DeckId
import com.smartstudy.core.model.Flashcard
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.NoteDoc
import com.smartstudy.core.model.NoteId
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
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Scan-to-notes state machine.
 *
 * Order of operations (each step can fail independently and each failure is rendered honestly):
 *  1. **Reserve** quota locally (`ScanQuotaPolicy.reserve`) — a denial never reaches the network.
 *  2. **Consume** server-side (`POST /v1/usage/scan`) — fast-fail on an exhausted allowance.
 *     A *network* failure here does not abort: the server re-checks quota at the generation
 *     endpoints anyway, so the local banner re-syncs instead of lying.
 *  3. **Chunk** the extracted text deterministically (`Chunker.COMPACT` for the free tier).
 *  4. **Generate** notes and flashcards through the grounded pipelines. Both validate output
 *     against the student's own text; nothing ungrounded is shown without a review label.
 *  5. **Roll back** the local reservation if generation produced nothing usable, so a provider
 *     outage never costs a daily scan (the server applies the same rule on its side).
 */
@HiltViewModel
class ScanViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val notesPipeline: NotesGenerationPipeline,
    private val flashcardsPipeline: FlashcardGenerationPipeline,
    private val aiClient: AiClient,
    private val pdfWriter: ScannedPagesPdfWriter,
    private val server: ServerPurchaseVerifier,
    private val timeProvider: TimeProvider,
    private val onboardingStore: com.smartstudy.app.data.onboarding.OnboardingStore,
    private val zone: ZoneId,
) : ViewModel() {

    private val ocr = OcrTextRecognizer()

    /**
     * **Assumption (auth milestone pending):** a single local identity. Sign-in replaces this;
     * quota is enforced per *server* account, so nothing here weakens the limit.
     */
    private val userId = UserId("local-user")
    private val subjectId = SubjectId("default-subject")

    private val _state = MutableStateFlow<ScanUiState>(ScanUiState.Input("", quotaBanner = null))
    val state: StateFlow<ScanUiState> = _state.asStateFlow()

    /** One-shot PDF-ready events; the screen opens the share sheet when one arrives. */
    private val _pdfReady = MutableSharedFlow<File>(extraBufferCapacity = 1)
    val pdfReady: SharedFlow<File> = _pdfReady

    private var quotaState: ScanQuotaState? = null
    private var lastSubmittedText: String? = null
    private var lastAction: Action = Action.GENERATE
    private var busy = false

    init {
        refreshQuota()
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
                renderBanner()
            }
            // Failure is silent by design: offline students keep the last known count, and the
            // next successful server call heals any drift (ScanQuotaPolicy.reconcile).
        }
    }

    fun updateText(text: String) {
        val current = _state.value
        if (current is ScanUiState.Input) _state.value = current.copy(text = text)
    }

    /**
     * Runs on-device OCR, then **AI-organizes** the raw scan: restores reading order,
     * repairs OCR-garbled words and misspellings (language-aware), and formats headings and
     * lists so the text is readable before any generation. The edit stays in the input box —
     * the student sees and can correct everything the AI touched.
     */
    fun startOcr(uri: Uri) {
        if (busy) return
        _state.value = ScanUiState.OcrRunning
        viewModelScope.launch {
            try {
                val raw = ocr.recognize(appContext, uri)
                if (raw.isBlank()) {
                    _state.value = ScanUiState.Input("", quotaBanner = quotaBannerText())
                    return@launch
                }
                if (raw.length < MIN_ORGANIZE_CHARS) {
                    // Too little text for a meaningful AI pass — show it as-is.
                    _state.value = ScanUiState.Input(raw, quotaBanner = quotaBannerText())
                    return@launch
                }
                _state.value = ScanUiState.Organizing
                val organized = organizeWithAi(raw)
                _state.value = ScanUiState.Input(organized, quotaBanner = quotaBannerText(), organizedByAi = true)
            } catch (failure: Throwable) {
                _state.value = ScanUiState.Failed(retryable = true, ocrFailed = true)
            }
        }
    }

    /**
     * AI cleanup pass over raw scan text: reading order, OCR-garble and misspelling repair,
     * headings/lists. Runs through the tutor endpoint with a tightly-scoped prompt; on any
     * failure the **raw text is returned unchanged** — organizing must never lose a scan.
     */
    private suspend fun organizeWithAi(raw: String): String {
        val prompt = """You are cleaning up raw text from a photographed page of study notes.
            |Fix OCR artifacts and obvious misspellings using the note's language, restore the
            |reading order, and format with clear headings and bullet lists.
            |Keep every fact EXACTLY as written: correct spelling and layout only, never add,
            |remove or reinterpret content. Answer with the cleaned text only, no commentary.
            |
            |Raw scan text:
            |$raw""".trimMargin()
        return when (val outcome = aiClient.answerTutorQuestion(
            TutorRequest(
                userId = userId,
                subjectId = subjectId,
                context = emptyList(),
                question = prompt,
                languageTag = Locale.getDefault().toLanguageTag(),
                clientRequestId = RequestIds.new("organize").value,
            ),
        )) {
            is com.smartstudy.core.common.Outcome.Success ->
                outcome.value.answer.claims.firstOrNull()?.text?.trim().takeUnless { it.isNullOrEmpty() } ?: raw
            else -> raw
        }
    }

    /** Notes + flashcards from the current text (the classic scan flow). */
    fun generate() = start(Action.GENERATE)

    /**
     * AI solver: sends the photo's text as a question and returns a worked, step-by-step
     * solution — Google-Lens-style — alongside the existing tutor. Consumes the same scan
     * quota as generation so neither path can bypass the free-tier limit.
     */
    fun solve() = start(Action.SOLVE)

    /** Renders the current (AI-organized) text as a shareable PDF. Local + free. */
    fun exportPdf() {
        val input = _state.value as? ScanUiState.Input ?: return
        val text = input.text.trim()
        if (text.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            when (val outcome = pdfWriter.write(defaultTitle(text), text)) {
                is com.smartstudy.core.common.Outcome.Success -> _pdfReady.tryEmit(outcome.value)
                else -> Unit // share stays silent on failure; the text itself is never lost
            }
        }
    }

    /** Bridge for the screen: opens the share sheet on a finished PDF. */
    fun sharePdf(file: File) {
        pdfWriter.share(file, appContext.getString(com.smartstudy.app.R.string.scan_export_pdf))
    }

    private fun start(action: Action) {
        val input = (_state.value as? ScanUiState.Input)?.text?.trim().orEmpty()
        if (busy) return
        if (input.length < MIN_TEXT_CHARS) {
            _state.value = ScanUiState.Failed(retryable = true, ocrFailed = false, tooLittleText = true)
            return
        }
        lastSubmittedText = input
        lastAction = action
        busy = true
        _state.value = ScanUiState.Generating

        viewModelScope.launch { runPipeline(input) }
    }

    /** Retries the last submission after a failure (never after a quota denial). */
    fun retry() {
        val text = lastSubmittedText ?: return
        if (busy) return
        busy = true
        _state.value = ScanUiState.Generating
        viewModelScope.launch { runPipeline(text) }
    }

    fun dismissResult() {
        _state.value = ScanUiState.Input("", quotaBanner = quotaBannerText())
        refreshQuota()
    }

    private suspend fun runPipeline(text: String) {
        val now = timeProvider.now()
        val base = ScanQuotaPolicy.rolloverIfNeeded(
            quotaState ?: ScanQuotaPolicy.initial(now, zone),
            now,
            zone,
        )
        val requestId = RequestIds.new("scan")

        // 1 — local reservation (advisory; the server is the authority)
        val reservation = when (val decision = ScanQuotaPolicy.reserve(
            state = base,
            entitlement = ResolvedEntitlement.free(userId),
            now = now,
            requestId = requestId,
        )) {
            is QuotaDecision.Deny -> {
                busy = false
                _state.value = ScanUiState.QuotaBlocked(resetsAtEpochMillis = decision.resetsAt.toEpochMilli())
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
                ScanQuotaPolicy.reconcile(it, snapshot.consumed, snapshot.limit, timeProvider.now(), inFlightReservations = 1)
            }
        }.onFailure { error ->
            when (error) {
                is AppError.QuotaExceeded -> {
                    quotaState = ScanQuotaPolicy.rollback(quotaState ?: base)
                    busy = false
                    refreshQuota()
                    _state.value = ScanUiState.QuotaBlocked(resetsAtEpochMillis = error.resetsAtEpochMillis)
                    return
                }
                // Offline / timeout / server blip: proceed. Generation endpoints re-check quota
                // server-side, so this can never grant anything the server refuses.
                else -> Unit
            }
        }

        // 3 — deterministic chunking; ids are content-derived so retries do not duplicate rows
        val materialId = MaterialId(RequestIds.new("mat").value)
        val document = ExtractedDocument(
            materialId = materialId,
            userId = userId,
            pages = listOf(ExtractedPage(pageNumber = 1, text = text)),
        )
        val chunks = Chunker.chunk(document, Chunker.Config.COMPACT)
        if (chunks.isEmpty()) {
            finishFailure(rolledBack = !consumedRemotely)
            _state.value = ScanUiState.Failed(retryable = true, ocrFailed = true)
            return
        }
        val candidates = chunks.map { it to 1.0 }

        // 4 — grounded generation (validation happens inside the pipelines)
        val languageTag = Locale.getDefault().toLanguageTag()

        if (lastAction == Action.SOLVE) {
            // Solver mode: one AI call for a worked solution; quota was already consumed in
            // steps 1–2, so the solver can never be a free-tier bypass.
            val outcome = aiClient.answerTutorQuestion(
                TutorRequest(
                    userId = userId,
                    subjectId = subjectId,
                    context = emptyList(),
                    question = "$SOLVER_PROMPT\n\n$text",
                    languageTag = languageTag,
                    clientRequestId = RequestIds.new("solve").value,
                ),
            )
            val solution = (outcome as? com.smartstudy.core.common.Outcome.Success)
                ?.value?.answer?.claims?.firstOrNull()?.text?.trim()
            if (solution.isNullOrEmpty()) {
                finishFailure(rolledBack = !consumedRemotely)
                _state.value = ScanUiState.Failed(retryable = true, ocrFailed = false)
                return
            }
            busy = false
            renderBanner()
            onboardingStore.markFirstScanComplete()
            _state.value = ScanUiState.Result(
                note = null,
                cards = emptyList(),
                coveragePercent = 0,
                needsReview = false,
                solutionText = solution,
            )
            return
        }

        val noteOutcome = notesPipeline.generate(
            NotesGenerationPipeline.Request(
                userId = userId,
                subjectId = subjectId,
                materialId = materialId,
                noteId = NoteId(RequestIds.new("note").value),
                sourceTitle = defaultTitle(text),
                languageTag = languageTag,
                candidates = candidates,
            ),
        )
        val note = (noteOutcome as? com.smartstudy.core.common.Outcome.Success)?.value?.first

        val cardsOutcome = flashcardsPipeline.generate(
            FlashcardGenerationPipeline.Request(
                userId = userId,
                subjectId = subjectId,
                materialId = materialId,
                deckId = DeckId(RequestIds.new("deck").value),
                deckName = defaultTitle(text),
                languageTag = languageTag,
                requestedCardCount = REQUESTED_CARDS,
                candidates = candidates,
            ),
        )
        val cards = (cardsOutcome as? com.smartstudy.core.common.Outcome.Success)?.value?.cards.orEmpty()

        if (note == null && cards.isEmpty()) {
            // Nothing usable: give the scan back locally unless the server already counted it
            // (in which case reconcile on next refresh corrects the banner).
            if (!consumedRemotely) quotaState = ScanQuotaPolicy.rollback(quotaState ?: base)
            busy = false
            renderBanner()
            _state.value = ScanUiState.Failed(retryable = true, ocrFailed = false)
            return
        }

        busy = false
        renderBanner()
        // Learn-first onboarding completes on the first *successful* generation — not on
        // visiting the screen — so the welcome offer keeps returning until real value landed.
        onboardingStore.markFirstScanComplete()
        _state.value = ScanUiState.Result(
            note = note,
            cards = cards,
            coveragePercent = ((note?.content?.coverage ?: 0.0) * 100).toInt(),
            needsReview = note?.content?.requiresHumanReview == true ||
                cards.any { card -> card.front.requiresHumanReview || card.back.requiresHumanReview },
            solutionText = null,
        )
    }

    private fun finishFailure(rolledBack: Boolean) {
        if (rolledBack) {
            quotaState?.let { quotaState = ScanQuotaPolicy.rollback(it) }
        }
        busy = false
        renderBanner()
    }

    private fun renderBanner() {
        val current = _state.value
        if (current is ScanUiState.Input) {
            _state.value = current.copy(quotaBanner = quotaBannerText())
        }
    }

    private fun quotaBannerText(): String? {
        val state = quotaState ?: return null
        val remaining = (state.limit - state.consumed - state.pendingReservations).coerceAtLeast(0)
        return if (state.limit <= 0) null else "$remaining/${state.limit}"
    }

    private fun defaultTitle(text: String): String =
        text.lineSequence().firstOrNull { it.length > 3 }?.take(40) ?: "Scanned notes"

    public override fun onCleared() {
        ocr.close()
        super.onCleared()
    }

    private companion object {
        const val MIN_TEXT_CHARS = 80
        const val REQUESTED_CARDS = 8

        /** Below this a cleanup prompt has nothing to work with — show raw OCR text as-is. */
        const val MIN_ORGANIZE_CHARS = 200

        // trimMargin() is a call, so this cannot be `const`.
        private val SOLVER_PROMPT = """You are a step-by-step study solver. The student scanned a
            |page containing a question or problem. Solve it: state the final answer clearly,
            |then show the working step by step with brief explanations for each step. If the
            |page contains several questions, solve each one. If the problem is incomplete or
            |unreadable, say exactly what is missing instead of guessing.""".trimMargin()
    }
}

/** Which AI action the current/last pipeline run performs (drives retry). */
private enum class Action { GENERATE, SOLVE }

/** One screen, every state deliberate: input, OCR, AI-organizing, generating, result, quota, failure. */
sealed interface ScanUiState {
    data class Input(
        val text: String,
        val quotaBanner: String?,
        /** True when the text just came back from the AI cleanup pass — the screen says so. */
        val organizedByAi: Boolean = false,
    ) : ScanUiState

    data object OcrRunning : ScanUiState

    /** AI is cleaning up the OCR output (reading order, spelling, formatting). */
    data object Organizing : ScanUiState

    data object Generating : ScanUiState

    data class Result(
        val note: NoteDoc?,
        val cards: List<Flashcard>,
        val coveragePercent: Int,
        val needsReview: Boolean,
        /** Set in solver mode: the worked, step-by-step answer. */
        val solutionText: String? = null,
    ) : ScanUiState

    data class QuotaBlocked(val resetsAtEpochMillis: Long) : ScanUiState

    data class Failed(
        val retryable: Boolean,
        val ocrFailed: Boolean = false,
        val tooLittleText: Boolean = false,
    ) : ScanUiState
}
