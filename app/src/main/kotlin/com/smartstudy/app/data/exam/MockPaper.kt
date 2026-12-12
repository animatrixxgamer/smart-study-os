package com.smartstudy.app.data.exam

/**
 * The JAMB UTME mock: a full-length rehearsal across the four subjects a JAMB candidate sits.
 *
 * Unlike an Exam or CBT run, a mock is not paced by the student's own board. It always copies
 * the real JAMB paper: 180 questions in 120 minutes, which is 40 seconds a question. The mock
 * asks [QUESTIONS_PER_SUBJECT] questions from each of [SUBJECT_IDS], so a 40-question run gets
 * the same 40-second pace as the real thing (27 minutes for the trimmed run).
 *
 * The selection is a pure plan ([requests]), so a JVM test can check that each subject really is
 * asked for ten questions without opening the database.
 */
object MockPaper {

    /** The board whose paper the mock copies, whatever board the student picked in Settings. */
    const val BOARD_ID = "jamb"

    /** Exam family in the offline past-question bank. */
    const val EXAM = "JAMB"

    /** One attempt row for the whole mock, not one per subject. */
    const val SUBJECT_ID = "jamb-mock"

    const val QUESTIONS_PER_SUBJECT = 10

    /** The four JAMB UTME subjects, in the order the real paper runs them. */
    val SUBJECT_IDS: List<String> =
        listOf("english", "mathematics", "physics", "chemistry")

    /** One subject and how many of its questions the mock asks. */
    data class Request(val subjectId: String, val count: Int)

    /** What the mock asks for: ten questions from each of the four subjects. */
    fun requests(): List<Request> =
        SUBJECT_IDS.map { subjectId -> Request(subjectId, QUESTIONS_PER_SUBJECT) }

    /** Questions in a full mock: 10 × 4. */
    fun totalQuestions(): Int = QUESTIONS_PER_SUBJECT * SUBJECT_IDS.size

    /** The real JAMB paper, never the student's board. */
    val timing: ExamTiming get() = ExamTimings.forBoard(BOARD_ID)

    /** Minutes the real JAMB pace allows for this many questions. */
    fun minutes(): Int = timing.runMinutes(totalQuestions())
}
