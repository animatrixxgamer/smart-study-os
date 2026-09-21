package com.smartstudy.app.ui.review

import com.smartstudy.core.common.Outcome
import com.smartstudy.core.model.FlashcardId
import com.smartstudy.core.srs.ScheduleResult
import java.time.Instant

/**
 * Placeholder bound in the DI graph until `:core:data` lands (milestone 2).
 *
 * ### Why this exists as a named type instead of a throwing stub or a `@Provides` lambda
 *  - **It compiles and runs.** The review screen renders its real Empty state, so the flow, the
 *    sealed UI state and the Compose layout are all exercisable on a device today.
 *  - **It is honest.** Nothing is faked: no invented cards, no synthetic review history. A student
 *    (or a tester) sees "nothing due right now", which is true — there is no persistence yet.
 *  - **It is visible.** The binding sits in `AppModule` next to the real ones, so it cannot be
 *    forgotten the way a `TODO()` buried in a repository would be.
 *
 * The Room-backed replacement is a ~60-line class: read the due queue from `ReviewDao`, apply the
 * review transaction (`applyReview`), and observe counts. See `Daos.kt`.
 */
class PendingPersistenceReviewRepository : ReviewRepository {

    override suspend fun nextCard(subjectId: String?): Outcome<ReviewCardUi?> = Outcome.Success(null)

    override suspend fun applyRating(
        flashcardId: FlashcardId,
        result: ScheduleResult,
        durationMs: Long,
    ): Outcome<Unit> = Outcome.Failure(
        com.smartstudy.core.common.AppError.Unknown(
            "Review persistence is not wired yet; the SM-2 result was computed but not stored",
        ),
    )

    override suspend fun nextDueAt(): Instant? = null
}
