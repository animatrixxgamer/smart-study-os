package com.smartstudy.app.ui.quiz

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.quota.GenerationQuotaGate
import com.smartstudy.app.data.quota.QuotaAcquisition
import com.smartstudy.core.ai.QuizGenerationPipeline
import com.smartstudy.core.ai.QuizGenerationRequest
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.ClaimOwner
import com.smartstudy.core.database.ContentDao
import com.smartstudy.core.database.GeneratedClaimEntity
import com.smartstudy.core.database.GeneratedContentDao
import com.smartstudy.core.database.QuizAnswerEntity
import com.smartstudy.core.database.QuizAttemptEntity
import com.smartstudy.core.database.QuizDao
import com.smartstudy.core.database.QuizEntity
import com.smartstudy.core.database.QuizQuestionEntity
import com.smartstudy.core.entitlement.EntitlementRepository
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.model.ChunkId
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.QuizId
import com.smartstudy.core.model.QuizOption
import com.smartstudy.core.model.RequestIds
import com.smartstudy.core.model.SourceChunk
import com.smartstudy.core.model.UserId
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One multiple-choice quiz run over a subject.
 *
 * The pipeline already existed ([QuizGenerationPipeline]) but nothing called it, so generated
 * quizzes were invisible. This is the missing half of that feature:
 *
 *  1. **Generate** from the subject's newest material — real source text, so the grounding check
 *     has something to verify against instead of quizzing invented facts.
 *  2. **Persist before showing** the first question. The Mistake Vault reads the quiz, its
 *     questions and the stem claim by id, so an unpersisted quiz would produce a results screen
 *     that silently vaults nothing.
 *  3. **Grade on tap**, one answer at a time, with the explanation revealed only after a choice.
 *  4. **Complete the attempt** as one transaction, then hand the finished run to the existing
 *     results screen — which is also where "Send mistakes to the Vault" lives.
 *
 * Generation itself is not free: it goes through [GenerationQuotaGate], the same reserve →
 * `/v1/usage/scan` → release path the Solver uses, so a quiz costs the same daily allowance as
 * a solve. A denied run shows the reset time instead of generating; a run that produced nothing
 * usable releases its reservation so a provider outage never costs a scan.
 *
 * The quota is only spent once the subject is known to have material, so opening a quiz on an
 * empty subject is free.
 *
 * Grading is deliberately immediate rather than "answer all, then submit": an explanation shown
 * next to the choice the student just made is the teachable moment; a score list afterwards is
 * only a record of it.
 */
