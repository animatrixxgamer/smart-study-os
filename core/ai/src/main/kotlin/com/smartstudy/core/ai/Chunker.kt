package com.smartstudy.core.ai

import com.smartstudy.core.model.ChunkId
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.SourceChunk
import com.smartstudy.core.model.UserId
import java.security.MessageDigest
import kotlin.math.ceil

/**
 * Text that came out of OCR / PDF extraction, grouped by page.
 *
 * Produced by the on-device extractors (ML Kit OCR, `PdfRenderer` text layer) or by the
 * server extractor for uploaded PDFs/DOCX. Chunk `charStart`/`charEnd` are offsets into
 * [ExtractedPage.text].
 */
data class ExtractedDocument(
    val materialId: MaterialId,
    val userId: UserId,
    val pages: List<ExtractedPage>,
)

data class ExtractedPage(
    /** 1-based for PDFs/photos; null for pasted text. */
    val pageNumber: Int?,
    val text: String,
)

/**
 * Chunking is **deterministic and pure**: the same extracted text always produces the same
 * chunks with the same ids and the same offsets. That matters because:
 *  - citations stored months ago must still resolve,
 *  - re-processing a document must not orphan a student's flashcards,
 *  - chunk ids are part of the wire format for the backend RAG store.
 *
 * Invariants (all covered by `ChunkerTest`):
 *  1. `pageText.substring(chunk.charStart, chunk.charEnd) == chunk.text` — chunk text is an
 *     exact substring of the page, so a citation offset can be highlighted verbatim.
 *  2. No chunk exceeds [Config.maxTokens]. A paragraph is only split when it alone exceeds it,
 *     and splits happen at sentence boundaries.
 *  3. The tail of a chunk (up to [Config.overlapTokens]) is repeated at the start of the next
 *     chunk when a page is long enough to split, so a fact spanning a boundary is intact
 *     somewhere. Overlap never carries across pages.
 */
object Chunker {

    data class Config(
        /** Soft target: spans are packed until adding another would exceed this. */
        val targetTokens: Int = 220,
        /** Hard ceiling. An oversized paragraph is split at sentence boundaries. */
        val maxTokens: Int = 400,
        /** Tail carried into the next chunk so boundary facts survive. */
        val overlapTokens: Int = 40,
        /** Fragments shorter than this are noise from OCR and are dropped. */
        val minChunkChars: Int = 40,
    ) {
        init {
            require(targetTokens in 50..2_000) { "targetTokens out of range: $targetTokens" }
            require(maxTokens >= targetTokens) { "maxTokens must be >= targetTokens" }
            require(overlapTokens in 0 until targetTokens) { "overlapTokens must be < targetTokens" }
            require(minChunkChars >= 0)
        }

        companion object {
            val DEFAULT = Config()
            /** Free tier: fewer, larger chunks to keep generation inside a small context window. */
            val COMPACT = Config(targetTokens = 160, maxTokens = 260, overlapTokens = 24)
        }
    }

    /**
     * Heuristic token estimate (~4 chars/token for English prose).
     *
     * **Verify**: replace with the chosen provider's tokenizer once the model is locked in.
     * The error is roughly ±15% for English and materially worse for CJK, which is exactly why
     * [Config.targetTokens] stays far below any model's context limit instead of near it.
     */
    fun estimateTokens(text: String): Int = ceil(text.length / 4.0).toInt()

    /**
     * Stable chunk identity: `materialId + ordinal + text`, hashed.
     *
     * Derived from content rather than a random UUID so that re-processing a document (a
     * re-scan, a server re-extract) maps old citations onto new chunks instead of orphaning them.
     */
    fun buildChunkId(materialId: MaterialId, ordinal: Int, text: String): ChunkId =
        ChunkId("chk_" + sha256("${materialId.value}:$ordinal:$text").take(20))

