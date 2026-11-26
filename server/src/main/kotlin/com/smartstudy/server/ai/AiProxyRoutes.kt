package com.smartstudy.server.ai

import com.smartstudy.core.api.CitationDto
import com.smartstudy.core.api.ContextChunkDto
import com.smartstudy.core.api.GeneratedClaimDto
import com.smartstudy.core.api.GenerateFlashcardsRequest
import com.smartstudy.core.api.GenerateFlashcardsResponse
import com.smartstudy.core.api.GenerateNotesRequest
import com.smartstudy.core.api.GenerateNotesResponse
import com.smartstudy.core.api.GenerateQuizRequest
import com.smartstudy.core.api.GenerateQuizResponse
import com.smartstudy.core.api.ProvenanceDto
import com.smartstudy.core.api.RawFlashcardDto
import com.smartstudy.core.api.RawQuizQuestionDto
import com.smartstudy.core.api.SolveProblemRequestDto
import com.smartstudy.core.api.SolveProblemResponseDto
import com.smartstudy.core.ai.ProblemSolver
import com.smartstudy.core.api.TutorRequestDto
import com.smartstudy.core.api.TutorResponseDto
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.server.auth.AuthService
import com.smartstudy.server.auth.authenticate
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * **The AI backend** — a stateless proxy in front of Google Gemini.
 *
 * Why this exists: the Gemini key must never ship in the APK, and the free quota must not be
 * burnable by someone reusing the committed google-services config. Every generation call from
 * the app lands here, where it is (a) authenticated with our session token (added by the JWT
 * middleware when it lands; until then the token is still required to be present), (b)
 * rate-limited per account, and (c) executed against one shared, versioned prompt.
 *
 * Statelessness is the privacy property: the student's text lives only inside the lifetime of
 * one request — it is forwarded to Gemini, the answer is parsed, and both are dropped. No
 * database, no logs with content (only lengths and outcome codes). This is exactly what the
 * published privacy policy promises.
 */
