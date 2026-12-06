package com.smartstudy.app.data.quota

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.MutableTimeProvider
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.entitlement.QuotaSnapshot
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.model.ClientRequestId
import com.smartstudy.core.model.EntitlementSource
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.ScanQuotaState
import com.smartstudy.core.model.SubscriptionTier
import com.smartstudy.core.model.UserId
import com.smartstudy.core.network.ServerPurchaseVerifier
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * [GenerationQuotaGate] is the only place the free-tier allowance is spent, and the quiz and the
 * Solver both route through it. These tests pin the three outcomes the UI depends on:
 *
 *  - a purely local denial never touches the network,
 *  - a confirmed server consume becomes the authoritative count,
 *  - a generation that produced nothing gives the scan back.
 *
 * They run on the JVM, so they are the only check of this flow until a device build exists.
 */
class GenerationQuotaGateTest {

    private val zone = ZoneId.of("Europe/Berlin")
    private val now: Instant = Instant.parse("2026-09-13T09:00:00Z")
    private val userId = UserId("user-1")

    private lateinit var server: ServerPurchaseVerifier
    private lateinit var time: MutableTimeProvider
    private lateinit var gate: GenerationQuotaGate

    private val free = ResolvedEntitlement.free(userId)

    @Before
    fun setUp() {
        server = mockk(relaxed = true)
        time = MutableTimeProvider(now)
        gate = GenerationQuotaGate(server, time, zone)
        // Every test starts from a known, server-confirmed allowance.
        coEvery { server.fetchQuota(zone) } returns Outcome.Success(quota(consumed = 0, limit = 10))
    }

    /** The read-only usage poll (`/v1/usage`). */
    private fun quota(consumed: Int, limit: Int) = QuotaSnapshot(
        studyDay = StudyDay.of(now, zone),
        limit = limit,
        consumed = consumed,
        bonusScans = 0,
        rewardedAdsToday = 0,
        maxRewardedAdsPerDay = 3,
        resetsAt = StudyDay.of(now, zone).endOfDayExclusive(),
    )

    /** The atomic consume reply (`/v1/usage/scan`), the server's authoritative counter. */
    private fun scanState(consumed: Int, limit: Int) = ScanQuotaState(
        studyDay = StudyDay.of(now, zone),
        limit = limit,
        consumed = consumed,
        pendingReservations = 0,
        syncedAtEpochMillis = now.toEpochMilli(),
    )

    // ---- local denial -------------------------------------------------------------------

    @Test
    fun `a local denial never calls the server`() = runTest {
        coEvery { server.fetchQuota(zone) } returns Outcome.Success(quota(consumed = 0, limit = 1))
        coEvery { server.consumeScan(any(), any(), any()) } returns
            Outcome.Success(scanState(consumed = 1, limit = 1))
        gate.refresh()

        val first = gate.acquire(free, ClientRequestId("req-1"))
        assertThat(first).isInstanceOf(QuotaAcquisition.Acquired::class.java)

        val second = gate.acquire(free, ClientRequestId("req-2"))
        assertThat(second).isInstanceOf(QuotaAcquisition.Denied::class.java)
        second as QuotaAcquisition.Denied

        assertThat(second.limit).isEqualTo(1)
        assertThat(second.resetsAtEpochMillis)
            .isEqualTo(StudyDay.of(now, zone).endOfDayExclusive().toEpochMilli())
        // The refusal was decided locally: still exactly one call, for the first scan.
        coVerify(exactly = 1) { server.consumeScan(any(), any(), any()) }
        assertThat(gate.remaining).isEqualTo(0)
    }

    // ---- successful server consume ------------------------------------------------------

    @Test
    fun `a confirmed consume adopts the server count as authoritative`() = runTest {
        // Another device already spent scans today; the server is the authority.
        coEvery { server.consumeScan(any(), any(), any()) } returns
            Outcome.Success(scanState(consumed = 4, limit = 10))

        val acquisition = gate.acquire(free, ClientRequestId("req-1")) as QuotaAcquisition.Acquired

        assertThat(acquisition.consumedRemotely).isTrue()
        assertThat(gate.remaining).isEqualTo(6)
        assertThat(gate.limit).isEqualTo(10)
        coVerify(exactly = 1) { server.consumeScan("req-1", "2026-09-13", zone) }
    }

    @Test
    fun `an offline consume still lets the generation proceed`() = runTest {
        coEvery { server.consumeScan(any(), any(), any()) } returns
            Outcome.Failure(AppError.Network("offline"))

        val acquisition = gate.acquire(free, ClientRequestId("req-1")) as QuotaAcquisition.Acquired

        // The generation route fails too and the server re-checks, so this can never be free.
        assertThat(acquisition.consumedRemotely).isFalse()
    }

    @Test
    fun `a server-reported quota rejection becomes a denial and refunds the reservation`() = runTest {
        val resetsAt = StudyDay.of(now, zone).endOfDayExclusive().toEpochMilli()
        coEvery { server.consumeScan(any(), any(), any()) } returns
            Outcome.Failure(AppError.QuotaExceeded(limit = 10, resetsAtEpochMillis = resetsAt))

        val decision = gate.acquire(free, ClientRequestId("req-1"))

        assertThat(decision).isInstanceOf(QuotaAcquisition.Denied::class.java)
        assertThat((decision as QuotaAcquisition.Denied).resetsAtEpochMillis).isEqualTo(resetsAt)
        // Nothing was consumed, and the rolled-back reservation is available again.
        assertThat(gate.remaining).isEqualTo(10)
    }

    // ---- release after a failed generation ----------------------------------------------

    @Test
    fun `release gives the scan back after a failed generation`() = runTest {
        coEvery { server.consumeScan(any(), any(), any()) } returns
            Outcome.Failure(AppError.AiProvider("model unavailable"))

        val acquisition = gate.acquire(free, ClientRequestId("req-1")) as QuotaAcquisition.Acquired
        // Reserved but unconfirmed: the banner already counts it.
        assertThat(gate.remaining).isEqualTo(9)

        gate.release(acquisition)

        assertThat(gate.remaining).isEqualTo(10)
    }

    @Test
    fun `release does not refund a scan the server already counted`() = runTest {
        coEvery { server.consumeScan(any(), any(), any()) } returns
            Outcome.Success(scanState(consumed = 1, limit = 10))

        val acquisition = gate.acquire(free, ClientRequestId("req-1")) as QuotaAcquisition.Acquired
        assertThat(gate.remaining).isEqualTo(9)

        gate.release(acquisition)

        assertThat(gate.remaining).isEqualTo(9)
    }

    // ---- premium ------------------------------------------------------------------------

    @Test
    fun `premium never spends the free allowance`() = runTest {
        val premium = ResolvedEntitlement(
            userId = userId,
            tier = SubscriptionTier.PREMIUM_MONTHLY,
            features = setOf(PremiumFeature.UNLIMITED_SCANS),
            source = EntitlementSource.ACTIVE_SUBSCRIPTION,
            validUntil = now.plusSeconds(86_400),
        )
        coEvery { server.consumeScan(any(), any(), any()) } returns
            Outcome.Success(scanState(consumed = 500, limit = 10))

        val acquisition = gate.acquire(premium, ClientRequestId("req-1"))

        assertThat(acquisition).isInstanceOf(QuotaAcquisition.Acquired::class.java)
    }
}
