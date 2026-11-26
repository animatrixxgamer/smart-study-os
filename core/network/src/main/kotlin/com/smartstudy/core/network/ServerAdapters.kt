package com.smartstudy.core.network

import com.smartstudy.core.api.*

import com.smartstudy.core.ai.AiClient
import com.smartstudy.core.ai.AiTask
import com.smartstudy.core.ai.ContextSelector
import com.smartstudy.core.network.ApiMappings.toDomain
import com.smartstudy.core.network.ApiMappings.toDto
import com.smartstudy.core.network.ApiMappings.toGeneration
import com.smartstudy.core.network.ApiMappings.toQuotaSnapshot
import com.smartstudy.core.ai.FlashcardGenerationRequest
import com.smartstudy.core.ai.FlashcardGenerationResponse
import com.smartstudy.core.ai.NoteGenerationRequest
import com.smartstudy.core.ai.NoteGenerationResponse
import com.smartstudy.core.ai.ProblemSolver
import com.smartstudy.core.ai.QuizGenerationRequest
import com.smartstudy.core.ai.QuizGenerationResponse
import com.smartstudy.core.ai.SolveRequest
import com.smartstudy.core.ai.SolveResponse
import com.smartstudy.core.ai.TutorRequest
import com.smartstudy.core.ai.TutorResponse
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.map
import com.smartstudy.core.entitlement.PurchaseVerifier
import com.smartstudy.core.entitlement.QuotaSnapshot
import com.smartstudy.core.entitlement.VerificationFailure
import com.smartstudy.core.entitlement.VerificationResult
import com.smartstudy.core.model.EntitlementSnapshot
import com.smartstudy.core.model.RemoteConfig
import com.smartstudy.core.model.ScanQuotaState
import com.smartstudy.core.model.UserId
import java.time.Instant
import java.time.ZoneId

/**
 * Adapts the backend API to the AI ports.
 *
 * This is where the architecture pays off: the domain asked for an [AiClient], never for
 * "an OpenAI/Anthropic/Gemini client". Swapping providers, adding a fallback model, or moving
 * from batch to streaming changes only the server plus this mapping — no domain, UI or
 * persistence code moves.
 *
 * Only the **grounding chunks selected for this request** ride the wire, with their text:
 * the AI proxy is stateless (it stores nothing — the privacy policy promises this), so each
 * generation call must carry exactly the context the model needs. Payloads stay bounded by
 * the chunker's budget.
 */
class ServerAiClient(
    private val api: SmartStudyApi,
) : AiClient {

    override suspend fun generateNotes(request: NoteGenerationRequest): Outcome<NoteGenerationResponse> =
        safeApiCall {
            api.generateNotes(
                GenerateNotesRequest(
                    clientRequestId = request.clientRequestId,
                    materialId = request.materialId.value,
                    subjectId = request.subjectId.value,
                    sourceTitle = request.sourceTitle,
                    languageTag = request.languageTag,
                    contextChunks = request.context.map {
                        ContextChunkDto(id = it.id.value, text = it.text)
                    },
                    strictGrounding = request.strictGrounding,
                ),
            )
        }.map { dto ->
            NoteGenerationResponse(
                materialId = request.materialId,
                title = dto.title,
                generation = dto.claims.toGeneration(AiTask.NOTES, dto.provenance, dto.serverRequestId),
                serverRequestId = dto.serverRequestId,
            )
        }

    override suspend fun generateFlashcards(
        request: FlashcardGenerationRequest,
    ): Outcome<FlashcardGenerationResponse> = safeApiCall {
        api.generateFlashcards(
            GenerateFlashcardsRequest(
                clientRequestId = request.clientRequestId,
                materialId = request.materialId.value,
                deckName = request.deckName,
                requestedCardCount = request.requestedCardCount,
                languageTag = request.languageTag,
                contextChunks = request.context.map {
                    ContextChunkDto(id = it.id.value, text = it.text)
                },
                strictGrounding = request.strictGrounding,
            ),
        )
    }.map { dto ->
        FlashcardGenerationResponse(
            cards = dto.cards.map { it.toDomain() },
            generation = dto.cards.map { it.front }.toGeneration(AiTask.FLASHCARDS, dto.provenance, dto.serverRequestId),
            serverRequestId = dto.serverRequestId,
        )
    }

    override suspend fun generateQuiz(request: QuizGenerationRequest): Outcome<QuizGenerationResponse> =
        safeApiCall {
            api.generateQuiz(
                GenerateQuizRequest(
                    clientRequestId = request.clientRequestId,
                    materialId = request.materialId.value,
                    questionCount = request.requestedQuestionCount,
                    difficulty = request.difficulty.name,
                    languageTag = request.languageTag,
                    contextChunks = request.context.map {
                        ContextChunkDto(id = it.id.value, text = it.text)
                    },
                    strictGrounding = request.strictGrounding,
                ),
            )
        }.map { dto ->
            QuizGenerationResponse(
                questions = dto.questions.map { it.toDomain() },
                generation = dto.questions.map { it.stem }
                    .toGeneration(AiTask.QUIZ, dto.provenance, dto.serverRequestId),
                serverRequestId = dto.serverRequestId,
            )
        }

    /**
     * Tutor: the question, recent history and any chunks the student scanned this session go
     * to the stateless proxy; nothing about the conversation is persisted server-side.
     */
    override suspend fun answerTutorQuestion(request: TutorRequest): Outcome<TutorResponse> =
        safeApiCall {
            api.askTutor(
                TutorRequestDto(
                    clientRequestId = request.clientRequestId,
                    subjectId = request.subjectId.value,
                    question = request.question,
                    history = request.history.toDto(),
                    languageTag = request.languageTag,
                    contextChunks = request.context.map {
                        ContextChunkDto(id = it.id.value, text = it.text)
                    },
                ),
            )
        }.map { dto ->
            TutorResponse(
                answer = listOf(dto.answer).toGeneration(AiTask.TUTOR_ANSWER, dto.provenance, dto.serverRequestId),
                answeredWithoutSources = dto.answeredWithoutSources,
                serverRequestId = dto.serverRequestId,
            )
        }

    /**
     * Solver: a photographed or typed problem goes straight to the multimodal proxy. The page is
     * sent as an image, not as recognised text, so diagrams and layout survive.
     */
    override suspend fun solveProblem(request: SolveRequest): Outcome<SolveResponse> =
        safeApiCall {
            api.solveProblem(
                SolveProblemRequestDto(
                    clientRequestId = request.clientRequestId,
                    subjectId = request.subjectId.value,
                    question = request.question?.takeIf { it.isNotBlank() },
                    image = request.image?.let { SolveImageDto(mimeType = it.mimeType, base64 = it.base64) },
                    languageTag = request.languageTag,
                ),
            )
        }.map { dto ->
            SolveResponse(
                problems = ProblemSolver.parse(dto.text),
                generation = listOf(GeneratedClaimDto(text = dto.text))
                    .toGeneration(AiTask.PROBLEM_SOLVE, dto.provenance, dto.serverRequestId),
                serverRequestId = dto.serverRequestId,
            )
        }

    /** Helper used when a caller wants to trim context with the shared budget logic first. */
    fun budgetFor(chunks: List<Pair<com.smartstudy.core.model.SourceChunk, Double>>, budget: Int) =
        ContextSelector.select(chunks, budget)
}