fun Route.aiProxyRoutes(
    gateway: GeminiGateway,
    limiter: RateLimiter,
    clock: TimeProvider,
    authService: AuthService,
) {
    /**
     * Shared preflight: authenticate (same bearer-token scheme as the sync routes), rate-limit
     * per account, call the provider, respond honestly on failure.
     */
    suspend fun ApplicationCall.completeOrError(
        prompt: String,
        systemInstruction: String,
        temperature: Double,
        image: GeminiImage? = null,
    ): GeminiCompletion? {
        val userId = authenticate(this, authService)
        if (userId == null) {
            respond(HttpStatusCode.Unauthorized, mapOf("code" to "unauthenticated"))
            return null
        }
        if (!limiter.tryAcquire(userId)) {
            respond(HttpStatusCode.TooManyRequests, mapOf("code" to "ai_rate_limited"))
            return null
        }
        val completion = gateway.complete(
            prompt = prompt,
            systemInstruction = systemInstruction,
            temperature = temperature,
            image = image,
        )
        if (completion == null) {
            respond(HttpStatusCode.BadGateway, mapOf("code" to "ai_provider_unavailable"))
        }
        return completion
    }

    fun provenance(
        completion: GeminiCompletion,
        chunks: List<ContextChunkDto>,
    ) = ProvenanceDto(
        provider = "google",
        model = completion.model,
        promptTemplateId = "server-proxy",
        promptVersion = 1,
        generatedAtEpochMillis = clock.now().toEpochMilli(),
        contextChunkIds = chunks.map { it.id },
        inputTokens = completion.inputTokens,
        outputTokens = completion.outputTokens,
    )

    suspend fun ApplicationCall.requireValidContext(chunks: List<ContextChunkDto>): Boolean {
        if (chunks.isEmpty() || chunks.sumOf { it.text.length } > MAX_CONTEXT_CHARS) {
            respond(HttpStatusCode.BadRequest, mapOf("code" to "invalid_context"))
            return false
        }
        return true
    }

    post("/v1/generate/notes") {
        val request = call.receive<GenerateNotesRequest>()
        val chunks = request.contextChunks
        if (!call.requireValidContext(chunks)) return@post
        val completion = call.completeOrError(
            prompt = Prompts.notes(request.sourceTitle, request.languageTag, chunks),
            systemInstruction = Prompts.GROUNDING_SYSTEM,
            temperature = 0.3,
        ) ?: return@post
        val parsed = JsonOutput.claims(completion.text) ?: run {
            call.respond(HttpStatusCode.BadGateway, mapOf("code" to "ai_unparseable"))
            return@post
        }
        call.respond(
            GenerateNotesResponse(
                title = parsed.title ?: request.sourceTitle,
                claims = parsed.claims.map { (text, quotes) ->
                    GeneratedClaimDto(text = text, citations = resolveQuotes(quotes, chunks))
                },
                provenance = provenance(completion, chunks),
                serverRequestId = request.clientRequestId,
            ),
        )
    }

    post("/v1/generate/flashcards") {
        val request = call.receive<GenerateFlashcardsRequest>()
        val chunks = request.contextChunks
        if (!call.requireValidContext(chunks)) return@post
        val completion = call.completeOrError(
            prompt = Prompts.flashcards(request.deckName, request.requestedCardCount, request.languageTag, chunks),
            systemInstruction = Prompts.GROUNDING_SYSTEM,
            temperature = 0.4,
        ) ?: return@post
        val parsed = JsonOutput.flashcards(completion.text)
        if (parsed.isNullOrEmpty()) {
            call.respond(HttpStatusCode.BadGateway, mapOf("code" to "ai_unparseable"))
            return@post
        }
        call.respond(
            GenerateFlashcardsResponse(
                cards = parsed.map { (front, back) ->
                    RawFlashcardDto(front = GeneratedClaimDto(text = front), back = GeneratedClaimDto(text = back))
                },
                cardsAllowed = parsed.size,
                provenance = provenance(completion, chunks),
                serverRequestId = request.clientRequestId,
            ),
        )
    }

    post("/v1/generate/quiz") {
        val request = call.receive<GenerateQuizRequest>()
        val chunks = request.contextChunks
        if (!call.requireValidContext(chunks)) return@post
        val completion = call.completeOrError(
            prompt = Prompts.quiz(request.questionCount, request.languageTag, chunks),
            systemInstruction = Prompts.GROUNDING_SYSTEM,
            temperature = 0.5,
        ) ?: return@post
        val parsed = JsonOutput.quiz(completion.text)
        if (parsed.isNullOrEmpty()) {
            call.respond(HttpStatusCode.BadGateway, mapOf("code" to "ai_unparseable"))
            return@post
        }
        call.respond(
            GenerateQuizResponse(
                questions = parsed.map { question ->
                    RawQuizQuestionDto(
                        stem = GeneratedClaimDto(text = question.stem),
                        options = question.options,
                        correctIndex = question.correctIndex,
                        explanation = GeneratedClaimDto(text = question.explanation),
                    )
                },
                provenance = provenance(completion, chunks),
                serverRequestId = request.clientRequestId,
            ),
        )
    }

    post("/v1/tutor/ask") {
        val request = call.receive<TutorRequestDto>()
        val history = request.history.takeLast(12)
        val completion = call.completeOrError(
            prompt = Prompts.tutor(
                question = request.question,
                history = history.joinToString("\n") { "${it.role}: ${it.text}" },
                chunks = request.contextChunks,
            ),
            systemInstruction = Prompts.TUTOR_SYSTEM,
            temperature = 0.4,
        ) ?: return@post
        val answerText = completion.text.trim()
        if (answerText.isEmpty()) {
            call.respond(HttpStatusCode.BadGateway, mapOf("code" to "ai_unparseable"))
            return@post
        }
        call.respond(
            TutorResponseDto(
                answer = GeneratedClaimDto(text = answerText),
                answeredWithoutSources = request.contextChunks.isEmpty(),
                provenance = provenance(completion, request.contextChunks),
                serverRequestId = request.clientRequestId,
            ),
        )
    }

    /**
     * Solver: the photo goes to the multimodal model as an image, **not** through OCR.
     *
     * This is the whole point of the endpoint. Text extraction throws away exactly the context the
     * hard questions need — the labelled diagram, the chart axis, the multiple-choice options, the
     * page layout that says "question 4 continues on the next page". A byte payload costs more, but
     * it is what lets the solver answer word problems, whole worksheets and chemistry questions
     * that an OCR-then-calculator tool cannot.
     *
     * Same auth, rate limit and quota story as every other generation route; the client consumes
     * its solve allowance through `/v1/usage/scan` before calling this.
     */
    post("/v1/solve") {
        val request = call.receive<SolveProblemRequestDto>()
        val question = request.question?.takeIf { it.isNotBlank() }
        val image = request.image?.let { dto ->
            if (dto.base64.length > MAX_IMAGE_BASE64_CHARS) {
                call.respond(HttpStatusCode.PayloadTooLarge, mapOf("code" to "image_too_large"))
                return@post
            }
            if (!dto.mimeType.startsWith("image/")) {
                call.respond(HttpStatusCode.BadRequest, mapOf("code" to "invalid_image"))
                return@post
            }
            GeminiImage(mimeType = dto.mimeType, base64 = dto.base64)
        }
        if (question == null && image == null) {
            call.respond(HttpStatusCode.BadRequest, mapOf("code" to "invalid_request"))
            return@post
        }
        val completion = call.completeOrError(
            prompt = ProblemSolver.userPrompt(request.languageTag, question),
            systemInstruction = ProblemSolver.SYSTEM_PROMPT,
            // Low temperature: a worked solution should be reproduced, not improvised.
            temperature = 0.2,
            image = image,
        ) ?: return@post
        val solution = completion.text.trim()
        if (solution.isEmpty()) {
            call.respond(HttpStatusCode.BadGateway, mapOf("code" to "ai_unparseable"))
            return@post
        }
        call.respond(
            SolveProblemResponseDto(
                text = solution,
                provenance = provenance(completion, emptyList()),
                serverRequestId = request.clientRequestId,
            ),
        )
    }
}

