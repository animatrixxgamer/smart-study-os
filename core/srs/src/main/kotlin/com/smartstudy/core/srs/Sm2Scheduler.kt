package com.smartstudy.core.srs

import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.model.FlashcardId
import com.smartstudy.core.model.Rating
import com.smartstudy.core.model.ReviewLog
import com.smartstudy.core.model.ReviewLogId
import com.smartstudy.core.model.SchedulingConfig
import com.smartstudy.core.model.SchedulingState
import com.smartstudy.core.model.UserId
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Result of a single scheduling decision. Pure data — nothing is persisted here, which is
 * what makes the algorithm trivially unit-testable and replayable from the review log.
 */
data class ScheduleResult(
    val next: SchedulingState,
    val rating: Rating,
    val quality: Int,
    val wasLapse: Boolean,
    val easeBefore: Double,
    val easeAfter: Double,
    val intervalBeforeDays: Int,
    val intervalAfterDays: Int,
    /** True once the card crosses [SchedulingConfig.masteryIntervalDays]. Feeds achievements. */
    val becameMastered: Boolean,
) {
    /** Caller-supplied id/user kept out of the pure algorithm. */
    fun toReviewLog(
        id: ReviewLogId,
        userId: UserId,
        studiedOn: StudyDay,
        durationMs: Long,
    ): ReviewLog = ReviewLog(
        id = id,
        userId = userId,
        flashcardId = next.flashcardId,
        rating = rating,
        reviewedAt = next.lastReviewedAt ?: next.updatedAt,
        durationMs = durationMs,
        intervalBeforeDays = intervalBeforeDays,
        intervalAfterDays = intervalAfterDays,
        easeBefore = easeBefore,
        easeAfter = easeAfter,
        studyDayKey = StudyDay.key(studiedOn.date),
    )
}

/** Seam so premium variants (full SM-2 + fuzz/retention) can be swapped for the free one. */
fun interface FlashcardScheduler {
    fun review(
        state: SchedulingState,
        rating: Rating,
        reviewedAt: Instant,
        config: SchedulingConfig = SchedulingConfig(),
    ): ScheduleResult
}

/**
 * SM-2 spaced repetition (SuperMemo 2, Wozniak 1987), with documented, explicit choices.
 *
 * ## Field mapping
 * | SM-2 | This implementation |
 * |---|---|
 * | `q` (0..5) | `Rating.quality`: AGAIN=1, HARD=3, GOOD=4, EASY=5 |
 * | `n` (repetitions) | [SchedulingState.repetitions] |
 * | `I` (interval days) | [SchedulingState.intervalDays] |
 * | `EF` | [SchedulingState.easeFactor] |
 * | next review date | [SchedulingState.dueAt] |
 *
 * ## Deliberate design decisions (all covered by tests)
 * 1. **Lapse threshold is `q < 3`.** AGAIN and nothing else is a lapse. There is no way to
 *    record `q = 0` (no response); abandoned sessions are simply not logged.
 * 2. **Ease is recalculated for *every* grade, then applied to interval growth.** The paper
 *    lists the EF update after the interval, but then uses the same EF value next cycle.
 *    Updating first and applying immediately is mathematically equivalent for the growth
 *    step and makes the ordering explicit rather than incidental.
 * 3. **Intervals are measured from the review moment, not the previous due date.** A student
 *    who reviews three days late gets `now + intervalDays`, not `dueAt + intervalDays`.
 *    Late-completion time is forgiven, so an irregular routine cannot cause interval blow-up.
 * 4. **Ease is floored at 1.3** (SM-2 mandate) and **capped at [SchedulingConfig.maxEaseFactor]**
 *    (this is an addition: pure SM-2 is unbounded, which lets EASY cards drift to 30-day
 *    intervals after a handful of reviews).
 * 5. **A lapse schedules a short relearning step** ([SchedulingConfig.relearnDelayMinutes])
 *    while zeroing `repetitions` and setting `intervalDays = 0`. Canonical SM-2 would put the
 *    card in a 1-day bin; a 10-minute step is better for a 15-minute commute session.
 * 6. **HARD/EASY multipliers only apply to graduated cards** (`repetitions >= 2`). Setting
 *    both to `1.0` recovers byte-for-byte canonical SM-2 behaviour for GOOD grades.
 * 7. **Fuzzing is deterministic** (hash of the card id), so tests, replays and the server-side
 *    recomputation all agree. Free tier uses `fuzzPercent = 0.0`.
 *
 * The function is **pure**: same inputs always produce the same output, and nothing is
 * written. The review journal ([ReviewLog]) is the source of truth; scheduling state can
 * always be rebuilt by replaying it.
 */
object Sm2Scheduler : FlashcardScheduler {

