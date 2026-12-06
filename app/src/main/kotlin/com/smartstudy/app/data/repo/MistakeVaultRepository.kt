package com.smartstudy.app.data.repo

import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.ClaimOwner
import com.smartstudy.core.database.FlashcardEntity
import com.smartstudy.core.database.GeneratedClaimEntity
import com.smartstudy.core.database.GeneratedContentDao
import com.smartstudy.core.database.MissedQuestionRow
import com.smartstudy.core.database.QuizDao
import com.smartstudy.core.database.ReviewDao
import com.smartstudy.core.database.SchedulingEntity
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * ## Mistake Vault
 *
 * The product rule: **a wrong answer sends the card to the vault; the vault must be cleared
 * before new content is scheduled.** Implementation notes:
 *
 *  - "Cleared" is per-card, and *data-driven*: the review queue orders
 *    `in_mistake_vault DESC, due_at ASC`, so vault cards are always served first, and
 *    [RoomReviewRepository] promotes a card out of the vault on its first correct answer
 *    (`GOOD` or better). The dashboard reads [observeVaultCount] to show the banner.
 *  - **Quiz misses become real SM-2 cards**, not a parallel list: the wrong question's stem
 *    (from `generated_claims`, owner `QUIZ_STEM`) becomes the front; the correct option becomes
 *    the back. Because they are ordinary `flashcards` rows flagged `in_mistake_vault`, they
 *    schedule, log XP, sync, and appear in analytics through the same code paths as any card.
 *  - Card ids are content-derived from the question id: re-submitting the same failed attempt
 *    updates one card instead of creating duplicates.
 *
 * Deliberately **not** in this milestone: blocking *quiz generation* while the vault is
 * non-empty (the strictest form of the gate). Queue ordering already guarantees vault cards
 * are served first, which delivers the retention benefit; the hard generation block is a
 * product decision to make once real students have used the flow.
 */
@Singleton
class MistakeVaultRepository @Inject constructor(
    private val quizDao: QuizDao,
    private val reviewDao: ReviewDao,
    private val generatedContentDao: GeneratedContentDao,
    private val timeProvider: TimeProvider,
    private val zone: ZoneId,
) {

    fun observeVaultCount(): Flow<Int> = reviewDao.observeVaultCount()

    /** The "new content blocked" signal for the dashboard and the quiz screen. */
    fun observeVaultGating(): Flow<VaultGating> = reviewDao.observeVaultCount().map { count ->
        VaultGating(vaultCount = count, blocksNewContent = count > 0)
    }

    /** Empties the vault without touching SM-2 state (the explicit "I've dealt with these"). */
    suspend fun clearAll() {
        reviewDao.clearVault(timeProvider.now().toEpochMilli())
    }

    /**
     * Turns every wrong answer of an attempt into a vault flashcard.
     *
     * @return the number of cards created; duplicates collapse into updates via the
     * content-derived id, so this is idempotent per attempt.
     */
    suspend fun ingestWrongAnswers(attemptId: String): Int {
        val nowMs = timeProvider.now().toEpochMilli()
        // Includes questions the clock closed unanswered: they are misses too.
        val missed = quizDao.missedOrUnansweredQuestions(attemptId)
        if (missed.isEmpty()) return 0

        var created = 0
        missed.forEach { missedRow ->
            val question = quizDao.question(missedRow.questionId) ?: return@forEach
            val quiz = quizDao.quiz(missedRow.quizId) ?: return@forEach
            val stemClaim = generatedContentDao
                .claimsFor(ClaimOwner.QUIZ_STEM, question.id)
                .firstOrNull()
                ?: return@forEach
            val correctText = decodeOptions(question.options)
                .firstOrNull { it.id == missedRow.correctOptionId }?.text
                ?: return@forEach

            val cardId = VaultCardIds.forQuestion(question.id)

            generatedContentDao.upsertFlashcards(
                listOf(
                    FlashcardEntity(
                        id = cardId,
                        subjectId = quiz.subjectId,
                        materialId = quiz.materialId,
                        deckId = null,
                        tags = TAG_MISTAKE_VAULT,
                        suspended = false,
                        createdAt = nowMs,
                        updatedAt = nowMs,
                        deletedAt = null,
                        inMistakeVault = true,
                    ),
                ),
            )
            // Fresh SM-2 state due immediately: the vault card is served on the next queue read.
            generatedContentDao.upsertScheduling(
                listOf(
                    SchedulingEntity(
                        flashcardId = cardId,
                        repetitions = 0,
                        intervalDays = 0,
                        easeFactor = INITIAL_EASE,
                        dueAt = nowMs,
                        lastReviewedAt = null,
                        lapses = 0,
                        totalReviews = 0,
                        syncState = SYNC_LOCAL_ONLY,
                        updatedAt = nowMs,
                    ),
                ),
            )

            generatedContentDao.upsertClaims(
                listOf(
                    GeneratedClaimEntity(
                        id = "$cardId-front",
                        ownerType = ClaimOwner.FLASHCARD_FRONT,
                        ownerId = cardId,
                        ordinal = 0,
                        text = stemClaim.text,
                        support = SUPPORT_VERBATIM,
                        confidence = 1.0,
                        updatedAt = nowMs,
                    ),
                    GeneratedClaimEntity(
                        id = "$cardId-back",
                        ownerType = ClaimOwner.FLASHCARD_BACK,
                        ownerId = cardId,
                        ordinal = 0,
                        text = correctText,
                        support = SUPPORT_VERBATIM,
                        confidence = 1.0,
                        updatedAt = nowMs,
                    ),
                ),
            )
            created++
        }
        return created
    }

    /** The vault list screen: which attempt produced each miss, for a "from quiz X" label. */
    suspend fun missedQuestionsFor(attemptId: String): List<MissedQuestionRow> =
        quizDao.missedOrUnansweredQuestions(attemptId)

    /**
     * Options are stored as a JSON array of `{id,text}` (see `QuizQuestionEntity`). Parsing
     * locally keeps the entity's storage format out of every other call site.
     */
    private fun decodeOptions(json: String): List<QuizOptionText> = runCatching {
        kotlinx.serialization.json.Json.decodeFromString<List<QuizOptionText>>(json)
    }.getOrDefault(emptyList())

    private companion object {
        const val TAG_MISTAKE_VAULT = "mistake_vault"
        const val SUPPORT_VERBATIM = "VERIFIED_QUOTE"
        const val INITIAL_EASE = 2.5
        const val SYNC_LOCAL_ONLY = "LOCAL_ONLY"
    }
}

/** Vault gating projection for the UI. */
data class VaultGating(
    val vaultCount: Int,
    val blocksNewContent: Boolean,
)

/** Local mirror of the stored option shape, for decoding only. */
@kotlinx.serialization.Serializable
private data class QuizOptionText(val id: String, val text: String)

/** Content-derived vault card id: one card per wrong question, stable across retries. */
private object VaultCardIds {
    fun forQuestion(questionId: String): String =
        "vault-" + java.security.MessageDigest.getInstance("SHA-256")
            .digest(questionId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(20)
}
