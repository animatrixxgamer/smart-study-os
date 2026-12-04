package com.smartstudy.app.data.quota

import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.common.onFailure
import com.smartstudy.core.common.onSuccess
import com.smartstudy.core.entitlement.QuotaDecision
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.entitlement.ScanQuotaPolicy
import com.smartstudy.core.model.ClientRequestId
import com.smartstudy.core.model.ScanQuotaState
import com.smartstudy.core.network.ServerPurchaseVerifier
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Outcome of asking the gate for one generation's worth of quota. */
sealed interface QuotaAcquisition {
    /**
     * The scan may proceed. [consumedRemotely] is true when the server counted it, so a failed
     * generation must not refund a scan the server already spent.
     */
    data class Acquired(val consumedRemotely: Boolean) : QuotaAcquisition

    /** The daily allowance is gone; nothing was sent and nothing was counted. */
    data class Denied(val resetsAtEpochMillis: Long, val limit: Int) : QuotaAcquisition
}

/**
 * The one path every *user-initiated* AI generation goes through.
 *
 * ## Why this exists
 * The Solver was the only caller of [ScanQuotaPolicy] and `/v1/usage/scan`, so a second feature
 * that called a generation pipeline directly (the quiz) would have been unlimited free
 * generations: the client never reserved locally and the server's counter was never touched.
 * Those generation routes deliberately do **not** consume quota themselves — the client is
 * responsible for spending the scan *before* asking for output (see `AiProxyRoutes`). Keeping
 * the protocol in one place means a new caller cannot forget half of it, and the two features
 * cannot drift apart.
 *
 * Protocol (identical to the shared policy):
 *  1. `reserve` locally — a denial never reaches the network,
 *  2. `POST /v1/usage/scan` — the server's counter is the authority,
 *  3. proceed on success; [release] the reservation when the generation returns nothing usable,
 *     unless the server already counted it.
 *
 * A missing network during step 2 proceeds: the generation route fails too and the server
 * re-checks the allowance on its next call, so this can never grant a free generation.
 */
@Singleton
class GenerationQuotaGate @Inject constructor(
    private val server: ServerPurchaseVerifier,
    private val timeProvider: TimeProvider,
    private val zone: ZoneId,
) {

    private var state: ScanQuotaState? = null

    /** Today's allowance as last known; 0 until the first sync or use. */
    val limit: Int get() = state?.limit ?: 0

    /** Scans left, reservations included: what the banner shows. */
    val remaining: Int
        get() = state?.let {
            (it.limit - it.consumed - it.pendingReservations).coerceAtLeast(0)
        } ?: 0

    /** Re-reads the authoritative counter without consuming anything. Silent on failure. */
    suspend fun refresh() {
        server.fetchQuota(zone).onSuccess { snapshot ->
            val base = state ?: ScanQuotaPolicy.initial(timeProvider.now(), zone, limit = snapshot.limit)
            state = ScanQuotaPolicy.reconcile(
                local = ScanQuotaPolicy.rolloverIfNeeded(base, timeProvider.now(), zone),
                serverConsumed = snapshot.consumed,
                serverLimit = snapshot.limit,
                syncedAt = timeProvider.now(),
                // Acquire is a suspending round trip, so nothing is "in flight" while idle.
                inFlightReservations = 0,
            )
        }
    }

    /**
     * Reserves a scan locally and consumes it server-side.
     *
     * Callers must stop when this returns [QuotaAcquisition.Denied]; they may proceed with an
     * [QuotaAcquisition.Acquired] and call [release] if generation produced nothing.
     */
    suspend fun acquire(
        entitlement: ResolvedEntitlement,
        requestId: ClientRequestId,
    ): QuotaAcquisition {
        val now = timeProvider.now()
        val base = ScanQuotaPolicy.rolloverIfNeeded(
            state ?: ScanQuotaPolicy.initial(now, zone),
            now,
            zone,
        )

        val reservation = when (val decision = ScanQuotaPolicy.reserve(base, entitlement, now, requestId)) {
            is QuotaDecision.Deny -> {
                // Store the rolled-over reading so the next banner is not yesterday's.
                state = base
                return QuotaAcquisition.Denied(decision.resetsAt.toEpochMilli(), decision.limit)
            }

            is QuotaDecision.Allow -> decision.reservation
        }
        state = ScanQuotaPolicy.onReserved(base, reservation)

        var consumedRemotely = false
        var denial: QuotaAcquisition.Denied? = null
        server.consumeScan(
            clientRequestId = requestId.value,
            studyDayKey = StudyDay.key(base.studyDay.date),
            zone = zone,
        ).onSuccess { snapshot ->
            consumedRemotely = true
            val committed = ScanQuotaPolicy.commit(state ?: base, timeProvider.now())
            state = ScanQuotaPolicy.reconcile(
                local = committed,
                serverConsumed = snapshot.consumed,
                serverLimit = snapshot.limit,
                syncedAt = timeProvider.now(),
                inFlightReservations = 0,
            )
        }.onFailure { error ->
            if (error is AppError.QuotaExceeded) {
                state = ScanQuotaPolicy.rollback(state ?: base)
                denial = QuotaAcquisition.Denied(error.resetsAtEpochMillis, base.limit)
            }
            // Offline / server blip: proceed. The generation route fails too, and the server
            // re-checks the allowance on its next call, so this cannot grant anything free.
        }
        denial?.let { return it }
        return QuotaAcquisition.Acquired(consumedRemotely)
    }

    /**
     * Gives the reservation back after a generation that produced nothing usable, so a provider
     * outage never costs the student one of their daily scans. A no-op when the server already
     * counted the scan.
     */
    fun release(acquisition: QuotaAcquisition.Acquired) {
        if (acquisition.consumedRemotely) return
        state?.let { state = ScanQuotaPolicy.rollback(it) }
    }
}