    override fun review(
        state: SchedulingState,
        rating: Rating,
        reviewedAt: Instant,
        config: SchedulingConfig,
    ): ScheduleResult {
        val quality = rating.quality
        require(quality in 0..5) { "SM-2 quality must be in 0..5, got $quality" }

        val easeBefore = state.easeFactor
        val intervalBefore = state.intervalDays
        val wasLapse = Rating.isLapse(quality)

        // Step 1: ease factor update — EF' = EF + (0.1 - (5-q) * (0.08 + (5-q) * 0.02))
        val easeAfter = updateEaseFactor(easeBefore, quality, config)

        // Step 2: repetitions / interval / due date
        val repetitions: Int
        val intervalDays: Int
        val dueAt: Instant
        val lapses: Int

        if (wasLapse) {
            repetitions = 0
            lapses = state.lapses + 1
            intervalDays = 0
            dueAt = reviewedAt.plusSeconds(config.relearnDelayMinutes * 60L)
        } else {
            repetitions = state.repetitions + 1
            lapses = state.lapses
            intervalDays = growthInterval(
                repetitionsBefore = state.repetitions,
                intervalBeforeDays = intervalBefore,
                easeAfter = easeAfter,
                rating = rating,
                cardId = state.flashcardId,
                config = config,
            )
            dueAt = reviewedAt.plusSeconds(intervalDays.toLong() * SECONDS_PER_DAY)
        }

        val next = state.copy(
            repetitions = repetitions,
            intervalDays = intervalDays,
            easeFactor = easeAfter,
            dueAt = dueAt,
            lastReviewedAt = reviewedAt,
            lapses = lapses,
            totalReviews = state.totalReviews + 1,
            updatedAt = reviewedAt,
        )

        return ScheduleResult(
            next = next,
            rating = rating,
            quality = quality,
            wasLapse = wasLapse,
            easeBefore = easeBefore,
            easeAfter = easeAfter,
            intervalBeforeDays = intervalBefore,
            intervalAfterDays = intervalDays,
            becameMastered = !wasLapse &&
                intervalBefore < config.masteryIntervalDays &&
                intervalDays >= config.masteryIntervalDays,
        )
    }

    /**
     * The SM-2 interval table with a "learning steps" front-end.
     *
     * ```
     * repetitions 0 -> firstIntervalDays   (default 1 day)
     * repetitions 1 -> secondIntervalDays  (default 6 days)
     * repetitions 2+-> round(previousInterval * EF * ratingMultiplier), clamped
     * ```
     */
    private fun growthInterval(
        repetitionsBefore: Int,
        intervalBeforeDays: Int,
        easeAfter: Double,
        rating: Rating,
        cardId: FlashcardId,
        config: SchedulingConfig,
    ): Int {
        val raw = when (repetitionsBefore) {
            0 -> config.firstIntervalDays.toDouble()
            1 -> config.secondIntervalDays.toDouble()
            else -> intervalBeforeDays.coerceAtLeast(1) * easeAfter * ratingMultiplier(rating, config)
        }
        val fuzzed = applyDeterministicFuzz(raw, cardId, config)
        return fuzzed.roundToInt().coerceIn(1, config.maxIntervalDays)
    }

    private fun ratingMultiplier(rating: Rating, config: SchedulingConfig): Double = when (rating) {
        Rating.HARD -> config.hardIntervalMultiplier
        Rating.GOOD -> 1.0
        Rating.EASY -> config.easyIntervalMultiplier
        Rating.AGAIN -> 1.0 // unreachable: AGAIN is always a lapse
    }

    /**
     * `EF' = EF + (0.1 - (5-q) * (0.08 + (5-q) * 0.02))`, clamped to
     * [`SchedulingConfig.minEaseFactor`, `SchedulingConfig.maxEaseFactor`].
     *
     * Penalty per grade: q=5 -> +0.10, q=4 -> 0.00, q=3 -> -0.14, q=1 -> -0.54.
     */
    internal fun updateEaseFactor(current: Double, quality: Int, config: SchedulingConfig): Double {
        val delta = 0.1 - (5 - quality) * (0.08 + (5 - quality) * 0.02)
        return (current + delta).coerceIn(config.minEaseFactor, config.maxEaseFactor)
    }

    /**
     * Spreads review load across days without breaking determinism: the same card always
     * receives the same adjustment, so client and server never disagree.
     */
    private fun applyDeterministicFuzz(intervalDays: Double, cardId: FlashcardId, config: SchedulingConfig): Double {
        if (config.fuzzPercent <= 0.0 || intervalDays < MIN_FUZZABLE_INTERVAL_DAYS) return intervalDays
        val normalized = (abs(cardId.value.hashCode()) % 1000) / 1000.0 // [0, 1)
        val factor = 1.0 + config.fuzzPercent * (2 * normalized - 1)
        return intervalDays * factor
    }

    /**
     * Convenience for the review UI: shows what each button will do ("Good · 6 d") before
     * the student taps it. Implemented with the same pure function, so the preview can never
     * drift from the real outcome.
     */
    fun previewIntervals(
        state: SchedulingState,
        reviewedAt: Instant,
        config: SchedulingConfig = SchedulingConfig(),
    ): Map<Rating, ScheduleResult> =
        Rating.entries.associateWith { review(state, it, reviewedAt, config) }

    /** Leech detection for premium retention analytics; not a scheduling decision. */
    fun isLeech(state: SchedulingState, threshold: Int = 8): Boolean = state.lapses >= threshold

    /** Retention proxy over a window: share of reviews that were not lapses. */
    fun retentionRate(logs: List<ReviewLog>, fromInclusive: Instant, toExclusive: Instant): Double {
        val window = logs.filter { it.reviewedAt >= fromInclusive && it.reviewedAt < toExclusive }
        if (window.isEmpty()) return 0.0
        val successes = window.count { !Rating.isLapse(it.rating.quality) }
        return successes.toDouble() / window.size
    }

    private const val SECONDS_PER_DAY = 86_400L
    private const val MIN_FUZZABLE_INTERVAL_DAYS = 2.5
}
