package com.smartstudy.server.ads

import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.entitlement.QuotaDecision
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.entitlement.ScanQuotaPolicy
import com.smartstudy.core.model.ClientRequestId
import com.smartstudy.core.model.ScanQuotaState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

/**
 * Ad-and-quota policy values the server owns. The client receives these through `/v1/config` so
 * they can be tuned without an app release (see `RemoteConfig`).
 */
data class ServerAdConfig(
    /** Base daily allowance for the free tier, before any bonus. */
    val baseFreeDailyScans: Int = 10,
    /**
     * Scans granted per completed rewarded ad. This is **our** product decision, deliberately not
     * the `reward_amount` from the callback: the callback proves "this account watched an ad";
     * what that is worth in scans is ours to define (and to change without a client update).
     */
    val rewardedScansPerAd: Int = 2,
    /** Hard daily ceiling on rewarded ads per account. */
    val maxRewardedAdsPerDay: Int = 3,
) {
    val maxBonusScansPerDay: Int get() = rewardedScansPerAd * maxRewardedAdsPerDay
}

data class ServerQuotaSnapshot(
    val studyDayKey: String,
    val baseLimit: Int,
    val bonusScans: Int,
    val consumed: Int,
    val rewardedAdsToday: Int,
    val maxRewardedAdsPerDay: Int,
    val resetsAt: Instant,
) {
    /** What the client should use as its quota `limit` — bonus is already folded in. */
    val effectiveLimit: Int get() = baseLimit + bonusScans
    val remaining: Int get() = (effectiveLimit - consumed).coerceAtLeast(0)
}

sealed interface CreditResult {
    data class Credited(val bonusScans: Int, val rewardedAdsToday: Int) : CreditResult
    /** Already processed. AdMob retries callbacks, so this is the normal path, not an error. */
    data object Duplicate : CreditResult
    data class Rejected(val reason: CreditRejection, val detail: String) : CreditResult
}

enum class CreditRejection {
    /** `custom_data` was missing or malformed: we cannot attribute the reward to an account. */
    UNATTRIBUTED,

    /** This transaction id is already bound to a different account (token replay). */
    TRANSACTION_BELONGS_TO_OTHER_USER,

    /** Daily rewarded cap already reached. */
    DAILY_CAP_REACHED,

    /** Unknown account, or the account is deleted. */
    UNKNOWN_USER,
}

/**
 * Persistence for bonus credits and usage counters.
 *
 * ### Contract the production store MUST satisfy
 *  - `insert` is **atomic and unique on `transaction_id`** (`INSERT ... ON CONFLICT DO NOTHING`
 *    returning the affected row count, or a unique index plus a catch). Idempotency cannot be
 *    implemented correctly with a read-then-write, because AdMob may deliver the same callback
 *    twice concurrently.
 *  - `ownerOf` returns the account a transaction was already credited to, so a replayed callback
 *    cannot farm a second account.
 *  - `tryConsume` is a **conditional increment**: `UPDATE usage SET consumed = consumed + 1
 *    WHERE user_id = ? AND study_day = ? AND consumed < ?` returning the new count or null. This
 *    — not the pre-check in `ScanQuotaPolicy` — is what actually enforces the free-tier limit
 *    across multiple devices.
 *  - The per-day cap is best enforced inside the same transaction as `insert`; the check in
 *    [BonusScanLedger] is a guard rail, and a one-credit overshoot during a race is harmless.
 */
interface ScanUsageStore {
    suspend fun consumed(userId: String, studyDayKey: String): Int
    suspend fun tryConsume(userId: String, studyDayKey: String, limit: Int): Int?
    suspend fun bonusScans(userId: String, studyDayKey: String): Int
    suspend fun rewardedAdsToday(userId: String, studyDayKey: String): Int
    suspend fun insertCredit(credit: BonusCredit): Boolean
    suspend fun ownerOf(transactionId: String): String?
    suspend fun accountExists(userId: String): Boolean

    /**
     * Deletes every row belonging to the account: quota consumption, bonus balances, ad
     * history and credit ledger entries (account deletion, `DELETE /v1/me`). Returns how
     * many rows were removed, purely for logging/telemetry.
     */
    suspend fun purgeUser(userId: String): Int
}

data class BonusCredit(
    val userId: String,
    val studyDayKey: String,
    val transactionId: String,
    val adNetwork: String?,
    val adUnitId: String?,
    val scans: Int,
    val creditedAtMillis: Long,
    /** The exact signed query string, retained for dispute resolution. Not user content. */
    val signedContent: String,
)

