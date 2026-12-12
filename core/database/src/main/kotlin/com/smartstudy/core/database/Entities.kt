package com.smartstudy.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Local schema.
 *
 * ## Conventions
 *  - **Ids are TEXT** (UUIDv7 where the platform allows) so rows can be created offline and
 *    merged later without an id rewrite. Domain `@JvmInline value class` ids are unwrapped in
 *    the mappers, keeping the domain strongly typed and the database simple.
 *  - **Timestamps are `Long` epoch millis (UTC).** Local dates (`due_date`, `study_day_key`)
 *    are stored as ISO strings because they are *calendar* values, not instants.
 *  - **Enums are TEXT** via [Converters]; adding a new enum constant never requires a migration.
 *  - **No user content in indices**: nothing about what a student studied is queryable by
 *    anyone reading index metadata on a compromised device.
 *  - **Generated content is relational, not a JSON blob**: `generated_claims` +
 *    `claim_citations` are what make "show me the source for this" and "what breaks if this
 *    material is deleted?" answerable in SQL rather than in application code.
 */

// ---- identity --------------------------------------------------------------------------

@Entity(tableName = "users")
data class UserEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "display_name") val displayName: String?,
    val email: String?,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    @ColumnInfo(name = "locale_tag") val localeTag: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "deletion_requested_at") val deletionRequestedAt: Long? = null,
)

// ---- study content ---------------------------------------------------------------------

@Entity(tableName = "subjects", indices = [Index("archived_at")])
data class SubjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "color_index") val colorIndex: Int,
    @ColumnInfo(name = "archived_at") val archivedAt: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(
    tableName = "materials",
    foreignKeys = [
        ForeignKey(SubjectEntity::class, ["id"], ["subject_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("subject_id"), Index("status"), Index("created_at")],
)
data class MaterialEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "subject_id") val subjectId: String,
    val title: String,
    val kind: String,
    val status: String,
    @ColumnInfo(name = "page_count") val pageCount: Int? = null,
    /** Device-local content URI. Never uploaded, never logged. */
    @ColumnInfo(name = "local_uri") val localUri: String? = null,
    @ColumnInfo(name = "remote_object_key") val remoteObjectKey: String? = null,
    @ColumnInfo(name = "byte_size") val byteSize: Long? = null,
    @ColumnInfo(name = "checksum_sha256") val checksumSha256: String? = null,
    @ColumnInfo(name = "quality") val quality: String,
    @ColumnInfo(name = "language_tag") val languageTag: String? = null,
    /** Non-null when the server asked us to re-upload (retention window elapsed). */
    @ColumnInfo(name = "upload_required_after") val uploadRequiredAfter: Long? = null,
    @ColumnInfo(name = "last_error_key") val lastErrorKey: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "source_chunks",
    foreignKeys = [ForeignKey(MaterialEntity::class, ["id"], ["material_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("material_id", "ordinal", unique = true)],
)
data class SourceChunkEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "material_id") val materialId: String,
    val ordinal: Int,
    val text: String,
    val page: Int? = null,
    @ColumnInfo(name = "char_start") val charStart: Int,
    @ColumnInfo(name = "char_end") val charEnd: Int,
    @ColumnInfo(name = "token_estimate") val tokenEstimate: Int,
)

// ---- generated artifacts + grounding ---------------------------------------------------

/**
 * Owner discriminator for [GeneratedClaimEntity].
 *
 * Using one claims table instead of six near-identical ones keeps the citation logic in one
 * place. The cost is a weaker foreign key: cascades are performed explicitly in
 * `GeneratedContentDao` inside a transaction, and `IntegrityDao` reports orphans so a nightly
 * worker can clean up. Teams that prefer strict FKs should split this per owner type.
 */
enum class ClaimOwner { NOTE, FLASHCARD_FRONT, FLASHCARD_BACK, QUIZ_STEM, QUIZ_EXPLANATION, TUTOR_ANSWER }

@Entity(
    tableName = "generated_claims",
    indices = [Index("owner_type", "owner_id", "ordinal"), Index("support")],
)
data class GeneratedClaimEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "owner_type") val ownerType: ClaimOwner,
    @ColumnInfo(name = "owner_id") val ownerId: String,
    val ordinal: Int,
    val text: String,
    /** VERIFIED_QUOTE | SUPPORTED_PARAPHRASE | PARTIAL | UNSUPPORTED */
    val support: String,
    val confidence: Double,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "claim_citations",
    indices = [Index("claim_id"), Index("chunk_id"), Index("material_id")],
)
data class ClaimCitationEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    @ColumnInfo(name = "claim_id") val claimId: String,
    val ordinal: Int,
    @ColumnInfo(name = "chunk_id") val chunkId: String,
    @ColumnInfo(name = "material_id") val materialId: String,
    val page: Int? = null,
    val quote: String? = null,
    @ColumnInfo(name = "char_start") val charStart: Int? = null,
    @ColumnInfo(name = "char_end") val charEnd: Int? = null,
)

