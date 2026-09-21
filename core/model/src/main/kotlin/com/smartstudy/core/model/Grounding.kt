package com.smartstudy.core.model

/**
 * Grounding / citation vocabulary.
 *
 * Every AI-generated artifact in this app (note, flashcard, quiz question, tutor answer)
 * is stored as a [GroundedText] rather than a bare String, so that "is this claim backed
 * by the student's own material?" is a first-class, testable property instead of a hope.
 */

/** Where a claim came from. References a [SourceChunk] the user actually uploaded. */
data class Citation(
    val chunkId: ChunkId,
    val materialId: MaterialId,
    /** 1-based page for PDFs/images; null for pasted text. */
    val page: Int? = null,
    /** Verbatim span copied from the chunk, used to verify the citation is real. */
    val quote: String? = null,
    /** Offsets into [SourceChunk.text] when the span could be located. */
    val charStart: Int? = null,
    val charEnd: Int? = null,
)

/**
 * How well a generated claim is supported by its citations.
 *
 * The UI must surface [UNSUPPORTED] and [PARTIAL] rather than silently presenting
 * them as fact — this is both a product-trust and an academic-integrity requirement.
 */
enum class SupportLevel {
    /** A verbatim quote exists in the cited chunk at the cited offsets. */
    VERIFIED_QUOTE,

    /** No verbatim quote, but high lexical/semantic overlap with the cited chunk. */
    SUPPORTED_PARAPHRASE,

    /** Citation resolves, overlap is weak: model likely extrapolated. */
    PARTIAL,

    /** No citation, or citation does not resolve to any supplied chunk. */
    UNSUPPORTED,
}

data class GroundedClaim(
    val id: String,
    val text: String,
    val citations: List<Citation> = emptyList(),
    val support: SupportLevel = SupportLevel.UNSUPPORTED,
    /** Model or validator confidence in [0,1]; shown as a subtle indicator, never as "truth". */
    val confidence: Double = 0.0,
) {
    val isActionable: Boolean
        get() = support == SupportLevel.VERIFIED_QUOTE || support == SupportLevel.SUPPORTED_PARAPHRASE
}

/**
 * A validated, partially-grounded block of generated text.
 *
 * [coverage] = share of claims that are [GroundedClaim.isActionable]. Generation is
 * rejected (see `GroundingPolicy`) when coverage falls below the configured floor.
 */
data class GroundedText(
    val claims: List<GroundedClaim>,
    val coverage: Double,
    /** True when at least one claim needs the student to double-check against the source. */
    val requiresHumanReview: Boolean,
    /** Model/prompt/pipeline version, for reproducing and auditing outputs. */
    val provenance: GenerationProvenance,
) {
    val plainText: String get() = claims.joinToString("\n") { it.text }
}

/** Auditing metadata stored with every generated artifact. */
data class GenerationProvenance(
    val provider: String,
    val model: String,
    val promptTemplateId: String,
    val promptVersion: Int,
    val generatedAtEpochMillis: Long,
    /** Ids of the chunks that were actually placed in the model context. */
    val contextChunkIds: List<ChunkId>,
    /** Server-side request id, for support tickets and abuse investigation. */
    val serverRequestId: String? = null,
)
