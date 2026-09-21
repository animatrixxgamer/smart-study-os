package com.smartstudy.core.ai

import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.Retry
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.model.DeckId
import com.smartstudy.core.model.Flashcard
import com.smartstudy.core.model.FlashcardId
import com.smartstudy.core.model.GroundedText
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.NoteDoc
import com.smartstudy.core.model.NoteId
import com.smartstudy.core.model.QuestionId
import com.smartstudy.core.model.QuizId
import com.smartstudy.core.model.QuizOption
import com.smartstudy.core.model.QuizQuestion
import com.smartstudy.core.model.SourceChunk
import com.smartstudy.core.model.SubjectId
import com.smartstudy.core.model.UserId
import java.security.MessageDigest
import java.time.Instant

/**
 * ## Generation pipelines
 *
 * Pure orchestrators: budget context → call the server proxy → validate grounding → map to
 * typed domain objects. No Android, no DB, no vendor SDK types, so the entire
 * "what happens when the model hallucinates?" decision tree is unit-testable with a fake
 * [AiClient].
 *
 * ## Shared policy (identical for notes, flashcards and quizzes)
 * 1. **Validate inside the retry loop.** The grounding check runs on the result of each
 *    attempt, so a retry is a retry *of validation*, not just of transport.
 * 2. **At most one grounding retry, with a tighter prompt** (`strictGrounding = true`) and a
 *    smaller context. Asking a model to "only include what you can quote verbatim" makes it
 *    drop invented claims instead of inventing better citations.
 * 3. **No retry for injection or fully-fabricated citations.** Those mean the prompt is being
 *    attacked; retrying burns budget and rewards the attack. The user sees a clear error.
 * 4. **Quota is not handled here.** The capture use case reserves quota *before* generation and
 *    releases the reservation on failure (see `ScanQuotaPolicy`), so a provider outage never
 *    costs a student one of their daily scans.
 * 5. **Nothing is persisted here.** Repositories write the returned domain objects in a single
 *    transaction together with the [com.smartstudy.core.model.GenerationProvenance].
 */
private const val DEFAULT_CONTEXT_TOKEN_BUDGET = 3_000
private const val STRICT_CONTEXT_TOKEN_BUDGET = 1_600

/** Rejection reasons worth a second, stricter attempt. */
private fun GroundingValidator.RejectionReason.isRetryableShortfall(): Boolean = when (this) {
    GroundingValidator.RejectionReason.COVERAGE_BELOW_FLOOR,
    GroundingValidator.RejectionReason.TOO_MANY_UNSUPPORTED,
    GroundingValidator.RejectionReason.NO_CLAIMS,
    -> true

    GroundingValidator.RejectionReason.INJECTION_IN_OUTPUT,
    GroundingValidator.RejectionReason.ALL_CITATIONS_FABRICATED,
    -> false
}

/**
 * Runs [call] normally, and once more with `strict = true` if the only problem was a
 * grounding shortfall.
 */
internal suspend fun <T> withGroundingRetry(
    retryPolicy: Retry.Policy,
    call: suspend (strict: Boolean) -> Outcome<T>,
): Outcome<T> {
    val first = Retry.withRetry(retryPolicy) { call(false) }
    if (first is Outcome.Success) return first

    val error = (first as Outcome.Failure).error
    val shortfall = error is AppError.UngroundedOutput && error.retryableShortfall
    if (!shortfall) return first

    return Retry.withRetry(retryPolicy) { call(true) }
}

private fun rejectionError(
    rejection: GroundingValidator.ValidationOutcome.Rejected,
): AppError = AppError.UngroundedOutput(
    coverage = rejection.text.coverage,
    message = "Not grounded (reason=${rejection.reason}, ${rejection.diagnostic})",
    retryableShortfall = rejection.reason.isRetryableShortfall(),
)

/** Content-derived id: regenerating the same card or question does not create a duplicate row. */
internal fun stableId(prefix: String, vararg parts: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    parts.forEach { digest.update(it.toByteArray(Charsets.UTF_8)); digest.update(0) }
    return prefix + digest.digest().joinToString("") { "%02x".format(it) }.take(16)
}

// ---------------------------------------------------------------------------------------
// Notes
// ---------------------------------------------------------------------------------------