/** Provenance is stored once per generated artifact, never per claim. */
@Entity(tableName = "generation_provenance", indices = [Index("owner_id")])
data class ProvenanceEntity(
    @PrimaryKey @ColumnInfo(name = "owner_id") val ownerId: String,
    @ColumnInfo(name = "owner_type") val ownerType: ClaimOwner,
    val provider: String,
    val model: String,
    @ColumnInfo(name = "prompt_template_id") val promptTemplateId: String,
    @ColumnInfo(name = "prompt_version") val promptVersion: Int,
    @ColumnInfo(name = "generated_at") val generatedAt: Long,
    @ColumnInfo(name = "server_request_id") val serverRequestId: String? = null,
    val coverage: Double,
    @ColumnInfo(name = "requires_human_review") val requiresHumanReview: Boolean,
    @ColumnInfo(name = "fabricated_citations") val fabricatedCitations: Int = 0,
)

@Entity(
    tableName = "notes",
    foreignKeys = [ForeignKey(MaterialEntity::class, ["id"], ["material_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("material_id"), Index("subject_id")],
)
data class NoteEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "material_id") val materialId: String,
    @ColumnInfo(name = "subject_id") val subjectId: String,
    val title: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Set when the student edited the AI text; edited notes are never silently regenerated. */
    @ColumnInfo(name = "student_edited") val studentEdited: Boolean = false,
)

@Entity(
    tableName = "flashcards",
    foreignKeys = [ForeignKey(MaterialEntity::class, ["id"], ["material_id"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("subject_id"), Index("deck_id"), Index("deleted_at")],
)
data class FlashcardEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "subject_id") val subjectId: String,
    @ColumnInfo(name = "material_id") val materialId: String?,
    @ColumnInfo(name = "deck_id") val deckId: String?,
    val tags: String, // comma-separated; free-text search only, never an access-control input
    val suspended: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
    /**
     * Mistake Vault membership (v2). A card demoted here is due **before** everything else and
     * blocks new content until it is answered correctly (`GOOD` or better) and promoted back.
     * See `ReviewDao.observeQueue` for the ordering rule and `MistakeVaultRepository` for the
     * demote/promote lifecycle.
     */
    @ColumnInfo(name = "in_mistake_vault", defaultValue = "0") val inMistakeVault: Boolean = false,
)

/**
 * Scheduling state lives in its own table so the hot review query touches only small rows.
 * It is *derived* state: it can always be rebuilt by replaying `review_logs`.
 */
@Entity(tableName = "flashcard_scheduling", indices = [Index("due_at"), Index("flashcard_id")])
data class SchedulingEntity(
    @PrimaryKey @ColumnInfo(name = "flashcard_id") val flashcardId: String,
    val repetitions: Int,
    @ColumnInfo(name = "interval_days") val intervalDays: Int,
    @ColumnInfo(name = "ease_factor") val easeFactor: Double,
    @ColumnInfo(name = "due_at") val dueAt: Long,
    @ColumnInfo(name = "last_reviewed_at") val lastReviewedAt: Long? = null,
    val lapses: Int,
    @ColumnInfo(name = "total_reviews") val totalReviews: Int,
    /** LOCAL_ONLY | SYNCED | PENDING_PUSH — offline-first write queue state. */
    @ColumnInfo(name = "sync_state") val syncState: String = "LOCAL_ONLY",
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Append-only. The audit trail behind premium retention analytics and "undo last review". */
@Entity(
    tableName = "review_logs",
    indices = [Index("flashcard_id"), Index("reviewed_at"), Index("study_day_key")],
)
data class ReviewLogEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "flashcard_id") val flashcardId: String,
    val rating: String,
    @ColumnInfo(name = "reviewed_at") val reviewedAt: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "interval_before_days") val intervalBeforeDays: Int,
    @ColumnInfo(name = "interval_after_days") val intervalAfterDays: Int,
    @ColumnInfo(name = "ease_before") val easeBefore: Double,
    @ColumnInfo(name = "ease_after") val easeAfter: Double,
    @ColumnInfo(name = "study_day_key") val studyDayKey: String,
    /** Idempotency key for the offline push, so a retried sync cannot double-apply. */
    @ColumnInfo(name = "client_request_id") val clientRequestId: String,
)

