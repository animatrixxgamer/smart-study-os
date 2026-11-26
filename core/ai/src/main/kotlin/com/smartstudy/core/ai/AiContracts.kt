package com.smartstudy.core.ai

import com.smartstudy.core.common.Outcome
import com.smartstudy.core.model.ChunkId
import com.smartstudy.core.model.GenerationProvenance
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.NoteId
import com.smartstudy.core.model.QuizQuestion
import com.smartstudy.core.model.SourceChunk
import com.smartstudy.core.model.SubjectId
import com.smartstudy.core.model.UserId
import java.time.Instant

/**
 * ## Architectural rule: the app never talks to an AI provider directly.
 *
 * Every generation call goes through **our** backend, which:
 *  1. holds the provider credential (so no API key ever ships in the APK),
 *  2. consumes the scan/generation quota *before* calling the provider,
 *  3. rate-limits per user/tier and blocks abusive accounts,
 *  4. logs provider latency/cost to our own dashboards,
 *  5. can swap models or add a provider fallback without an app release.
 *
 * [AiClient] therefore has one production implementation: a Retrofit-backed server proxy
 * (module `:core:network`). A direct-to-provider implementation may exist only behind a
 * debug flag for local development, and must be excluded from release builds.
 *
 * Everything in this file is provider-neutral: no vendor SDK types leak into the domain.
 */

/** Which generated artifact was requested. Maps 1:1 to backend routes in blueprint section 7. */
enum class AiTask(val telemetryName: String) {
    NOTES("notes"),
    FLASHCARDS("flashcards"),
    QUIZ("quiz"),
    TUTOR_ANSWER("tutor"),

    /** Photo/typed problem → worked solution (see [ProblemSolver]). */
    PROBLEM_SOLVE("solve"),
}

/** Raw model output, before grounding validation. Never rendered directly. */
data class RawGeneration(
    val task: AiTask,
    val claims: List<RawClaim>,
    val provenance: GenerationProvenance,
    /** Provider-reported token usage, for cost monitoring (no user content). */
    val usage: AiUsage = AiUsage(),
) {
    companion object {
        /** For quiz: each question is a claim whose text is the stem. */
        fun single(task: AiTask, text: String, provenance: GenerationProvenance) =
            RawGeneration(task, listOf(RawClaim(id = "c0", text = text)), provenance)
    }
}

data class RawUsage(val inputTokens: Int = 0, val outputTokens: Int = 0)

typealias AiUsage = RawUsage

/** One atomic claim with the citations the model attributed to it. */
data class RawClaim(
    val id: String,
    val text: String,
    val citations: List<RawCitation> = emptyList(),
    val confidence: Double = 0.0,
)

/**
 * A citation as *emitted by the model*. [chunkId] is untrusted input: it is looked up
 * against the chunks we actually supplied, and dropped if it does not resolve. A model that
 * invents plausible-looking ids must not be able to produce a citation that "looks real".
 */
data class RawCitation(
    val chunkId: String,
    /** Verbatim span claimed to exist in the chunk. Verified by [GroundingValidator]. */
    val quote: String? = null,
)

// ---- notes -----------------------------------------------------------------------------

data class NoteGenerationRequest(
    val userId: UserId,
    val subjectId: SubjectId,
    val materialId: MaterialId,
    val requestedNoteId: NoteId,
    /** Chunks selected for context (already budgeted by [ContextSelector]). */
    val context: List<SourceChunk>,
    val sourceTitle: String,
    val languageTag: String,
    val clientRequestId: String,
    /**
     * Set on the automatic retry after a grounding rejection. The backend tightens the
     * prompt ("cite only what you can quote verbatim; omit anything else") instead of us
     * hoping a temperature change fixes hallucination.
     */
    val strictGrounding: Boolean = false,
)

data class NoteGenerationResponse(
    val materialId: MaterialId,
    val title: String,
    val generation: RawGeneration,
    val serverRequestId: String? = null,
)

// ---- flashcards ------------------------------------------------------------------------

data class FlashcardGenerationRequest(
    val userId: UserId,
    val materialId: MaterialId,
    val context: List<SourceChunk>,
    val deckName: String,
    /** Free tier is capped server-side; the client only *requests* a count. */
    val requestedCardCount: Int,
    val languageTag: String,
    val clientRequestId: String,
    val strictGrounding: Boolean = false,
)

data class RawFlashcard(
    val front: RawClaim,
    val back: RawClaim,
)

