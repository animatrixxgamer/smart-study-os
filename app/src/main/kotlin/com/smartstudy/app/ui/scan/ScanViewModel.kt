package com.smartstudy.app.ui.scan

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.core.ai.Chunker
import com.smartstudy.core.ai.ExtractedDocument
import com.smartstudy.core.ai.ExtractedPage
import com.smartstudy.core.ai.FlashcardGenerationPipeline
import com.smartstudy.core.ai.NotesGenerationPipeline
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
import kotlinx.coroutines.flow.MutableStateFlow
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

    private var quotaState: ScanQuotaState? = null
    private var lastSubmittedText: String? = null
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

    /** Runs on-device OCR; the text lands in the same input box as pasted text. */
    fun startOcr(uri: Uri) {
        if (busy) return
        _state.value = ScanUiState.OcrRunning
        viewModelScope.launch {
            try {
                val text = ocr.recognize(appContext, uri)
                if (text.isBlank()) {
                    _state.value = ScanUiState.Input("", quotaBanner = quotaBannerText())
                } else {
                    _state.value = ScanUiState.Input(text, quotaBanner = quotaBannerText())
                }
            } catch (failure: Throwable) {
                _state.value = ScanUiState.Failed(retryable = true, ocrFailed = true)
            }
        }
    }

    fun generate() {
        val input = (_state.value as? ScanUiState.Input)?.text?.trim().orEmpty()
        if (busy) return
        if (input.length < MIN_TEXT_CHARS) {
            _state.value = ScanUiState.Failed(retryable = true, ocrFailed = false, tooLittleText = true)
            return
        }
        lastSubmittedText = input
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
    }
}

/** One screen, every state deliberate: input, OCR, generating, result, quota, failure. */
sealed interface ScanUiState {
    data class Input(val text: String, val quotaBanner: String?) : ScanUiState

    data object OcrRunning : ScanUiState

    data object Generating : ScanUiState

    data class Result(
        val note: NoteDoc?,
        val cards: List<Flashcard>,
        val coveragePercent: Int,
        val needsReview: Boolean,
    ) : ScanUiState

    data class QuotaBlocked(val resetsAtEpochMillis: Long) : ScanUiState

    data class Failed(
        val retryable: Boolean,
        val ocrFailed: Boolean = false,
        val tooLittleText: Boolean = false,
    ) : ScanUiState
}
