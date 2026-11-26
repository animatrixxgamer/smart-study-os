package com.smartstudy.server.announcements

import com.smartstudy.core.common.TimeProvider
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnouncementServiceTest {

    /** Fixed clock: 2026-09-26T12:00:00Z. */
    private val nowMillis = 1790416000000L
    private val clock = TimeProvider { Instant.ofEpochMilli(nowMillis) }

    @Test
    fun `parses the JSON and filters expired entries`() {
        val raw = """
            [
              {"id":"a1","message":"Fresh news"},
              {"id":"a2","message":"Already gone","expires_at_epoch_millis":${nowMillis - 1000}},
              {"id":"a3","message":"Future news","expires_at_epoch_millis":${nowMillis + 1000}}
            ]
        """.trimIndent()
        val result = AnnouncementService(clock) { raw }.current()
        assertEquals(listOf("a1", "a3"), result.map { it.id })
    }

    @Test
    fun `malformed or missing source degrades to no announcements`() {
        assertTrue(AnnouncementService(clock) { "not json at all {" }.current().isEmpty())
        assertTrue(AnnouncementService(clock) { "" }.current().isEmpty())
        assertTrue(AnnouncementService(clock) { null }.current().isEmpty())
    }

    @Test
    fun `blank messages are dropped`() {
        val raw = """[{"id":"a1","message":"  "},{"id":"a2","message":"Real"}]"""
        assertEquals(listOf("a2"), AnnouncementService(clock) { raw }.current().map { it.id })
    }
}