data class FlashcardGenerationResponse(
    val cards: List<RawFlashcard>,
    val generation: RawGeneration,
    val serverRequestId: String? = null,
)

// ---- quizzes ---------------------------------------------------------------------------

data class QuizGenerationRequest(
    val userId: UserId,
    val materialId: MaterialId,
    val context: List<SourceChunk>,
    val requestedQuestionCount: Int,
    val difficulty: Difficulty = Difficulty.MIXED,
    val languageTag: String,
    val clientRequestId: String,
    val strictGrounding: Boolean = false,
) {
    enum class Difficulty { EASY, MIXED, HARD }
}

/** Provider-neutral question shape; mapped to the [QuizQuestion] domain type after validation. */
data class RawQuizQuestion(
    val stem: RawClaim,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: RawClaim,
)

data class QuizGenerationResponse(
    val questions: List<RawQuizQuestion>,
    val generation: RawGeneration,
    val serverRequestId: String? = null,
)

// ---- tutor -----------------------------------------------------------------------------

data class TutorTurn(val role: Role, val text: String) {
    enum class Role { STUDENT, TUTOR }
}

data class TutorRequest(
    val userId: UserId,
    val subjectId: SubjectId,
    /** Chunks retrieved for *this* question — retrieval happens server-side. */
    val context: List<SourceChunk>,
    val question: String,
    /** Last N turns only; the server truncates and re-budgets context. */
    val history: List<TutorTurn> = emptyList(),
    val languageTag: String,
    val clientRequestId: String,
)

data class TutorResponse(
    val answer: RawGeneration,
    /** True when retrieval found nothing usable: the answer must be labelled as general. */
    val answeredWithoutSources: Boolean,
    val serverRequestId: String? = null,
)

// ---- problem solving (vision) -----------------------------------------------------------

/**
 * A photo of a problem. Base64 keeps the contract pure-JVM and transport-agnostic; the app
 * downscales before encoding and the server rejects oversized payloads.
 */
data class ProblemImage(
    val mimeType: String,
    val base64: String,
)

/**
 * Solver request: a photo, a typed question, or both. Nothing here is grounded in the student's
 * scanned material — solving is about the page in front of them, not their notes — so no
 * [SourceChunk] context is carried and the answer is never presented as a citation.
 */
data class SolveRequest(
    val userId: UserId,
    val subjectId: SubjectId,
    val question: String? = null,
    val image: ProblemImage? = null,
    val languageTag: String,
    val clientRequestId: String,
)

data class SolveResponse(
    /** Parsed `PROBLEM / ANSWER / WORKING` blocks; at least one entry for a non-empty answer. */
    val problems: List<SolvedProblem>,
    val generation: RawGeneration,
    val serverRequestId: String? = null,
)

// ---- the port --------------------------------------------------------------------------

/**
 * Server-proxied generation port. Implementations must:
 *  - be cancellation-safe (structured concurrency, no detached jobs),
 *  - surface [com.smartstudy.core.common.AppError.QuotaExceeded] distinctly so the UI can
 *    offer an upgrade rather than a generic retry,
 *  - never retry a request that was rejected for quota/policy reasons.
 */
interface AiClient {
    suspend fun generateNotes(request: NoteGenerationRequest): Outcome<NoteGenerationResponse>
    suspend fun generateFlashcards(request: FlashcardGenerationRequest): Outcome<FlashcardGenerationResponse>
    suspend fun generateQuiz(request: QuizGenerationRequest): Outcome<QuizGenerationResponse>
    suspend fun answerTutorQuestion(request: TutorRequest): Outcome<TutorResponse>

    /**
     * Solves the problems on a photographed page (or a typed question). Multimodal by design:
     * the image itself goes to the model, so diagrams, charts and layout survive the trip.
     */
    suspend fun solveProblem(request: SolveRequest): Outcome<SolveResponse>
}

/** Timestamp helper so pipelines stay testable. */
internal fun provenance(
    provider: String,
    model: String,
    templateId: String,
    version: Int,
    now: Instant,
    chunkIds: List<ChunkId>,
    serverRequestId: String? = null,
): GenerationProvenance = GenerationProvenance(
    provider = provider,
    model = model,
    promptTemplateId = templateId,
    promptVersion = version,
    generatedAtEpochMillis = now.toEpochMilli(),
    contextChunkIds = chunkIds,
    serverRequestId = serverRequestId,
)
