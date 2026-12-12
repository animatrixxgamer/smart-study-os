package com.smartstudy.app.data.exam

/**
 * The JAMB UTME mock: a full-length rehearsal the student builds by picking four subjects.
 *
 * The real paper is fixed by JAMB (2026 UTME manual): Use of English has 60 questions, each of
 * the other three subjects has 40, so a candidate answers 180 questions in 2 hours. The mock
 * always copies that shape and that pace, whatever board the student picked in Settings.
 *
 * The offline bank is small, so the mock asks for the real count but can only serve what the
 * bank holds. [served] says how many questions the bank can actually supply per subject; the
 * card shows that number instead of promising 180.
 */
object MockPaper {

    /** The board whose paper the mock copies, whatever board the student picked in Settings. */
    const val BOARD_ID = "jamb"

    /** Exam family in the offline past-question bank. */
    const val EXAM = "JAMB"

    /** One attempt row for the whole mock, not one per subject. */
    const val SUBJECT_ID = "jamb-mock"

    /** JAMB candidates sit four subjects. */
    const val SUBJECTS_REQUIRED = 4

    const val ENGLISH_SUBJECT_ID = "english"
    const val ENGLISH_QUESTIONS = 60
    const val OTHER_SUBJECT_QUESTIONS = 40

    /** Pre-picked four so the card is usable before the student changes anything. */
    val DEFAULT_SUBJECT_IDS: List<String> =
        listOf("english", "mathematics", "physics", "chemistry")

    /** One subject and how many of its questions the real paper asks. */
    data class Request(val subjectId: String, val count: Int)

    /** Questions the real JAMB paper gives this subject. */
    fun paperQuestions(subjectId: String): Int =
        if (subjectId == ENGLISH_SUBJECT_ID) ENGLISH_QUESTIONS else OTHER_SUBJECT_QUESTIONS

    /** What the real paper asks for: 60 English, 40 for every other chosen subject. */
    fun requests(subjectIds: List<String>): List<Request> =
        subjectIds.map { subjectId -> Request(subjectId, paperQuestions(subjectId)) }

    /**
     * What the bank can actually serve: the smaller of the real paper's count and the questions
     * held for that subject. A missing subject serves 0.
     */
    fun served(subjectIds: List<String>, available: Map<String, Int>): Map<String, Int> =
        requests(subjectIds).associate { request ->
            request.subjectId to minOf(request.count, available[request.subjectId] ?: 0)
        }

    /** Questions the real paper asks across the chosen subjects (180 for a full four). */
    fun totalQuestions(subjectIds: List<String>): Int = requests(subjectIds).sumOf { it.count }

    /** Questions the bank can actually serve across the chosen subjects. */
    fun totalServed(subjectIds: List<String>, available: Map<String, Int>): Int =
        served(subjectIds, available).values.sum()

    /** The real JAMB paper, never the student's board. */
    val timing: ExamTiming get() = ExamTimings.forBoard(BOARD_ID)

    /** Minutes the real JAMB pace allows for this many questions. */
    fun minutes(questionCount: Int): Int = timing.runMinutes(questionCount)

    /** Stores the picked subjects on the quiz row, so a retake can rebuild the same mock. */
    fun encodeSubjects(subjectIds: List<String>): String = subjectIds.joinToString(",")

    /** Reads back [encodeSubjects]; a missing or blank value gives no subjects. */
    fun decodeSubjects(stored: String?): List<String> =
        stored.orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
}
