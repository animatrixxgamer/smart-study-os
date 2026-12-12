package com.smartstudy.app.data.repo

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.database.PastQuestionEntity
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/**
 * Guards the two things a repeat practice does: it shuffles the options, and it skips the
 * questions served by the newest offline quizzes while still filling a full paper.
 *
 * The row-id test guards the overwrite bug: `quiz_questions.id` is a primary key with REPLACE,
 * so two quizzes holding the same bank question must use different row ids.
 */
class PastQuestionOfflinePracticeTest {

    private val optionsJson = """
        [{"id":"A","text":"one"},{"id":"B","text":"two"},
         {"id":"C","text":"three"},{"id":"D","text":"four"}]
    """.trimIndent()

    private fun bankQuestion(id: String): PastQuestionEntity = PastQuestionEntity(
        id = id,
        exam = "WAEC",
        subject = "physics",
        year = 2023,
        questionText = "Question $id",
        options = optionsJson,
        correctOptionId = "B",
    )

    private fun optionIds(json: String): List<String> =
        Json.parseToJsonElement(json).jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }

    @Test
    fun `shuffling keeps every option and the correct id`() {
        val shuffled = PastQuestionRepository.shuffledOptions(optionsJson, Random(7))

        assertThat(optionIds(shuffled)).containsExactly("A", "B", "C", "D")
        assertThat(Json.parseToJsonElement(shuffled).jsonArray.map { it.jsonObject })
            .containsExactlyElementsIn(Json.parseToJsonElement(optionsJson).jsonArray.map { it.jsonObject })
    }

    @Test
    fun `shuffling changes the order for some runs`() {
        val orders = (0 until 30).map { seed ->
            optionIds(PastQuestionRepository.shuffledOptions(optionsJson, Random(seed)))
        }

        assertThat(orders.map { it.joinToString() }.distinct().size).isGreaterThan(1)
    }

    @Test
    fun `shuffling a bad payload keeps it as it is`() {
        assertThat(PastQuestionRepository.shuffledOptions("not json", Random(1))).isEqualTo("not json")
    }

    @Test
    fun `two quizzes give the same bank question different row ids`() {
        val first = PastQuestionRepository.offlineQuizRowId("quiz-1", "waec-phy-pq001")
        val second = PastQuestionRepository.offlineQuizRowId("quiz-2", "waec-phy-pq001")

        assertThat(first).isNotEqualTo(second)
        // The repeat filter strips the `<quizId>:` prefix, so the bank id must follow it.
        assertThat(first).isEqualTo("quiz-1:waec-phy-pq001")
        assertThat(first.substring("quiz-1:".length)).isEqualTo("waec-phy-pq001")
    }

    @Test
    fun `a short fresh set is topped up without repeating a question`() {
        val fresh = listOf(bankQuestion("q1"), bankQuestion("q2"))
        val pool = listOf(
            bankQuestion("q1"),
            bankQuestion("q3"),
            bankQuestion("q4"),
            bankQuestion("q5"),
        )

        val picked = PastQuestionRepository.topUpQuestions(limit = 4, fresh = fresh, pool = pool)

        assertThat(picked.map { it.id }).containsExactly("q1", "q2", "q3", "q4").inOrder()
        assertThat(picked.map { it.id }.distinct()).hasSize(picked.size)
    }

    @Test
    fun `a full fresh set is used as it is`() {
        val fresh = listOf(bankQuestion("q1"), bankQuestion("q2"), bankQuestion("q3"))
        val pool = listOf(bankQuestion("q4"))

        val picked = PastQuestionRepository.topUpQuestions(limit = 3, fresh = fresh, pool = pool)

        assertThat(picked.map { it.id }).containsExactly("q1", "q2", "q3").inOrder()
    }
}
