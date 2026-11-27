package com.smartstudy.app.data.subject

/**
 * The subjects the app offers as pick-lists.
 *
 * Two things this exists for:
 *  - the Tutor used to hard-code `default-subject`, so every answer and every stored turn was
 *    filed under nothing. A chat now belongs to a subject the student chose (or typed).
 *  - the Solver used to have no subject at all. A general question is the default, but a
 *    chemistry equation and an English comprehension should not be filed identically.
 *
 * The list is intentionally West-African-first (WAEC/NECO/JAMB subjects) with the international
 * staples kept in it too; the country setting only changes which *exams* are suggested, never
 * which subjects are available.
 */
data class StudySubject(val id: String, val name: String)

object Subjects {

    /** The Solver default: no subject chosen means "just answer the question". */
    val GENERAL = StudySubject("general", "General")

    val ALL: List<StudySubject> = listOf(
        GENERAL,
        StudySubject("mathematics", "Mathematics"),
        StudySubject("further-maths", "Further Mathematics"),
        StudySubject("english", "English Language"),
        StudySubject("physics", "Physics"),
        StudySubject("chemistry", "Chemistry"),
        StudySubject("biology", "Biology"),
        StudySubject("agriculture", "Agricultural Science"),
        StudySubject("economics", "Economics"),
        StudySubject("government", "Government"),
        StudySubject("commerce", "Commerce"),
        StudySubject("accounting", "Financial Accounting"),
        StudySubject("literature", "Literature in English"),
        StudySubject("geography", "Geography"),
        StudySubject("history", "History"),
        StudySubject("civic", "Civic Education"),
        StudySubject("crs", "Christian Religious Studies"),
        StudySubject("irs", "Islamic Religious Studies"),
        StudySubject("computer", "Computer Science"),
        StudySubject("basic-science", "Basic Science"),
        StudySubject("social-studies", "Social Studies"),
    )

    /** Never returns null: an unknown id groups under General instead of crashing a chat. */
    fun byId(id: String?): StudySubject =
        ALL.firstOrNull { it.id == id } ?: GENERAL

    /** A typed subject becomes a stable id, so "Further Maths" and "further maths" share a chat. */
    fun custom(name: String): StudySubject {
        val trimmed = name.trim()
        val id = "custom-" + trimmed.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
        return StudySubject(id, trimmed)
    }
}
