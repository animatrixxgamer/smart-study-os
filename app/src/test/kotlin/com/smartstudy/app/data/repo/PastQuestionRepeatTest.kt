package com.smartstudy.app.data.repo

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.database.MaterialEntity
import com.smartstudy.core.database.PastQuestionDao
import com.smartstudy.core.database.PastQuestionEntity
import com.smartstudy.core.database.QuizDao
import com.smartstudy.core.database.StudyDatabase
import com.smartstudy.core.database.SubjectEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guards the retake rule against a real database: the newest three offline practices for a
 * subject are skipped, so a fourth practice shows questions the student has not just seen.
 *
 * Runs on Robolectric with an in-memory Room database. The app's Application class is replaced
 * so the test does not start Hilt, Firebase or WorkManager.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PastQuestionRepeatTest {

    private lateinit var db: StudyDatabase
    private lateinit var quizDao: QuizDao
    private lateinit var repository: PastQuestionRepository
    private lateinit var pastQuestionDao: PastQuestionDao

    private val options = """[{"id":"a","text":"one"},{"id":"b","text":"two"},""" +
        """{"id":"c","text":"three"},{"id":"d","text":"four"}]"""

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, StudyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        quizDao = db.quizDao()
        pastQuestionDao = db.pastQuestionDao()
        repository = PastQuestionRepository(context, pastQuestionDao, quizDao)
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** A bank small enough that the skip is the only reason a run can change. */
    private suspend fun seedBank(size: Int, year: Int = 2023) {
        // quizzes.material_id has a foreign key to materials, and materials to subjects.
        val content = db.contentDao()
        content.upsertSubjects(
            listOf(SubjectEntity(id = "physics", name = "Physics", colorIndex = 0, createdAt = 0)),
        )
        content.upsertMaterial(
            MaterialEntity(
                id = "offline-past-questions",
                subjectId = "physics",
                title = "Offline past questions",
                kind = "PAST_QUESTIONS",
                status = "READY",
                quality = "HIGH",
                createdAt = 0,
                updatedAt = 0,
            ),
        )
        pastQuestionDao.insertAll(
            (1..size).map { n ->
                PastQuestionEntity(
                    id = "waec-phy-%d-q%02d".format(year, n),
                    exam = "WAEC",
                    subject = "physics",
                    year = year,
                    questionText = "Question $year-$n",
                    options = options,
                    correctOptionId = "a",
                )
            },
        )
    }

    /** One practice run; returns the question stems it served. */
    private suspend fun practice(count: Int, year: Int? = null): List<String> {
        val (quizId, _) = requireNotNull(
            repository.materializeQuiz(
                subjectId = "physics",
                exam = "WAEC",
                count = count,
                year = year,
            ),
        )
        // Keep the created_at stamps apart, so "newest three" is unambiguous.
        Thread.sleep(5)
        return quizDao.questionsFor(quizId).map { it.stem }
    }

    @Test
    fun `a fourth practice skips the questions of the last three`() = runTest {
        seedBank(12)

        val first = practice(2)
        val second = practice(2)
        val third = practice(2)
        val fourth = practice(2)

        val earlier = first + second + third
        assertThat(earlier).containsNoDuplicates()
        assertThat(fourth).hasSize(2)
        assertThat(fourth.intersect(earlier.toSet())).isEmpty()
    }

    @Test
    fun `a retake with a picked year skips the questions of the last three`() = runTest {
        seedBank(12, year = 2022)
        // Questions from another year must not leak into a year-picked practice.
        seedBank(4, year = 2023)

        val first = practice(2, year = 2022)
        val second = practice(2, year = 2022)
        val third = practice(2, year = 2022)
        val fourth = practice(2, year = 2022)

        val earlier = first + second + third
        assertThat(earlier).containsNoDuplicates()
        assertThat(fourth).hasSize(2)
        assertThat(fourth.intersect(earlier.toSet())).isEmpty()
        assertThat((earlier + fourth).all { it.startsWith("Question 2022-") }).isTrue()
    }

    @Test
    fun `only the newest three practices are skipped`() = runTest {
        seedBank(12)

        val firstQuiz = requireNotNull(
            repository.materializeQuiz(subjectId = "physics", exam = "WAEC", count = 2),
        ).first
        Thread.sleep(5)
        practice(2)
        practice(2)
        practice(2)

        val recent = pastQuestionDao.recentServedIds("physics", 3)
        val oldest = quizDao.questionsFor(firstQuiz).map { it.id.substringAfter(':') }

        // Three quizzes of two questions each, with no `<quizId>:` prefix left on the ids.
        assertThat(recent).hasSize(6)
        assertThat(recent.none { it.contains(":") }).isTrue()
        assertThat(recent.intersect(oldest.toSet())).isEmpty()
    }
}