class NotesGenerationPipeline(
    private val aiClient: AiClient,
    private val clock: TimeProvider,
    private val validator: GroundingValidator = GroundingValidator,
    private val policy: GroundingValidator.GroundingPolicy = GroundingValidator.GroundingPolicy.DEFAULT,
    private val retryPolicy: Retry.Policy = Retry.Policy.DEFAULT,
) {
    data class Request(
        val userId: UserId,
        val subjectId: SubjectId,
        val materialId: MaterialId,
        val noteId: NoteId,
        val sourceTitle: String,
        val languageTag: String,
        /** Candidate chunks with relevance scores (local keyword score, or server vector score). */
        val candidates: List<Pair<SourceChunk, Double>>,
        val contextTokenBudget: Int = DEFAULT_CONTEXT_TOKEN_BUDGET,
    )

    /** Returns the note plus the validation verdict, so callers can log coverage telemetry. */
    suspend fun generate(request: Request): Outcome<Pair<NoteDoc, GroundingValidator.ValidationOutcome>> =
        withGroundingRetry(retryPolicy) { strict ->
            val context = selectContext(request, strict) ?: return@withGroundingRetry Outcome.Failure(
                AppError.UnsupportedDocument("No extractable text found in '${request.sourceTitle}'"),
            )
            val effectivePolicy = if (strict) GroundingValidator.GroundingPolicy.STRICT else policy

            aiClient.generateNotes(
                NoteGenerationRequest(
                    userId = request.userId,
                    subjectId = request.subjectId,
                    materialId = request.materialId,
                    requestedNoteId = request.noteId,
                    context = context,
                    sourceTitle = request.sourceTitle,
                    languageTag = request.languageTag,
                    clientRequestId = "notes:${request.noteId.value}",
                    strictGrounding = strict,
                ),
            ).let { responseOutcome ->
                when (responseOutcome) {
                    is Outcome.Failure -> responseOutcome
                    is Outcome.Success -> {
                        val response = responseOutcome.value
                        when (val verdict = validator.validate(response.generation, context, effectivePolicy)) {
                            is GroundingValidator.ValidationOutcome.Rejected ->
                                Outcome.Failure(rejectionError(verdict))

                            is GroundingValidator.ValidationOutcome.Accepted -> {
                                val now = clock.now()
                                Outcome.Success(
                                    NoteDoc(
                                        id = request.noteId,
                                        userId = request.userId,
                                        materialId = request.materialId,
                                        subjectId = request.subjectId,
                                        title = response.title.ifBlank { request.sourceTitle },
                                        content = verdict.text,
                                        createdAt = now,
                                        updatedAt = now,
                                    ) to verdict,
                                )
                            }
                        }
                    }
                }
            }
        }

    private fun selectContext(request: Request, strict: Boolean): List<SourceChunk>? {
        val budget = if (strict) STRICT_CONTEXT_TOKEN_BUDGET else request.contextTokenBudget
        return ContextSelector.select(request.candidates, budget).chunks.ifEmpty { null }
    }
}

// ---------------------------------------------------------------------------------------
// Flashcards
// ---------------------------------------------------------------------------------------

