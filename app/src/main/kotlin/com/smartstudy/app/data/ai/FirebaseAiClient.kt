package com.smartstudy.app.data.ai

import android.util.Base64
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.ContentBlockedException
import com.google.firebase.ai.type.FirebaseAIException
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.generationConfig
import com.smartstudy.core.ai.AiClient
import com.smartstudy.core.ai.AiTask
import com.smartstudy.core.ai.FlashcardGenerationRequest
import com.smartstudy.core.ai.FlashcardGenerationResponse
import com.smartstudy.core.ai.NoteGenerationRequest
import com.smartstudy.core.ai.NoteGenerationResponse
import com.smartstudy.core.ai.ProblemImage
import com.smartstudy.core.ai.ProblemSolver
import com.smartstudy.core.ai.QuizGenerationRequest
import com.smartstudy.core.ai.QuizGenerationResponse
import com.smartstudy.core.ai.RawClaim
import com.smartstudy.core.ai.RawCitation
import com.smartstudy.core.ai.RawFlashcard
import com.smartstudy.core.ai.RawQuizQuestion
import com.smartstudy.core.ai.SolveRequest
import com.smartstudy.core.ai.SolveResponse
import com.smartstudy.core.ai.TutorRequest
import com.smartstudy.core.ai.TutorResponse
import com.smartstudy.core.ai.TutorTurn
import com.smartstudy.core.ai.RawGeneration
import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.model.GenerationProvenance
import com.smartstudy.core.model.SourceChunk
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Direct-to-provider [AiClient] backed by Gemini through **Firebase AI Logic**.
 *
 * Why this exists: the production architecture routes all generation through our own backend
 * ([com.smartstudy.core.network.ServerAiClient]) so no provider key ever ships in the APK.
 * But that leaves every AI feature dead — "The tutor couldn't answer" — until a server is
 * deployed. Firebase AI Logic keeps the same key property (no API key in the APK: the Firebase
 * config is public by design, and provider access is gated in the Google AI console) while
 * making the AI work today.
 *
 * Policy (mirrors the architecture rule in `AiContracts.kt`):
 *  - wired only when Firebase is initialized AND the build allows direct AI calls
 *    (`BuildConfig.ALLOW_DIRECT_AI_CALLS` is `true` in debug, `false` in release);
 *  - release builds always use the server proxy;
 *  - identical citations/provenance shapes as the server contract, so the
 *    [com.smartstudy.core.ai.GroundingValidator] treats both providers identically.
 *
 * Grounding: each task receives numbered chunks `[c0] … [cN-1]` and must cite them by id.
 * Citations that do not resolve against the supplied chunks are dropped by the validator,
 * so a hallucinated citation can never look real.
 */
@Singleton
class FirebaseAiClient @Inject constructor() : AiClient {