@HiltViewModel
class QuizSessionViewModel @Inject constructor(
    private val quizPipeline: QuizGenerationPipeline,
    private val quizDao: QuizDao,
    private val contentDao: ContentDao,
    private val generatedContentDao: GeneratedContentDao,
    private val quotaGate: GenerationQuotaGate,
    private val entitlementRepository: EntitlementRepository,
    private val timeProvider: TimeProvider,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    /** Seeded free, so a cold start can never grant unlimited generations. */
    private var entitlement: ResolvedEntitlement = ResolvedEntitlement.free(LOCAL_USER)

    /** Also the retake token: the same subject is re-quizzed, not the same questions replayed. */
    private val subjectId: String? = savedStateHandle.get<String>("subjectId")

    private val _state = MutableStateFlow<QuizSessionState>(QuizSessionState.Generating)
    val state: StateFlow<QuizSessionState> = _state.asStateFlow()

    /** The attempt being graded; needed by [answer] and [next] after the screen recomposes. */
    private var attemptId: String? = null
    private var questionShownAt: Long = 0L

    /** Guards re-entry: the initial state is already [QuizSessionState.Generating]. */
    private var generating = false

    init {
        // Buying Premium while blocked must start the quiz the student just paid for, not leave
        // them on the "that's all for today" screen.
        viewModelScope.launch {
            entitlementRepository.observe().collect { resolved ->
                entitlement = resolved
                if (resolved.has(PremiumFeature.UNLIMITED_SCANS) &&
                    _state.value is QuizSessionState.QuotaBlocked
                ) {
                    start()
                }
            }
        }
        start()
    }

    /** Generates a fresh quiz for the subject. Called on entry and by the error retry button. */
    fun start() {
        val subject = subjectId
        if (subject.isNullOrBlank()) {
            _state.value = QuizSessionState.Failed(emptySubject = true)
            return
        }
        if (generating) return
        generating = true
        _state.value = QuizSessionState.Generating
        viewModelScope.launch {
            val chunks = runCatching { contentDao.chunksForSubject(subject, MAX_CHUNKS) }
                .getOrDefault(emptyList())
            // One material per quiz: source chunks from two documents would let the model blend
            // them into questions that quote neither page.
            val materialId = chunks.firstOrNull()?.materialId
            val materialChunks = chunks.filter { it.materialId == materialId }
            if (materialId == null || materialChunks.isEmpty()) {
                generating = false
                _state.value = QuizSessionState.Failed(emptySubject = true)
                return@launch
            }

            // Spend the scan before the model runs — the same allowance as a Solver solve.
            val acquisition = when (
                val decision = quotaGate.acquire(entitlement, RequestIds.new("quiz"))
            ) {
                is QuotaAcquisition.Denied -> {
                    generating = false
                    _state.value = QuizSessionState.QuotaBlocked(
                        resetsAtEpochMillis = decision.resetsAtEpochMillis,
                        limit = decision.limit,
                    )
                    return@launch
                }

                is QuotaAcquisition.Acquired -> decision
            }

            val quizId = QuizId(RequestIds.new("quiz").value)
            val candidates = materialChunks.map { chunk ->
                SourceChunk(
                    id = ChunkId(chunk.id),
                    materialId = MaterialId(chunk.materialId),
                    userId = LOCAL_USER,
                    ordinal = chunk.ordinal,
                    text = chunk.text,
                    page = chunk.page,
                    charStart = chunk.charStart,
                    charEnd = chunk.charEnd,
                    tokenEstimate = chunk.tokenEstimate,
                ) to 1.0
            }

            val outcome = quizPipeline.generate(
                QuizGenerationPipeline.Request(
                    userId = LOCAL_USER,
                    subjectId = com.smartstudy.core.model.SubjectId(subject),
                    materialId = MaterialId(materialId),
                    quizId = quizId,
                    languageTag = java.util.Locale.getDefault().toLanguageTag(),
                    requestedQuestionCount = REQUESTED_QUESTIONS,
                    difficulty = QuizGenerationRequest.Difficulty.MIXED,
                    candidates = candidates,
                ),
            )

            val quiz = (outcome as? Outcome.Success)?.value
            if (quiz == null || quiz.questions.isEmpty()) {
                // Nothing usable came back: give the scan back rather than charging for an
                // error the student had no part in.
                quotaGate.release(acquisition)
                generating = false
                _state.value = QuizSessionState.Failed(emptySubject = false)
                return@launch
            }

            val persisted = runCatching { persist(quiz, subject, materialId) }.isSuccess
            if (!persisted) {
                // Showing questions whose rows never landed would make the results screen (and
                // the Vault ingest behind it) a dead end.
                quotaGate.release(acquisition)
                generating = false
                _state.value = QuizSessionState.Failed(emptySubject = false)
                return@launch
            }

            val now = timeProvider.now().toEpochMilli()
            questionShownAt = now
            generating = false
            _state.value = QuizSessionState.Playing(
                questions = quiz.questions.map { question ->
                    QuizQuestionUi(
                        id = question.id.value,
                        stem = question.stem.plainText,
                        options = question.options,
                        correctOptionId = question.correctOptionId,
                        explanation = question.explanation.plainText,
                    )
                },
            )
        }
    }

    /** Records one tap. Ignored once the question is revealed, so a double tap cannot flip it. */
    fun answer(optionId: String) {
        val current = _state.value as? QuizSessionState.Playing ?: return
        if (current.revealed) return
        val question = current.current
        val nowMs = timeProvider.now().toEpochMilli()
        val answer = QuizAnswerEntity(
            attemptId = attemptId ?: return,
            questionId = question.id,
            selectedOptionId = optionId,
            correct = optionId == question.correctOptionId,
            answeredAt = nowMs,
            durationMs = (nowMs - questionShownAt).coerceAtLeast(0),
        )
        _state.value = current.copy(
            selectedOptionId = optionId,
            revealed = true,
            answers = current.answers + answer,
        )
    }

    /** Moves on, or closes the attempt and lets the route open the results screen. */
    fun next() {
        val current = _state.value as? QuizSessionState.Playing ?: return
        if (!current.revealed) return
        if (!current.isLast) {
            questionShownAt = timeProvider.now().toEpochMilli()
            _state.value = current.copy(index = current.index + 1, selectedOptionId = null, revealed = false)
            return
        }
        val attempt = attemptId ?: return
        val answers = current.answers
        // Nothing answered (a back press mid-question) is not a score of 0% worth recording.
        if (answers.isEmpty()) {
            _state.value = QuizSessionState.Finished
            return
        }
        viewModelScope.launch {
            val score = answers.count { it.correct } * 100.0 / answers.size
            runCatching {
                quizDao.completeAttempt(
                    attemptId = attempt,
                    completedAt = timeProvider.now().toEpochMilli(),
                    scorePercent = score,
                    answers = answers,
                )
            }
            // Even if the write failed, leaving the student on a finished quiz with no way
            // forward would be worse than a results screen with a 0 score; the DAO call is
            // transactional, so a partial attempt cannot exist.
            _state.value = QuizSessionState.Finished
        }
    }

    private suspend fun persist(
        quiz: QuizGenerationPipeline.GeneratedQuiz,
        subjectId: String,
        materialId: String,
    ) {
        val now = timeProvider.now().toEpochMilli()
        val subjectName = contentDao.subject(subjectId)?.name ?: "Quiz"
        quizDao.upsertQuiz(
            QuizEntity(
                id = quiz.quizId.value,
                subjectId = subjectId,
                materialId = materialId,
                title = "$subjectName quiz",
                createdAt = now,
            ),
        )
        quizDao.upsertQuestions(
            quiz.questions.map { question ->
                QuizQuestionEntity(
                    id = question.id.value,
                    quizId = quiz.quizId.value,
                    ordinal = question.ordinal,
                    options = Json.encodeToString(
                        question.options.map { StoredOption(it.id, it.text) },
                    ),
                    correctOptionId = question.correctOptionId,
                )
            },
        )
        // The Vault ingest reads the stem from `generated_claims`, owner `QUIZ_STEM`. Writing it
        // here is what makes "Send mistakes to the Vault" produce cards with question text.
        generatedContentDao.upsertClaims(
            quiz.questions.flatMap { question ->
                listOf(
                    GeneratedClaimEntity(
                        id = "${question.id.value}-stem",
                        ownerType = ClaimOwner.QUIZ_STEM,
                        ownerId = question.id.value,
                        ordinal = 0,
                        text = question.stem.plainText,
                        support = SUPPORT_VERIFIED,
                        confidence = 1.0,
                        updatedAt = now,
                    ),
                    GeneratedClaimEntity(
                        id = "${question.id.value}-explanation",
                        ownerType = ClaimOwner.QUIZ_EXPLANATION,
                        ownerId = question.id.value,
                        ordinal = 0,
                        text = question.explanation.plainText,
                        support = SUPPORT_VERIFIED,
                        confidence = 1.0,
                        updatedAt = now,
                    ),
                )
            },
        )
        val attempt = RequestIds.new("attempt").value
        quizDao.insertAttempt(
            QuizAttemptEntity(
                id = attempt,
                quizId = quiz.quizId.value,
                subjectId = subjectId,
                startedAt = now,
            ),
        )
        attemptId = attempt
    }

    private companion object {
        /** Local identity until sign-in lands; matches the Solver's convention. */
        val LOCAL_USER = UserId("local-user")

        /** Matches the Solver's batched-context size; larger contexts get trimmed downstream. */
        const val MAX_CHUNKS = 12
        const val REQUESTED_QUESTIONS = 8
        const val SUPPORT_VERIFIED = "VERIFIED_QUOTE"
    }
}

