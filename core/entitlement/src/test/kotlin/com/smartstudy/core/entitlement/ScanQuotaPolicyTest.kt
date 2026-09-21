package com.smartstudy.core.entitlement

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.model.ClientRequestId
import com.smartstudy.core.model.EntitlementSnapshot
import com.smartstudy.core.model.EntitlementSource
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.ScanQuotaState
import com.smartstudy.core.model.SubscriptionTier
import com.smartstudy.core.model.UserId
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * The free-tier limit is the product's main conversion lever *and* its main abuse surface.
 * These tests pin the multi-device, clock-skew and offline behaviours.
 */
class ScanQuotaPolicyTest {

    private val zone = ZoneId.of("Europe/Berlin")
    private val userId = UserId("user-1")
    private val morning: Instant = Instant.parse("2026-09-13T09:00:00Z")
    private val day: StudyDay = StudyDay.of(morning, zone)

    private fun freeUser() = ResolvedEntitlement.free(userId)

    private fun premiumUser(features: Set<PremiumFeature> = setOf(PremiumFeature.UNLIMITED_SCANS)) =
        ResolvedEntitlement(
            userId = userId,
            tier = SubscriptionTier.PREMIUM_MONTHLY,
            features = features,
            source = EntitlementSource.ACTIVE_SUBSCRIPTION,
            validUntil = morning.plusSeconds(86_400),
        )

    private fun state(consumed: Int = 0, pending: Int = 0, limit: Int = 10) = ScanQuotaState(
        studyDay = day,
        limit = limit,
        consumed = consumed,
        pendingReservations = pending,
        syncedAtEpochMillis = morning.toEpochMilli(),
    )

    private fun reserve(state: ScanQuotaState, entitlement: ResolvedEntitlement = freeUser(), now: Instant = morning) =
        ScanQuotaPolicy.reserve(state, entitlement, now, ClientRequestId("req-1"))

    // ---- allowance ---------------------------------------------------------------------

    @Test
    fun `a free student with allowance left gets a reservation`() {
        val decision = reserve(state(consumed = 3))
        val allow = decision as QuotaDecision.Allow

        assertThat(allow.reservation.id).isEqualTo("req-1")
        assertThat(allow.reservation.studyDay.date).isEqualTo(day.date)
    }

    @Test
    fun `the tenth scan of the day is allowed and the eleventh is denied`() {
        assertThat(reserve(state(consumed = 9))).isInstanceOf(QuotaDecision.Allow::class.java)

        val denied = reserve(state(consumed = 10)) as QuotaDecision.Deny
        assertThat(denied.reason).isEqualTo(DenyReason.DAILY_LIMIT_REACHED)
        assertThat(denied.limit).isEqualTo(10)
        assertThat(denied.remaining).isEqualTo(0)
        assertThat(denied.upgradeAvailable).isTrue()
    }

    @Test
    fun `pending reservations count against the allowance so two devices cannot both spend the last scan`() {
        // Device A: consumed 9, has one in flight. Device B sees the same synced state.
        val deviceB = state(consumed = 9, pending = 1)

        val decision = reserve(deviceB) as QuotaDecision.Deny
        assertThat(decision.reason).isEqualTo(DenyReason.DAILY_LIMIT_REACHED)
    }

    @Test
    fun `a double tap inside the dedupe window reuses the in-flight reservation`() {
        val existing = QuotaReservation("req-1", day, morning)
        val decision = ScanQuotaPolicy.reserve(
            state = state(),
            entitlement = freeUser(),
            now = morning.plusSeconds(5),
            requestId = ClientRequestId("req-2"),
            activeReservations = listOf(existing),
        )

        assertThat((decision as QuotaDecision.Allow).reservation.id).isEqualTo("req-1")
    }

