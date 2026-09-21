package com.smartstudy.core.entitlement

import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.common.TimeProvider
import kotlinx.coroutines.delay
import java.time.Instant

/**
 * ## Confirming a rewarded reward (client half)
 *
 * The bonus is credited by AdMob's signed server callback, which never touches the device. So after
 * `onUserEarnedReward` fires, the honest answer is **"not yet"** — the app polls for the credit and
 * shows a confirming state in the meantime.
 *
 * ```
 * ad finishes  ->  Waiting (poll /v1/usage every ~1s, backing off)
 *                  credit visible?  -> Granted(addedScans, snapshot)
 *                  attempts used up -> StillPending  (Google may retry its callback for minutes)
 *                  every poll failed-> Failed(offline) — nothing was consumed, tried again on resume
 * ```
 *
 * ### Why [StillPending] is a real state and not an error
 * AdMob retries a callback that did not get a 2xx, and mobile networks drop callbacks. A student
 * who watched an ad and did not get scans within a few seconds has *not* been cheated: the credit
 * usually lands shortly after. Telling them "failed" would be both wrong and alarming, and the
 * right recovery is a cheap re-check when the app resumes — hence
 * [RewardConfirmationUseCase.snapshotOnly], which the review/dashboard screens call on resume.
 *
 * ### Why the client never computes the reward
 * `onUserEarnedReward` is forgeable (rooted device, patched APK, instrumented emulator). It is used
 * only to decide *when to start looking*, never *what was earned*. The comparison below is
 * therefore against a **server-issued** baseline captured before the ad was shown.
 */
data class QuotaSnapshot(
    val studyDay: StudyDay,
    val limit: Int,
    val consumed: Int,
    val bonusScans: Int,
    val rewardedAdsToday: Int,
    val maxRewardedAdsPerDay: Int,
    val resetsAt: Instant,
) {
    val remaining: Int get() = (limit - consumed).coerceAtLeast(0)

    /** Ads the student can still watch today, capped by the server's policy. */
    val adsRemainingToday: Int get() = (maxRewardedAdsPerDay - rewardedAdsToday).coerceAtLeast(0)

    /** Maps to the local quota ledger, whose `limit` already includes the bonus. */
    fun toScanQuotaState(): com.smartstudy.core.model.ScanQuotaState =
        com.smartstudy.core.model.ScanQuotaState(
            studyDay = studyDay,
            limit = limit,
            consumed = consumed,
            pendingReservations = 0,
            syncedAtEpochMillis = System.currentTimeMillis(),
        )
}

sealed interface RewardConfirmationState {
    data object Idle : RewardConfirmationState

    /** An ad completed; we are waiting for the server to credit it. */
    data object Waiting : RewardConfirmationState

    data class Granted(val addedScans: Int, val snapshot: QuotaSnapshot) : RewardConfirmationState

    /**
     * Not credited within the polling window. Not a failure: the callback may still land. The UI
     * says "we'll add them shortly" and re-checks on the next resume.
     */
    data class StillPending(val snapshot: QuotaSnapshot?) : RewardConfirmationState

    /** Every attempt failed and we never got a snapshot (offline). Nothing was consumed. */
    data class Unreachable(val reason: AppError) : RewardConfirmationState
}

data class RewardConfirmationPolicy(
    val maxAttempts: Int = 6,
    val initialDelayMs: Long = 1_000,
    val backoffFactor: Double = 1.6,
    val maxDelayMs: Long = 6_000,
) {
    init {
        require(maxAttempts >= 1)
        require(initialDelayMs > 0 && maxDelayMs >= initialDelayMs && backoffFactor >= 1.0)
    }

    internal fun delayFor(attempt: Int): Long =
        (initialDelayMs * Math.pow(backoffFactor, (attempt - 1).toDouble())).toLong().coerceAtMost(maxDelayMs)

    companion object {
        val DEFAULT = RewardConfirmationPolicy()

        /** Tests: no waiting at all. */
        val IMMEDIATE = RewardConfirmationPolicy(maxAttempts = 3, initialDelayMs = 1, backoffFactor = 1.0, maxDelayMs = 1)
    }
}

class RewardConfirmationUseCase(
    private val fetchQuota: suspend () -> Outcome<QuotaSnapshot>,
    private val clock: TimeProvider,
    private val policy: RewardConfirmationPolicy = RewardConfirmationPolicy.DEFAULT,
) {

    /**
     * Polls until the server reports more bonus scans than [baselineBonusScans], or the attempt
     * budget runs out.
     *
     * @param baselineBonusScans taken from a snapshot fetched **before** the ad; the delta is what
     *        the student earned, so a concurrent credit from another device cannot be double-counted.
     * @param onAttempt called before each poll, for UI copy ("checking…") and telemetry.
     */
    suspend fun awaitCredit(
        baselineBonusScans: Int,
        onAttempt: (attempt: Int) -> Unit = {},
    ): RewardConfirmationState {
        var lastSnapshot: QuotaSnapshot? = null
        var lastError: AppError? = null

        repeat(policy.maxAttempts) { index ->
            val attempt = index + 1
            onAttempt(attempt)
            if (attempt > 1) delay(policy.delayFor(attempt - 1))

            when (val result = fetchQuota()) {
                is Outcome.Success -> {
                    val snapshot = result.value
                    lastSnapshot = snapshot
                    lastError = null
                    if (snapshot.bonusScans > baselineBonusScans) {
                        return RewardConfirmationState.Granted(
                            addedScans = snapshot.bonusScans - baselineBonusScans,
                            snapshot = snapshot,
                        )
                    }
                }

                is Outcome.Failure -> lastError = result.error
            }
        }

        return when {
            lastSnapshot != null -> RewardConfirmationState.StillPending(lastSnapshot)
            else -> RewardConfirmationState.Unreachable(
                lastError ?: AppError.Unknown("reward confirmation produced no result"),
            )
        }
    }

    /**
     * Re-check used on screen resume: if a credit landed while the app was closed, the UI should
     * show it without the student doing anything.
     */
    suspend fun snapshotOnly(): Outcome<QuotaSnapshot> = fetchQuota()

    /** True when the study day has rolled over since [snapshot], so the UI must re-fetch. */
    fun dayHasRolledOver(snapshot: QuotaSnapshot, now: Instant = clock.now()): Boolean =
        StudyDay.of(now, snapshot.studyDay.zone).date != snapshot.studyDay.date
}
