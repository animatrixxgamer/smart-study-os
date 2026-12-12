package com.smartstudy.app.data.exam

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The mock's contract: the student picks the four subjects, the real JAMB paper decides how many
 * questions each one carries (60 English, 40 others), and the card may only promise what the
 * offline bank can actually serve.
 */
class MockPaperTest {

    @Test
    fun `mock asks the real JAMB count from each of the four subjects`() {
        val requests = MockPaper.requests(MockPaper.DEFAULT_SUBJECT_IDS)

        assertThat(requests).hasSize(4)
        assertThat(requests.map { it.subjectId })
            .containsExactly("english", "mathematics", "physics", "chemistry")
            .inOrder()
        // The real paper, not a per-subject guess: 60 English and 40 for the other three.
        assertThat(requests.map { it.count }).containsExactly(60, 40, 40, 40).inOrder()
        assertThat(MockPaper.totalQuestions(MockPaper.DEFAULT_SUBJECT_IDS)).isEqualTo(180)
    }

    @Test
    fun `any four subjects the student picks are accepted`() {
        val picked = listOf("english", "biology", "government", "economics")
        val requests = MockPaper.requests(picked)

        assertThat(requests.map { it.subjectId }).containsExactlyElementsIn(picked).inOrder()
        assertThat(requests.single { it.subjectId == "english" }.count).isEqualTo(60)
        assertThat(requests.filterNot { it.subjectId == "english" }.map { it.count })
            .containsExactly(40, 40, 40)
        assertThat(MockPaper.totalQuestions(picked)).isEqualTo(180)
    }

    @Test
    fun `the card tells the student only how many questions the bank can serve`() {
        val available = mapOf("english" to 1, "mathematics" to 2, "physics" to 1, "chemistry" to 1)

        val served = MockPaper.served(MockPaper.DEFAULT_SUBJECT_IDS, available)

        assertThat(served).containsExactly("english", 1, "mathematics", 2, "physics", 1, "chemistry", 1)
        assertThat(MockPaper.totalServed(MockPaper.DEFAULT_SUBJECT_IDS, available)).isEqualTo(5)
    }

    @Test
    fun `a retake reads back the same four subjects`() {
        val picked = listOf("english", "biology", "government", "economics")

        val stored = MockPaper.encodeSubjects(picked)

        assertThat(MockPaper.decodeSubjects(stored)).containsExactlyElementsIn(picked).inOrder()
        assertThat(MockPaper.decodeSubjects(null)).isEmpty()
        assertThat(MockPaper.decodeSubjects(" ")).isEmpty()
    }

    @Test
    fun `mock runs at the real JAMB pace, not the student's board`() {
        assertThat(MockPaper.timing.boardId).isEqualTo("jamb")
        // JAMB UTME: 180 questions in 120 minutes.
        assertThat(MockPaper.timing.secondsPerQuestion).isEqualTo(40)
        assertThat(MockPaper.minutes(180)).isEqualTo(120)
        // A run of one question is still rounded up so the clock never starts at zero.
        assertThat(MockPaper.minutes(1)).isEqualTo(1)
    }
}
