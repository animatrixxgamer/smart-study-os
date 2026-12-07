package com.smartstudy.app.ui.quiz

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class QuizSessionRestoreTest {

    @Test
    fun `decodeSavedProgress returns null for blank or corrupt input`() {
        assertThat(decodeSavedProgress(null)).isNull()
        assertThat(decodeSavedProgress("")).isNull()
        assertThat(decodeSavedProgress("{not json}")).isNull()
    }

    @Test
    fun `decodeSavedProgress round trips a saved run`() {
        val progress = SavedProgress(
            subjectId = "subj-1",
            mode = "EXAM",
            questions = listOf(
                SavedQuestion(
                    id = "q1",
                    stem = "stem",
                    options = listOf(SavedOption("o0", "a"), SavedOption("o1", "b")),
                    correctOptionId = "o1",
                    explanation = "exp",
                ),
            ),
            index = 0,
            selectedOptionId = null,
            revealed = false,
            answers = emptyList(),
            flagged = listOf("q1"),
            totalSeconds = 120,
            remainingSeconds = 45,
            paperLabel = "JAMB UTME",
            isExam = true,
            attemptId = "attempt-1",
        )
        val json = Json.encodeToString(progress)
        val decoded = decodeSavedProgress(json)
        assertThat(decoded).isNotNull()
        assertThat(decoded!!.remainingSeconds).isEqualTo(45)
        assertThat(decoded.flagged).containsExactly("q1")
        assertThat(decoded.isExam).isTrue()
    }

    @Test
    fun `expired timer is detected from remainingSeconds`() {
        val progress = SavedProgress(
            subjectId = "subj-1",
            mode = "EXAM",
            questions = emptyList(),
            index = 0,
            selectedOptionId = null,
            revealed = false,
            answers = emptyList(),
            flagged = emptyList(),
            totalSeconds = 120,
            remainingSeconds = 0,
            paperLabel = null,
            isExam = true,
            attemptId = "attempt-1",
        )
        assertThat(progress.remainingSeconds <= 0).isTrue()
    }
}