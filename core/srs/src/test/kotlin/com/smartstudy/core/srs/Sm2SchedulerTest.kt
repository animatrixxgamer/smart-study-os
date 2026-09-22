package com.smartstudy.core.srs

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.common.MutableTimeProvider
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.model.FlashcardId
import com.smartstudy.core.model.Rating
import com.smartstudy.core.model.ReviewLog
import com.smartstudy.core.model.ReviewLogId
import com.smartstudy.core.model.SchedulingConfig
import com.smartstudy.core.model.SchedulingState
import com.smartstudy.core.model.UserId
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * SM-2 conformance + edge-case suite.
 *
 * Pure JVM tests (no Android, no DB) — they run in milliseconds and are the regression net
 * for the highest-risk algorithm in the product. Every rule documented in [Sm2Scheduler] has
 * at least one test here.
 */
class Sm2SchedulerTest {

    private val t0: Instant = Instant.parse("2026-09-13T09:00:00Z")
    private val basic = SchedulingConfig.BASIC

    private fun state(
        cardId: String = "card-1",
        repetitions: Int = 0,
        intervalDays: Int = 0,
        easeFactor: Double = 2.5,
        dueAt: Instant = t0,
        lapses: Int = 0,
        totalReviews: Int = 0,
    ) = SchedulingState(
        flashcardId = FlashcardId(cardId),
        repetitions = repetitions,
        intervalDays = intervalDays,
        easeFactor = easeFactor,
        dueAt = dueAt,
        lapses = lapses,
        totalReviews = totalReviews,
        updatedAt = dueAt,
    )

    private fun review(
        state: SchedulingState,
        rating: Rating,
        now: Instant = t0,
        config: SchedulingConfig = basic,
    ) = Sm2Scheduler.review(state, rating, now, config)

    private fun dueInDays(result: ScheduleResult, now: Instant = t0): Long =
        ChronoUnit.SECONDS.between(now, result.next.dueAt) / 86_400

    // ---- interval ladder -------------------------------------------------------------

    @Test
    fun `first successful review uses the first learning interval`() {
        val result = review(state(), Rating.GOOD)

        assertThat(result.next.repetitions).isEqualTo(1)
        assertThat(result.next.intervalDays).isEqualTo(1)
        assertThat(dueInDays(result)).isEqualTo(1)
        assertThat(result.wasLapse).isFalse()
    }

    @Test
    fun `second successful review uses the second learning interval`() {
        val result = review(state(repetitions = 1, intervalDays = 1), Rating.GOOD)

        assertThat(result.next.repetitions).isEqualTo(2)
        assertThat(result.next.intervalDays).isEqualTo(6)
    }

    @Test
    fun `third and later reviews multiply previous interval by the ease factor`() {
        val result = review(state(repetitions = 2, intervalDays = 6, easeFactor = 2.5), Rating.GOOD)

        // 6 * 2.5 = 15, GOOD multiplier is 1.0 so this is canonical SM-2.
        assertThat(result.next.intervalDays).isEqualTo(15)
        assertThat(result.next.easeFactor).isWithin(1e-9).of(2.5)
    }

    @Test
    fun `easy yields a longer interval than good which beats hard`() {
        val start = state(repetitions = 2, intervalDays = 6)
        val hard = review(start, Rating.HARD).next.intervalDays
        val good = review(start, Rating.GOOD).next.intervalDays
        val easy = review(start, Rating.EASY).next.intervalDays

        assertThat(hard).isEqualTo(14)  // 6 * 2.36 * 1.0 (ease drop only)
        assertThat(good).isEqualTo(15)  // 6 * 2.50 * 1.0
        assertThat(easy).isEqualTo(20)  // 6 * 2.60 * 1.3
        assertThat(hard).isLessThan(good)
        assertThat(good).isLessThan(easy)
    }

    @Test
    fun `intervals grow monotonically across a long run of good reviews`() {
        val reviews = MutableTimeProvider(t0)
        var current = state()
        var previousInterval = 0
        var masteredAt: Int? = null

        repeat(6) { index ->
            val result = review(current, Rating.GOOD, reviews.now())
            assertThat(result.next.intervalDays).isGreaterThan(previousInterval)
            if (result.becameMastered) masteredAt = index
            previousInterval = result.next.intervalDays
            reviews.advanceDays(result.next.intervalDays.toLong())
            current = result.next
        }

        // 1 -> 6 -> 15 -> 38 -> 95 -> 238 days
        assertThat(current.intervalDays).isEqualTo(238)
        assertThat(masteredAt).isNotNull()
        assertThat(current.intervalDays).isAtLeast(basic.masteryIntervalDays)
    }

    // ---- lapses ----------------------------------------------------------------------