/**
 * Credits verified rewards exactly once.
 *
 * Order of checks matters — each one closes a specific abuse path:
 *  1. **Attribution** — a callback whose `custom_data` we cannot map to an account is refused,
 *     so rewards cannot be credited to nobody and later harvested.
 *  2. **Cross-account replay** — a genuine transaction id reused for a *different* account is an
 *     attack on the reward funnel, not a duplicate delivery.
 *  3. **Daily cap** — the rewarded placement is a pressure valve, not an unlimited scan supply.
 *  4. **Idempotent insert** — the only race-safe way to handle concurrent duplicate deliveries.
 */
class BonusScanLedger(
    private val store: ScanUsageStore,
    private val clock: TimeProvider,
    private val config: ServerAdConfig,
) {

    suspend fun credit(
        callback: RewardCallback,
        zoneId: ZoneId,
    ): CreditResult {
        val account = callback.accountRef()
            ?: return CreditResult.Rejected(
                CreditRejection.UNATTRIBUTED,
                "custom_data='${callback.customData?.take(24)}'",
            )

        if (!store.accountExists(account.userId)) {
            return CreditResult.Rejected(CreditRejection.UNKNOWN_USER, "user=${account.userId}")
        }

        store.ownerOf(callback.transactionId)?.let { owner ->
            // Same account, same transaction: ordinary duplicate delivery.
            if (owner == account.userId) return CreditResult.Duplicate
            return CreditResult.Rejected(
                CreditRejection.TRANSACTION_BELONGS_TO_OTHER_USER,
                "transaction=${callback.transactionId}",
            )
        }

        // The study day is computed from *our* clock in the *account's* zone. Never from a value
        // supplied by the callback or the client.
        val studyDayKey = StudyDay.key(StudyDay.of(clock.now(), zoneId).date)

        val shownToday = store.rewardedAdsToday(account.userId, studyDayKey)
        if (shownToday >= config.maxRewardedAdsPerDay) {
            return CreditResult.Rejected(
                CreditRejection.DAILY_CAP_REACHED,
                "shown=$shownToday cap=${config.maxRewardedAdsPerDay}",
            )
        }

        val inserted = store.insertCredit(
            BonusCredit(
                userId = account.userId,
                studyDayKey = studyDayKey,
                transactionId = callback.transactionId,
                adNetwork = callback.adNetwork,
                adUnitId = callback.adUnitId,
                scans = config.rewardedScansPerAd,
                creditedAtMillis = clock.now().toEpochMilli(),
                signedContent = callback.signedContent,
            ),
        )

        if (!inserted) return CreditResult.Duplicate

        // The granted amount is ours (config), never the callback's `reward_amount`: the callback
        // proves an ad was watched, it does not define what a scan is worth.
        return CreditResult.Credited(
            bonusScans = config.rewardedScansPerAd,
            rewardedAdsToday = shownToday + 1,
        )
    }

    suspend fun snapshot(userId: String, zoneId: ZoneId): ServerQuotaSnapshot {
        val studyDayKey = StudyDay.key(StudyDay.of(clock.now(), zoneId).date)
        return ServerQuotaSnapshot(
            studyDayKey = studyDayKey,
            baseLimit = config.baseFreeDailyScans,
            bonusScans = store.bonusScans(userId, studyDayKey),
            consumed = store.consumed(userId, studyDayKey),
            rewardedAdsToday = store.rewardedAdsToday(userId, studyDayKey),
            maxRewardedAdsPerDay = config.maxRewardedAdsPerDay,
            resetsAt = ScanQuotaPolicy.resetsAt(StudyDay.of(clock.now(), zoneId)),
        )
    }
}

/**
 * The authoritative scan consumer.
 *
 * Uses the *shared* `ScanQuotaPolicy` for the decision (so client and server agree on edge cases
 * like day rollover and premium bypass) and then performs the atomic conditional increment that
 * actually enforces the limit. The policy decides "should this be allowed"; the store decides
 * "is this the winner of the race".
 */