@Entity(tableName = "decks", indices = [Index("subject_id")])
data class DeckEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "subject_id") val subjectId: String,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(
    tableName = "quizzes",
    foreignKeys = [ForeignKey(MaterialEntity::class, ["id"], ["material_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("subject_id"), Index("material_id")],
)
data class QuizEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "subject_id") val subjectId: String,
    @ColumnInfo(name = "material_id") val materialId: String,
    val title: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    /** Comma-separated subject ids for a JAMB mock quiz; null for every other quiz. */
    @ColumnInfo(name = "mock_subjects") val mockSubjects: String? = null,
)

@Entity(tableName = "quiz_questions", indices = [Index("quiz_id", "ordinal", unique = true)])
data class QuizQuestionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "quiz_id") val quizId: String,
    val ordinal: Int,
    /** Question stem text. Added in v6 so offline bank questions carry their text. */
    val stem: String = "",
    /** Explanation text. Added in v6. */
    val explanation: String = "",
    /** JSON array of `{id,text}`; options are only ever read as a whole. */
    val options: String,
    @ColumnInfo(name = "correct_option_id") val correctOptionId: String,
)

@Entity(tableName = "quiz_attempts", indices = [Index("quiz_id"), Index("subject_id"), Index("started_at")])
data class QuizAttemptEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "quiz_id") val quizId: String,
    @ColumnInfo(name = "subject_id") val subjectId: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    @ColumnInfo(name = "score_percent") val scorePercent: Double? = null,
    /** QUIZ / EXAM / CBT — which pacing the attempt ran under. Added in v5. */
    @ColumnInfo(name = "mode", defaultValue = "QUIZ") val mode: String = "QUIZ",
)

@Entity(tableName = "quiz_answers", indices = [Index("attempt_id")])
data class QuizAnswerEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    @ColumnInfo(name = "attempt_id") val attemptId: String,
    @ColumnInfo(name = "question_id") val questionId: String,
    @ColumnInfo(name = "selected_option_id") val selectedOptionId: String? = null,
    val correct: Boolean,
    @ColumnInfo(name = "answered_at") val answeredAt: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long? = null,
)

// ---- planning + gamification -----------------------------------------------------------

@Entity(tableName = "deadlines", indices = [Index("subject_id"), Index("due_date")])
data class DeadlineEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "subject_id") val subjectId: String,
    val title: String,
    val kind: String,
    @ColumnInfo(name = "due_date") val dueDate: String,
    @ColumnInfo(name = "due_time_local") val dueTimeLocal: String? = null,
    @ColumnInfo(name = "weight_percent") val weightPercent: Double? = null,
    val effort: String,
    val completed: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(tableName = "study_plans", indices = [Index("week_start", unique = true)])
data class StudyPlanEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "week_start") val weekStart: String,
    val revision: Int,
    @ColumnInfo(name = "generated_at") val generatedAt: Long,
    @ColumnInfo(name = "created_by") val createdBy: String,
)

@Entity(tableName = "study_plan_blocks", indices = [Index("plan_id"), Index("start_at")])
data class StudyPlanBlockEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "plan_id") val planId: String,
    @ColumnInfo(name = "subject_id") val subjectId: String,
    @ColumnInfo(name = "deadline_id") val deadlineId: String? = null,
    val title: String,
    @ColumnInfo(name = "start_at") val startAt: Long,
    @ColumnInfo(name = "duration_minutes") val durationMinutes: Int,
    val kind: String,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    val rationale: String? = null,
)

@Entity(tableName = "pomodoro_sessions", indices = [Index("study_day_key"), Index("started_at")])
data class PomodoroSessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "subject_id") val subjectId: String?,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long? = null,
    @ColumnInfo(name = "planned_minutes") val plannedMinutes: Int,
    @ColumnInfo(name = "focused_seconds") val focusedSeconds: Int,
    val interrupted: Boolean,
    @ColumnInfo(name = "study_day_key") val studyDayKey: String,
)

