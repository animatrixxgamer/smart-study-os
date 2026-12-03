package com.smartstudy.app.data.repo

import com.smartstudy.app.ui.review.ReviewCardUi
import com.smartstudy.app.ui.review.ReviewRepository
import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.ClaimOwner
import com.smartstudy.core.database.GeneratedClaimEntity
import com.smartstudy.core.database.GeneratedContentDao
import com.smartstudy.core.database.ReviewDao
import com.smartstudy.core.database.ReviewLogEntity
import com.smartstudy.core.database.SchedulingEntity
import com.smartstudy.core.database.SyncQueueEntity
import com.smartstudy.core.database.XpEventEntity
import com.smartstudy.core.model.FlashcardId
import com.smartstudy.core.model.RequestIds
import com.smartstudy.core.model.ReviewLogId
import com.smartstudy.core.model.SchedulingState
import com.smartstudy.core.model.SupportLevel
import com.smartstudy.core.model.UserId
import com.smartstudy.core.srs.ScheduleResult
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Room-backed [ReviewRepository].
 *
 * Design points that matter:
 *  - **The queue query decides order** (`in_mistake_vault DESC, due_at ASC, id ASC`), so the
 *    Mistake Vault's "clear mistakes before new content" rule survives every future UI rewrite.
 *  - **The same `SchedulingState` is used for preview and apply** — it is loaded from
 *    `flashcard_scheduling` and carried on [ReviewCardUi], so what the interval button promised
 *    is exactly what SM-2 applies.
 *  - **One transaction per review** (`ReviewDao.applyReview`): log + scheduling + XP + sync
 *    enqueue land together, so a crash can never record a grade without its state change.
 *  - **Offline-first**: a review is written locally and queued for push; server sync is a
 *    separate concern that must never block or undo the local write.
 */