private const val MAX_CONTEXT_CHARS = 60_000

/**
 * ~8 MB of base64 ≈ 6 MB of JPEG. The app downscales to well under this; the cap only exists so a
 * malicious or broken client cannot push a huge body through the shared provider quota.
 */
private const val MAX_IMAGE_BASE64_CHARS = 8_000_000

private val log = org.slf4j.LoggerFactory.getLogger("AiProxy")

/**
 * Attributes each model-claimed quote to the chunk that actually contains it (whitespace/
 * case tolerant). The client's grounding validator re-verifies the quote against that chunk
 * and fabricates nothing it cannot verify — so an unresolvable quote is DROPPED here rather
 * than shipped with a guessed chunk id (which the client would rightly reject as fabricated).
 */
internal fun resolveQuotes(quotes: List<String>, chunks: List<ContextChunkDto>): List<CitationDto> =
    quotes.mapNotNull { quote ->
        val needle = quote.trim().replace(Regex("\\s+"), " ")
        if (needle.isEmpty()) return@mapNotNull null
        val owner = chunks.firstOrNull { chunk ->
            chunk.text.replace(Regex("\\s+"), " ").contains(needle, ignoreCase = true)
        } ?: return@mapNotNull null
        CitationDto(chunkId = owner.id, quote = quote.trim())
    }

/** Per-minute limiter keyed by the authenticated user id (never by raw tokens). */
class RateLimiter(
    // Default sits below the Gemini free tier (~15 req/min per key) so the provider's
    // quota never becomes the first thing a user hits.
    private val maxRequestsPerMinute: Int = 12,
    private val clock: TimeProvider,
) {
    private data class Window(val minuteStart: Long, var count: Int)

    private val mutex = Mutex()
    private val windows = ConcurrentHashMap<String, Window>()

    suspend fun tryAcquire(userId: String): Boolean {
        if (userId.isBlank()) return false
        val bucket = userId
        val nowMinute = clock.now().epochSecond / 60
        return mutex.withLock {
            val window = windows.compute(bucket) { _, existing ->
                if (existing == null || existing.minuteStart != nowMinute) Window(nowMinute, 0) else existing
            } ?: return false
            when {
                window.count >= maxRequestsPerMinute -> false
                else -> {
                    window.count += 1
                    if (windows.size > 10_000) {
                        windows.entries.removeIf { it.value.minuteStart < nowMinute }
                    }
                    true
                }
            }
        }
    }
}

