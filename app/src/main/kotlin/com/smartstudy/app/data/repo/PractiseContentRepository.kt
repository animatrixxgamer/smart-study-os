package com.smartstudy.app.data.repo

import com.smartstudy.app.data.subject.StudySubject
import com.smartstudy.app.data.subject.Subjects
import com.smartstudy.core.ai.ExtractedDocument
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.ClaimOwner
import com.smartstudy.core.database.ContentDao
import com.smartstudy.core.database.FlashcardEntity
import com.smartstudy.core.database.GeneratedClaimEntity
import com.smartstudy.core.database.GeneratedContentDao
import com.smartstudy.core.database.MaterialEntity
import com.smartstudy.core.database.SchedulingEntity
import com.smartstudy.core.database.SourceChunkEntity
import com.smartstudy.core.database.SubjectEntity
import com.smartstudy.core.model.Flashcard
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.SourceChunk
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists the flashcards the Solver generates from a solved problem.
 *
 * Before this existed, `makeFlashcards()` built cards in memory and threw them away when the
 * screen closed, so Review and the Practice hub had nothing to serve. This is the write path
 * between the generation pipeline and the scheduler:
 *
 *  - the **subject** is created on first use, so a subject picked in the Solver becomes a
 *    subject the Practice hub can list;
 *  - the solved text is stored as **material + chunks**, which keeps the cards citable
 *    ("show me where this came from") instead of floating free;
 *  - every card gets **SM-2 state due now**, so it is immediately part of the queue rather
 *    than waiting for a first review that could never happen;
 *  - front/back text lands in `generated_claims`, which is where the review screen reads it.
 *
 * Card ids are content-derived upstream (`stableId`), so generating from the same solution
 * twice updates the same rows instead of duplicating them.
 */
@Singleton
class PractiseContentRepository @Inject constructor(
    private val contentDao: ContentDao,
    private val generatedContentDao: GeneratedContentDao,
    private val timeProvider: TimeProvider,
) {

    /**
     * Writes one Solver result as study material.
     *
     * @return how many cards are now due for review (0 when generation produced nothing).
     */
    suspend fun saveSolvedCards(
        subject: StudySubject,
        materialId: MaterialId,
        title: String,
        document: ExtractedDocument,
        chunks: List<SourceChunk>,
        cards: List<Flashcard>,
    ): Int {
        if (cards.isEmpty()) return 0
        val now = timeProvider.now().toEpochMilli()

        // Subject first: materials carry a foreign key to it, and the Practice hub lists
        // subjects from this table.
        contentDao.insertSubjectIfAbsent(
            SubjectEntity(
                id = subject.id,
                name = subject.name,
                colorIndex = colorIndexFor(subject.id),
                archivedAt = null,
                createdAt = now,
            ),
        )

        contentDao.upsertMaterial(
            MaterialEntity(
                id = materialId.value,
                subjectId = subject.id,
                title = title,
                kind = "PASTED_TEXT",
                status = "EXTRACTED",
                pageCount = document.pages.size.coerceAtLeast(1),
                quality = "HIGH",
                createdAt = now,
                updatedAt = now,
            ),
        )

        if (chunks.isNotEmpty()) {
            contentDao.replaceChunks(
                materialId.value,
                chunks.map { chunk ->
                    SourceChunkEntity(
                        id = chunk.id.value,
                        materialId = materialId.value,
                        ordinal = chunk.ordinal,
                        text = chunk.text,
                        page = chunk.page,
                        charStart = chunk.charStart,
                        charEnd = chunk.charEnd,
                        tokenEstimate = chunk.tokenEstimate,
                    )
                },
            )
        }

        generatedContentDao.upsertFlashcards(
            cards.map { card ->
                FlashcardEntity(
                    id = card.id.value,
                    subjectId = subject.id,
                    materialId = materialId.value,
                    deckId = null,
                    tags = "",
                    suspended = false,
                    createdAt = now,
                    updatedAt = now,
                    deletedAt = null,
                    inMistakeVault = false,
                )
            },
        )

        // Due now: a card generated from today's solve is today's practice, not next week's.
        generatedContentDao.upsertScheduling(
            cards.map { card ->
                SchedulingEntity(
                    flashcardId = card.id.value,
                    repetitions = 0,
                    intervalDays = 0,
                    easeFactor = INITIAL_EASE,
                    dueAt = now,
                    lastReviewedAt = null,
                    lapses = 0,
                    totalReviews = 0,
                    syncState = "LOCAL_ONLY",
                    updatedAt = now,
                )
            },
        )

        generatedContentDao.upsertClaims(
            cards.flatMap { card ->
                listOf(
                    GeneratedClaimEntity(
                        id = "${card.id.value}-front",
                        ownerType = ClaimOwner.FLASHCARD_FRONT,
                        ownerId = card.id.value,
                        ordinal = 0,
                        text = card.front.plainText,
                        support = SUPPORT_VERIFIED,
                        confidence = 1.0,
                        updatedAt = now,
                    ),
                    GeneratedClaimEntity(
                        id = "${card.id.value}-back",
                        ownerType = ClaimOwner.FLASHCARD_BACK,
                        ownerId = card.id.value,
                        ordinal = 0,
                        text = card.back.plainText,
                        support = SUPPORT_VERIFIED,
                        confidence = 1.0,
                        updatedAt = now,
                    ),
                )
            },
        )

        return cards.size
    }

    /** Stable accent index from the catalogue, so a subject keeps its colour across devices. */
    private fun colorIndexFor(subjectId: String): Int {
        val index = Subjects.ALL.indexOfFirst { it.id == subjectId }
        return (if (index < 0) 0 else index) % COLOR_COUNT
    }

    private companion object {
        const val INITIAL_EASE = 2.5
        const val SUPPORT_VERIFIED = "VERIFIED_QUOTE"
        const val COLOR_COUNT = 8
    }
}
