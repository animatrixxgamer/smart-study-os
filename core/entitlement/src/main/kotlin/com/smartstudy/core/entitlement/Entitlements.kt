package com.smartstudy.core.entitlement

import com.smartstudy.core.common.Outcome
import com.smartstudy.core.model.EntitlementSnapshot
import com.smartstudy.core.model.EntitlementSource
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.SubscriptionTier
import com.smartstudy.core.model.UserId
import kotlinx.coroutines.flow.Flow
import java.time.Instant

/**
 * ## Entitlement model
 *
 * Premium access is decided **server-side** and the decision is *cached on the device*.
 *
 * The client's job is not to determine entitlement, it is to answer two questions well:
 *  1. "What should the UI show right now?" — including while offline, in a grace period, or
 *     right after a purchase that the server has not confirmed yet.
 *  2. "Should I even attempt this action?" — to avoid burning battery and provider cost on a
 *     request the server will reject.
 *
 * Both are *advisory*. The server independently re-checks entitlement on every premium API
 * call, so a tampered client cannot unlock features — it can only annoy the student.
 *
 * **Verify** before launch: Google Play Billing Library version, base-plan/offer semantics,
 * acknowledgement rules, grace-period/account-hold behaviour, and every payment-timing,
 * fee, tax and payout claim in blueprint section 9. Those are platform policies that change;
 * treat anything not read from current official documentation as unverified.
 */
object EntitlementDefaults {
    /** Offline tolerance for a cached entitlement. Beyond this, premium features lock. */
    const val MAX_OFFLINE_AGE_HOURS = 72L

    /** How long past `validUntil` we keep serving a cached snapshot optimistically. */
    const val GRACE_WINDOW_HOURS = 24L
}

/** A resolved answer to "what does this user have right now?". */
data class ResolvedEntitlement(
    val userId: UserId,
    val tier: SubscriptionTier,
    val features: Set<PremiumFeature>,
    val source: EntitlementSource,
    /** Server-asserted expiry of this snapshot; the UI revalidates after it. */
    val validUntil: Instant?,
    val storeExpiry: Instant? = null,
    val autoRenewing: Boolean = false,
    /** True when the client is running on cached data and should refresh in the background. */
    val needsRevalidation: Boolean = false,
    /** True when access is being retained while the store retries a failed payment. */
    val inPaymentGracePeriod: Boolean = false,
) {
    fun has(feature: PremiumFeature): Boolean = feature in features

    val isPremium: Boolean get() = tier.isPaid && features.isNotEmpty()

    companion object {
        fun free(userId: UserId): ResolvedEntitlement = ResolvedEntitlement(
            userId = userId,
            tier = SubscriptionTier.FREE,
            features = emptySet(),
            source = EntitlementSource.NONE,
            validUntil = null,
        )
    }
}

enum class DenialReason {
    /** No active subscription or purchase. */
    NO_ENTITLEMENT,

    /** Cached entitlement expired and the offline tolerance has been used up. */
    CACHE_EXPIRED,

    /** Purchase exists but the store has not finished processing it (e.g. cash payment). */
    PURCHASE_PENDING,

    /** Refunded, charged back or otherwise revoked. Access is removed immediately. */
    PURCHASE_REVOKED,
}

sealed interface AccessDecision {
    data class Allowed(
        val feature: PremiumFeature,
        val source: EntitlementSource,
        /** Null when there is no known expiry (lifetime purchase). */
        val until: Instant?,
    ) : AccessDecision

    data class Denied(
        val feature: PremiumFeature,
        val reason: DenialReason,
        /** Navigate here to convert; the paywall reads the feature to pick a highlight. */
        val paywallHint: PremiumFeature = feature,
    ) : AccessDecision
}

/**
 * Everything the resolver needs from local storage. Kept as a plain value so resolution is a
 * pure function and the whole state machine is testable without a database.
 */
data class LocalEntitlementCache(
    val userId: UserId,
    val snapshot: EntitlementSnapshot? = null,
    /** Purchase tokens the server has reported as revoked/refunded. Never grant these. */
    val revokedTokens: Set<String> = emptySet(),
    /** Tokens seen locally but not yet verified with the server. */
    val pendingTokens: Set<String> = emptySet(),
    val lastSyncedAt: Instant? = null,
    val consecutiveSyncFailures: Int = 0,
)

