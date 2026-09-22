package com.smartstudy.core.model

import java.time.Instant

/**
 * Spaced-repetition vocabulary.
 *
 * [Rating] is what the UI produces; `Sm2Scheduler` (module `:core:srs`) is the only place
 * that understands how a rating mutates [SchedulingState].
 */

/** Four-button review UI (Anki-style), mapped to SM-2 quality internally. */
enum class Rating(val quality: Int) {
    /** Total lapse. q=1 (not 0): a 0 is reserved for "no response", which we never record. */
    AGAIN(1),
    HARD(3),
    GOOD(4),
    EASY(5);

    companion object {
        /** SM-2 uses a 0..5 scale; anything below 3 is a failed recall. */
        fun isLapse(quality: Int): Boolean = quality < 3
    }
}

/**
 * Per-card scheduling state. Immutable — the scheduler returns a new instance.
 *
 * All timestamps are UTC instants. "Due today" is a *view* concern computed with the
 * user's [com.smartstudy.core.common.StudyDay] zone, never baked into this record.
 */
data class SchedulingState(
    val flashcardId: FlashcardId,
    /** Number of consecutive successful recalls. Reset to 0 on a lapse. */
    val repetitions: Int = 0,
    /** Current inter-repetition interval in whole days. 0 == learning/relearning. */
    val intervalDays: Int = 0,
    /** SM-2 ease factor. Never below [SchedulingConfig.minEaseFactor]. */
    val easeFactor: Double = SchedulingConfig.DEFAULT_INITIAL_EASE_FACTOR,
    val dueAt: Instant,
    val lastReviewedAt: Instant? = null,
    /** Total lapses; drives "leech" detection in premium retention analytics. */
    val lapses: Int = 0,
    val totalReviews: Int = 0,
    val updatedAt: Instant,
)

/** Immutable review journal entry — the audit trail behind retention analytics. */
data class ReviewLog(
    val id: ReviewLogId,
    val userId: UserId,
    val flashcardId: FlashcardId,
    val rating: Rating,
    val reviewedAt: Instant,
    val durationMs: Long,
    val intervalBeforeDays: Int,
    val intervalAfterDays: Int,
    val easeBefore: Double,
    val easeAfter: Double,
    val studyDayKey: String,
)

/**
 * Tunables for the scheduler. Values are defaults for a *student* audience, not Anki
 * power users: shorter initial intervals so the first session feels productive.
 */
data class SchedulingConfig(
    val initialEaseFactor: Double = DEFAULT_INITIAL_EASE_FACTOR,
    val minEaseFactor: Double = 1.3,
    /** Addition to canonical SM-2, which leaves EF unbounded. See `Sm2Scheduler` decision 4. */
    val maxEaseFactor: Double = 3.0,
    val firstIntervalDays: Int = 1,
    val secondIntervalDays: Int = 6,
    val maxIntervalDays: Int = 365 * 2,
    /** Interval at which a card is counted as "mastered" (dashboard metric + achievement). */
    val masteryIntervalDays: Int = 21,
    /** Relearn delay after a lapse, in minutes. Fractional days are not representable. */
    val relearnDelayMinutes: Long = 10,
    /**
     * HARD interval growth multiplier. The ease drop already shortens HARD, so the default
     * 1.0 (canonical SM-2) guarantees HARD never schedules further out than GOOD; a value
     * above 1.0 can invert that ordering at low ease factors.
     */
    val hardIntervalMultiplier: Double = 1.0,
    /** Premium "easy" multiplier for the EASY button. */
    val easyIntervalMultiplier: Double = 1.3,
    /**
     * Deterministic load spreading: interval is jittered by up to ±[fuzzPercent] using a
     * hash of the card id. Free tier uses 0 (fully predictable); premium may enable it.
     */
    val fuzzPercent: Double = 0.0,
) {
    init {
        require(minEaseFactor >= 1.3) { "SM-2 requires minEaseFactor >= 1.3" }
        require(maxEaseFactor > minEaseFactor) { "maxEaseFactor must exceed minEaseFactor" }
        require(initialEaseFactor in minEaseFactor..maxEaseFactor)
        require(firstIntervalDays >= 1 && secondIntervalDays > firstIntervalDays)
        require(maxIntervalDays >= secondIntervalDays)
        require(masteryIntervalDays >= secondIntervalDays)
        require(hardIntervalMultiplier > 0.0 && easyIntervalMultiplier >= hardIntervalMultiplier)
        require(relearnDelayMinutes in 1..1440) { "Relearn delay must be 1 minute..24 hours" }
        require(fuzzPercent in 0.0..0.5)
    }

    companion object {
        /** Canonical SM-2 starting ease; the shared default for [SchedulingState.easeFactor]. */
        const val DEFAULT_INITIAL_EASE_FACTOR = 2.5

        /** Free tier: canonical SM-2, no fuzz, no retention analytics. */
        val BASIC = SchedulingConfig()

        /** Premium: load-spreading fuzz turned on. */
        val ADVANCED = SchedulingConfig(fuzzPercent = 0.05)
    }
}
