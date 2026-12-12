package com.smartstudy.app.data.repo

import com.google.common.truth.Truth.assertThat
import com.smartstudy.app.data.exam.MockPaper
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/**
 * Guards the bundled bank: the seeder only tops up an install that holds fewer rows than
 * [PastQuestionRepository.ASSET_ROWS], so that number must match the asset, and the asset must
 * hold enough questions for the four subjects a full JAMB mock asks for.
 *
 * Parsed with kotlinx.serialization rather than org.json: Android unit tests run against a stub
 * android.jar whose org.json classes return nothing.
 */
class PastQuestionAssetTest {

    /** The asset, found from the app module or the repository root, whichever the runner uses. */
    private val asset: File by lazy {
        listOf(
            File("src/main/assets/past_questions.json"),
            File("app/src/main/assets/past_questions.json"),
            File("../app/src/main/assets/past_questions.json"),
        ).firstOrNull { it.isFile }
            ?: throw AssertionError("No bank under ${File(".").absolutePath}")
    }

    private val rows: JsonArray by lazy { Json.parseToJsonElement(asset.readText()).jsonArray }

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    private fun countFor(exam: String, subject: String): Int =
        rows.count { row ->
            row.jsonObject.text("exam") == exam && row.jsonObject.text("subject") == subject
        }

    @Test
    fun `the seed row count matches the asset`() {
        assertThat(rows.size).isEqualTo(PastQuestionRepository.ASSET_ROWS)
    }

    @Test
    fun `the bank serves a full JAMB mock`() {
        val available = MockPaper.DEFAULT_SUBJECT_IDS.associateWith { subject ->
            countFor(MockPaper.EXAM, subject)
        }

        assertThat(MockPaper.totalServed(MockPaper.DEFAULT_SUBJECT_IDS, available)).isEqualTo(180)
    }

    @Test
    fun `each WAEC subject holds forty questions across the paper years`() {
        listOf(
            "mathematics",
            "english",
            "economics",
            "biology",
            "literature",
            "government",
            "agriculture",
            "physics",
            "chemistry",
        ).forEach { subject ->
            assertThat(countFor("WAEC", subject)).isAtLeast(40)
        }

        val years = rows
            .map { it.jsonObject }
            .filter { it.text("exam") == "WAEC" }
            .map { it.text("year").toInt() }
            .toSet()
        assertThat(years).containsAtLeast(2019, 2020, 2021, 2022, 2023, 2024)
    }

    @Test
    fun `every row has four options and a correct answer among them`() {
        val ids = mutableSetOf<String>()

        rows.forEach { element ->
            val row = element.jsonObject
            assertThat(ids.add(row.text("id"))).isTrue()
            assertThat(row.text("question_text").isNotBlank()).isTrue()

            val options = Json.parseToJsonElement(row.text("options")).jsonArray
            assertThat(options.size).isEqualTo(4)
            val optionIds = options.map { it.jsonObject.text("id") }
            assertThat(optionIds).contains(row.text("correct_option_id"))
        }
    }
}
