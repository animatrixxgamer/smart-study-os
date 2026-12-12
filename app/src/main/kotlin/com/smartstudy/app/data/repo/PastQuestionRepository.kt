package com.smartstudy.app.data.repo

import android.content.Context
import com.smartstudy.core.database.PastQuestionDao
import com.smartstudy.app.data.exam.MockPaper
import com.smartstudy.core.database.PastQuestionEntity
import com.smartstudy.core.database.QuizAnswerEntity
import com.smartstudy.core.database.QuizAttemptEntity
import com.smartstudy.core.database.QuizDao
import com.smartstudy.core.database.QuizEntity
import com.smartstudy.core.database.QuizQuestionEntity
import com.smartstudy.core.model.RequestIds
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import org.json.JSONArray
import kotlin.random.Random
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PastQuestionRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: PastQuestionDao,
    private val quizDao: QuizDao,
) {
    /**
     * Copies the bundled bank into the database, and tops up a bank that is short of it.
     *
     * The insert ignores rows already held, so this is safe to run again: a student who
     * installed before the bank grew gets the new questions, and one who is up to date pays a
     * single count query.
     */
    suspend fun seedIfNeeded() = withContext(Dispatchers.IO) {
        if (dao.count() >= ASSET_ROWS) return@withContext
        val text = runCatching {
            context.assets.open("past_questions.json").bufferedReader().use { it.readText() }
        }.getOrNull() ?: return@withContext
        val arr = JSONArray(text)
        val entities = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            PastQuestionEntity(
                id = o.getString("id"),
                countryCode = o.optString("country_code", "NG"),
                exam = o.getString("exam"),
                board = o.optString("board", ""),
                subject = o.getString("subject"),
                year = o.getInt("year"),
                questionText = o.getString("question_text"),
                options = o.getString("options"),
                correctOptionId = o.getString("correct_option_id"),
                explanation = o.optString("explanation", ""),
                topic = o.optString("topic", ""),
                difficulty = o.optString("difficulty", "MIXED"),
            )
        }
        dao.insertAll(entities)
    }

    suspend fun count(): Int = dao.count()

    companion object {
        /**
         * Rows in `assets/past_questions.json`. Bump it whenever the file grows, so a student
         * who already seeded the old bank still receives the new questions.
         *
         * [PastQuestionAssetTest] fails when this number and the asset disagree.
         */
        internal const val ASSET_ROWS = 559

        /** Offline quizzes a new run should avoid repeating; roughly the last three practices. */
        private const val RECENT_QUIZZES = 3

        /**
         * Row id for one bank question in one offline quiz.
         *
         * `quiz_questions.id` is a primary key with REPLACE on conflict, so two quizzes that
         * serve the same bank question must not share a row id. The bank id stays readable
         * after the colon so the repeat filter can strip it again.
         */
        internal fun offlineQuizRowId(quizId: String, bankId: String): String = "$quizId:$bankId"

        /**
         * Fills a run up to [limit] from [pool] when [fresh] (the questions just practised) is
         * short, keeping [fresh] first and never repeating an id.
         */
        internal fun topUpQuestions(
            limit: Int,
            fresh: List<PastQuestionEntity>,
            pool: List<PastQuestionEntity>,
        ): List<PastQuestionEntity> {
            if (fresh.size >= limit) return fresh.take(limit)
            val picked = fresh.mapTo(mutableSetOf<String>()) { it.id }
            return (fresh + pool.filter { it.id !in picked }).distinctBy { it.id }.take(limit)
        }

        /**
         * Reorders a stored options array.
         *
         * Option ids never change, only their order, so the stored correct option still grades
         * the same answer. A payload that does not parse is kept as it is rather than losing a
         * question.
         */
        internal fun shuffledOptions(json: String, random: Random = Random.Default): String =
            runCatching {
                val options = Json.parseToJsonElement(json).jsonArray
                JsonArray(options.shuffled(random)).toString()
            }.getOrDefault(json)
    }

    suspend fun countFor(exam: String, subject: String): Int = dao.countFor(exam, subject)

    /** Counts what the bank holds for one exam, subject and (optionally) one paper year. */
    suspend fun countFor(exam: String, subject: String, year: Int?): Int =
        if (year == null) dao.countFor(exam, subject) else dao.countYear(exam, subject, year)

    /** Paper years the bank holds for this exam and subject, newest first. */
    suspend fun yearsFor(exam: String, subject: String): List<Int> = dao.yearsFor(exam, subject)

    /**
     * Materialises a practice quiz from the offline bank and returns its id + attempt id so the
     * existing quiz session can run it without generation or network.
     */
    suspend fun materializeQuiz(
        subjectId: String,
        exam: String,
        count: Int,
        year: Int? = null,
    ): Pair<String, String>? = withContext(Dispatchers.IO) {
        val limit = count.coerceAtLeast(1)
        val questions = sampleQuestions(exam, subjectId, year, limit)
        materialize(
            subjectId = subjectId,
            title = "$exam past questions — $subjectId" + (year?.let { " ($it)" } ?: ""),
            mode = "QUIZ",
            questions = questions,
        )
    }

    /**
     * Materialises the JAMB mock over the four subjects the student picked, in one attempt
     * stamped `MOCK` so it never mixes with a single-subject exam run. Each subject contributes
     * at most what the real paper asks for and at most what the bank holds.
     */
    suspend fun materializeMock(subjectIds: List<String>): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            val questions = MockPaper.requests(subjectIds).flatMap { request ->
                sampleQuestions(
                    exam = MockPaper.EXAM,
                    subjectId = request.subjectId,
                    year = null,
                    limit = request.count,
                    // A mock is one attempt row for four subjects, so its history lives under
                    // the mock id, not under any one subject.
                    recentScope = MockPaper.SUBJECT_ID,
                )
            }
            materialize(
                subjectId = MockPaper.SUBJECT_ID,
                title = "JAMB mock exam — ${questions.size} questions",
                mode = "MOCK",
                questions = questions,
                mockSubjects = MockPaper.encodeSubjects(subjectIds),
            )
        }

    /** The subjects the mock with this quiz id was built from; empty when it is not a mock. */
    suspend fun mockSubjectsFor(quizId: String): List<String> =
        MockPaper.decodeSubjects(quizDao.quiz(quizId)?.mockSubjects)

    /** The subjects of the newest mock, so the card opens with the student's last pick. */
    suspend fun latestMockSubjects(): List<String> =
        MockPaper.decodeSubjects(quizDao.latestMockQuiz()?.mockSubjects)

    /**
     * Picks the questions for one run.
     *
     * Random order alone still repeats a short paper from run to run, so the newest offline
     * quizzes for the subject are skipped first. When the unseen pool is too small (a year set
     * of eight, or a student who has practised most of the bank) the run tops up with any
     * question rather than refusing to start. A retake therefore shows different questions
     * while the bank lasts, and never blocks on repetition.
     */
    private suspend fun sampleQuestions(
        exam: String,
        subjectId: String,
        year: Int?,
        limit: Int,
        recentScope: String = subjectId,
    ): List<PastQuestionEntity> {
        val recent = runCatching { dao.recentServedIds(recentScope, RECENT_QUIZZES) }
            .getOrDefault(emptyList())
        val fresh = when {
            recent.isEmpty() && year == null -> dao.sample(exam, subjectId, limit)
            recent.isEmpty() && year != null -> dao.sampleYear(exam, subjectId, year, limit)
            year == null -> dao.sampleExcluding(exam, subjectId, recent, limit)
            else -> dao.sampleYearExcluding(exam, subjectId, year, recent, limit)
        }
        if (fresh.size >= limit) return fresh
        val pool = if (year == null) {
            dao.sample(exam, subjectId, limit + fresh.size)
        } else {
            dao.sampleYear(exam, subjectId, year, limit + fresh.size)
        }
        return topUpQuestions(limit, fresh, pool)
    }

    private suspend fun materialize(
        subjectId: String,
        title: String,
        mode: String,
        questions: List<PastQuestionEntity>,
        mockSubjects: String? = null,
    ): Pair<String, String>? {
        if (questions.isEmpty()) return null
        val now = System.currentTimeMillis()
        val quizId = RequestIds.new("quiz").value
        quizDao.upsertQuiz(
            QuizEntity(
                id = quizId,
                subjectId = subjectId,
                materialId = "offline-past-questions",
                title = title,
                createdAt = now,
                mockSubjects = mockSubjects,
            ),
        )
        quizDao.upsertQuestions(
            questions.mapIndexed { idx, q ->
                QuizQuestionEntity(
                    // The row id is unique to this quiz. `quiz_questions.id` is a primary key
                    // with REPLACE on conflict, so reusing the bank id would move an earlier
                    // attempt's row into this quiz and break that attempt's stored answers.
                    // The bank id stays readable after the colon for the repeat filter.
                    id = offlineQuizRowId(quizId, q.id),
                    quizId = quizId,
                    ordinal = idx,
                    stem = q.questionText,
                    explanation = q.explanation,
                    // Fresh option order every run: a retake of the same paper must not look
                    // like the same page with the same right answer in the same place.
                    options = shuffledOptions(q.options),
                    correctOptionId = q.correctOptionId,
                )
            },
        )
        val attemptId = RequestIds.new("attempt").value
        quizDao.insertAttempt(
            QuizAttemptEntity(
                id = attemptId,
                quizId = quizId,
                subjectId = subjectId,
                startedAt = now,
                mode = mode,
            ),
        )
        // Persist stem claims so "Send mistakes to the Vault" has question text.
        // (Optional; skip to keep scope small.)
        return quizId to attemptId
    }
}