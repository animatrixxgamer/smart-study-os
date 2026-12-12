package com.smartstudy.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * DAOs.
 *
 * Rules followed here:
 *  - **`Flow` for anything the UI observes**, suspend functions for one-shot work.
 *  - **No `SELECT *` on content tables in hot paths**: the review queue reads only the columns
 *    it renders, so a deck of 10k cards still opens instantly.
 *  - **Every mutating multi-table operation is `@Transaction`**, so a crash can never leave a
 *    review log without its scheduling update or a claim without its citations.
 */

@Dao
interface ContentDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubjects(subjects: List<SubjectEntity>)

    /**
     * Creates a subject only if it is not already there.
     *
     * Deliberately IGNORE rather than REPLACE: `materials` cascades on subject delete, so a
     * REPLACE would silently wipe every material (and its chunks) for that subject the next
     * time a scan is filed under it.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSubjectIfAbsent(subject: SubjectEntity)

    @Query("SELECT * FROM subjects WHERE archived_at IS NULL ORDER BY name")
    fun observeSubjects(): Flow<List<SubjectEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMaterial(material: MaterialEntity)

    @Query("SELECT * FROM materials WHERE id = :materialId")
    suspend fun material(materialId: String): MaterialEntity?

    /** Name lookup for a card's subject; the review screen shows "Biology", not "biology". */
    @Query("SELECT * FROM subjects WHERE id = :subjectId")
    suspend fun subject(subjectId: String): SubjectEntity?

    @Query("SELECT * FROM materials WHERE subject_id = :subjectId ORDER BY created_at DESC")
    fun observeMaterials(subjectId: String): Flow<List<MaterialEntity>>

    /** Idempotent chunk write: re-extraction replaces a material's chunks atomically. */
    @Transaction
    suspend fun replaceChunks(materialId: String, chunks: List<SourceChunkEntity>) {
        deleteChunksFor(materialId)
        insertChunks(chunks)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<SourceChunkEntity>)

    @Query("DELETE FROM source_chunks WHERE material_id = :materialId")
    suspend fun deleteChunksFor(materialId: String)

    @Query("SELECT * FROM source_chunks WHERE material_id = :materialId ORDER BY ordinal")
    suspend fun chunksFor(materialId: String): List<SourceChunkEntity>

    /**
     * Chunks for quiz generation, newest material first.
     *
     * Question generation needs source text, not scheduling state: a subject whose cards are all
     * future-dated still has material worth quizzing. Ordered by material recency so the caller
     * can take the newest material's chunks as one coherent context instead of mixing two
     * unrelated documents into one quiz.
     */
    @Query(
        """
        SELECT c.* FROM source_chunks c
        JOIN materials m ON m.id = c.material_id
        WHERE m.subject_id = :subjectId
        ORDER BY m.created_at DESC, c.ordinal ASC
        LIMIT :limit
        """,
    )
    suspend fun chunksForSubject(subjectId: String, limit: Int): List<SourceChunkEntity>

    /**
     * Chunks of the student's imported past papers for a subject, newest paper first.
     *
     * Exam and CBT runs read this before general material so "practise the 2023 paper" starts
     * from the 2023 paper. A separate query (rather than a filter in the hub) keeps the
     * material-kind rule in one place.
     */
    @Query(
        """
        SELECT c.* FROM source_chunks c
        JOIN materials m ON m.id = c.material_id
        WHERE m.subject_id = :subjectId AND m.kind = 'PAST_PAPER'
        ORDER BY m.created_at DESC, c.ordinal ASC
        LIMIT :limit
        """,
    )
    suspend fun pastPaperChunksForSubject(subjectId: String, limit: Int): List<SourceChunkEntity>

    /** Past papers added for a subject, newest first — what the Practice hub lists. */
    @Query(
        "SELECT * FROM materials WHERE subject_id = :subjectId AND kind = 'PAST_PAPER' " +
            "ORDER BY created_at DESC",
    )
    fun observePastPapers(subjectId: String): Flow<List<MaterialEntity>>

    @Query("SELECT * FROM source_chunks WHERE id IN (:ids) ORDER BY ordinal")
    suspend fun chunksByIds(ids: List<String>): List<SourceChunkEntity>

    /** Whole-library scan for client-side tutor retrieval (bounded by the caller). */
    @Query("SELECT * FROM source_chunks ORDER BY material_id, ordinal")
    suspend fun allChunks(): List<SourceChunkEntity>

    /** Used by "what referenced this material?" before a destructive delete. */
    @Query("SELECT COUNT(*) FROM claim_citations WHERE material_id = :materialId")
    suspend fun citationCountFor(materialId: String): Int
}

