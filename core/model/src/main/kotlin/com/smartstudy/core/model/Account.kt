package com.smartstudy.core.model

import com.smartstudy.core.common.StudyDay
import java.time.Instant
import java.time.ZoneId

/** Account, entitlement and usage-quota domain types. */

data class UserProfile(
    val id: UserId,
    val displayName: String?,
    val email: String?,
    /** IANA zone id, e.g. `Europe/Berlin`. Drives study-day and quota boundaries. */
    val zoneId: ZoneId,
    val localeTag: String,
    val createdAt: Instant,
    val deletionRequestedAt: Instant? = null,
)

/**
 * Premium features are enumerated in ONE place so that the paywall, the UI gates, the
 * server entitlement response and analytics all speak the same vocabulary.
 *
 * [serverFlag] is the string sent/received over the wire; renaming it is a breaking
 * client/server change and must be versioned.
 */
enum class PremiumFeature(val serverFlag: String) {
    AI_STUDY_SCHEDULER("study_scheduler"),
    DEADLINE_TRACKER("deadline_tracker"),
    AI_TUTOR("ai_tutor"),
    ADVANCED_SRS("advanced_srs"),
    POMODORO_ANALYTICS("pomodoro_analytics"),
    UNLIMITED_SCANS("unlimited_scans"),
    FLASHCARD_EXPORT("flashcard_export"),
    GPA_PREDICTOR("gpa_predictor"),

    /**
     * Ad-free experience. Sell this as the headline benefit of the cheapest tier: for a study app
     * it converts better than "more features", and it lets a student buy out of ads without
     * buying the whole premium bundle.
     */
    REMOVE_ADS("remove_ads"),
}

enum class SubscriptionTier(val serverFlag: String) {
    FREE("free"),
    /** Product/Tier ids are **Verify** items — see blueprint section 9. */
    PREMIUM_MONTHLY("premium_monthly"),
    PREMIUM_ANNUAL("premium_annual"),
    /** One-time unlock for a subset of features; no store subscription involved. */
    LIFETIME_UNLOCK("lifetime_unlock");

    val isPaid: Boolean get() = this != FREE
}

/**
 * Why a user currently has (or lacks) premium access.
 *
 * Kept distinct from [SubscriptionTier] because the *reason* changes UX: a user in a
 * billing grace period must keep access while seeing a "fix your payment" banner; a
 * user whose purchase was revoked must lose access immediately.
 */
enum class EntitlementSource {
    NONE,
    ACTIVE_SUBSCRIPTION,
    /** Store-side grace period after a failed renewal. Access retained. */
    GRACE_PERIOD,
    /** Store-side account hold; access retained while the store retries. */
    ACCOUNT_HOLD,
    LIFETIME_PURCHASE,
    /** Locally cached snapshot used while offline, within [EntitlementSnapshot.maxOfflineAgeHours]. */
    CACHED_OFFLINE,
}

/**
 * Server-issued entitlement snapshot. This is the ONLY source of truth for premium access.
 *
 * The client caches it to stay responsive offline, but a cache hit never *grants* access
 * beyond [validUntilEpochMillis] and never overrides a revoke.
 */
data class EntitlementSnapshot(
    val userId: UserId,
    val tier: SubscriptionTier,
    val source: EntitlementSource,
    val features: Set<PremiumFeature>,
    val issuedAtEpochMillis: Long,
    /** Server assertion: this snapshot is authoritative until this instant. */
    val validUntilEpochMillis: Long,
    /** Google Play `expiryTimeMillis` mirrored for display; 0 for non-expiring purchases. */
    val storeExpiryTimeMillis: Long = 0L,
    val autoRenewing: Boolean = false,
    /** Opaque, non-secret ETag for cheap revalidation. */
    val revision: String = "",
    val inGracePeriod: Boolean = false,
) {
    fun isStale(now: Instant): Boolean = now.toEpochMilli() >= validUntilEpochMillis

    /**
     * A cached snapshot may be honoured for a bounded window after expiry so a student on a
     * plane does not lose their plan mid-session. NEVER applied to server-side decisions.
     */
    fun isUsableOffline(now: Instant, maxOfflineAgeHours: Long): Boolean {
        val ageMs = now.toEpochMilli() - validUntilEpochMillis
        return source != EntitlementSource.NONE &&
            ageMs < maxOfflineAgeHours * 3_600_000L
    }

    /** The safe default: no premium features. */
    companion object {
        const val DEFAULT_MAX_OFFLINE_AGE_HOURS = 72L

        fun free(userId: UserId, validUntil: Instant): EntitlementSnapshot = EntitlementSnapshot(
            userId = userId,
            tier = SubscriptionTier.FREE,
            source = EntitlementSource.NONE,
            features = emptySet(),
            issuedAtEpochMillis = validUntil.toEpochMilli(),
            validUntilEpochMillis = validUntil.toEpochMilli(),
        )
    }
}

/**
 * Server-authoritative scan counter for one study day.
 *
 * [remaining] is what the UI shows; [serverObserved] is what the server will enforce.
 * The client keeps a local reservation ledger (see `ScanQuotaPolicy`) so the number
 * cannot drift when several devices are used.
 */
data class ScanQuotaState(
    val studyDay: StudyDay,
    val limit: Int,
    val consumed: Int,
    /** Requests reserved locally but not yet reconciled with the server. */
    val pendingReservations: Int = 0,
    val syncedAtEpochMillis: Long = 0L,
) {
    val remaining: Int get() = (limit - consumed - pendingReservations).coerceAtLeast(0)
    val exhausted: Boolean get() = limit >= 0 && remaining == 0
}

/** Feature flags the server may flip without an app release (kill switches, rollouts). */
data class RemoteConfig(
    val freeDailyScanLimit: Int,
    val maxMaterialPagesPerScan: Int,
    val maxMaterialBytes: Long,
    val tutorEnabledForFreeTier: Boolean = false,
    val aiProviderPrimary: String = "unset",
    val minimumSupportedAppVersion: Int = 1,

    // ---- ads (server-controlled so placements and caps change without an app release) ----
    /** Kill switch: flipping this off hides every ad in the app on the next config fetch. */
    val adsEnabled: Boolean = true,
    val rewardedScansPerAd: Int = 3,
    val maxRewardedAdsPerDay: Int = 3,
)