class FlashcardGenerationPipeline(
    private val aiClient: AiClient,
    private val clock: TimeProvider,
    private val validator: GroundingValidator = GroundingValidator,
    private val policy: GroundingValidator.GroundingPolicy = GroundingValidator.GroundingPolicy.DEFAULT,
    private val retryPolicy: Retry.Policy = Retry.Policy.DEFAULT,
    private val minimumUsableCards: Int = 1,
) {
    data class Request(
        val userId: UserId,
        val subjectId: SubjectId,
        val materialId: MaterialId,
        val deckId: DeckId,
        val deckName: String,
        val languageTag: String,
        /** A *request*, not a limit: the backend clamps it per tier. */
        val requestedCardCount: Int,
        val candidates: List<Pair<SourceChunk, Double>>,
        val contextTokenBudget: Int = DEFAULT_CONTEXT_TOKEN_BUDGET,
    )

    data class GeneratedFlashcards(
        val cards: List<Flashcard>,
        val droppedCardCount: Int,
        val coverage: Double,
    )

    suspend fun generate(request: Request): Outcome<GeneratedFlashcards> =
        withGroundingRetry(retryPolicy) { strict ->
            val budget = if (strict) STRICT_CONTEXT_TOKEN_BUDGET else request.contextTokenBudget
            val context = ContextSelector.select(request.candidates, budget).chunks
            if (context.isEmpty()) {
                return@withGroundingRetry Outcome.Failure(
                    AppError.UnsupportedDocument("No extractable text for flashcards"),
                )
            }
            val effectivePolicy = if (strict) GroundingValidator.GroundingPolicy.STRICT else policy

            when (
                val responseOutcome = aiClient.generateFlashcards(
                    FlashcardGenerationRequest(
                        userId = request.userId,
                        materialId = request.materialId,
                        context = context,
                        deckName = request.deckName,
                        requestedCardCount = request.requestedCardCount,
                        languageTag = request.languageTag,
                        clientRequestId = "flashcards:${request.materialId.value}:${request.deckId.value}",
                        strictGrounding = strict,
                    ),
                )
            ) {
                is Outcome.Failure -> responseOutcome
                is Outcome.Success -> {
                    val response = responseOutcome.value
                    // Validate the whole batch in one pass, keyed by the ids we assigned,
                    // so a dropped blank claim cannot shift pairing.
                    val flattened = response.generation.copy(
                        claims = response.cards.flatMapIndexed { index, card ->
                            listOf(card.front.copy(id = "f$index"), card.back.copy(id = "b$index"))
                        },
                    )
                    when (val verdict = validator.validate(flattened, context, effectivePolicy)) {
                        is GroundingValidator.ValidationOutcome.Rejected ->
                            Outcome.Failure(rejectionError(verdict))

                        is GroundingValidator.ValidationOutcome.Accepted -> {
                            val byId = verdict.text.claims.associateBy { it.id }
                            val now = clock.now()
                            var dropped = 0
                            val cards = mutableListOf<Flashcard>()

                            response.cards.forEachIndexed { index, _ ->
                                val front = byId["f$index"]
                                val back = byId["b$index"]
                                if (front == null || back == null || !front.isActionable || !back.isActionable) {
                                    dropped++
                                    return@forEachIndexed
                                }
                                cards += Flashcard(
                                    id = FlashcardId(stableId("fc_", front.text, back.text)),
                                    userId = request.userId,
                                    subjectId = request.subjectId,
                                    materialId = request.materialId,
                                    deckId = request.deckId,
                                    front = GroundedText(listOf(front), 1.0, false, verdict.text.provenance),
                                    back = GroundedText(listOf(back), 1.0, false, verdict.text.provenance),
                                    createdAt = now,
                                    updatedAt = now,
                                )
                            }

                            if (cards.size < minimumUsableCards) {
                                Outcome.Failure(
                                    AppError.UngroundedOutput(
                                        coverage = verdict.text.coverage,
                                        message = "No usable cards: $dropped of ${response.cards.size} ungrounded",
                                        retryableShortfall = true,
                                    ),
                                )
                            } else {
                                Outcome.Success(
                                    GeneratedFlashcards(cards, dropped, verdict.text.coverage),
                                )
                            }
                        }
                    }
                }
            }
        }
}

// ---------------------------------------------------------------------------------------
// Quizzes
// ---------------------------------------------------------------------------------------