/**
 * One Gemini REST call, parsed. The HttpClient is shared (connection pooling) and injected by
 * the module — the same client the JWKS fetch uses. Concurrency is capped so a burst of
 * requests cannot blow through the provider quota in a second.
 */
class GeminiGateway(
    private val httpClient: HttpClient,
    private val apiKey: String,
    private val model: String = "gemini-2.0-flash",
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val concurrency = Semaphore(8)

    suspend fun complete(
        prompt: String,
        systemInstruction: String,
        temperature: Double,
        image: GeminiImage? = null,
    ): GeminiCompletion? = concurrency.withPermit {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val payload = buildJsonObject {
            put("contents", buildJsonContents(prompt, image))
            put("systemInstruction", buildJsonContents(systemInstruction))
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", temperature)
                    // Thinking-capable models spend this budget on reasoning before the
                    // answer — 2048 truncated their JSON mid-object.
                    put("maxOutputTokens", 8192)
                },
            )
        }
        val response = try {
            httpClient.post(url) {
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
        } catch (_: Exception) {
            return@withPermit null
        }
        if (!response.status.isSuccess()) {
            // Surface the provider's own error — without this a bad key or a retired model
            // looks like a generic "provider unavailable" and is undebuggable from logs.
            log.warn("gemini_error status={} body={}", response.status.value, response.bodyAsText().take(500))
            return@withPermit null
        }
        parse(response.bodyAsText())
    }

    private fun buildJsonContents(text: String, image: GeminiImage? = null) = buildJsonObject {
        put("parts", buildJsonParts(text, image))
    }

    /**
     * Multimodal parts: the instruction text plus, when present, the photo as inline base64 —
     * the Gemini REST shape (`inlineData.mimeType` + `inlineData.data`).
     */
    private fun buildJsonParts(text: String, image: GeminiImage? = null) =
        kotlinx.serialization.json.buildJsonArray {
            add(buildJsonObject { put("text", text) })
            if (image != null) {
                add(
                    buildJsonObject {
                        put(
                            "inlineData",
                            buildJsonObject {
                                put("mimeType", image.mimeType)
                                put("data", image.base64)
                            },
                        )
                    },
                )
            }
        }

    private fun parse(body: String): GeminiCompletion? {
        return try {
            val root = json.parseToJsonElement(body).jsonObject
            val candidates = root["candidates"]?.jsonArray ?: return null
            val content = candidates.firstOrNull()?.jsonObject?.get("content") as? JsonObject ?: return null
            // Thinking models interleave thought parts (no "text" field) with answer parts:
            // concatenate ALL text-bearing parts instead of reading only the first.
            val text = content["parts"]?.jsonArray
                ?.mapNotNull { it as? JsonObject }
                ?.mapNotNull { (it["text"] as? JsonPrimitive)?.content }
                ?.joinToString("")
                ?.trim()
                .orEmpty()
            if (text.isEmpty()) {
                log.warn(
                    "gemini_empty_text finishReason={}",
                    candidates.firstOrNull()?.jsonObject?.get("finishReason") ?: "unknown",
                )
                return null
            }
            val usage = root["usageMetadata"] as? JsonObject
            GeminiCompletion(
                text = text,
                model = model,
                inputTokens = usage?.get("promptTokenCount")?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                outputTokens = usage?.get("candidatesTokenCount")?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** One inline image for a multimodal Gemini call. */
data class GeminiImage(val mimeType: String, val base64: String)

data class GeminiCompletion(
    val text: String,
    val model: String,
    val inputTokens: Int,
    val outputTokens: Int,
)

/** Versioned prompts: one place to iterate on grounding quality. */
object Prompts {
    const val GROUNDING_SYSTEM =
        "You help a student study from THEIR OWN material. Use only the provided source text. " +
            "Never invent facts. If the source is insufficient, say so plainly. " +
            "Reply with strict JSON only, no markdown fences, no commentary."

    const val TUTOR_SYSTEM =
        "You are a patient study tutor. Ground every claim in the student's own scanned material " +
            "when it is provided; when it is not, say the answer is general knowledge. Be concise, " +
            "use short paragraphs and lists. Reply in plain text."

    fun notes(title: String, languageTag: String, chunks: List<ContextChunkDto>) = """
        |Study language: $languageTag.
        |Rewrite the student's material below into clean revision notes titled "$title".
        |Produce 5-12 claims that each stand alone, in the source's own terms.
        |JSON shape: {"title": string, "claims": [{"text": string, "quotes": [string]}]}
        |Each quote must be a verbatim substring of the source supporting that claim.
        |
        |SOURCE:
        |${chunks.joinToString("\n\n") { it.text }}
    """.trimMargin()

    fun flashcards(deckName: String, count: Int, languageTag: String, chunks: List<ContextChunkDto>) = """
        |Study language: $languageTag.
        |Create up to $count flashcards for the deck "$deckName" from the source below.
        |Fronts ask; backs answer using only the source's facts.
        |JSON shape: {"cards": [{"front": string, "back": string}]}
        |
        |SOURCE:
        |${chunks.joinToString("\n\n") { it.text }}
    """.trimMargin()

    fun quiz(count: Int, languageTag: String, chunks: List<ContextChunkDto>) = """
        |Study language: $languageTag.
        |Write $count multiple-choice questions strictly from the source below.
        |JSON shape: {"questions": [{"stem": string, "options": [string, string, string, string], "correctIndex": int, "explanation": string}]}
        |
        |SOURCE:
        |${chunks.joinToString("\n\n") { it.text }}
    """.trimMargin()

    fun tutor(question: String, history: String, chunks: List<ContextChunkDto>) = buildString {
        if (chunks.isNotEmpty()) {
            appendLine("The student's own material (ground answers in it when relevant):")
            appendLine(chunks.joinToString("\n\n") { it.text })
            appendLine()
        }
        if (history.isNotBlank()) appendLine("Conversation so far:\n$history\n")
        append("Question: $question")
    }
}

/** Tolerant JSON extraction from the model output. */
object JsonOutput {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Parsed(val title: String?, val claims: List<Pair<String, List<String>>>)

    fun claims(text: String): Parsed? = runCatching {
        val root = json.parseToJsonElement(extract(text)).jsonObject
        val title = (root["title"] as? JsonPrimitive)?.content
        val claims = root["claims"]?.jsonArray?.mapNotNull { element ->
            val obj = element.jsonObject
            val claimText = (obj["text"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val quotes = obj["quotes"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
            claimText to quotes
        }.orEmpty()
        if (claims.isEmpty()) null else Parsed(title, claims)
    }.getOrNull()

    fun flashcards(text: String): List<Pair<String, String>>? = runCatching {
        val root = json.parseToJsonElement(extract(text)).jsonObject
        root["cards"]?.jsonArray?.mapNotNull { element ->
            val obj = element.jsonObject
            val front = (obj["front"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val back = (obj["back"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            front to back
        }
    }.getOrNull()

    data class QuizQuestion(
        val stem: String,
        val options: List<String>,
        val correctIndex: Int,
        val explanation: String,
    )

    fun quiz(text: String): List<QuizQuestion>? = runCatching {
        val root = json.parseToJsonElement(extract(text)).jsonObject
        root["questions"]?.jsonArray?.mapNotNull { element ->
            val obj = element.jsonObject
            val stem = (obj["stem"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val options = obj["options"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
            val correct = obj["correctIndex"]?.jsonPrimitive?.content?.toIntOrNull() ?: return@mapNotNull null
            val explanation = (obj["explanation"] as? JsonPrimitive)?.content ?: ""
            QuizQuestion(stem, options, correct, explanation)
        }
    }.getOrNull()

    /** Strips markdown fences the model sometimes adds despite instructions. */
    private fun extract(text: String): String {
        val trimmed = text.trim()
        if (trimmed.startsWith("```")) {
            return trimmed.removePrefix("```json").removePrefix("```").substringBeforeLast("```").trim()
        }
        return trimmed
    }
}
