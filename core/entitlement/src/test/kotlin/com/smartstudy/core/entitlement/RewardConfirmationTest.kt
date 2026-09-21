package com.smartstudy.core.entitlement

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.MutableTimeProvider
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.StudyDay
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * The reward confirmation loop is what makes a server-side reward tolerable for the student, so its
 * three outcomes (granted / still pending / unreachable) each need to be pinned: mistaking
 * "pending" for "failed" tells a student they were cheated when they were not.
 */
class RewardConfirmationTest {

    private val zone = ZoneId.of("Europe/Berlin")
    private val now: Instant = Instant.parse("2026-09-13T09:00:00Z")
    private val clock = MutableTimeProvider(now)

    private fun snapshot(bonus: Int, consumed: Int = 10) = QuotaSnapshot(
        studyDay = StudyDay.of(now, zone),
        limit = 10 + bonus,
        consumed = consumed,
        bonusScans = bonus,
        rewardedAdsToday = if (bonus > 0) 1 else 0,
        maxRewardedAdsPerDay = 3,
        resetsAt = Instant.parse("2026-09-13T22:00:00Z"),
    )

    private fun useCase(
        responses: List<Outcome<QuotaSnapshot>>,
        policy: RewardConfirmationPolicy = RewardConfirmationPolicy.IMMEDIATE,
    ): RewardConfirmationUseCase {
        var index = 0
        return RewardConfirmationUseCase(
            fetchQuota = {
                val response = responses.getOrElse(index) { responses.last() }
                index++
                response
            },
            clock = clock,
            policy = policy,
        )
    }

    @Test
    fun `credit already applied is reported immediately`() = runTest {
        val result = useCase(listOf(Outcome.Success(snapshot(bonus = 2)))).awaitCredit(baselineBonusScans = 0)

        val granted = result as RewardConfirmationState.Granted
        assertThat(granted.addedScans).isEqualTo(2)
        assertThat(granted.snapshot.limit).isEqualTo(12)
    }

    @Test
    fun `a delayed callback is still confirmed while attempts remain`() = runTest {
        val result = useCase(
            listOf(
                Outcome.Success(snapshot(bonus = 0)),
                Outcome.Success(snapshot(bonus = 0)),
                Outcome.Success(snapshot(bonus = 2)),
            ),
        ).awaitCredit(baselineBonusScans = 0)

        assertThat(result).isInstanceOf(RewardConfirmationState.Granted::class.java)
        assertThat((result as RewardConfirmationState.Granted).addedScans).isEqualTo(2)
    }

    @Test
    fun `a callback that never arrives reports pending rather than failure`() = runTest {
        val result = useCase(listOf(Outcome.Success(snapshot(bonus = 0)))).awaitCredit(baselineBonusScans = 0)

        val pending = result as RewardConfirmationState.StillPending
        assertThat(pending.snapshot).isNotNull()
        assertThat(pending.snapshot!!.bonusScans).isEqualTo(0)
    }

    @Test
    fun `a fully unreachable server is reported as unreachable, not as pending`() = runTest {
        val result = useCase(listOf(Outcome.Failure(AppError.Network("offline"))))
            .awaitCredit(baselineBonusScans = 0)

        assertThat(result).isInstanceOf(RewardConfirmationState.Unreachable::class.java)
    }

    @Test
    fun `transient failures do not abort the poll early`() = runTest {
        val result = useCase(
            listOf(
                Outcome.Failure(AppError.Network("flaky")),
                Outcome.Success(snapshot(bonus = 2)),
            ),
        ).awaitCredit(baselineBonusScans = 0)

        assertThat(result).isInstanceOf(RewardConfirmationState.Granted::class.java)
    }

    @Test
    fun `only the delta earned by this ad is reported`() = runTest {
        // Another device credited one ad before this poll: baseline was captured after that.
        val result = useCase(listOf(Outcome.Success(snapshot(bonus = 4))))
            .awaitCredit(baselineBonusScans = 2)

        assertThat((result as RewardConfirmationState.Granted).addedScans).isEqualTo(2)
    }

    @Test
    fun `each attempt is announced so the UI can show progress`() = runTest {
        val attempts = mutableListOf<Int>()
        useCase(listOf(Outcome.Success(snapshot(bonus = 0)))).awaitCredit(baselineBonusScans = 0) {
            attempts.add(it)
        }

        assertThat(attempts).containsExactly(1, 2, 3).inOrder()
    }

    @Test
    fun `a snapshot maps onto the local quota ledger with the bonus folded in`() {
        val state = snapshot(bonus = 4).toScanQuotaState()

        assertThat(state.limit).isEqualTo(14)
        assertThat(state.remaining).isEqualTo(4)
        assertThat(state.studyDay.date.toString()).isEqualTo("2026-09-13")
    }

    @Test
    fun `ads remaining today comes from the server cap`() {
        val justCredited = snapshot(bonus = 2)
        assertThat(justCredited.rewardedAdsToday).isEqualTo(1)
        assertThat(justCredited.adsRemainingToday).isEqualTo(2)
    }

    @Test
    fun `day rollover is detected so the UI refetches`() {
        val useCase = useCase(listOf(Outcome.Success(snapshot(bonus = 0))))

        assertThat(useCase.dayHasRolledOver(snapshot(bonus = 0))).isFalse()
        assertThat(useCase.dayHasRolledOver(snapshot(bonus = 0), now.plusSeconds(86_400 * 2))).isTrue()
    }

    @Test
    fun `backoff grows and is bounded by the policy`() {
        val policy = RewardConfirmationPolicy(maxAttempts = 6, initialDelayMs = 1_000, backoffFactor = 2.0, maxDelayMs = 5_000)

        assertThat(policy.delayFor(1)).isEqualTo(1_000)
        assertThat(policy.delayFor(2)).isEqualTo(2_000)
        assertThat(policy.delayFor(3)).isEqualTo(4_000)
        assertThat(policy.delayFor(4)).isEqualTo(5_000)
        assertThat(policy.delayFor(5)).isEqualTo(5_000)
    }
}