/**
 * Server-side purchase verification and entitlement reads.
 *
 * The client must never construct an [EntitlementSnapshot] itself. Everything premium flows
 * through these two calls, so a compromised client can only make requests the server refuses.
 */
class ServerPurchaseVerifier(
    private val api: SmartStudyApi,
) : PurchaseVerifier {

    override suspend fun verify(
        userId: UserId,
        purchaseToken: String,
        productId: String,
        restored: Boolean,
    ): Outcome<VerificationResult> = safeApiCall {
        api.verifyPurchase(
            VerifyPurchaseRequest(
                purchaseToken = purchaseToken,
                productId = productId,
                restored = restored,
            ),
        )
    }.map { dto ->
        when (dto.status.lowercase()) {
            "granted" -> {
                val entitlement = dto.entitlement
                if (entitlement == null) {
                    // A "granted" without a payload is a server bug: fail closed, never guess.
                    VerificationResult.Rejected(
                        VerificationFailure.VERIFIER_UNAVAILABLE,
                        "Server reported granted without an entitlement payload",
                    )
                } else {
                    VerificationResult.Granted(entitlement.toDomain(userId))
                }
            }

            "pending" -> VerificationResult.Pending(
                retryAfter = Instant.now().plusSeconds(dto.retryAfterSeconds ?: 3_600),
            )

            else -> VerificationResult.Rejected(
                reason = when (dto.failure?.lowercase()) {
                    "token_already_claimed" -> VerificationFailure.TOKEN_ALREADY_CLAIMED
                    "revoked" -> VerificationFailure.REVOKED
                    "expired" -> VerificationFailure.EXPIRED
                    else -> VerificationFailure.INVALID_PURCHASE
                },
                detail = dto.failure ?: "unknown",
            )
        }
    }

    override suspend fun fetchEntitlement(userId: UserId): Outcome<EntitlementSnapshot> =
        safeApiCall { api.entitlement() }.map { it.toDomain(userId) }

    /** Fetches tier limits so the client's UI matches what the server will enforce. */
    suspend fun fetchRemoteConfig(): Outcome<RemoteConfig> =
        safeApiCall { api.remoteConfig() }.map { it.toDomain() }

/** Consumes one scan atomically; call this *before* requesting generation. */
    suspend fun consumeScan(
        clientRequestId: String,
        studyDayKey: String,
        zone: ZoneId,
    ): Outcome<ScanQuotaState> = safeApiCall {
        api.consumeScan(
            ConsumeScanRequest(
                clientRequestId = clientRequestId,
                studyDay = studyDayKey,
                timezone = zone.id,
            ),
        )
    }.map { it.toDomain(zone) }

    /**
     * Usage **without** consuming — this is the poll used by `RewardConfirmationUseCase` after a
     * rewarded ad, and the refresh used on screen resume. The bonus scan appears here only once
     * AdMob's signed server callback has been applied.
     */
    suspend fun fetchQuota(zone: ZoneId): Outcome<QuotaSnapshot> =
        safeApiCall { api.usage() }.map { it.toQuotaSnapshot(zone) }

}