/**
 * Resolves access from a cached snapshot, with an explicit precedence order.
 *
 * Precedence (first match wins):
 *  1. **Revoked purchase** → denied, always, even if a newer snapshot claims otherwise.
 *     A revoked purchase means the money was returned; access must end now.
 *  2. **Pending purchase** → denied with [DenialReason.PURCHASE_PENDING]; the UI shows
 *     "we're still confirming your purchase" rather than a paywall, so a student on a
 *     slow payment method is not told to buy again.
 *  3. **Fresh snapshot** (not past `validUntil`) → allowed exactly as the server asserted,
 *     including grace-period and account-hold states from the store.
 *  4. **Stale snapshot within [EntitlementDefaults.MAX_OFFLINE_AGE_HOURS]** → allowed on
 *     cached rights and flagged [ResolvedEntitlement.needsRevalidation]. A student offline
 *     mid-study-session keeps their planner and tutor.
 *  5. **Anything else** → free tier, and premium requests are denied with
 *     [DenialReason.CACHE_EXPIRED].
 */
object EntitlementResolver {

    fun resolve(
        cache: LocalEntitlementCache,
        now: Instant,
        maxOfflineAgeHours: Long = EntitlementDefaults.MAX_OFFLINE_AGE_HOURS,
    ): ResolvedEntitlement {
        val snapshot = cache.snapshot

        if (snapshot == null) return ResolvedEntitlement.free(cache.userId)

        val revoked = cache.revokedTokens.isNotEmpty()
        if (revoked) {
            return ResolvedEntitlement.free(cache.userId).copy(
                source = EntitlementSource.NONE,
                needsRevalidation = true,
            )
        }

        val hasPendingOnly = cache.pendingTokens.isNotEmpty() && snapshot.tier == SubscriptionTier.FREE
        if (hasPendingOnly) {
            return ResolvedEntitlement(
                userId = cache.userId,
                tier = SubscriptionTier.FREE,
                features = emptySet(),
                source = EntitlementSource.NONE,
                validUntil = null,
                needsRevalidation = true,
            )
        }

        val fresh = !snapshot.isStale(now)
        val usableOffline = snapshot.isUsableOffline(now, maxOfflineAgeHours)

        return when {
            fresh -> snapshot.toResolved(needsRevalidation = false)
            usableOffline -> snapshot.toResolved(needsRevalidation = true)
            else -> ResolvedEntitlement.free(cache.userId).copy(needsRevalidation = true)
        }
    }

    /** Feature gate over a resolved entitlement. Pure; the UI and use cases both call it. */
    fun decide(entitlement: ResolvedEntitlement, feature: PremiumFeature): AccessDecision =
        if (entitlement.has(feature)) {
            AccessDecision.Allowed(feature, entitlement.source, entitlement.validUntil)
        } else {
            AccessDecision.Denied(feature, DenialReason.NO_ENTITLEMENT)
        }

    /** Distinguishes "you must buy" from "we are still checking" for a pending purchase. */
    fun decideWithPending(
        entitlement: ResolvedEntitlement,
        feature: PremiumFeature,
        pendingTokens: Set<String>,
    ): AccessDecision {
        if (entitlement.has(feature)) {
            return AccessDecision.Allowed(feature, entitlement.source, entitlement.validUntil)
        }
        return if (pendingTokens.isNotEmpty()) {
            AccessDecision.Denied(feature, DenialReason.PURCHASE_PENDING)
        } else {
            AccessDecision.Denied(feature, if (entitlement.needsRevalidation) DenialReason.CACHE_EXPIRED else DenialReason.NO_ENTITLEMENT)
        }
    }

    private fun EntitlementSnapshot.toResolved(needsRevalidation: Boolean) = ResolvedEntitlement(
        userId = userId,
        tier = tier,
        features = features,
        source = source,
        validUntil = Instant.ofEpochMilli(validUntilEpochMillis),
        storeExpiry = if (storeExpiryTimeMillis > 0) Instant.ofEpochMilli(storeExpiryTimeMillis) else null,
        autoRenewing = autoRenewing,
        needsRevalidation = needsRevalidation,
        inPaymentGracePeriod = inGracePeriod || source == EntitlementSource.GRACE_PERIOD,
    )
}

/**
 * Products are described by data, never by constants in the UI.
 *
 * The catalog comes from our backend (`/v1/catalog`), which is the only place that knows the
 * live product ids, base plans and prices. `PlayBillingGateway` uses it to render the paywall;
 * `EntitlementResolver` never consults it for access decisions, because access comes from the
 * server-verified snapshot. The bundled [FallbackCatalog] exists only so a cold-start device
 * with no network can still render a "premium" pitch without inventing prices.
 *
 * **Verify**: product ids, base plans and prices must be read from Google Play Console and
 * current official documentation. Prices in code are display-only and always overridden by
 * the localized price the Play Billing Library returns.
 */
