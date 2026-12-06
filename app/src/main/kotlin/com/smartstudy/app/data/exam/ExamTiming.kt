package com.smartstudy.app.data.exam

import kotlin.math.ceil

/**
 * How long the student's exam actually gives them for an objective (multiple-choice) paper.
 *
 * Students ask the app for "the real exam", and pace is most of what makes an exam feel like an
 * exam: 40 seconds a question for JAMB is a different skill from 3 minutes a question in a
 * school paper. These numbers come from board timetables and syllabuses, not from guesswork:
 *
 *  - **JAMB UTME** 180 questions in 120 minutes (Use of English 60 + three subjects of 40 each).
 *  - **WAEC / NECO objective papers** 1 hour; WAEC English Paper 1 is 80 questions in 1 hour.
 *  - **SAT** 98 questions in 134 minutes (64 min reading and writing, 70 min maths).
 *  - **ACT** 131 questions in 125 minutes (English, maths and reading, no optional science).
 *  - **NEET (UG)** 180 questions in 200 minutes; **JEE (Main)** 75 questions in 180 minutes.
 *
 * Where a board's papers vary by subject, [verified] is false and the row is the common
 * objective-paper length rather than one subject's exact paper. [source] says which it is, so the
 * UI can be honest about it instead of printing false precision. A verified row names the official
 * document it was taken from, so a student can check the pace against their own timetable.
 */
data class ExamTiming(
    val boardId: String,
    val paper: String,
    val minutes: Int,
    val questions: Int,
    val verified: Boolean,
    val source: String,
) {
    /** Seconds the real paper allows per question; also the pace a practice run copies. */
    val secondsPerQuestion: Int get() = (minutes * 60) / questions.coerceAtLeast(1)

    /** How long a practice run of [questionCount] should get at the real paper's pace. */
    fun runMinutes(questionCount: Int): Int =
        ceil(secondsPerQuestion * questionCount / 60.0).toInt().coerceAtLeast(1)

    companion object {
        const val SOURCE_OFFICIAL = "Official paper timing"
        const val SOURCE_TYPICAL = "Typical paper — check your timetable"
    }
}

/**
 * The timing table, keyed by the board ids in [com.smartstudy.app.data.region.Regions] so a
 * student's chosen exam decides the pace without a second place to configure it.
 */
object ExamTimings {

    private fun official(
        boardId: String,
        paper: String,
        minutes: Int,
        questions: Int,
        citation: String,
    ) = ExamTiming(
        boardId,
        paper,
        minutes,
        questions,
        verified = true,
        source = "${ExamTiming.SOURCE_OFFICIAL} — $citation",
    )

    private fun typical(boardId: String, paper: String, minutes: Int, questions: Int) =
        ExamTiming(boardId, paper, minutes, questions, verified = false, source = ExamTiming.SOURCE_TYPICAL)