    @Test
    fun `a retry after the dedupe window is treated as a new scan`() {
        val existing = QuotaReservation("req-1", day, morning)
        val decision = ScanQuotaPolicy.reserve(
            state = state(),
            entitlement = freeUser(),
            now = morning.plusSeconds(QuotaDefaults.RESERVATION_DEDUPE_WINDOW_SECONDS + 1),
            requestId = ClientRequestId("req-2"),
            activeReservations = listOf(existing),
        )

        assertThat((decision as QuotaDecision.Allow).reservation.id).isEqualTo("req-2")
    }

    @Test
    fun `premium with unlimited scans always proceeds`() {
        val decision = reserve(state(consumed = 500, limit = 10), premiumUser())
        assertThat(decision).isInstanceOf(QuotaDecision.Allow::class.java)
    }

    @Test
    fun `a paid tier without the unlimited-scan feature is told the truth instead of silently failing`() {
        val lifetimeWithoutScans = premiumUser(features = setOf(PremiumFeature.FLASHCARD_EXPORT))

        val decision = reserve(state(consumed = 0), lifetimeWithoutScans) as QuotaDecision.Deny
        assertThat(decision.reason).isEqualTo(DenyReason.FEATURE_NOT_ENTITLED)
    }

    // ---- reservation lifecycle ---------------------------------------------------------

    @Test
    fun `commit moves a reservation from pending to consumed`() {
        val reserved = ScanQuotaPolicy.onReserved(state(consumed = 2), QuotaReservation("req-1", day, morning))
        assertThat(reserved.pendingReservations).isEqualTo(1)

        val committed = ScanQuotaPolicy.commit(reserved, morning.plusSeconds(30))
        assertThat(committed.consumed).isEqualTo(3)
        assertThat(committed.pendingReservations).isEqualTo(0)
        assertThat(committed.syncedAtEpochMillis).isEqualTo(morning.plusSeconds(30).toEpochMilli())
    }

    @Test
    fun `rollback returns the reservation without consuming anything`() {
        val reserved = ScanQuotaPolicy.onReserved(state(consumed = 2), QuotaReservation("req-1", day, morning))
        val rolledBack = ScanQuotaPolicy.rollback(reserved)

        assertThat(rolledBack.consumed).isEqualTo(2)
        assertThat(rolledBack.pendingReservations).isEqualTo(0)
    }

    @Test
    fun `rollback never produces a negative pending count`() {
        assertThat(ScanQuotaPolicy.rollback(state(consumed = 5)).pendingReservations).isEqualTo(0)
    }

    // ---- rollover ----------------------------------------------------------------------

    @Test
    fun `the allowance resets at the user's local midnight`() {
        val justBeforeMidnight = Instant.parse("2026-09-13T21:59:00Z") // 23:59 Berlin
        val afterMidnight = Instant.parse("2026-09-13T22:01:00Z")     // 00:01 Berlin next day
        val used = state(consumed = 10, pending = 1)

        val rolled = ScanQuotaPolicy.rolloverIfNeeded(used, afterMidnight, zone)

        assertThat(rolled.consumed).isEqualTo(0)
        assertThat(rolled.pendingReservations).isEqualTo(0)
        assertThat(rolled.studyDay.date.toString()).isEqualTo("2026-09-14")
        assertThat(ScanQuotaPolicy.rolloverIfNeeded(used, justBeforeMidnight, zone).consumed).isEqualTo(10)
    }

    @Test
    fun `moving the clock backwards does not grant a second allowance`() {
        val used = state(consumed = 10)
        val yesterday = Instant.parse("2026-09-11T09:00:00Z")

        val rolled = ScanQuotaPolicy.rolloverIfNeeded(used, yesterday, zone)

        assertThat(rolled.consumed).isEqualTo(10)
        assertThat(rolled.studyDay.date).isEqualTo(day.date)
    }

    @Test
    fun `resetsAt is the exclusive start of the next study day`() {
        val resetsAt = ScanQuotaPolicy.resetsAt(day)
        assertThat(resetsAt).isEqualTo(Instant.parse("2026-09-13T22:00:00Z"))
    }