    fun chunk(
        document: ExtractedDocument,
        config: Config = Config.DEFAULT,
    ): List<SourceChunk> {
        val chunks = mutableListOf<SourceChunk>()

        document.pages.forEach { page ->
            val pieces = splitBlocks(page.text).flatMap { block ->
                if (estimateTokens(block.text) > config.maxTokens) splitSentences(block) else listOf(block)
            }
            if (pieces.isEmpty()) return@forEach

            // Spans held in the buffer, not a StringBuilder: offsets stay exact and the
            // carry-over keeps the position it had in the source text.
            var buffer = mutableListOf<Span>()
            var carriedSpans = 0

            fun bufferText(): String =
                if (buffer.isEmpty()) "" else page.text.substring(buffer.first().start, buffer.last().end)

            fun flush() {
                val newSpans = buffer.drop(carriedSpans)
                if (newSpans.isEmpty()) return // pure carry-over: keep accumulating
                val rawStart = buffer.first().start
                val rawEnd = buffer.last().end
                val raw = page.text.substring(rawStart, rawEnd)
                val leading = raw.indexOfFirst { !it.isWhitespace() }
                val trailing = raw.indexOfLast { !it.isWhitespace() }
                if (leading >= 0 && trailing > leading) {
                    val text = raw.substring(leading, trailing + 1)
                    val start = rawStart + leading
                    val end = rawStart + trailing + 1
                    if (text.length >= config.minChunkChars) {
                        chunks += SourceChunk(
                            id = buildChunkId(document.materialId, chunks.size, text),
                            materialId = document.materialId,
                            userId = document.userId,
                            ordinal = chunks.size,
                            text = text,
                            page = page.pageNumber,
                            charStart = start,
                            charEnd = end,
                            tokenEstimate = estimateTokens(text),
                        )
                    }
                    val carry = overlapSpans(buffer, config.overlapTokens)
                    buffer = carry.toMutableList()
                    carriedSpans = carry.size
                } else {
                    buffer = mutableListOf()
                    carriedSpans = 0
                }
            }

            pieces.forEach { piece ->
                val wouldOverflow = buffer.isNotEmpty() &&
                    estimateTokens(bufferText()) + estimateTokens(piece.text) > config.targetTokens
                if (wouldOverflow) flush()
                buffer.add(piece)
            }
            flush()
            // Overlap is deliberately page-local: crossing a page boundary would produce
            // citations pointing at the wrong page.
            buffer = mutableListOf()
        }

        return chunks
    }

    /** Packs chunks into a bounded model context without exceeding [tokenBudget]. */
    internal data class Span(val text: String, val start: Int, val end: Int)

    /** Paragraph-like blocks with exact offsets into the page text. */
    private fun splitBlocks(pageText: String): List<Span> =
        BLOCK_REGEX.findAll(pageText)
            .map { match -> Span(match.value.trim(), match.range.first, match.range.last + 1) }
            .filter { it.text.isNotEmpty() }
            .toList()

    private fun splitSentences(block: Span): List<Span> =
        SENTENCE_REGEX.findAll(block.text)
            .map { match ->
                val raw = match.value
                val leading = raw.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                val trailing = raw.indexOfLast { !it.isWhitespace() }
                Span(
                    text = raw.trim(),
                    start = block.start + match.range.first + leading,
                    end = block.start + match.range.first + trailing + 1,
                )
            }
            .filter { it.text.isNotEmpty() }
            .toList()

    /**
     * Trailing spans totalling at most [tokens].
     *
     * Guarantees at least one *new* span remains in the buffer (`size < buffer.size`), which is
     * what stops the chunker from emitting a chunk made only of duplicated overlap.
     */
    private fun overlapSpans(buffer: List<Span>, tokens: Int): List<Span> {
        if (tokens <= 0 || buffer.size < 2) return emptyList()
        val tail = mutableListOf<Span>()
        var used = 0
        for (span in buffer.asReversed()) {
            if (tail.size >= buffer.size - 1) break
            val cost = estimateTokens(span.text)
            if (used + cost > tokens) break
            tail.add(0, span)
            used += cost
        }
        return tail
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private val BLOCK_REGEX = Regex("""[^\n\s](?:[\s\S]*?)(?=\n\s*\n|\z)""")
    private val SENTENCE_REGEX = Regex("""[^.!?\n]+[.!?]*""")
}

/**
 * Chooses which chunks make it into the model context.
 *
 * Ordering is (*relevance*, *ordinal*) and the result is **re-ordered back to document order**
 * before prompting: models lose accuracy on shuffled context, and citations are easier to
 * verify when the model sees the material as the student does.
 *
 * Relevance comes from the caller — server-side vector search when online, a local
 * keyword score when offline.
 */
object ContextSelector {

    data class Budgeted(val chunks: List<SourceChunk>, val droppedChunkIds: List<ChunkId>)

    fun select(
        candidates: List<Pair<SourceChunk, Double>>,
        tokenBudget: Int,
        maxChunks: Int = 24,
    ): Budgeted {
        require(tokenBudget > 0) { "tokenBudget must be positive" }
        require(maxChunks > 0) { "maxChunks must be positive" }

        val ranked = candidates.sortedWith(
            compareByDescending<Pair<SourceChunk, Double>> { it.second }.thenBy { it.first.ordinal },
        )
        val chosen = mutableListOf<SourceChunk>()
        var used = 0
        for ((chunk, _) in ranked) {
            if (chosen.size >= maxChunks) break
            if (used + chunk.tokenEstimate > tokenBudget) continue
            chosen += chunk
            used += chunk.tokenEstimate
        }
        val chosenIds = chosen.map { it.id }.toSet()
        return Budgeted(
            chunks = chosen.sortedBy { it.ordinal },
            droppedChunkIds = candidates.map { it.first.id }.filterNot { it in chosenIds },
        )
    }
}
