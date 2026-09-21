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

    @Query("SELECT * FROM subjects WHERE archived_at IS NULL ORDER BY name")
    fun observeSubjects(): Flow<List<SubjectEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMaterial(material: MaterialEntity)

    @Query("SELECT * FROM materials WHERE id = :materialId")
    suspend fun material(materialId: String): MaterialEntity?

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

    @Query("SELECT * FROM source_chunks WHERE id IN (:ids) ORDER BY ordinal")
    suspend fun chunksByIds(ids: List<String>): List<SourceChunkEntity>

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
     * Ordering is by due date then a stable tiebreaker, because an unstable sort makes the same
     * card appear twice in one session — the single most common spaced-repetition UX bug.
     * Suspended and soft-deleted cards are excluded here, not filtered in the UI.
     */
    @Query(
        """
        SELECT f.id AS id, f.subject_id AS subjectId, s.due_at AS dueAt,
               s.interval_days AS intervalDays, s.ease_factor AS easeFactor
        FROM flashcards f
        JOIN flashcard_scheduling s ON s.flashcard_id = f.id
        WHERE f.deleted_at IS NULL AND f.suspended = 0
          AND s.due_at <= :dueBefore
          AND (:subjectId IS NULL OR f.subject_id = :subjectId)
        ORDER BY s.due_at ASC, f.id ASC
        LIMIT :limit
        """,
    )
    fun observeDueCards(dueBefore: Long, subjectId: String?, limit: Int): Flow<List<DueCardRow>>

    @Query("SELECT COUNT(*) FROM flashcard_scheduling s JOIN flashcards f ON f.id = s.flashcard_id WHERE s.due_at <= :dueBefore AND f.deleted_at IS NULL AND f.suspended = 0")
    fun observeDueCount(dueBefore: Long): Flow<Int>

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
}

/** Projection for the review queue: only what the UI renders. */
data class DueCardRow(
    val id: String,
    val subjectId: String,
    val dueAt: Long,
    val intervalDays: Int,
    val easeFactor: Double,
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
