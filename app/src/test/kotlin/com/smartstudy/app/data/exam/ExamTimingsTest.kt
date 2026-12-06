package com.smartstudy.app.data.exam

import com.google.common.truth.Truth.assertThat
import com.smartstudy.app.data.region.Regions
import org.junit.Test

/**
 * The exam timer is only as good as its table: a board that falls through to [ExamTimings.FALLBACK]
 * silently gives the student a generic 60-minute paper instead of their own. These tests keep the
 * table in step with [Regions] so every country the app offers can run at its own pace.
 */
class ExamTimingsTest {

    @Test
    fun `every board offered in a country has its own timing row`() {
        val missing = Regions.COUNTRIES
            .flatMap { country -> country.boards.map { country.name to it.id } }
            .filter { (_, boardId) -> ExamTimings.BY_BOARD[boardId] == null }

        assertThat(missing).isEmpty()
    }

    @Test
    fun `every country resolves to a board rather than the fallback`() {
        val fallingBack = Regions.COUNTRIES
            .filter { it.boards.isNotEmpty() }
            .filter { ExamTimings.forCountry(it.boards.map { board -> board.id }) == ExamTimings.FALLBACK }
            .map { it.name }

        assertThat(fallingBack).isEmpty()
    }

    @Test
    fun `timings are sane and pace a trimmed run honestly`() {
        val timings = ExamTimings.BY_BOARD.values + ExamTimings.FALLBACK

        assertThat(timings).isNotEmpty()
        timings.forEach { timing ->
            assertThat(timing.minutes).isGreaterThan(0)
            assertThat(timing.questions).isGreaterThan(0)
            assertThat(timing.secondsPerQuestion).isGreaterThan(0)
            // A 12-question practice run must never be scheduled shorter than the real pace allows.
            val runMinutes = timing.runMinutes(12)
            assertThat(runMinutes).isAtLeast(1)
            assertThat(runMinutes * 60).isAtLeast(timing.secondsPerQuestion * 12)
        }
    }
}