    // ---- reconciliation ----------------------------------------------------------------

    @Test
    fun `reconciliation takes the higher consumed count so a cleared install cannot cheat`() {
        val local = state(consumed = 0)
        val reconciled = ScanQuotaPolicy.reconcile(local, serverConsumed = 7, serverLimit = 10, syncedAt = morning)

        assertThat(reconciled.consumed).isEqualTo(7)
        assertThat(reconciled.limit).isEqualTo(10)
    }

    @Test
    fun `reconciliation treats a lower server count as a day rollover`() {
        val local = state(consumed = 8)
        // Server already rolled over to the new day.
        val reconciled = ScanQuotaPolicy.reconcile(local, serverConsumed = 0, serverLimit = 10, syncedAt = morning)

        assertThat(reconciled.consumed).isEqualTo(0)
    }

    @Test
    fun `reconciliation drops stale reservations but keeps genuinely in-flight ones`() {
        val local = state(consumed = 4, pending = 3)

        val reconciled = ScanQuotaPolicy.reconcile(
            local,
            serverConsumed = 5,
            serverLimit = 10,
            syncedAt = morning,
            inFlightReservations = 1,
        )

        assertThat(reconciled.pendingReservations).isEqualTo(1)
        assertThat(reconciled.consumed).isEqualTo(5)
    }

    @Test
    fun `an offline device still denies once its local allowance is spent`() {
        val offline = state(consumed = 10, pending = 0)
        val decision = reserve(offline, freeUser(), now = morning.plusSeconds(3_600)) as QuotaDecision.Deny

        assertThat(decision.reason).isEqualTo(DenyReason.DAILY_LIMIT_REACHED)
        assertThat(decision.resetsAt).isEqualTo(ScanQuotaPolicy.resetsAt(day))
    }

    @Test
    fun `stale quota state is flagged for refresh`() {
        assertThat(ScanQuotaPolicy.isStale(state(), morning.plusSeconds(60))).isFalse()
        assertThat(
            ScanQuotaPolicy.isStale(state(), morning.plusSeconds(QuotaDefaults.QUOTA_STALENESS_HOURS * 3_600 + 1)),
        ).isTrue()
        assertThat(
            ScanQuotaPolicy.isStale(state().copy(syncedAtEpochMillis = 0L), morning),
        ).isTrue()
    }

    @Test
    fun `initial state starts at the configured free limit`() {
        val initial = ScanQuotaPolicy.initial(morning, zone)
        assertThat(initial.limit).isEqualTo(QuotaDefaults.FREE_DAILY_SCANS)
        assertThat(initial.remaining).isEqualTo(QuotaDefaults.FREE_DAILY_SCANS)
        assertThat(initial.exhausted).isFalse()
    }

    @Test
    fun `a zero limit denies every scan instead of crashing`() {
        val decision = reserve(state(limit = 0)) as QuotaDecision.Deny
        assertThat(decision.limit).isEqualTo(0)
        assertThat(decision.remaining).isEqualTo(0)
    }

    @Test
    fun `entitlement snapshot drives the same decision path as expanded features`() {
        val snapshot = EntitlementSnapshot(
            userId = userId,
            tier = SubscriptionTier.PREMIUM_ANNUAL,
            source = EntitlementSource.ACTIVE_SUBSCRIPTION,
            features = setOf(PremiumFeature.UNLIMITED_SCANS),
            issuedAtEpochMillis = morning.toEpochMilli(),
            validUntilEpochMillis = morning.plusSeconds(86_400).toEpochMilli(),
        )
        val cache = LocalEntitlementCache(userId = userId, snapshot = snapshot)
        val resolved = EntitlementResolver.resolve(cache, morning)

        assertThat(reserve(state(consumed = 99), resolved)).isInstanceOf(QuotaDecision.Allow::class.java)
    }
}