class QuizGenerationPipeline(
    private val aiClient: AiClient,
    private val clock: TimeProvider,
    private val validator: GroundingValidator = GroundingValidator,
    private val policy: GroundingValidator.GroundingPolicy = GroundingValidator.GroundingPolicy.DEFAULT,
    private val retryPolicy: Retry.Policy = Retry.Policy.DEFAULT,
    private val minimumUsableQuestions: Int = 3,
) {
    data class Request(
        val userId: UserId,
        val subjectId: SubjectId,
        val materialId: MaterialId,
        val quizId: QuizId,
        val languageTag: String,
        val requestedQuestionCount: Int,
        val difficulty: QuizGenerationRequest.Difficulty = QuizGenerationRequest.Difficulty.MIXED,
        val candidates: List<Pair<SourceChunk, Double>>,
        val contextTokenBudget: Int = DEFAULT_CONTEXT_TOKEN_BUDGET,
    )

    data class GeneratedQuiz(
        val quizId: QuizId,
        val subjectId: SubjectId,
        val materialId: MaterialId,
        val questions: List<QuizQuestion>,
        val droppedQuestionCount: Int,
        val coverage: Double,
        val generatedAt: Instant,
    )

    suspend fun generate(request: Request): Outcome<GeneratedQuiz> =
        withGroundingRetry(retryPolicy) { strict ->
            val budget = if (strict) STRICT_CONTEXT_TOKEN_BUDGET else request.contextTokenBudget
            val context = ContextSelector.select(request.candidates, budget).chunks
            if (context.isEmpty()) {
                return@withGroundingRetry Outcome.Failure(
                    AppError.UnsupportedDocument("No extractable text for a quiz"),
                )
            }
            val effectivePolicy = if (strict) GroundingValidator.GroundingPolicy.STRICT else policy

            when (
                val responseOutcome = aiClient.generateQuiz(
                    QuizGenerationRequest(
                        userId = request.userId,
                        materialId = request.materialId,
                        context = context,
                        requestedQuestionCount = request.requestedQuestionCount,
                        difficulty = request.difficulty,
                        languageTag = request.languageTag,
                        clientRequestId = "quiz:${request.quizId.value}",
                        strictGrounding = strict,
                    ),
                )
            ) {
                is Outcome.Failure -> responseOutcome
                is Outcome.Success -> {
                    val response = responseOutcome.value
                    val flattened = response.generation.copy(
                        claims = response.questions.flatMapIndexed { index, question ->
                            listOf(
                                question.stem.copy(id = "s$index"),
                                question.explanation.copy(id = "e$index"),
                            )
                        },
                    )
                    when (val verdict = validator.validate(flattened, context, effectivePolicy)) {
                        is GroundingValidator.ValidationOutcome.Rejected ->
                            Outcome.Failure(rejectionError(verdict))

                        is GroundingValidator.ValidationOutcome.Accepted -> {
                            val byId = verdict.text.claims.associateBy { it.id }
                            val questions = mutableListOf<QuizQuestion>()
                            var dropped = 0

                            response.questions.forEachIndexed { index, raw ->
                                val stem = byId["s$index"]
                                val options = sanitizeOptions(raw.options)
                                if (stem == null || !stem.isActionable || options == null ||
                                    raw.correctIndex !in options.indices
                                ) {
                                    dropped++
                                    return@forEachIndexed
                                }
                                val explanation = byId["e$index"]
                                questions += QuizQuestion(
                                    id = QuestionId(stableId("qz_", stem.text, options.joinToString("|"))),
                                    quizId = request.quizId,
                                    ordinal = questions.size,
                                    stem = GroundedText(listOf(stem), 1.0, false, verdict.text.provenance),
                                    options = options.mapIndexed { optionIndex, text -> QuizOption("o$optionIndex", text) },
                                    correctOptionId = "o${raw.correctIndex}",
                                    explanation = GroundedText(
                                        claims = listOf(explanation ?: stem),
                                        coverage = if (explanation != null) 1.0 else 0.5,
                                        requiresHumanReview = explanation == null,
                                        provenance = verdict.text.provenance,
                                    ),
                                )
                            }

                            if (questions.size < minimumUsableQuestions) {
                                Outcome.Failure(
                                    AppError.UngroundedOutput(
                                        coverage = verdict.text.coverage,
                                        message = "Only ${questions.size} usable questions " +
                                            "(minimum $minimumUsableQuestions)",
                                        retryableShortfall = true,
                                    ),
                                )
                            } else {
                                Outcome.Success(
                                    GeneratedQuiz(
                                        quizId = request.quizId,
                                        subjectId = request.subjectId,
                                        materialId = request.materialId,
                                        questions = questions,
                                        droppedQuestionCount = dropped,
                                        coverage = verdict.text.coverage,
                                        generatedAt = clock.now(),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

    /**
     * Trims options and rejects ambiguous questions: fewer than two options, more than six, or
     * two options with identical text (auto-grading those is a coin flip).
     */
    private fun sanitizeOptions(rawOptions: List<String>): List<String>? {
        val cleaned = rawOptions.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.size < 2 || cleaned.size > 6) return null
        if (cleaned.map { it.lowercase() }.toSet().size != cleaned.size) return null
        return cleaned
    }
}