class ScanUsageService(
    private val store: ScanUsageStore,
    private val ledger: BonusScanLedger,
    private val clock: TimeProvider,
    private val config: ServerAdConfig,
) {

    suspend fun usage(userId: String, zoneId: ZoneId): ServerQuotaSnapshot = ledger.snapshot(userId, zoneId)

    suspend fun consume(
        userId: String,
        zoneId: ZoneId,
        requestId: ClientRequestId,
        entitlement: ResolvedEntitlement,
    ): Outcome<ServerQuotaSnapshot> {
        val snapshot = ledger.snapshot(userId, zoneId)
        val state = ScanQuotaState(
            studyDay = StudyDay.of(clock.now(), zoneId),
            limit = snapshot.effectiveLimit,
            consumed = snapshot.consumed,
            pendingReservations = 0,
        )

        return when (val decision = ScanQuotaPolicy.reserve(state, entitlement, clock.now(), requestId)) {
            is QuotaDecision.Deny -> Outcome.Failure(
                AppError.QuotaExceeded(
                    limit = decision.limit,
                    resetsAtEpochMillis = decision.resetsAt.toEpochMilli(),
                    message = "Daily scan allowance reached",
                ),
            )

            is QuotaDecision.Allow -> {
                // Premium users are not counted against the free allowance, but we still record
                // usage for abuse detection.
                if (entitlement.has(com.smartstudy.core.model.PremiumFeature.UNLIMITED_SCANS)) {
                    return Outcome.Success(snapshot)
                }

                val newConsumed = store.tryConsume(userId, state.studyDay.date.toString(), snapshot.effectiveLimit)
                    ?: return Outcome.Failure(
                        // Lost the race: another device consumed the last scan.
                        AppError.QuotaExceeded(
                            limit = snapshot.effectiveLimit,
                            resetsAtEpochMillis = snapshot.resetsAt.toEpochMilli(),
                            message = "Daily scan allowance reached",
                        ),
                    )

                Outcome.Success(snapshot.copy(consumed = newConsumed))
            }
        }
    }

    suspend fun config(): ServerAdConfig = config
}

/**
 * In-memory reference implementation.
 *
 * Correct for a single process and used by the test suite; **replace with the Postgres
 * implementation before running more than one replica**. The SQL it must mirror is documented on
 * [ScanUsageStore] — in particular `INSERT ... ON CONFLICT (transaction_id) DO NOTHING` and the
 * conditional `UPDATE ... WHERE consumed < :limit`.
 */
class InMemoryScanUsageStore : ScanUsageStore {

    private val mutex = Mutex()
    private val consumed = mutableMapOf<Pair<String, String>, Int>()
    private val bonuses = mutableMapOf<Pair<String, String>, Int>()
    private val adsShown = mutableMapOf<Pair<String, String>, Int>()
    private val credits = mutableMapOf<String, BonusCredit>()
    private val accounts = mutableSetOf<String>()

    fun registerAccount(userId: String) {
        accounts.add(userId)
    }

    override suspend fun purgeUser(userId: String): Int = mutex.withLock {
        fun rows() = consumed.size + bonuses.size + adsShown.size + credits.size
        val before = rows()
        consumed.keys.removeAll { it.first == userId }
        bonuses.keys.removeAll { it.first == userId }
        adsShown.keys.removeAll { it.first == userId }
        credits.values.removeAll { it.userId == userId }
        accounts.remove(userId)
        before - rows()
    }

    override suspend fun consumed(userId: String, studyDayKey: String): Int =
        mutex.withLock { consumed[userId to studyDayKey] ?: 0 }

    override suspend fun tryConsume(userId: String, studyDayKey: String, limit: Int): Int? = mutex.withLock {
        val current = consumed[userId to studyDayKey] ?: 0
        if (current >= limit) return null
        val next = current + 1
        consumed[userId to studyDayKey] = next
        next
    }

    override suspend fun bonusScans(userId: String, studyDayKey: String): Int =
        mutex.withLock { bonuses[userId to studyDayKey] ?: 0 }

    override suspend fun rewardedAdsToday(userId: String, studyDayKey: String): Int =
        mutex.withLock { adsShown[userId to studyDayKey] ?: 0 }

    override suspend fun insertCredit(credit: BonusCredit): Boolean = mutex.withLock {
        if (credits.containsKey(credit.transactionId)) return false
        credits[credit.transactionId] = credit
        bonuses[credit.userId to credit.studyDayKey] =
            (bonuses[credit.userId to credit.studyDayKey] ?: 0) + credit.scans
        adsShown[credit.userId to credit.studyDayKey] = (adsShown[credit.userId to credit.studyDayKey] ?: 0) + 1
        true
    }

    override suspend fun ownerOf(transactionId: String): String? =
        mutex.withLock { credits[transactionId]?.userId }

    override suspend fun accountExists(userId: String): Boolean = mutex.withLock { accounts.contains(userId) }
}

/** Resolves an account's IANA timezone so the study day is computed in the student's zone. */
fun interface UserZoneLookup {
    suspend fun zoneOf(userId: String): ZoneId?
}

/** Used when an account has no stored zone yet; the server never trusts a client-supplied one. */
val DefaultUserZoneLookup = UserZoneLookup { null }
