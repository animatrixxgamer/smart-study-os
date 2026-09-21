package com.smartstudy.core.entitlement

import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.model.ClientRequestId
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.RemoteConfig
import com.smartstudy.core.model.ScanQuotaState
import java.time.Instant
import java.time.ZoneId

/**
 * ## Free-tier scan limits
 *
 * ### The security model (read this before changing the policy)
 * The **server** is the only authority. Every generation endpoint atomically increments the
 * user's daily counter *before* calling the AI provider, using a conditional write keyed on
 * `(userId, studyDayKey)`, and returns `429` with the true remaining count when the allowance
 * is gone. A modified APK, a re-installed app or a second device cannot exceed the limit,
 * because none of them can make the server skip that write.
 *
 * ### What the client policy is for
 * The local ledger exists to give an honest UI and to avoid pointless work:
 *  - show "3 of 10 scans left today" without a network round trip,
 *  - stop a student from waiting 20 seconds for a scan that will be refused,
 *  - let a scan proceed while offline so it can be queued,
 *  - never *grant* anything: the server still validates.
 *
 * ### Reservation protocol (this is what makes multi-device correct)
 * ```
 * 1. reserve()   -> local pendingReservations++   (crash-safe: persisted before the call)
 * 2. call server -> server atomically consumes 1 from the authoritative counter
 * 3a. commit()   -> consumed++, pending--          (server confirmed)
 * 3b. rollback() -> pending--                      (provider failed; nothing was consumed)
 * 4. reconcile() -> server's consumed count wins on every sync
 * ```
 * Reserving *before* the call is what closes the race where two devices each see "1 left" and
 * both fire a scan. Step 4 is what heals any drift afterwards.
 */
object QuotaDefaults {

    /**
     * **Assumption** — `[FREE_DAILY_SCAN_LIMIT]` was not supplied. 10 AI scans/day is enough to
     * feel useful for a single week of lecture notes while making the unlimited-scan upgrade
     * attractive. It is *server-controlled* via [RemoteConfig.freeDailyScanLimit], so changing
     * it never requires an app release.
     */
    const val FREE_DAILY_SCANS = 10

    /**
     * How long a locally cached quota reading may be trusted before the client asks the server
     * again. Short enough that drift self-heals, long enough not to re-sync on every keystroke.
     */
    const val QUOTA_STALENESS_HOURS = 6L

    /** Rapid-retry protection: identical reservations inside this window collapse into one. */
    const val RESERVATION_DEDUPE_WINDOW_SECONDS = 20L
}

data class QuotaReservation(
    val id: String,
    val studyDay: StudyDay,
    val reservedAt: Instant,
    /** True when the reservation was made while offline and still needs server confirmation. */
    val offlineQueued: Boolean = false,
)

sealed interface QuotaDecision {
    data class Allow(val reservation: QuotaReservation) : QuotaDecision

    data class Deny(
        val reason: DenyReason,
        val limit: Int,
        val remaining: Int,
        /** When the allowance resets — drives "try again after midnight" copy. */
        val resetsAt: Instant,
        /** True when buying premium is a real solution to this denial. */
        val upgradeAvailable: Boolean = true,
    ) : QuotaDecision
}

enum class DenyReason {
    /** Free-tier allowance for today is used up. */
    DAILY_LIMIT_REACHED,

    /** Premium reported as active but the `unlimited_scans` flag is missing. */
    FEATURE_NOT_ENTITLED,

    /** A server-side limit (account-level abuse protection) is what blocked us. */
    SERVER_REJECTED,
}

object ScanQuotaPolicy {

    /**
     * Rolls the counter over at study-day boundaries.
     *
     * Two edge cases matter:
     *  - **Going back in time** (a student flies west, or adjusts the device clock) must not
     *    hand out a second full allowance. If the incoming day is *before* the stored day we
     *    keep the stored day and its counter, so the client can never *gain* scans by moving
     *    the clock; the server enforces the same rule with its own clock.
     *  - Reservations belong to the day they were made, so they are discarded on rollover.
     */
    fun rolloverIfNeeded(state: ScanQuotaState, now: Instant, zone: ZoneId): ScanQuotaState {
        val today = StudyDay.of(now, zone)
        return when {
            today.date.isAfter(state.studyDay.date) -> state.copy(
                studyDay = today,
                consumed = 0,
                pendingReservations = 0,
                syncedAtEpochMillis = 0L,
            )

            today.date.isBefore(state.studyDay.date) -> state
            else -> state.copy(studyDay = today)
        }
    }

    fun resetsAt(day: StudyDay): Instant = day.endOfDayExclusive()

