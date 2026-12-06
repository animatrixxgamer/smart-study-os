package com.smartstudy.app.data.repo

import com.smartstudy.app.data.subject.Subjects
import com.smartstudy.core.ai.Chunker
import com.smartstudy.core.ai.ExtractedDocument
import com.smartstudy.core.ai.ExtractedPage
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.ContentDao
import com.smartstudy.core.database.MaterialEntity
import com.smartstudy.core.database.SourceChunkEntity
import com.smartstudy.core.database.SubjectEntity
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.RequestIds
import com.smartstudy.core.model.UserId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/** One past paper the student added, as the Practice hub lists it. */
data class PastPaper(
    val id: String,
    val title: String,
    val createdAt: Long,
)

/**
 * Past questions, imported by the student.
 *
 * The app cannot ship or scrape exam boards' past papers — those are copyrighted and the boards
 * publish them on their own terms. What it can do is take a past paper the student already has
 * (a PDF, a photograph typed out, a handout) and turn it into source material the exam generator
 * can write grounded questions from. The paper is stored as a normal material with kind
 * `PAST_PAPER`, so:
 *
 *  - it is chunked by the same deterministic [Chunker] as everything else, and every generated
 *    question can still be cited back to the paper it came from;
 *  - exam and CBT runs prefer these chunks over general notes, so practising "WAEC Biology 2023"
 *    really does start from that paper;
 *  - no schema change is needed — kind and title carry the board and year, so existing databases
 *    keep working without a migration.
 */
@Singleton
class PastPaperRepository @Inject constructor(
    private val contentDao: ContentDao,
    private val timeProvider: TimeProvider,
) {

    /** Papers already added for a subject, newest first. */
    fun observe(subjectId: String): Flow<List<MaterialEntity>> =
        contentDao.observePastPapers(subjectId)

    /**
     * Saves pasted past questions as source material for [subjectId].
     *
     * @param boardName the board or exam the paper belongs to ("WAEC", "JAMB", "GCSE"…).
     * @param year the sitting year, free text because boards label them differently ("2023",
     *   "June 2024/41").
     * @return the stored paper, or null when the text was too short to be worth chunking.
     */
    suspend fun save(
        subjectId: String,
        subjectName: String,
        boardName: String,
        year: String,
        text: String,
    ): PastPaper? {
        val cleaned = text.trim()
        if (cleaned.length < MIN_CHARS) return null

        val now = timeProvider.now().toEpochMilli()
        // The subject must exist before the material's foreign key can point at it: a student can
        // import past questions for a subject they have not solved anything in yet.
        contentDao.insertSubjectIfAbsent(
            SubjectEntity(
                id = subjectId,
                name = subjectName,
                colorIndex = colorIndexFor(subjectId),
                archivedAt = null,
                createdAt = now,
            ),
        )

        val materialId = RequestIds.new("paper").value
        val title = listOf(boardName.trim(), subjectName, year.trim())
            .filter { it.isNotBlank() }
            .joinToString(" · ")

        contentDao.upsertMaterial(
            MaterialEntity(
                id = materialId,
                subjectId = subjectId,
                title = title,
                kind = KIND_PAST_PAPER,
                status = "EXTRACTED",
                pageCount = 1,
                quality = "HIGH",
                createdAt = now,
                updatedAt = now,
            ),
        )

        val chunks = Chunker.chunk(
            ExtractedDocument(
                materialId = MaterialId(materialId),
                userId = UserId(LOCAL_USER),
                pages = listOf(ExtractedPage(pageNumber = null, text = cleaned)),
            ),
        )
        if (chunks.isEmpty()) return null

        contentDao.replaceChunks(
            materialId = materialId,
            chunks = chunks.map { chunk ->
                SourceChunkEntity(
                    id = chunk.id.value,
                    materialId = materialId,
                    ordinal = chunk.ordinal,
                    text = chunk.text,
                    page = chunk.page,
                    charStart = chunk.charStart,
                    charEnd = chunk.charEnd,
                    tokenEstimate = chunk.tokenEstimate,
                )
            },
        )

        return PastPaper(id = materialId, title = title, createdAt = now)
    }

    /** Stable accent index from the catalogue, matching [PractiseContentRepository]. */
    private fun colorIndexFor(subjectId: String): Int {
        val index = Subjects.ALL.indexOfFirst { it.id == subjectId }
        return (if (index < 0) 0 else index) % COLOR_COUNT
    }

    companion object {
        /** Material kind exercised by exam-mode generation and the Practice hub list. */
        const val KIND_PAST_PAPER = "PAST_PAPER"

        private const val LOCAL_USER = "local-user"
        private const val COLOR_COUNT = 8

        /** Shorter than a question and four options: nothing the generator could use. */
        private const val MIN_CHARS = 120
    }
}
