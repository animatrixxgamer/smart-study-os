package com.smartstudy.app.data.exam

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The mock's contract: ten questions from each of the four JAMB subjects, at the real JAMB pace
 * whatever board the student picked. A mock that quietly asked a different number from one
 * subject would still "work" in the UI, so the plan is pinned here.
 */
class MockPaperTest {

    @Test
    fun `mock picks ten questions from each of the four subjects`() {
        val requests = MockPaper.requests()

        assertThat(requests).hasSize(4)
        assertThat(requests.map { it.subjectId })
            .containsExactly("english", "mathematics", "physics", "chemistry")
            .inOrder()
        requests.forEach { request ->
            assertThat(request.count).isEqualTo(10)
        }
        assertThat(requests.sumOf { it.count }).isEqualTo(40)
    }

    @Test
    fun `mock runs at the real JAMB pace, not the student's board`() {
        assertThat(MockPaper.timing.boardId).isEqualTo("jamb")
        // JAMB UTME: 180 questions in 120 minutes.
        assertThat(MockPaper.timing.secondsPerQuestion).isEqualTo(40)
        // 40 questions × 40 s = 26 min 40 s, rounded up so a run is never short.
        assertThat(MockPaper.minutes()).isEqualTo(27)
    }
}