    private val model: GenerativeModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(
                modelName = MODEL_NAME,
                generationConfig = generationConfig {
                    temperature = 0.4f
                    maxOutputTokens = 2048
                },
            )
    }

    // ---- notes -----------------------------------------------------------------------------

    override suspend fun generateNotes(request: NoteGenerationRequest): Outcome<NoteGenerationResponse> =
        generate(request.context, notesSystemPrompt(request.languageTag), notesUserPrompt(request)) { text ->
            NoteGenerationResponse(
                materialId = request.materialId,
                title = request.sourceTitle.ifBlank { firstHeadingOr(text, "Notes") },
                generation = singleClaimGeneration(AiTask.NOTES, text, request.context, request.clientRequestId),
            )
        }

    // ---- flashcards ------------------------------------------------------------------------

    override suspend fun generateFlashcards(
        request: FlashcardGenerationRequest,
    ): Outcome<FlashcardGenerationResponse> =
        generate(
            request.context,
            flashcardsSystemPrompt(request.languageTag),
            flashcardsUserPrompt(request),
        ) { text ->
            FlashcardGenerationResponse(
                cards = parseCards(text).take(request.requestedCardCount.coerceAtLeast(1)),
                generation = singleClaimGeneration(AiTask.FLASHCARDS, text, request.context, request.clientRequestId),
            )
        }

    // ---- quiz ------------------------------------------------------------------------------

    override suspend fun generateQuiz(request: QuizGenerationRequest): Outcome<QuizGenerationResponse> =
        generate(
            request.context,
            quizSystemPrompt(request.languageTag),
            quizUserPrompt(request),
        ) { text ->
            QuizGenerationResponse(
                questions = parseQuiz(text),
                generation = singleClaimGeneration(AiTask.QUIZ, text, request.context, request.clientRequestId),
            )
        }

    // ---- tutor -----------------------------------------------------------------------------

    override suspend fun answerTutorQuestion(request: TutorRequest): Outcome<TutorResponse> =
        generate(
            request.context,
            tutorSystemPrompt(request.languageTag),
            tutorUserPrompt(request),
        ) { text ->
            TutorResponse(
                answeredWithoutSources = request.context.isEmpty(),
                answer = singleClaimGeneration(AiTask.TUTOR_ANSWER, text, request.context, request.clientRequestId),
            )
        }

    // ---- solver (vision) -------------------------------------------------------------------

    override suspend fun solveProblem(request: SolveRequest): Outcome<SolveResponse> {
        val prompt = buildString {
            append(ProblemSolver.SYSTEM_PROMPT)
            append("\n\nTASK:\n")
            append(ProblemSolver.userPrompt(request.languageTag, request.question))
        }
        return complete(prompt = prompt, image = request.image) { text ->
            SolveResponse(
                problems = ProblemSolver.parse(text),
                // Not grounded in the student's material: a solution is a new answer, not a quote.
                generation = singleClaimGeneration(
                    task = AiTask.PROBLEM_SOLVE,
                    text = text,
                    context = emptyList(),
                    clientRequestId = request.clientRequestId,
                ),
            )
        }
    }

    // ---- engine ----------------------------------------------------------------------------

    /**
     * Single choke point for every Gemini call: builds the numbered, cited prompt, calls the
     * model off the main thread, and maps every failure to the shared [AppError] taxonomy.
     * No retry loop here — quota/policy rejections must surface to the UI, not be retried.
     */
    private suspend fun <T> generate(
        context: List<SourceChunk>,
        system: String,
        user: String,
        transform: (String) -> T,
    ): Outcome<T> {
        val prompt = buildString {
            append(system)
            append("\n\n")
            if (context.isEmpty()) {
                appendLine("STUDY MATERIAL: (none provided — say plainly that nothing was found in the student's material)")
            } else {
                appendLine("STUDY MATERIAL (cite as [c0], [c1], …):")
                context.forEachIndexed { index, chunk ->
                    append("[c$index] ").appendLine(chunk.text.trim())
                }
            }
            append("\nTASK:\n").append(user)
        }
        return complete(prompt = prompt, image = null, transform = transform)
    }

    /**
     * Multimodal choke point: the same error mapping as [generate], plus one optional image part.
     * The Firebase SDK converts the bytes to JPEG and attaches them as inline data, so the vision
     * request carries the page's layout — the reason the solver can read diagrams and whole
     * worksheets that an OCR-to-text flow loses.
     */
    private suspend fun <T> complete(
        prompt: String,
        image: ProblemImage?,
        transform: (String) -> T,
    ): Outcome<T> = withContext(Dispatchers.IO) {
        try {
            val response = model.generateContent(
                com.google.firebase.ai.type.content(role = "user") {
                    image?.let { inlineData(Base64.decode(it.base64, Base64.DEFAULT), it.mimeType) }
                    text(prompt)
                },
            )
            val answer = response.text
            if (answer.isNullOrBlank()) {
                Outcome.Failure(AppError.AiProvider("Empty model response"))
            } else {
                Outcome.Success(transform(answer.trim()))
            }
        } catch (blocked: ContentBlockedException) {
            Outcome.Failure(AppError.AiProvider("Blocked by safety filters"))
        } catch (notConfigured: APINotConfiguredException) {
            Outcome.Failure(AppError.AiProvider("Gemini API not enabled for this Firebase project"))
        } catch (failure: FirebaseAIException) {
            Outcome.Failure(AppError.AiProvider(failure.message ?: "AI request failed", failure))
        } catch (io: IOException) {
            Outcome.Failure(AppError.Network(io.message ?: "Network error", io))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unexpected: Throwable) {
            Outcome.Failure(AppError.Unknown(unexpected.message ?: "AI request failed", unexpected))
        }
    }

    private fun singleClaimGeneration(
        task: AiTask,
        text: String,
        context: List<SourceChunk>,
        clientRequestId: String,
    ): RawGeneration {
        val prov = GenerationProvenance(
            provider = "gemini-firebase",
            model = MODEL_NAME,
            promptTemplateId = "client-direct-${task.telemetryName}",
            promptVersion = 1,
            generatedAtEpochMillis = Instant.now().toEpochMilli(),
            contextChunkIds = context.map { it.id },
            serverRequestId = clientRequestId,
        )
        return RawGeneration(
            task = task,
            claims = listOf(RawClaim(id = "c0", text = text, citations = parseCitations(text, context))),
            provenance = prov,
        )
    }

    /**
     * Extracts the `[cN]` markers the prompt asked the model to emit and converts them to
     * citations carrying the **real** chunk ids — the validator resolves citations against
     * the supplied chunks and drops anything that does not resolve, so only genuine
     * references survive (prompt index N maps to context[N]).
     */
    private fun parseCitations(text: String, context: List<SourceChunk>): List<RawCitation> {
        if (context.isEmpty()) return emptyList()
        return Regex("\\[c(\\d+)\\]").findAll(text)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .distinct()
            .filter { it in context.indices }
            .map { RawCitation(chunkId = context[it].id.value) }
            .toList()
    }

    private fun firstHeadingOr(text: String, fallback: String): String =
        text.lineSequence()
            .firstOrNull { it.startsWith("#") }
            ?.removePrefix("#")?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: fallback

    // ---- prompts ---------------------------------------------------------------------------

    private fun notesSystemPrompt(languageTag: String) = """
        You are a study-notes assistant. Produce a concise, structured summary of the STUDY MATERIAL.
        Rules:
        1. Use ONLY facts present in the material. Cite the chunk id after each statement, e.g. [c0].
        2. If something is not in the material, do not state it.
        3. Start with a "## <title>" line, then short sections with "- " bullets.
        4. Write in language tag: $languageTag.
    """.trimIndent()

    private fun notesUserPrompt(request: NoteGenerationRequest) =
        "Summarize the material titled \"${request.sourceTitle}\" into revision notes."

    private fun flashcardsSystemPrompt(languageTag: String) = """
        You are a flashcard writer. Create flashcards that test recall of the STUDY MATERIAL.
        Rules:
        1. Only facts present in the material. End the back with its citation, e.g. [c0].
        2. Front: one question. Back: one short answer (max 30 words).
        3. Format STRICTLY as repeated blocks:
           Q: <question>
           A: <answer>
        4. Write in language tag: $languageTag.
    """.trimIndent()

    private fun flashcardsUserPrompt(request: FlashcardGenerationRequest) =
        "Write ${request.requestedCardCount} flashcards for the deck \"${request.deckName}\"."

    private fun quizSystemPrompt(languageTag: String) = """
        You are an exam writer. Write multiple-choice questions about the STUDY MATERIAL.
        Rules:
        1. Only facts present in the material; add the citation to the explanation, e.g. [c0].
        2. Exactly 4 options each, exactly one correct.
        3. Format STRICTLY as repeated blocks:
           STEM: <question>
           A) <option>
           B) <option>
           C) <option>
           D) <option>
           CORRECT: <letter>
           EXPLANATION: <one sentence>
        4. Write in language tag: $languageTag.
    """.trimIndent()

    private fun quizUserPrompt(request: QuizGenerationRequest) =
        "Write ${request.requestedQuestionCount} ${request.difficulty.name.lowercase()}-difficulty questions."

    private fun tutorSystemPrompt(languageTag: String) = """
        You are the student's personal tutor for THEIR OWN study material. Answer in language tag: $languageTag.
        Rules:
        1. Ground every factual claim in the STUDY MATERIAL and cite chunk ids like [c0] after the sentence they support.
        2. If the material does not contain the answer, say so plainly, then answer from general knowledge clearly labelled "From general knowledge:".
        3. Be concise and encouraging. Prefer short paragraphs and bullets.
    """.trimIndent()

    private fun tutorUserPrompt(request: TutorRequest): String = buildString {
        if (request.history.isNotEmpty()) {
            appendLine("CONVERSATION SO FAR:")
            request.history.takeLast(MAX_HISTORY_TURNS).forEach { turn ->
                appendLine("${if (turn.role == TutorTurn.Role.STUDENT) "Student" else "Tutor"}: ${turn.text}")
            }
            appendLine()
        }
        append("Student question: ${request.question}")
    }

    // ---- parsers ---------------------------------------------------------------------------

    /** Parses strict `Q:/A:` blocks; malformed pairs are skipped, never invented. */
    private fun parseCards(text: String): List<RawFlashcard> = buildList {
        val answerRe = Regex("^\\s*A:\\s*(.+)$", RegexOption.MULTILINE)
        val questionRe = Regex("^\\s*Q:\\s*(.+)$", RegexOption.MULTILINE)
        answerRe.findAll(text).forEach { answerMatch ->
            val question = questionRe.findAll(text.substring(0, answerMatch.range.first))
                .lastOrNull()?.groupValues?.get(1)?.trim()
            val back = answerMatch.groupValues[1].trim()
            if (!question.isNullOrBlank() && back.isNotBlank()) {
                add(
                    RawFlashcard(
                        front = RawClaim(id = "f$size", text = question),
                        back = RawClaim(id = "b$size", text = back),
                    ),
                )
            }
        }
    }

    /** Parses strict `STEM/A-D/CORRECT/EXPLANATION` blocks; incomplete questions are dropped. */
    private fun parseQuiz(text: String): List<RawQuizQuestion> {
        val stemRe = Regex("^STEM:\\s*(.+)$", RegexOption.MULTILINE)
        val correctRe = Regex("^CORRECT:\\s*([A-D])", RegexOption.MULTILINE)
        val explRe = Regex("^EXPLANATION:\\s*(.+)$", RegexOption.MULTILINE)
        val optionRe = Regex("^([A-D])\\)\\s*(.+)$", RegexOption.MULTILINE)
        val stems = stemRe.findAll(text).toList()
        return stems.mapIndexedNotNull { index, stemMatch ->
            val start = stemMatch.range.first
            val end = stems.getOrNull(index + 1)?.range?.first ?: text.length
            val block = text.substring(start, end)
            val options = optionRe.findAll(block).map { it.groupValues[2].trim() }.toList()
            val correctLetter = correctRe.find(block)?.groupValues?.get(1) ?: return@mapIndexedNotNull null
            val correctIndex = correctLetter[0] - 'A'
            if (options.size < 2 || correctIndex >= options.size) return@mapIndexedNotNull null
            RawQuizQuestion(
                stem = RawClaim(id = "q$index", text = stemMatch.groupValues[1].trim()),
                options = options,
                correctIndex = correctIndex,
                explanation = RawClaim(id = "e$index", text = explRe.find(block)?.groupValues?.get(1)?.trim() ?: ""),
            )
        }
    }

    private companion object {
        /** Fast, cheap general-purpose model — right default for a study app's free tier. */
        const val MODEL_NAME = "gemini-2.0-flash"
        const val MAX_HISTORY_TURNS = 6
    }
}