    @Test
    fun `again is a lapse - repetitions reset and a short relearn step is scheduled`() {
        val result = review(state(repetitions = 5, intervalDays = 60, lapses = 2), Rating.AGAIN)

        assertThat(result.wasLapse).isTrue()
        assertThat(result.next.repetitions).isEqualTo(0)
        assertThat(result.next.intervalDays).isEqualTo(0)
        assertThat(result.next.lapses).isEqualTo(3)
        assertThat(ChronoUnit.MINUTES.between(t0, result.next.dueAt))
            .isEqualTo(basic.relearnDelayMinutes)
    }

    @Test
    fun `again never pushes a card further into the future`() {
        val start = state(repetitions = 5, intervalDays = 180, dueAt = t0)
        val result = review(start, Rating.AGAIN)

        assertThat(result.next.dueAt).isLessThan(start.dueAt.plusSeconds(86_400))
    }

    @Test
    fun `a lapse still penalises the ease factor`() {
        val result = review(state(easeFactor = 2.5), Rating.AGAIN)

        // q=1 => delta = 0.1 - 4 * (0.08 + 4 * 0.02) = -0.54
        assertThat(result.easeAfter).isWithin(1e-9).of(1.96)
    }

    @Test
    fun `repeated lapses cannot push ease below the SM-2 floor`() {
        var current = state(easeFactor = 2.5)
        repeat(12) { current = review(current, Rating.AGAIN).next }

        assertThat(current.easeFactor).isWithin(1e-9).of(basic.minEaseFactor)
    }

    @Test
    fun `leech detection fires after the configured number of lapses`() {
        assertThat(Sm2Scheduler.isLeech(state(lapses = 7))).isFalse()
        assertThat(Sm2Scheduler.isLeech(state(lapses = 8))).isTrue()
    }

    // ---- ease factor boundaries ------------------------------------------------------

    @Test
    fun `good leaves ease untouched`() {
        assertThat(review(state(easeFactor = 2.5), Rating.GOOD).easeAfter).isWithin(1e-9).of(2.5)
    }

    @Test
    fun `easy raises and hard lowers ease`() {
        assertThat(review(state(easeFactor = 2.5), Rating.EASY).easeAfter).isWithin(1e-9).of(2.6)
        assertThat(review(state(easeFactor = 2.5), Rating.HARD).easeAfter).isWithin(1e-9).of(2.36)
    }

    @Test
    fun `ease is capped so easy cards cannot run away`() {
        val result = review(state(easeFactor = 3.0), Rating.EASY)
        assertThat(result.easeAfter).isWithin(1e-9).of(basic.maxEaseFactor)
    }

    // ---- edge cases ------------------------------------------------------------------

    @Test
    fun `intervals are measured from the review moment not the previous due date`() {
        val thirtyDaysLate = t0.plus(30, ChronoUnit.DAYS)
        val overdue = state(repetitions = 2, intervalDays = 6, dueAt = t0)

        val result = review(overdue, Rating.GOOD, now = thirtyDaysLate)

        // Late completion is forgiven: 15 days from *now*, not from the missed due date.
        assertThat(result.next.dueAt).isEqualTo(thirtyDaysLate.plus(15, ChronoUnit.DAYS))
    }

    @Test
    fun `interval is clamped to the configured maximum`() {
        val result = review(state(repetitions = 10, intervalDays = 700, easeFactor = 3.0), Rating.EASY)

        assertThat(result.next.intervalDays).isEqualTo(basic.maxIntervalDays)
    }

    @Test
    fun `a successful review always schedules at least one day ahead`() {
        val longConfig = basic.copy(hardIntervalMultiplier = 0.01)
        val result = review(state(repetitions = 2, intervalDays = 1, easeFactor = 1.3), Rating.HARD, config = longConfig)

        assertThat(result.next.intervalDays).isAtLeast(1)
        assertThat(result.next.dueAt).isGreaterThan(t0)
    }

    @Test
    fun `repetitions only increment on a successful recall`() {
        assertThat(review(state(repetitions = 3), Rating.GOOD).next.repetitions).isEqualTo(4)
        assertThat(review(state(repetitions = 3), Rating.HARD).next.repetitions).isEqualTo(4)
        assertThat(review(state(repetitions = 3), Rating.AGAIN).next.repetitions).isEqualTo(0)
    }

    @Test
    fun `total reviews counts every graded interaction including lapses`() {
        val result = review(state(totalReviews = 9), Rating.AGAIN)
        assertThat(result.next.totalReviews).isEqualTo(10)
    }

