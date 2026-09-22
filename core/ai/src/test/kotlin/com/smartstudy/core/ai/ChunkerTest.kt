package com.smartstudy.core.ai

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.model.ChunkId
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.SourceChunk
import com.smartstudy.core.model.UserId
import org.junit.Test

/**
 * Chunking correctness matters more than it looks: chunk ids and offsets are persisted inside
 * every citation. A non-deterministic chunker silently orphans a student's flashcard sources.
 */
class ChunkerTest {

    private val materialId = MaterialId("mat-1")
    private val userId = UserId("user-1")

    private fun document(vararg pages: Pair<Int?, String>) = ExtractedDocument(
        materialId = materialId,
        userId = userId,
        pages = pages.map { ExtractedPage(it.first, it.second) },
    )

    @Test
    fun `chunk offsets point back into the original page text`() {
        val pageText = "First paragraph about cells.\n\nSecond paragraph about tissues."
        val chunks = Chunker.chunk(document(1 to pageText))

        assertThat(chunks).hasSize(1)
        val chunk = chunks.single()
        assertThat(pageText.substring(chunk.charStart, chunk.charEnd).trim()).isEqualTo(chunk.text)
        assertThat(chunk.page).isEqualTo(1)
        assertThat(chunk.ordinal).isEqualTo(0)
    }

    @Test
    fun `chunking is deterministic so stored citations keep resolving`() {
        val doc = document(1 to "Cells contain organelles. Mitochondria produce ATP for the cell.")

        val first = Chunker.chunk(doc)
        val second = Chunker.chunk(doc)

        assertThat(first.map { it.id }).containsExactlyElementsIn(second.map { it.id }).inOrder()
        assertThat(first.map { it.text }).containsExactlyElementsIn(second.map { it.text }).inOrder()
    }

    @Test
    fun `oversized paragraphs are split at sentence boundaries`() {
        val pageText = (1..40).joinToString(" ") { "Sentence number $it explains the topic in detail." }
        val config = Chunker.Config(targetTokens = 220, maxTokens = 400, overlapTokens = 40)

        val chunks = Chunker.chunk(document(1 to pageText), config)

        assertThat(chunks.size).isAtLeast(2)
        chunks.forEach { chunk ->
            // One sentence may overshoot the target, but never the hard ceiling by a whole piece.
            assertThat(chunk.tokenEstimate).isAtMost(config.targetTokens + 20)
            assertThat(chunk.text).endsWith(".")
            assertThat(chunk.text).doesNotContain("  ")
        }
    }

    @Test
    fun `no chunk is torn mid-word`() {
        val pageText = "Photosynthesis converts light energy into chemical energy stored in glucose. " +
            "It occurs in the chloroplasts of plant cells. " +
            "Chlorophyll absorbs light most strongly in the blue and red parts of the spectrum."
        val chunks = Chunker.chunk(document(1 to pageText))

        chunks.forEach { chunk ->
            assertThat(chunk.text.endsWith(" ")).isFalse()
            chunk.text.split(" ").forEach { word ->
                if (word.isNotEmpty()) assertThat(word.first().isLetterOrDigit()).isTrue()
            }
        }
    }

    @Test
    fun `content split across a boundary is duplicated into the overlap`() {
        val paragraphs = (1..6).joinToString("\n\n") { index ->
            "Paragraph $index discusses topic $index in detail. " +
                "It has a second sentence. It also has a third sentence."
        }
        val config = Chunker.Config(targetTokens = 50, maxTokens = 60, overlapTokens = 20)

        val chunks = Chunker.chunk(document(1 to paragraphs), config)
        assertThat(chunks.size).isAtLeast(2)

        val sentences = paragraphs.split(". ").map { it.trim().trimEnd('.') }
        val duplicated = sentences.count { sentence ->
            chunks.count { it.text.contains(sentence, ignoreCase = true) } > 1
        }
        assertThat(duplicated).isAtLeast(1)
    }

    @Test
    fun `whitespace-only documents produce no chunks`() {
        assertThat(Chunker.chunk(document(1 to "   \n\n   \t "))).isEmpty()
        assertThat(Chunker.chunk(document())).isEmpty()
    }

    @Test
    fun `tiny fragments below the minimum size are not emitted as chunks`() {
        val chunks = Chunker.chunk(document(1 to "Short."))
        assertThat(chunks).isEmpty()
    }

    @Test
    fun `page numbers are preserved for citation display`() {
        val chunks = Chunker.chunk(
            document(
                1 to "Alpha paragraph contains enough words to be a chunk of its own right.",
                2 to "Beta paragraph also contains enough words to survive the minimum length check.",
            ),
        )

        assertThat(chunks.map { it.page }).containsExactly(1, 2).inOrder()
        assertThat(chunks.map { it.ordinal }).containsExactly(0, 1).inOrder()
    }

    @Test
    fun `token estimate is a stable approximation`() {
        assertThat(Chunker.estimateTokens("")).isEqualTo(0)
        assertThat(Chunker.estimateTokens("abcd")).isEqualTo(1)
        assertThat(Chunker.estimateTokens("a".repeat(400))).isEqualTo(100)
    }

    // ---- context selection --------------------------------------------------------------

    private fun chunk(id: String, ordinal: Int, tokens: Int) = SourceChunk(
        id = ChunkId(id),
        materialId = materialId,
        userId = userId,
        ordinal = ordinal,
        text = "content $id",
        tokenEstimate = tokens,
    )

    @Test
    fun `context selection respects the token budget and restores document order`() {
        val candidates = listOf(
            chunk("a", 0, 100) to 0.2,
            chunk("b", 1, 100) to 0.9,
            chunk("c", 2, 100) to 0.5,
        )

        val selected = ContextSelector.select(candidates, tokenBudget = 250)

        // Selection ranks by relevance: b (0.9) and c (0.5) fit 250 tokens; a (0.2) does not.
        // The chosen set is then restored to document order: b before c.
        assertThat(selected.chunks.map { it.id.value }).containsExactly("b", "c").inOrder()
        assertThat(selected.droppedChunkIds.map { it.value }).containsExactly("a")
    }

    @Test
    fun `context selection enforces the chunk count ceiling`() {
        val candidates = (0..9).map { chunk("c$it", it, 10) to 1.0 - it * 0.01 }

        val selected = ContextSelector.select(candidates, tokenBudget = 10_000, maxChunks = 4)

        assertThat(selected.chunks).hasSize(4)
        assertThat(selected.droppedChunkIds).hasSize(6)
    }

    @Test
    fun `a single oversized chunk is skipped rather than blowing the budget`() {
        val candidates = listOf(
            chunk("huge", 0, 5_000) to 1.0,
            chunk("small", 1, 50) to 0.4,
        )

        val selected = ContextSelector.select(candidates, tokenBudget = 200)

        assertThat(selected.chunks.map { it.id.value }).containsExactly("small")
    }
}