/** One question as the screen needs it; storage stays in the DAO. */
data class QuizQuestionUi(
    val id: String,
    val stem: String,
    val options: List<QuizOption>,
    val correctOptionId: String,
    val explanation: String,
)

sealed interface QuizSessionState {
    /** Writing questions; a whole page takes a while, so the screen says so rather than going blank. */
    data object Generating : QuizSessionState

    /**
     * [emptySubject] separates "there is nothing to quiz yet" (show the Solver CTA) from
     * "the generator could not produce grounded questions" (offer retry).
     */
    data class Failed(val emptySubject: Boolean) : QuizSessionState

    /** Today's free allowance is gone; nothing was generated and nothing was charged. */
    data class QuotaBlocked(
        val resetsAtEpochMillis: Long,
        val limit: Int,
    ) : QuizSessionState

    data class Playing(
        val questions: List<QuizQuestionUi>,
        val index: Int = 0,
        val selectedOptionId: String? = null,
        val revealed: Boolean = false,
        val answers: List<QuizAnswerEntity> = emptyList(),
    ) : QuizSessionState {
        val current: QuizQuestionUi get() = questions[index]
        val isLast: Boolean get() = index == questions.lastIndex
    }

    /** Attempt closed; the route opens the results screen. */
    data object Finished : QuizSessionState
}

/** Stored option shape — mirrors what [com.smartstudy.app.data.repo.MistakeVaultRepository] decodes. */
@Serializable
private data class StoredOption(val id: String, val text: String)
