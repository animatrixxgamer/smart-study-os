package com.smartstudy.core.model

/**
 * Typed identifiers.
 *
 * Value classes (not raw Strings/u64) so that swapping a QuizId into a FlashcardId
 * parameter is a compile error. Persisted as TEXT (UUIDv7 where available) so IDs are
 * sortable by creation time and can be generated client-side while offline.
 */
@JvmInline value class UserId(val value: String)
@JvmInline value class SubjectId(val value: String)
@JvmInline value class MaterialId(val value: String)
@JvmInline value class ChunkId(val value: String)
@JvmInline value class NoteId(val value: String)
@JvmInline value class FlashcardId(val value: String)
@JvmInline value class DeckId(val value: String)
@JvmInline value class QuizId(val value: String)
@JvmInline value class QuestionId(val value: String)
@JvmInline value class AttemptId(val value: String)
@JvmInline value class DeadlineId(val value: String)
@JvmInline value class StudyPlanId(val value: String)
@JvmInline value class ReviewLogId(val value: String)
@JvmInline value class PomodoroSessionId(val value: String)
@JvmInline value class AchievementId(val value: String)
@JvmInline value class ClientRequestId(val value: String)

/**
 * Idempotency key factory.
 *
 * Every mutating call (AI generation, scan consume, billing verify, sync push) carries a
 * [ClientRequestId] so retries after a timeout do not double-charge quota or duplicate rows.
 * Clients generate it once per logical operation and reuse it across retries.
 */
object RequestIds {
    fun new(prefix: String): ClientRequestId =
        ClientRequestId("$prefix-" + java.util.UUID.randomUUID().toString())
}
