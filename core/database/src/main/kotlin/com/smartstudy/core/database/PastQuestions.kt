package com.smartstudy.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One past-exam question stored locally so practice works **offline**.
 *
 * Unlike [QuizQuestionEntity] (which belongs to a generated quiz), a past question is a
 * standalone bank entry the student can drill without network or AI generation. Options are
 * stored as a JSON array of `{id,text}` strings, mirroring [QuizQuestionEntity.options].
 */
@Entity(
    tableName = "past_questions",
    indices = [Index("country_code"), Index("exam"), Index("board"), Index("subject"), Index("year")],
)
data class PastQuestionEntity(
    @PrimaryKey val id: String,
    /** ISO country code, e.g. NG, GB, US, GH, KE, ZA, IN, AU. */
    @ColumnInfo(name = "country_code", defaultValue = "NG") val countryCode: String = "NG",
    /** Exam family, e.g. JAMB, WAEC, SAT, GCSE. */
    val exam: String,
    /** Awarding board, e.g. Cambridge, College Board, WAEC. */
    @ColumnInfo(name = "board", defaultValue = "") val board: String = "",
    /** Subject id matching [com.smartstudy.app.data.subject.Subjects]. */
    val subject: String,
    /** Paper year, e.g. 2023. */
    val year: Int,
    /** Question stem text. */
    @ColumnInfo(name = "question_text") val questionText: String,
    /** JSON array of `{id,text}` options. */
    val options: String,
    @ColumnInfo(name = "correct_option_id") val correctOptionId: String,
    val explanation: String = "",
    val topic: String = "",
    val difficulty: String = "MIXED",
)

@Dao
interface PastQuestionDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(questions: List<PastQuestionEntity>)

    @Query("SELECT COUNT(*) FROM past_questions")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM past_questions WHERE exam = :exam AND subject = :subject")
    suspend fun countFor(exam: String, subject: String): Int

    @Query("SELECT * FROM past_questions WHERE exam = :exam AND subject = :subject ORDER BY year DESC, id")
    fun observeFor(exam: String, subject: String): Flow<List<PastQuestionEntity>>

    @Query("SELECT * FROM past_questions WHERE subject = :subject ORDER BY exam, year DESC, id")
    fun observeForSubject(subject: String): Flow<List<PastQuestionEntity>>

    @Query("SELECT DISTINCT country_code FROM past_questions ORDER BY country_code")
    suspend fun countries(): List<String>

    @Query("SELECT DISTINCT exam FROM past_questions WHERE country_code = :country ORDER BY exam")
    suspend fun examsForCountry(country: String): List<String>

    @Query("SELECT DISTINCT exam FROM past_questions ORDER BY exam")
    fun observeExams(): Flow<List<String>>

    @Query("SELECT DISTINCT subject FROM past_questions WHERE exam = :exam ORDER BY subject")
    fun observeSubjectsForExam(exam: String): Flow<List<String>>

    /** Random sample for a practice run. */
    @Query("SELECT * FROM past_questions WHERE exam = :exam AND subject = :subject ORDER BY RANDOM() LIMIT :limit")
    suspend fun sample(exam: String, subject: String, limit: Int): List<PastQuestionEntity>

    @Query("SELECT * FROM past_questions WHERE subject = :subject ORDER BY RANDOM() LIMIT :limit")
    suspend fun sampleForSubject(subject: String, limit: Int): List<PastQuestionEntity>

    /** Paper years held for this exam and subject, newest first, so the student can pick one. */
    @Query("SELECT DISTINCT year FROM past_questions WHERE exam = :exam AND subject = :subject ORDER BY year DESC")
    suspend fun yearsFor(exam: String, subject: String): List<Int>

    /** Random sample from one paper year. */
    @Query("SELECT * FROM past_questions WHERE exam = :exam AND subject = :subject AND year = :year ORDER BY RANDOM() LIMIT :limit")
    suspend fun sampleYear(exam: String, subject: String, year: Int, limit: Int): List<PastQuestionEntity>

    @Query("SELECT COUNT(*) FROM past_questions WHERE exam = :exam AND subject = :subject AND year = :year")
    suspend fun countYear(exam: String, subject: String, year: Int): Int

    @Query("SELECT * FROM past_questions WHERE id = :id")
    suspend fun byId(id: String): PastQuestionEntity?
}