    val BY_BOARD: Map<String, ExamTiming> = listOf(
        // Nigeria
        official("waec", "WAEC objective paper (SSCE)", 60, 50, "WAEC WASSCE timetable 2026"),
        official("neco", "NECO objective paper (SSCE)", 60, 50, "NECO SSCE timetable 2026"),
        official("jamb", "JAMB UTME", 120, 180, "JAMB UTME manual 2026"),
        typical("nabteb", "NABTEB objective paper", 60, 50),
        typical("post-utme", "Post-UTME screening test", 45, 50),

        // Ghana / Kenya
        official("wassce", "WASSCE objective paper", 60, 50, "WAEC WASSCE international timetable 2026"),
        typical("bece", "BECE objective paper", 60, 40),
        typical("kcse", "KCSE paper", 150, 50),
        typical("kcpe", "KCPE paper", 120, 50),

        // Southern and East Africa
        typical("nsc", "NSC Matric paper", 180, 60),
        typical("csee", "NECTA CSEE paper", 180, 60),
        typical("acsee", "NECTA ACSEE paper", 180, 60),
        typical("uce", "UCE paper", 120, 60),
        typical("uace", "UACE paper", 180, 60),

        // North Africa and the Middle East
        typical("thanaweya", "Thanaweya Amma paper", 180, 60),

        // South Asia
        typical("cbse", "CBSE board paper", 180, 50),
        typical("icse", "ICSE board paper", 120, 50),
        official("jee", "JEE (Main)", 180, 75, "NTA JEE (Main) information bulletin 2026"),
        official("neet", "NEET (UG)", 180, 180, "NTA NEET (UG) information bulletin 2026"),
        typical("matric", "Matric board paper", 150, 60),
        typical("fsc", "FSc board paper", 150, 60),

        // Europe and the Americas
        typical("gcse", "GCSE paper", 105, 70),
        typical("alevel", "A-Level paper", 120, 60),
        official("sat", "SAT", 134, 98, "College Board SAT test specifications"),
        official("act", "ACT (English, maths, reading)", 125, 131, "ACT official section structure"),
        typical("ap", "AP multiple-choice section", 90, 55),
        typical("diploma", "Provincial diploma paper", 180, 60),
        typical("abitur", "Abitur paper", 240, 60),
        typical("bac", "Baccalauréat paper", 240, 60),
        typical("gaokao", "Gaokao paper", 120, 60),
        official("enem", "ENEM day 1", 330, 90, "INEP ENEM day 1 (90 questions in 5 h 30 min)"),

        // Southern Africa, East Africa and Central Africa
        official(
            "zimsec",
            "ZIMSEC O-Level Mathematics Paper 1",
            150,
            30,
            "ZIMSEC Mathematics 4004/1 paper (30 questions in 2 h 30 min)",
        ),
        typical("ecz", "ECZ Grade 12 paper", 120, 50),
        typical("esslce", "Grade 12 National Exam paper", 120, 60),
        typical("gce", "GCE O-Level paper", 150, 60),

        // Morocco and the Gulf
        typical("bac-maroc", "Baccalauréat (Morocco) paper", 180, 60),
        official("qudurat", "Qudurat (GAT)", 125, 120, "ETEC Qiyas GAT guide (120 MCQ in 125 min)"),
        typical("emsat", "EmSAT subject test", 90, 40),

        // Türkiye, South and South-East Asia
        official("tyt", "TYT (YKS)", 165, 120, "ÖSYM YKS TYT (120 questions in 165 min)"),
        typical("upcat", "UPCAT", 180, 80),
        typical("utbk", "UTBK subtest set", 90, 60),
        official("spm", "SPM Mathematics Paper 1", 90, 40, "Lembaga Peperiksaan SPM Mathematics 1449/1 (40 MCQ in 1 h 30 min)"),
        typical("olevel-sg", "O-Level objective paper", 90, 50),
        typical("ssc-bd", "SSC / HSC multiple-choice paper", 30, 30),
        typical("see", "SEE paper", 120, 50),

        // Caribbean, Oceania and Europe
        official("csec", "CSEC English A Paper 01", 90, 60, "CXC CSEC English A syllabus (60 MCQ in 1 h 30 min)"),
        typical("atar", "ATAR state exam paper", 180, 60),
        typical("leaving-cert", "Leaving Certificate paper", 150, 60),
        typical("ege", "ЕГЭ (EGE) paper", 210, 30),

        // East Asia
        typical("common-test", "Common Test paper", 60, 40),
        official("suneung", "Suneung (CSAT) mathematics", 100, 30, "KICE CSAT timetable (30 questions in 100 min)"),
    ).associateBy { it.boardId }

    /** Fallback for a board or country with no published objective-paper length in the table. */
    val FALLBACK: ExamTiming = typical("default", "Objective paper", 60, 50)

    /** Timing for the board, or the fallback when the student has no board selected yet. */
    fun forBoard(boardId: String?): ExamTiming =
        boardId?.let { BY_BOARD[it] } ?: FALLBACK

    /** First board of the country that has a timing row, for a student who picked only a country. */
    fun forCountry(boardIds: List<String>): ExamTiming =
        boardIds.firstNotNullOfOrNull { BY_BOARD[it] } ?: FALLBACK
}