    /**
     * Decides whether a scan may proceed and returns the reservation to hold.
     *
     * @param entitlement resolved entitlement (from [EntitlementResolver]).
     * @param state the local quota ledger, already rolled over for today.
     */
    fun reserve(
        state: ScanQuotaState,
        entitlement: ResolvedEntitlement,
        now: Instant,
        requestId: ClientRequestId,
        activeReservations: List<QuotaReservation> = emptyList(),
    ): QuotaDecision {
        if (entitlement.has(PremiumFeature.UNLIMITED_SCANS)) {
            return QuotaDecision.Allow(
                QuotaReservation(
                    id = requestId.value,
                    studyDay = state.studyDay,
                    reservedAt = now,
                ),
            )
        }

        // A user whose tier says premium but whose feature set does not include unlimited scans
        // (e.g. lifetime unlock bought a different subset) gets an honest denial.
        if (entitlement.tier.isPaid && !entitlement.has(PremiumFeature.UNLIMITED_SCANS)) {
            return QuotaDecision.Deny(
                reason = DenyReason.FEATURE_NOT_ENTITLED,
                limit = state.limit,
                remaining = 0,
                resetsAt = resetsAt(state.studyDay),
            )
        }

        // Double-tap / retry storm protection: reuse the in-flight reservation.
        activeReservations.firstOrNull {
            it.studyDay.date == state.studyDay.date &&
                now.epochSecond - it.reservedAt.epochSecond <= QuotaDefaults.RESERVATION_DEDUPE_WINDOW_SECONDS
        }?.let { existing ->
            return QuotaDecision.Allow(existing)
        }

        val limit = state.limit.coerceAtLeast(0)
        val remaining = (limit - state.consumed - state.pendingReservations).coerceAtLeast(0)
        return if (remaining > 0) {
            QuotaDecision.Allow(
                QuotaReservation(id = requestId.value, studyDay = state.studyDay, reservedAt = now),
            )
        } else {
            QuotaDecision.Deny(
                reason = DenyReason.DAILY_LIMIT_REACHED,
                limit = limit,
                remaining = 0,
                resetsAt = resetsAt(state.studyDay),
            )
        }
    }

    /**
     * Local bookkeeping when a reservation is created.
     *
     * Must be **persisted before the network call**: if the process dies mid-request the
     * reservation survives, so the student cannot retry for free. The server's counter is the
     * backstop either way.
     */
    fun onReserved(state: ScanQuotaState, reservation: QuotaReservation): ScanQuotaState =
        state.copy(pendingReservations = state.pendingReservations + 1)

    /** Server confirmed the scan: move the reservation from pending to consumed. */
    fun commit(state: ScanQuotaState, now: Instant): ScanQuotaState = state.copy(
        consumed = state.consumed + 1,
        pendingReservations = (state.pendingReservations - 1).coerceAtLeast(0),
        syncedAtEpochMillis = now.toEpochMilli(),
    )

    /** Nothing was consumed (provider failure, validation rejection, cancellation). */
    fun rollback(state: ScanQuotaState): ScanQuotaState = state.copy(
        pendingReservations = (state.pendingReservations - 1).coerceAtLeast(0),
    )

    /**
     * Merges the server's authoritative counter into the local ledger.
     *
     * Rules:
     *  - **Server `consumed` wins** whenever it is higher, so a client that under-counted
     *    (fresh install, cleared data) converges upward instead of getting free scans.
     *  - **A lower server count is a day rollover**, not free scans: it resets the local
     *    counter rather than keeping a from-yesterday total.
     *  - **Pending reservations are replaced by [inFlightReservations]**, the number of requests
     *    genuinely in flight at sync time. Anything else pending is stale (its request either
     *    completed — and is therefore already inside the server's count — or was abandoned).
     *    This is the only place pending reservations may be dropped, and it requires a
     *    successful server sync to happen.
     */
    fun reconcile(
        local: ScanQuotaState,
        serverConsumed: Int,
        serverLimit: Int,
        syncedAt: Instant,
        inFlightReservations: Int = 0,
    ): ScanQuotaState {
        val rolledOverByServer = serverConsumed < local.consumed
        val consumed = if (rolledOverByServer) 0 else maxOf(local.consumed, serverConsumed)
        return local.copy(
            consumed = consumed,
            limit = if (serverLimit >= 0) serverLimit else local.limit,
            pendingReservations = inFlightReservations.coerceAtLeast(0),
            syncedAtEpochMillis = syncedAt.toEpochMilli(),
        )
    }

    /** True when the local reading is old or was never synced: re-fetch before trusting UI. */
    fun isStale(state: ScanQuotaState, now: Instant, stalenessHours: Long = QuotaDefaults.QUOTA_STALENESS_HOURS): Boolean {
        if (state.syncedAtEpochMillis == 0L) return true
        val ageMs = now.toEpochMilli() - state.syncedAtEpochMillis
        return ageMs >= stalenessHours * 3_600_000L
    }

    /** Initial state for a fresh install, before the first server sync. */
    fun initial(now: Instant, zone: ZoneId, limit: Int = QuotaDefaults.FREE_DAILY_SCANS): ScanQuotaState =
        ScanQuotaState(
            studyDay = StudyDay.of(now, zone),
            limit = limit,
            consumed = 0,
            pendingReservations = 0,
            syncedAtEpochMillis = 0L,
        )

    /** Human copy inputs for the paywall / empty states. */
    fun messageInputs(decision: QuotaDecision, clock: TimeProvider): Map<String, String> = when (decision) {
        is QuotaDecision.Allow -> emptyMap()
        is QuotaDecision.Deny -> mapOf(
            "limit" to decision.limit.toString(),
            "remaining" to decision.remaining.toString(),
            "resetsAt" to decision.resetsAt.toString(),
            "now" to clock.now().toString(),
            "reason" to decision.reason.name.lowercase(),
        )
    }
}