@Entity(tableName = "xp_events", indices = [Index("occurred_at"), Index("study_day_key")])
data class XpEventEntity(
    /** Client request id: makes XP awards idempotent across retries and reinstalls. */
    @PrimaryKey @ColumnInfo(name = "idempotency_key") val idempotencyKey: String,
    val source: String,
    val amount: Int,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "study_day_key") val studyDayKey: String,
)

@Entity(tableName = "user_achievements", indices = [Index("unlocked_at")])
data class UserAchievementEntity(
    @PrimaryKey @ColumnInfo(name = "achievement_code") val achievementCode: String,
    @ColumnInfo(name = "unlocked_at") val unlockedAt: Long,
    @ColumnInfo(name = "progress_current") val progressCurrent: Int,
    @ColumnInfo(name = "progress_target") val progressTarget: Int,
)

/** Current streak is derived from study activity days, so the whole streak is 2 numbers. */
@Entity(tableName = "study_streaks")
data class StudyStreakEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "current_days") val currentDays: Int,
    @ColumnInfo(name = "longest_days") val longestDays: Int,
    @ColumnInfo(name = "last_study_day_key") val lastStudyDayKey: String?,
)

// ---- billing + quota -------------------------------------------------------------------

@Entity(tableName = "entitlement_cache")
data class EntitlementCacheEntity(
    @PrimaryKey val id: Int = 1,
    val tier: String,
    val source: String,
    val features: String, // comma-separated server flags; unknown flags are dropped on read
    @ColumnInfo(name = "issued_at") val issuedAt: Long,
    @ColumnInfo(name = "valid_until") val validUntil: Long,
    @ColumnInfo(name = "store_expiry") val storeExpiry: Long,
    @ColumnInfo(name = "auto_renewing") val autoRenewing: Boolean,
    @ColumnInfo(name = "in_grace_period") val inGracePeriod: Boolean,
    val revision: String,
    @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Long,
    @ColumnInfo(name = "sync_failures") val syncFailures: Int = 0,
)

/**
 * Purchase-token bookkeeping.
 *
 * [revoked] is what makes refund handling immediate: once the server reports a token revoked,
 * every subsequent cold start sees it and entitlement is withdrawn without waiting for a sync.
 */
@Entity(tableName = "purchase_tokens", indices = [Index("product_id"), Index("revoked")])
data class PurchaseTokenEntity(
    @PrimaryKey val token: String,
    @ColumnInfo(name = "product_id") val productId: String,
    @ColumnInfo(name = "base_plan_id") val basePlanId: String? = null,
    @ColumnInfo(name = "purchase_time") val purchaseTime: Long,
    @ColumnInfo(name = "expiry_time") val expiryTime: Long,
    val acknowledged: Boolean,
    val revoked: Boolean,
    @ColumnInfo(name = "verified_at") val verifiedAt: Long? = null,
    /** Dedupe ledger for redelivered Play purchase events, so a cold start is not a re-verify. */
    @ColumnInfo(name = "last_event_key") val lastEventKey: String? = null,
)

@Entity(tableName = "scan_quota")
data class ScanQuotaEntity(
    @PrimaryKey val id: Int = 1,
    /** ISO-8601 local date: the window this counter belongs to. */
    @ColumnInfo(name = "study_day_key") val studyDayKey: String,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    val limit: Int,
    val consumed: Int,
    @ColumnInfo(name = "pending_reservations") val pendingReservations: Int,
    @ColumnInfo(name = "synced_at") val syncedAt: Long,
)

/**
 * Offline write queue. Every mutation is appended here first and pushed when connectivity
 * returns; [clientRequestId] is the server-side idempotency key, so a push that succeeded but
 * whose response was lost is not applied twice.
 */
@Entity(tableName = "sync_queue", indices = [Index("created_at"), Index("attempts")])
data class SyncQueueEntity(
    @PrimaryKey @ColumnInfo(name = "client_request_id") val clientRequestId: String,
    val operation: String,
    val payload: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val attempts: Int,
    @ColumnInfo(name = "last_error_key") val lastErrorKey: String? = null,
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long,
)