@Dao
interface GeneratedContentDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: NoteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClaims(claims: List<GeneratedClaimEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCitations(citations: List<ClaimCitationEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProvenance(provenance: ProvenanceEntity)

    /**
     * Writes a generated note and its grounding metadata as one unit.
     *
     * Replaces any previous claims/citations for the owner first: regeneration must not leave
     * stale citations pointing at chunks that no longer exist.
     */
    @Transaction
    suspend fun writeNote(
        note: NoteEntity,
        claims: List<GeneratedClaimEntity>,
        citations: List<ClaimCitationEntity>,
        provenance: ProvenanceEntity,
    ) {
        upsertNote(note)
        deleteClaimsFor(ClaimOwner.NOTE, note.id)
        upsertClaims(claims)
        upsertCitations(citations)
        upsertProvenance(provenance)
    }

    @Transaction
    suspend fun writeFlashcards(
        cards: List<FlashcardEntity>,
        scheduling: List<SchedulingEntity>,
        claims: List<GeneratedClaimEntity>,
        citations: List<ClaimCitationEntity>,
        provenance: ProvenanceEntity,
    ) {
        upsertFlashcards(cards)
        upsertScheduling(scheduling)
        cards.forEach { deleteClaimsFor(ClaimOwner.FLASHCARD_FRONT, it.id); deleteClaimsFor(ClaimOwner.FLASHCARD_BACK, it.id) }
        upsertClaims(claims)
        upsertCitations(citations)
        upsertProvenance(provenance)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFlashcards(cards: List<FlashcardEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScheduling(states: List<SchedulingEntity>)

    @Update
    suspend fun updateScheduling(state: SchedulingEntity)

    @Query("DELETE FROM generated_claims WHERE owner_type = :owner AND owner_id = :ownerId")
    suspend fun deleteClaimsFor(owner: ClaimOwner, ownerId: String)

    @Query("SELECT * FROM generated_claims WHERE owner_type = :owner AND owner_id = :ownerId ORDER BY ordinal")
    suspend fun claimsFor(owner: ClaimOwner, ownerId: String): List<GeneratedClaimEntity>

    /** Front text for every vault card, joined live so promotions drop rows automatically. */
    @Query(
        """
        SELECT c.owner_id AS ownerId, c.text AS text
        FROM generated_claims c
        JOIN flashcards f ON f.id = c.owner_id
        WHERE c.owner_type = 'FLASHCARD_FRONT' AND f.in_mistake_vault = 1 AND f.deleted_at IS NULL
        """,
    )
    fun observeVaultFronts(): Flow<List<VaultFrontRow>>

    @Query("SELECT * FROM claim_citations WHERE claim_id IN (:claimIds) ORDER BY ordinal")
    suspend fun citationsFor(claimIds: List<String>): List<ClaimCitationEntity>

    @Query("SELECT * FROM generation_provenance WHERE owner_id = :ownerId")
    suspend fun provenanceFor(ownerId: String): ProvenanceEntity?

    /**
     * Orphan sweep for [ClaimOwner]'s weaker foreign key. Run from a nightly worker; a non-zero
     * result means a cascade path was missed and should be fixed.
     */
    @Query(
        """
        SELECT COUNT(*) FROM generated_claims c
        WHERE (c.owner_type = 'NOTE' AND NOT EXISTS (SELECT 1 FROM notes n WHERE n.id = c.owner_id))
           OR (c.owner_type LIKE 'FLASHCARD%' AND NOT EXISTS (SELECT 1 FROM flashcards f WHERE f.id = c.owner_id))
           OR (c.owner_type LIKE 'QUIZ%' AND NOT EXISTS (SELECT 1 FROM quiz_questions q WHERE q.id = c.owner_id))
        """,
    )
    suspend fun orphanClaimCount(): Int
}

@Dao
interface ReviewDao {

    /**
     * The review queue.
     *
     * Ordering: **Mistake Vault cards first**, then by due date, then a stable id tiebreaker.
     * An unstable sort makes the same card appear twice in one session — the single most common
     * spaced-repetition UX bug — and the vault-first term is what makes "clear your mistakes
     * before new content" a property of the data, not of whatever the UI remembered to filter.
     * Suspended and soft-deleted cards are excluded here, not in the UI.
     */
    @Query(
        """
        SELECT f.id AS id, f.subject_id AS subjectId, f.in_mistake_vault AS inMistakeVault,
               s.due_at AS dueAt, s.interval_days AS intervalDays, s.ease_factor AS easeFactor
        FROM flashcards f
        JOIN flashcard_scheduling s ON s.flashcard_id = f.id
        WHERE f.deleted_at IS NULL AND f.suspended = 0
          AND s.due_at <= :dueBefore
          AND (:subjectId IS NULL OR f.subject_id = :subjectId)
        ORDER BY f.in_mistake_vault DESC, s.due_at ASC, f.id ASC
        LIMIT :limit
        """,
    )
    fun observeDueCards(dueBefore: Long, subjectId: String?, limit: Int): Flow<List<DueCardRow>>

    @Query(
        """
        SELECT COUNT(*) FROM flashcard_scheduling s
        JOIN flashcards f ON f.id = s.flashcard_id
        WHERE s.due_at <= :dueBefore AND f.deleted_at IS NULL AND f.suspended = 0
        """,
    )
    fun observeDueCount(dueBefore: Long): Flow<Int>

    /**
     * Due cards grouped by subject, for the Practice hub's subject picker.
     *
     * Counted here rather than in the UI so the picker opens with real numbers and a subject
     * with nothing due can be labelled honestly instead of showing every subject as "ready".
     */
    @Query(
        """
        SELECT f.subject_id AS subjectId, COUNT(*) AS dueCount
        FROM flashcards f
        JOIN flashcard_scheduling s ON s.flashcard_id = f.id
        WHERE s.due_at <= :dueBefore AND f.deleted_at IS NULL AND f.suspended = 0
        GROUP BY f.subject_id
        """,
    )
    fun observeDueCountsBySubject(dueBefore: Long): Flow<List<SubjectDueRow>>

    /** Earliest upcoming due date, for the review screen's empty-state copy. */
    @Query(
        """
        SELECT MIN(s.due_at) FROM flashcard_scheduling s
        JOIN flashcards f ON f.id = s.flashcard_id
        WHERE f.deleted_at IS NULL AND f.suspended = 0
        """,
    )
    suspend fun nextDueAt(): Long?

    // ---- Mistake Vault --------------------------------------------------------------

    /** Live count for the dashboard banner; drives the "clear your mistakes" nudge. */
    @Query(
        """
        SELECT COUNT(*) FROM flashcards f
        WHERE f.in_mistake_vault = 1 AND f.deleted_at IS NULL
        """,
    )
    fun observeVaultCount(): Flow<Int>

    /** Pulls a card out of the vault after a correct answer (promotion back to normal review). */
    @Query("UPDATE flashcards SET in_mistake_vault = 0, updated_at = :now WHERE id = :flashcardId")
    suspend fun promoteFromVault(flashcardId: String, now: Long)

    /** Sends a card to the vault after a wrong answer (the Mistake Vault demotion path). */
    @Query("UPDATE flashcards SET in_mistake_vault = 1, updated_at = :now WHERE id = :flashcardId")
    suspend fun demoteToVault(flashcardId: String, now: Long)

    /** Force-clear for "I've dealt with these": empties the vault without touching SM-2 state. */
    @Query("UPDATE flashcards SET in_mistake_vault = 0, updated_at = :now WHERE in_mistake_vault = 1 AND deleted_at IS NULL")
    suspend fun clearVault(now: Long)

    /** Vault screen membership: id, lapse count and due time for every vault card. */
    @Query(
        """
        SELECT f.id AS id, s.lapses AS lapses, s.due_at AS dueAt
        FROM flashcards f
        JOIN flashcard_scheduling s ON s.flashcard_id = f.id
        WHERE f.in_mistake_vault = 1 AND f.deleted_at IS NULL
        ORDER BY s.due_at ASC, f.id ASC
        """,
    )
    fun observeVaultMembers(): Flow<List<VaultMemberRow>>

    @Query("SELECT COUNT(*) FROM flashcard_scheduling WHERE interval_days >= :masteryDays")
    fun observeMasteredCount(masteryDays: Int): Flow<Int>

    @Query("SELECT * FROM flashcard_scheduling WHERE flashcard_id = :flashcardId")
    suspend fun scheduling(flashcardId: String): SchedulingEntity?

    @Query("SELECT * FROM flashcards WHERE id = :flashcardId")
    suspend fun flashcard(flashcardId: String): FlashcardEntity?

    /**
     * Applies one graded review atomically.
     *
     * The log and the scheduling update must land together: a log without the update replays a
     * stale interval, and an update without the log breaks the analytics the student paid for.
     * The log is also queued for sync in the same transaction, using the review-log id as the
     * idempotency key — so an offline review survives a crash and is uploaded exactly once.
     */
    @Transaction
    suspend fun applyReview(
        log: ReviewLogEntity,
        nextState: SchedulingEntity,
        xp: XpEventEntity?,
        syncItem: SyncQueueEntity,
    ) {
        insertReviewLog(log)
        updateScheduling(nextState)
        xp?.let { insertXp(it) }
        enqueueSync(syncItem)
    }

    /** Replaces one scheduling row; scoped here so [applyReview] can run in one transaction. */
    @Update
    suspend fun updateScheduling(state: SchedulingEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReviewLog(log: ReviewLogEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertXp(event: XpEventEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueueSync(item: SyncQueueEntity)

    @Query("SELECT * FROM review_logs WHERE flashcard_id = :flashcardId ORDER BY reviewed_at DESC LIMIT 1")
    suspend fun lastReview(flashcardId: String): ReviewLogEntity?

    /** Undo: delete the log and let the caller re-apply the previous state. */
    @Query("DELETE FROM review_logs WHERE id = :logId")
    suspend fun deleteReviewLog(logId: String)

    @Query("SELECT * FROM review_logs WHERE reviewed_at BETWEEN :from AND :to ORDER BY reviewed_at")
    suspend fun logsBetween(from: Long, to: Long): List<ReviewLogEntity>

    // ---- streaks (gamification; both numbers are derived from review activity) ------

    @Query("SELECT * FROM study_streaks WHERE id = 1")
    suspend fun streak(): StudyStreakEntity?

    /** Live streak for the dashboard. */
    @Query("SELECT * FROM study_streaks WHERE id = 1")
    fun observeStreak(): Flow<StudyStreakEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStreak(streak: StudyStreakEntity)

    @Query("SELECT COUNT(DISTINCT study_day_key) FROM review_logs WHERE study_day_key BETWEEN :fromDayKey AND :toDayKey")
    suspend fun activeDayCountBetween(fromDayKey: String, toDayKey: String): Int
}

/** Projection for the review queue: only what the UI renders. */
data class DueCardRow(
    val id: String,
    val subjectId: String,
    val inMistakeVault: Boolean,
    val dueAt: Long,
    val intervalDays: Int,
    val easeFactor: Double,
)

/** One row per subject with at least one due card; feeds the Practice subject picker. */
data class SubjectDueRow(
    val subjectId: String,
    val dueCount: Int,
)

/** Projection for the vault screen's member list. */
data class VaultMemberRow(
    val id: String,
    val lapses: Int,
    val dueAt: Long,
)

/** Projection pairing a vault card id with its front text. */
data class VaultFrontRow(
    val ownerId: String,
    val text: String,
)

/** One missed question, as the results screen and the Mistake Vault consume them. */
data class MissedQuestionRow(
    val questionId: String,
    val quizId: String,
    val correctOptionId: String,
)

/**
 * Every question of one attempt, joined with the student's answer.
 *
 * [selectedOptionId] is null when the question was never answered — a timed exam can end with
 * questions still on screen — and [correct] is false for those, matching the exam score, which
 * counts the whole paper as the denominator.
 */
data class AttemptQuestionRow(
    val questionId: String,
    val ordinal: Int,
    /** JSON array of `{id,text}`, exactly as stored on [QuizQuestionEntity]. */
    val options: String,
    val correctOptionId: String,
    val selectedOptionId: String?,
    val correct: Boolean,
)

/** One finished attempt, as the per-subject quiz history list renders it. */
data class QuizHistoryRow(
    val attemptId: String,
    val quizId: String,
    val scorePercent: Double,
    val totalQuestions: Int,
    val correctAnswers: Int,
    val completedAt: Long,
    val mode: String = "QUIZ",
)

@Dao
interface AccountDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUser(user: UserEntity)

    @Query("SELECT * FROM users LIMIT 1")
    suspend fun user(): UserEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun cacheEntitlement(entitlement: EntitlementCacheEntity)

    @Query("SELECT * FROM entitlement_cache WHERE id = 1")
    suspend fun entitlement(): EntitlementCacheEntity?

    @Query("SELECT * FROM entitlement_cache WHERE id = 1")
    fun observeEntitlement(): Flow<EntitlementCacheEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPurchaseToken(token: PurchaseTokenEntity)

    @Query("SELECT * FROM purchase_tokens")
    suspend fun purchaseTokens(): List<PurchaseTokenEntity>

    @Query("SELECT token FROM purchase_tokens WHERE revoked = 1")
    suspend fun revokedTokens(): List<String>

    @Query("UPDATE purchase_tokens SET revoked = 1 WHERE token = :token")
    suspend fun markRevoked(token: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun cacheQuota(quota: ScanQuotaEntity)

    @Query("SELECT * FROM scan_quota WHERE id = 1")
    suspend fun quota(): ScanQuotaEntity?

    @Query("SELECT * FROM scan_quota WHERE id = 1")
    fun observeQuota(): Flow<ScanQuotaEntity?>

    /**
     * Wipes every table holding student content.
     *
     * Account deletion must be local-first: if the network call fails afterwards, the device has
     * already forgotten the data. Ordering matters only for the claim-owner sweep, which is
     * handled by deleting content tables before claims.
     */
    @Transaction
    suspend fun wipeUserContent() {
        wipeContentTables()
        wipeAccountTables()
    }

    @Query("DELETE FROM claim_citations")
    suspend fun wipeCitations()

    @Query("DELETE FROM generated_claims")
    suspend fun wipeClaims()

    @Query("DELETE FROM generation_provenance")
    suspend fun wipeProvenance()

    @Query("DELETE FROM notes")
    suspend fun wipeNotes()

    @Query("DELETE FROM flashcard_scheduling")
    suspend fun wipeScheduling()

    @Query("DELETE FROM review_logs")
    suspend fun wipeReviewLogs()

    @Query("DELETE FROM flashcards")
    suspend fun wipeFlashcards()

    @Query("DELETE FROM source_chunks")
    suspend fun wipeChunks()

    @Query("DELETE FROM materials")
    suspend fun wipeMaterials()

    @Query("DELETE FROM subjects")
    suspend fun wipeSubjects()

    @Transaction
    suspend fun wipeContentTables() {
        wipeCitations()
        wipeClaims()
        wipeProvenance()
        wipeNotes()
        wipeScheduling()
        wipeReviewLogs()
        wipeFlashcards()
        wipeChunks()
        wipeMaterials()
        wipeSubjects()
    }

    @Query("DELETE FROM entitlement_cache")
    suspend fun wipeEntitlement()

    @Query("DELETE FROM purchase_tokens")
    suspend fun wipePurchaseTokens()

    @Query("DELETE FROM scan_quota")
    suspend fun wipeQuota()

    @Query("DELETE FROM sync_queue")
    suspend fun wipeSyncQueue()

    @Query("DELETE FROM users")
    suspend fun wipeUsers()

    @Transaction
    suspend fun wipeAccountTables() {
        wipeEntitlement()
        wipePurchaseTokens()
        wipeQuota()
        wipeSyncQueue()
        wipeUsers()
    }
}

@Dao
interface SyncQueueDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(item: SyncQueueEntity)

    @Query("SELECT * FROM sync_queue WHERE next_attempt_at <= :now ORDER BY created_at LIMIT :limit")
    suspend fun due(now: Long, limit: Int): List<SyncQueueEntity>

    @Query("DELETE FROM sync_queue WHERE client_request_id = :id")
    suspend fun ack(id: String)

    @Query("UPDATE sync_queue SET attempts = attempts + 1, last_error_key = :errorKey, next_attempt_at = :nextAttemptAt WHERE client_request_id = :id")
    suspend fun markFailed(id: String, errorKey: String, nextAttemptAt: Long)

    @Query("SELECT COUNT(*) FROM sync_queue")
    fun observePendingCount(): Flow<Int>
}

/**
 * Quiz persistence: attempts, per-question answers, and the joined rows the results screen
 * renders. The results screen reads a *projection*, never the raw answer table, so adding a
 * column to `quiz_answers` cannot change what the UI loads.
 */
@Dao
interface QuizDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQuiz(quiz: QuizEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQuestions(questions: List<QuizQuestionEntity>)

    @Query("SELECT * FROM quiz_questions WHERE quiz_id = :quizId ORDER BY ordinal")
    suspend fun questionsFor(quizId: String): List<QuizQuestionEntity>

    @Query("SELECT * FROM quizzes WHERE id = :quizId")
    suspend fun quiz(quizId: String): QuizEntity?

    @Query("SELECT * FROM quiz_questions WHERE id = :questionId")
    suspend fun question(questionId: String): QuizQuestionEntity?

    /** The newest mock's quiz row, which carries the subjects it was built from. */
    @Query(
        """
        SELECT q.* FROM quizzes q
        JOIN quiz_attempts a ON a.quiz_id = q.id
        WHERE a.mode = 'MOCK'
        ORDER BY a.started_at DESC
        LIMIT 1
        """,
    )
    suspend fun latestMockQuiz(): QuizEntity?

    @Query("SELECT * FROM quiz_attempts WHERE id = :attemptId")
    suspend fun attempt(attemptId: String): QuizAttemptEntity?

    /** Latest completed attempt — what the results screen shows when re-opened. */
    @Query("SELECT * FROM quiz_attempts WHERE completed_at IS NOT NULL ORDER BY started_at DESC LIMIT 1")
    suspend fun latestAttempt(): QuizAttemptEntity?

    /**
     * Finished attempts for one subject, newest first, with the score already worked out.
     *
     * Counted from `quiz_answers` rather than trusting the stored percentage alone: an attempt
     * completed before the score write landed still lists the right number of questions.
     */
    @Query(
        """
        SELECT a.id AS attemptId,
               a.quiz_id AS quizId,
               COALESCE(a.score_percent, 0.0) AS scorePercent,
               a.completed_at AS completedAt,
               (SELECT COUNT(*) FROM quiz_answers qa WHERE qa.attempt_id = a.id) AS totalQuestions,
               (SELECT COUNT(*) FROM quiz_answers qa WHERE qa.attempt_id = a.id AND qa.correct = 1) AS correctAnswers,
               a.mode AS mode
        FROM quiz_attempts a
        WHERE a.subject_id = :subjectId AND a.completed_at IS NOT NULL
        ORDER BY a.completed_at DESC
        LIMIT :limit
        """,
    )
    suspend fun completedAttempts(subjectId: String, limit: Int): List<QuizHistoryRow>

    /**
     * Finished exam/CBT attempts for one subject, newest first — what the Exam home's past
     * scores card lists. A dedicated query keeps the read surface small.
     */
    @Query(
        """
        SELECT a.id AS attemptId,
               a.quiz_id AS quizId,
               COALESCE(a.score_percent, 0.0) AS scorePercent,
               a.completed_at AS completedAt,
               (SELECT COUNT(*) FROM quiz_answers qa WHERE qa.attempt_id = a.id) AS totalQuestions,
               (SELECT COUNT(*) FROM quiz_answers qa WHERE qa.attempt_id = a.id AND qa.correct = 1) AS correctAnswers,
               a.mode AS mode
        FROM quiz_attempts a
        WHERE a.subject_id = :subjectId AND a.completed_at IS NOT NULL
          AND a.mode IN ('EXAM','CBT')
        ORDER BY a.completed_at DESC
        LIMIT :limit
        """,
    )
    fun observeCompletedExamAttempts(subjectId: String, limit: Int): Flow<List<QuizHistoryRow>>

    @Query(
        """
        SELECT a.id AS attemptId,
               a.quiz_id AS quizId,
               COALESCE(a.score_percent, 0.0) AS scorePercent,
               a.completed_at AS completedAt,
               (SELECT COUNT(*) FROM quiz_answers qa WHERE qa.attempt_id = a.id) AS totalQuestions,
               (SELECT COUNT(*) FROM quiz_answers qa WHERE qa.attempt_id = a.id AND qa.correct = 1) AS correctAnswers,
               a.mode AS mode
        FROM quiz_attempts a
        WHERE a.subject_id = :subjectId AND a.completed_at IS NOT NULL
          AND a.mode IN ('EXAM','CBT')
        ORDER BY a.completed_at DESC
        LIMIT :limit
        """,
    )
    suspend fun completedExamAttempts(subjectId: String, limit: Int): List<QuizHistoryRow>

    /**
     * Finished JAMB mocks, newest first. A mock covers four subjects, so it has no single
     * subject to filter by and is listed on the practice hub once it is complete.
     */
    @Query(
        """
        SELECT a.id AS attemptId,
               a.quiz_id AS quizId,
               COALESCE(a.score_percent, 0.0) AS scorePercent,
               a.completed_at AS completedAt,
               (SELECT COUNT(*) FROM quiz_answers qa WHERE qa.attempt_id = a.id) AS totalQuestions,
               (SELECT COUNT(*) FROM quiz_answers qa WHERE qa.attempt_id = a.id AND qa.correct = 1) AS correctAnswers,
               a.mode AS mode
        FROM quiz_attempts a
        WHERE a.completed_at IS NOT NULL AND a.mode = 'MOCK'
        ORDER BY a.completed_at DESC
        LIMIT :limit
        """,
    )
    fun observeCompletedMocks(limit: Int): Flow<List<QuizHistoryRow>>

    @Query("SELECT COUNT(*) FROM quiz_answers WHERE attempt_id = :attemptId")
    suspend fun answerCount(attemptId: String): Int

    @Transaction
    suspend fun startAttempt(attempt: QuizAttemptEntity) {
        insertAttempt(attempt)
    }

    @Insert
    suspend fun insertAttempt(attempt: QuizAttemptEntity)

    @Insert
    suspend fun insertAnswers(answers: List<QuizAnswerEntity>)

    /** Completes the attempt and stores its answers as one unit: a crash leaves no half-graded run. */
    @Transaction
    suspend fun completeAttempt(
        attemptId: String,
        completedAt: Long,
        scorePercent: Double,
        answers: List<QuizAnswerEntity>,
    ) {
        insertAnswers(answers)
        finishAttempt(attemptId, completedAt, scorePercent)
    }

    @Query("UPDATE quiz_attempts SET completed_at = :completedAt, score_percent = :scorePercent WHERE id = :attemptId")
    suspend fun finishAttempt(attemptId: String, completedAt: Long, scorePercent: Double)

    /**
     * The whole paper for the results breakdown, in the order it was sat.
     *
     * A LEFT JOIN, not an inner one: a timed run that hit zero has questions with no answer row,
     * and the breakdown must still show them (marked as not answered) next to the ones that were.
     */
    @Query(
        """
        SELECT qq.id AS questionId,
               qq.ordinal AS ordinal,
               qq.options AS options,
               qq.correct_option_id AS correctOptionId,
               qa.selected_option_id AS selectedOptionId,
               COALESCE(qa.correct, 0) AS correct
        FROM quiz_questions qq
        LEFT JOIN quiz_answers qa
               ON qa.attempt_id = :attemptId AND qa.question_id = qq.id
        WHERE qq.quiz_id = (SELECT quiz_id FROM quiz_attempts WHERE id = :attemptId)
        ORDER BY qq.ordinal
        """,
    )
    suspend fun attemptQuestions(attemptId: String): List<AttemptQuestionRow>

    /** The missed-question projection for the results screen ("Review missed questions"). */
    @Query(
        """
        SELECT DISTINCT qa.question_id AS questionId, qq.quiz_id AS quizId, qq.correct_option_id AS correctOptionId
        FROM quiz_answers qa
        JOIN quiz_questions qq ON qq.id = qa.question_id
        WHERE qa.attempt_id = :attemptId AND qa.correct = 0
        """,
    )
    suspend fun missedQuestions(attemptId: String): List<MissedQuestionRow>

    /**
     * Everything the student should review or vault: answered wrong **or** never answered.
     *
     * A timed run that hits zero closes with questions that have no `quiz_answers` row at all.
     * Those are misses too — the exam score already counts them as wrong — so the review list and
     * the Mistake Vault must include them. The LEFT JOIN keeps the unanswered questions in.
     */
    @Query(
        """
        SELECT DISTINCT qq.id AS questionId, qq.quiz_id AS quizId, qq.correct_option_id AS correctOptionId
        FROM quiz_questions qq
        LEFT JOIN quiz_answers qa
               ON qa.attempt_id = :attemptId AND qa.question_id = qq.id
        WHERE qq.quiz_id = (SELECT quiz_id FROM quiz_attempts WHERE id = :attemptId)
          AND (qa.question_id IS NULL OR qa.correct = 0)
        """,
    )
    suspend fun missedOrUnansweredQuestions(attemptId: String): List<MissedQuestionRow>
}
