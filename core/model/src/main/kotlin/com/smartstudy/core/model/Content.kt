package com.smartstudy.core.model

import java.time.Instant

/**
 * Content domain: what the student uploaded, what the AI extracted, and what the AI
 * generated. All generated nodes carry [GroundedText] plus provenance.
 */

data class Subject(
    val id: SubjectId,
    val name: String,
    /** Deterministic accent index so colours are stable across devices. */
    val colorIndex: Int = 0,
    val archivedAt: Instant? = null,
    val createdAt: Instant,
)

enum class SourceKind { CAMERA_SCAN, IMAGE_UPLOAD, PDF, PASTED_TEXT, DOCX }

/** Ingest lifecycle; the UI renders each state distinctly (no silent spinners). */
enum class IngestStatus { LOCAL_ONLY, UPLOADING, EXTRACTING, EXTRACTED, FAILED, NEEDS_REVIEW }

enum class ExtractionQuality { UNKNOWN, HIGH, MEDIUM, LOW }

/**
 * A user-supplied study object.
 *
 * Privacy: [localUri] never leaves the device. The server only ever receives an
 * object-storage key issued by a presigned upload, and the raw file is retention-limited
 * (see blueprint section 10).
 */
data class SourceMaterial(
    val id: MaterialId,
    val userId: UserId,
    val subjectId: SubjectId,
    val title: String,
    val kind: SourceKind,
    val status: IngestStatus,
    val pageCount: Int? = null,
    val languageTag: String? = null,
    val extractionQuality: ExtractionQuality = ExtractionQuality.UNKNOWN,
    val localUri: String? = null,
    val remoteObjectKey: String? = null,
    val byteSize: Long? = null,
    val checksumSha256: String? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
    val lastErrorKey: String? = null,
)

/**
 * A retrievable slice of extracted text — the unit of citation and of RAG context.
 *
 * Chunking is deterministic (see `Chunker`) so chunk ids are reproducible from the
 * extracted text, which keeps citations stable across re-processing.
 */
data class SourceChunk(
    val id: ChunkId,
    val materialId: MaterialId,
    val userId: UserId,
    val ordinal: Int,
    val text: String,
    val page: Int? = null,
    val charStart: Int = 0,
    val charEnd: Int = 0,
    val tokenEstimate: Int = 0,
)

/** Extracted, grounded summary of one material. */
data class NoteDoc(
    val id: NoteId,
    val userId: UserId,
    val materialId: MaterialId,
    val subjectId: SubjectId,
    val title: String,
    val content: GroundedText,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/**
 * A single review item.
 *
 * The front/back are [GroundedText] so a student can always tap "show source".
 * [scheduling] is stored alongside so a review can be answered fully offline.
 */
data class Flashcard(
    val id: FlashcardId,
    val userId: UserId,
    val subjectId: SubjectId,
    val materialId: MaterialId?,
    val deckId: DeckId?,
    val front: GroundedText,
    val back: GroundedText,
    val tags: List<String> = emptyList(),
    val suspended: Boolean = false,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant? = null,
)

data class Deck(
    val id: DeckId,
    val userId: UserId,
    val subjectId: SubjectId,
    val name: String,
    val createdAt: Instant,
)

data class Quiz(
    val id: QuizId,
    val userId: UserId,
    val subjectId: SubjectId,
    val materialId: MaterialId,
    val title: String,
    val questions: List<QuizQuestion>,
    val createdAt: Instant,
)

data class QuizQuestion(
    val id: QuestionId,
    val quizId: QuizId,
    val ordinal: Int,
    val stem: GroundedText,
    /** Exactly one correct option is required for auto-grading in the MVP. */
    val options: List<QuizOption>,
    val correctOptionId: String,
    val explanation: GroundedText,
) {
    init {
        require(options.size in 2..6) { "A quiz question needs 2..6 options, got ${options.size}" }
        require(options.any { it.id == correctOptionId }) {
            "correctOptionId must reference one of the options"
        }
    }
}

data class QuizOption(val id: String, val text: String)

/** One graded run through a quiz. Stored server-side for GPA prediction and analytics. */
data class QuizAttempt(
    val id: AttemptId,
    val userId: UserId,
    val quizId: QuizId,
    val subjectId: SubjectId,
    val startedAt: Instant,
    val completedAt: Instant?,
    val answers: List<QuizAnswer>,
    val scorePercent: Double? = null,
)

data class QuizAnswer(
    val questionId: QuestionId,
    val selectedOptionId: String?,
    val correct: Boolean,
    val answeredAt: Instant,
    /** Milliseconds on question; used for difficulty calibration, not for shaming. */
    val durationMs: Long? = null,
)
