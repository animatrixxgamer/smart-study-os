package com.smartstudy.server.ai

import com.smartstudy.core.api.ContextChunkDto
import com.smartstudy.core.common.SystemTimeProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProxyTest {

    // ---- quote resolution ---------------------------------------------------------------

    private val chunks = listOf(
        ContextChunkDto(id = "c1", text = "Photosynthesis converts light energy into chemical energy."),
        ContextChunkDto(id = "c2", text = "The mitochondria is the powerhouse of the cell."),
    )

    @Test
    fun `quote resolves to the chunk that contains it`() {
        val citations = resolveQuotes(
            quotes = listOf("powerhouse of the cell"),
            chunks = chunks,
        )
        assertEquals(1, citations.size)
        assertEquals("c2", citations.single().chunkId)
        assertEquals("powerhouse of the cell", citations.single().quote)
    }

    @Test
    fun `quote with different whitespace still resolves`() {
        val citations = resolveQuotes(
            quotes = listOf("converts  light energy\ninto chemical energy."),
            chunks = chunks,
        )
        assertEquals("c1", citations.single().chunkId)
    }

    @Test
    fun `fabricated quote is dropped, not guessed`() {
        val citations = resolveQuotes(
            quotes = listOf("the mitochondria converts light into photosynthesis"),
            chunks = chunks,
        )
        assertTrue(citations.isEmpty())
    }

    // ---- model JSON extraction ------------------------------------------------------------

    @Test
    fun `plain JSON parses`() {
        val parsed = JsonOutput.claims(
            """{"title":"Bio","claims":[{"text":"Light becomes energy","quotes":["converts light energy"]}]}""",
        )
        assertEquals("Bio", parsed?.title)
        assertEquals(1, parsed?.claims?.size)
    }

    @Test
    fun `markdown-fenced JSON parses`() {
        val parsed = JsonOutput.flashcards(
            "```json\n{\"cards\":[{\"front\":\"Q\",\"back\":\"A\"}]}\n```",
        )
        assertEquals("Q" to "A", parsed?.single())
    }

    @Test
    fun `garbage returns null instead of throwing`() {
        assertNull(JsonOutput.claims("the model rambled instead of answering"))
        assertNull(JsonOutput.quiz("no json here"))
    }

    // ---- rate limiter ---------------------------------------------------------------------

    @Test
    fun `limiter blocks after the per-minute allowance`() = runTest {
        val limiter = RateLimiter(maxRequestsPerMinute = 3, clock = SystemTimeProvider)
        assertTrue(limiter.tryAcquire("user-a"))
        assertTrue(limiter.tryAcquire("user-a"))
        assertTrue(limiter.tryAcquire("user-a"))
        assertFalse(limiter.tryAcquire("user-a"))
        // Another account is unaffected.
        assertTrue(limiter.tryAcquire("user-b"))
    }

    @Test
    fun `blank identity never passes`() = runTest {
        val limiter = RateLimiter(maxRequestsPerMinute = 3, clock = SystemTimeProvider)
        assertFalse(limiter.tryAcquire(""))
    }
}