    @Test
    fun `mastery is only flagged once and only on forward progress`() {
        val nearlyMastered = state(repetitions = 2, intervalDays = 20)
        assertThat(review(nearlyMastered, Rating.GOOD).becameMastered).isTrue()

        val alreadyMastered = state(repetitions = 4, intervalDays = 30)
        assertThat(review(alreadyMastered, Rating.GOOD).becameMastered).isFalse()

        assertThat(review(nearlyMastered, Rating.AGAIN).becameMastered).isFalse()
    }

    @Test
    fun `scheduler is pure - identical inputs produce identical outputs`() {
        val start = state(repetitions = 2, intervalDays = 6)
        assertThat(review(start, Rating.GOOD)).isEqualTo(review(start, Rating.GOOD))
    }

    // ---- deterministic fuzz ----------------------------------------------------------

    @Test
    fun `fuzzing is deterministic per card and bounded by the configured percent`() {
        val fuzzed = basic.copy(fuzzPercent = 0.05)
        val start = state(cardId = "card-abc", repetitions = 3, intervalDays = 50, easeFactor = 2.5)

        val first = review(start, Rating.GOOD, config = fuzzed).next.intervalDays
        val second = review(start, Rating.GOOD, config = fuzzed).next.intervalDays
        assertThat(first).isEqualTo(second)

        val unfuzzed = review(start, Rating.GOOD).next.intervalDays
        // 125 days +/- 5% => [118.75, 131.25]; allow 1 day for rounding.
        assertThat(first).isAtLeast((unfuzzed * (1 - fuzzed.fuzzPercent)).toInt() - 1)
        assertThat(first).isAtMost((unfuzzed * (1 + fuzzed.fuzzPercent)).toInt() + 1)
    }

    @Test
    fun `two cards with different ids can receive different fuzz`() {
        val fuzzed = basic.copy(fuzzPercent = 0.15)
        val intervals = (1..40).map { index ->
            review(
                state(cardId = "card-$index", repetitions = 3, intervalDays = 50),
                Rating.GOOD,
                config = fuzzed,
            ).next.intervalDays
        }
        // Load spreading only has value if it actually varies across cards.
        assertThat(intervals.toSet().size).isGreaterThan(1)
    }

    @Test
    fun `short intervals are never fuzzed`() {
        val fuzzed = basic.copy(fuzzPercent = 0.2)
        assertThat(review(state(), Rating.GOOD, config = fuzzed).next.intervalDays).isEqualTo(1)
    }

    // ---- UI preview + analytics ------------------------------------------------------

    @Test
    fun `button previews match the real scheduling outcome`() {
        val start = state(repetitions = 2, intervalDays = 6)
        val previews = Sm2Scheduler.previewIntervals(start, t0)

        assertThat(previews.keys).containsExactlyElementsIn(Rating.entries)
        Rating.entries.forEach { rating ->
            assertThat(previews.getValue(rating)).isEqualTo(review(start, rating))
        }
    }

    @Test
    fun `review log captures before and after state for replay`() {
        val start = state(repetitions = 2, intervalDays = 6, easeFactor = 2.5)
        val result = review(start, Rating.HARD)
        val log = result.toReviewLog(
            id = ReviewLogId("log-1"),
            userId = UserId("user-1"),
            studiedOn = StudyDay.of(t0, ZoneId.of("Europe/Berlin")),
            durationMs = 4_200,
        )

        assertThat(log.intervalBeforeDays).isEqualTo(6)
        assertThat(log.intervalAfterDays).isEqualTo(14)
        assertThat(log.easeBefore).isWithin(1e-9).of(2.5)
        assertThat(log.easeAfter).isWithin(1e-9).of(2.36)
        assertThat(log.studyDayKey).isEqualTo("2026-09-13")
    }

    @Test
    fun `retention rate ignores reviews outside the window`() {
        fun log(id: String, rating: Rating, at: Instant) = ReviewLog(
            id = ReviewLogId(id),
            userId = UserId("user-1"),
            flashcardId = FlashcardId("card-1"),
            rating = rating,
            reviewedAt = at,
            durationMs = 0,
            intervalBeforeDays = 1,
            intervalAfterDays = 2,
            easeBefore = 2.5,
            easeAfter = 2.5,
            studyDayKey = "2026-09-13",
        )

        val logs = listOf(
            log("a", Rating.GOOD, t0),
            log("b", Rating.AGAIN, t0.plusSeconds(60)),
            log("c", Rating.EASY, t0.plus(10, ChronoUnit.DAYS)),
        )

        val rate = Sm2Scheduler.retentionRate(logs, t0, t0.plus(1, ChronoUnit.DAYS))
        assertThat(rate).isWithin(1e-9).of(0.5)
        assertThat(Sm2Scheduler.retentionRate(emptyList(), t0, t0)).isEqualTo(0.0)
    }
}