data class ProductOffer(
    val productId: String,
    val basePlanId: String? = null,
    val kind: OfferKind,
    val tier: SubscriptionTier,
    val features: Set<PremiumFeature>,
    /** Free-trial / intro-offer signal, if the store reports one for this user. */
    val hasIntroductoryOffer: Boolean = false,
) {
    enum class OfferKind { SUBSCRIPTION, ONE_TIME }

    /** Key used to match a Play `ProductDetails` + base plan back to our catalog entry. */
    val key: String get() = if (basePlanId == null) productId else "$productId:$basePlanId"
}

data class ProductCatalog(
    val offers: List<ProductOffer>,
    val version: Int = 0,
    val fetchedAt: Instant? = null,
) {
    fun offerFor(productId: String, basePlanId: String?): ProductOffer? =
        offers.firstOrNull { it.productId == productId && it.basePlanId == basePlanId }
            ?: offers.firstOrNull { it.productId == productId }

    companion object {
        val EMPTY = ProductCatalog(emptyList())

        /**
         * Placeholder ids only. Replace via `/v1/catalog`; these exist so the UI compiles and
         * the paywall can render a skeleton. They match `[GOOGLE_PLAY_PRODUCT_IDS]` once the
         * real values are supplied.
         */
        val FallbackCatalog = ProductCatalog(
            offers = listOf(
                ProductOffer(
                    productId = "smartstudy_premium_monthly",
                    basePlanId = "monthly-auto",
                    kind = ProductOffer.OfferKind.SUBSCRIPTION,
                    tier = SubscriptionTier.PREMIUM_MONTHLY,
                    features = PremiumFeature.entries.toSet(),
                ),
                ProductOffer(
                    productId = "smartstudy_premium_annual",
                    basePlanId = "annual-auto",
                    kind = ProductOffer.OfferKind.SUBSCRIPTION,
                    tier = SubscriptionTier.PREMIUM_ANNUAL,
                    features = PremiumFeature.entries.toSet(),
                ),
                ProductOffer(
                    productId = "smartstudy_lifetime_unlock",
                    kind = ProductOffer.OfferKind.ONE_TIME,
                    tier = SubscriptionTier.LIFETIME_UNLOCK,
                    features = setOf(
                        PremiumFeature.FLASHCARD_EXPORT,
                        PremiumFeature.POMODORO_ANALYTICS,
                        PremiumFeature.UNLIMITED_SCANS,
                    ),
                ),
            ),
        )
    }
}

/**
 * Device-local entitlement state. Implemented over DataStore/Room in `:core:database`;
 * defined here so policy code has no Android dependency.
 */
interface EntitlementRepository {
    fun observe(): Flow<ResolvedEntitlement>

    /** Fetches the authoritative snapshot from our backend and caches it. */
    suspend fun refresh(): Outcome<ResolvedEntitlement>

    suspend fun cacheSnapshot(snapshot: EntitlementSnapshot): Outcome<Unit>

    /** Server-verified purchase token bookkeeping (drives revocation handling). */
    suspend fun markTokenRevoked(token: String): Outcome<Unit>

    suspend fun markTokenPending(token: String, pending: Boolean): Outcome<Unit>

    suspend fun localCache(): LocalEntitlementCache

    /**
     * Deletes every locally cached entitlement: the snapshot, its revision stamp and any
     * purchase-token bookkeeping. Used by account deletion so a wiped device starts on the
     * free tier instead of resurrecting cached premium state; the server remains the
     * authority and a fresh `refresh()` repopulates the cache for a surviving account.
     */
    suspend fun wipeLocalEntitlements(): Outcome<Unit>
}

/**
 * Thin gate used by use cases and view models. Returning [Outcome] rather than throwing keeps
 * paywall routing explicit in every call site.
 */
class EntitlementGate(
    private val repository: EntitlementRepository,
) {
    suspend fun require(feature: PremiumFeature): Outcome<Unit> {
        val cache = repository.localCache()
        val resolved = EntitlementResolver.resolve(cache, Instant.now())
        return when (val decision = EntitlementResolver.decideWithPending(resolved, feature, cache.pendingTokens)) {
            is AccessDecision.Allowed -> Outcome.Success(Unit)
            is AccessDecision.Denied ->
                Outcome.Failure(
                    com.smartstudy.core.common.AppError.UpgradeRequired(
                        "Premium feature '${feature.serverFlag}' denied: ${decision.reason}",
                    ),
                )
        }
    }
}