@Singleton
class RoomReviewRepository @Inject constructor(
    private val reviewDao: ReviewDao,
    private val generatedContentDao: GeneratedContentDao,
    private val contentDao: com.smartstudy.core.database.ContentDao,
    private val timeProvider: TimeProvider,
    private val zone: java.time.ZoneId,
) : ReviewRepository {

    /**
     * **Assumption (auth milestone pending):** a single local identity, same as the scan flow.
     * Server sync keys on this id; sign-in migrates it rather than inventing a second identity.
     */
    private val userId = UserId("local-user")

    override suspend fun nextCard(subjectId: String?): Outcome<ReviewCardUi?> {
        return try {
        val now = timeProvider.now()
        val due = reviewDao
            .observeDueCards(dueBefore = now.toEpochMilli(), subjectId = subjectId, limit = QUEUE_LIMIT)
            .first()
        val row = due.firstOrNull() ?: return Outcome.Success(null)

        val scheduling = reviewDao.scheduling(row.id)
            ?: return Outcome.Failure(AppError.Storage("Scheduling row missing for ${row.id}"))
        val front = generatedContentDao.claimsFor(ClaimOwner.FLASHCARD_FRONT, row.id).firstOrNull()
        val back = generatedContentDao.claimsFor(ClaimOwner.FLASHCARD_BACK, row.id).firstOrNull()
        if (front == null || back == null) {
            // A scheduling row without claims means a partial write (older build, crashed
            // generation): hide the card rather than render "null" mid-session.
            return Outcome.Failure(AppError.Storage("Claims missing for flashcard ${row.id}"))
        }

        // The card carries a subject id; the screen shows the student-facing name.
        val subjectName = contentDao.subject(row.subjectId)?.name ?: row.subjectId

        Outcome.Success(
            ReviewCardUi(
                flashcardId = FlashcardId(row.id),
                front = front.text,
                back = back.text,
                support = runCatching { SupportLevel.valueOf(front.support) }
                    .getOrDefault(SupportLevel.UNSUPPORTED),
                subjectId = row.subjectId,
                subjectName = subjectName,
                scheduling = scheduling.toDomain(),
                inMistakeVault = row.inMistakeVault,
                intervalLabels = emptyMap(), // computed by the ViewModel via the real scheduler
            ),
        )
    } catch (failure: kotlinx.coroutines.CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            Outcome.Failure(AppError.Storage("Queue read failed: ${failure.message}", failure))
        }
    }

    override suspend fun applyRating(
        flashcardId: FlashcardId,
        result: ScheduleResult,
        durationMs: Long,
    ): Outcome<Unit> = try {
        val now = timeProvider.now()
        val day = StudyDay.of(now, zone)
        val logId = ReviewLogId(RequestIds.new("rlog").value)
        reviewDao.applyReview(
            log = logEntity(result, logId, day, durationMs, now),
            nextState = schedulingEntity(result.next, now),
            xp = xpEvent(result, day, now),
            syncItem = syncItem(logId, now),
        )

        // ---- Mistake Vault lifecycle --------------------------------------------------
        // A wrong answer (lapse) sends the card to the vault; the vault gates new content and
        // the first correct answer pulls the card back out. Kept *outside* applyReview on
        // purpose: it is a product rule layered on top of scheduling, not part of SM-2.
        if (result.wasLapse) {
            reviewDao.demoteToVault(result.next.flashcardId.value, now.toEpochMilli())
        } else {
            reviewDao.promoteFromVault(result.next.flashcardId.value, now.toEpochMilli())
        }
        Outcome.Success(Unit)
    } catch (failure: kotlinx.coroutines.CancellationException) {
        throw failure
    } catch (failure: Throwable) {
        Outcome.Failure(AppError.Storage("applyReview failed: ${failure.message}", failure))
    }

    override suspend fun nextDueAt(): Instant? =
        reviewDao.nextDueAt()?.let(Instant::ofEpochMilli)

    // ---- mapping helpers ----------------------------------------------------------------

    private fun SchedulingEntity.toDomain() = SchedulingState(
        flashcardId = FlashcardId(flashcardId),
        repetitions = repetitions,
        intervalDays = intervalDays,
        easeFactor = easeFactor,
        dueAt = Instant.ofEpochMilli(dueAt),
        lastReviewedAt = lastReviewedAt?.let(Instant::ofEpochMilli),
        lapses = lapses,
        totalReviews = totalReviews,
        updatedAt = Instant.ofEpochMilli(updatedAt),
    )

    private fun logEntity(
        result: ScheduleResult,
        logId: ReviewLogId,
        day: StudyDay,
        durationMs: Long,
        now: Instant,
    ) = ReviewLogEntity(
        id = logId.value,
        flashcardId = result.next.flashcardId.value,
        rating = result.rating.name,
        reviewedAt = now.toEpochMilli(),
        durationMs = durationMs,
        intervalBeforeDays = result.intervalBeforeDays,
        intervalAfterDays = result.intervalAfterDays,
        easeBefore = result.easeBefore,
        easeAfter = result.easeAfter,
        studyDayKey = StudyDay.key(day.date),
        clientRequestId = logId.value,
    )

    private fun schedulingEntity(next: SchedulingState, now: Instant) = SchedulingEntity(
        flashcardId = next.flashcardId.value,
        repetitions = next.repetitions,
        intervalDays = next.intervalDays,
        easeFactor = next.easeFactor,
        dueAt = next.dueAt.toEpochMilli(),
        lastReviewedAt = next.lastReviewedAt?.toEpochMilli(),
        lapses = next.lapses,
        totalReviews = next.totalReviews,
        syncState = SYNC_LOCAL_ONLY,
        updatedAt = now.toEpochMilli(),
    )

    /**
     * XP for a completed review. The idempotency key embeds the card and the review instant, so
     * a retried sync can never double-award. Amount is coarse on purpose: activity, not score.
     */
    private fun xpEvent(result: ScheduleResult, day: StudyDay, now: Instant) = XpEventEntity(
        idempotencyKey = "xp:${result.next.flashcardId.value}:${now.toEpochMilli()}",
        source = "review",
        amount = XP_PER_REVIEW,
        occurredAt = now.toEpochMilli(),
        studyDayKey = StudyDay.key(day.date),
    )

    private fun syncItem(logId: ReviewLogId, now: Instant) = SyncQueueEntity(
        clientRequestId = logId.value,
        operation = OP_REVIEW_PUSH,
        payload = logId.value,
        createdAt = now.toEpochMilli(),
        attempts = 0,
        nextAttemptAt = now.toEpochMilli(),
    )

    private companion object {
        const val QUEUE_LIMIT = 50
        const val XP_PER_REVIEW = 2
        const val SYNC_LOCAL_ONLY = "LOCAL_ONLY"
        const val OP_REVIEW_PUSH = "review_log.push"
    }
}
