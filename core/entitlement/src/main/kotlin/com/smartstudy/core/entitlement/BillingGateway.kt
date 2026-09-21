package com.smartstudy.core.entitlement

import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.model.EntitlementSnapshot
import com.smartstudy.core.model.UserId
import kotlinx.coroutines.flow.Flow
import java.time.Instant

/**
 * ## Billing port
 *
 * This module deliberately has **no Google Play Billing dependency**. The Play client is an
 * implementation detail behind [BillingGateway], which means:
 *  - all purchase-state logic (pending, restored, revoked, duplicate events, acknowledgement)
 *    is unit-testable with a fake gateway, with no `BillingClient` mocking,
 *  - a Billing Library migration touches one adapter class in `:core:data`, not the domain,
 *  - the app can run in an emulator or a build without Play services (feature-flagged off).
 *
 * ## Trust model
 * The client **never** grants entitlement from a purchase object. Play's `Purchase` payload can
 * be replayed from a backup or forged on a rooted device, so the only thing that grants premium
 * is a verified [EntitlementSnapshot] issued by our backend, which:
 *  1. verifies the purchase with the **Play Developer API** (`purchases.subscriptionsv2.get` /
 *     `purchases.products.get`) using a service account whose credentials live only on the server,
 *  2. checks the purchase token has not already been bound to a different account,
 *  3. records the token so refunds/chargebacks can revoke access later,
 *  4. returns the feature set for the user's tier.
 *
 * **Verify** against current official documentation before launch:
 *  - the exact verification endpoints and their response fields,
 *  - whether acknowledgement is required within 3 days (it has been for some years — an
 *    unacknowledged purchase is refunded automatically),
 *  - real-time developer notifications (`SUBSCRIPTION_PURCHASED`, `SUBSCRIPTION_REVOKED`,
 *    `SUBSCRIPTION_EXPIRED`, `VOIDED_PURCHASE`) and how they map to `revocations`,
 *  - grace period / account hold semantics and whether access should be retained,
 *  - Billing Library version requirements and the Play Console deadlines for upgrades,
 *  - every payment-timing, service-fee, tax, refund and payout statement in blueprint section 9.
 */
interface BillingGateway {

    /** True when Play Billing is usable on this device/account (Play services, signed build). */
    suspend fun isAvailable(): Boolean

    /**
     * Product details for the paywall, localized by the store. Prices always come from here —
     * never from code, and never from the server catalog.
     */
    suspend fun queryProducts(productIds: List<String>): Outcome<List<StoreProductDetails>>

    /**
     * All currently active purchases known to the store. Called on every cold start and on
     * resume: this is the "restore purchases" path, and it must work without a button press.
     */
    suspend fun queryActivePurchases(): Outcome<List<StorePurchase>>

    /** Starts the store purchase flow. The UI result arrives via [purchaseEvents]. */
    suspend fun launchPurchaseFlow(productId: String, basePlanId: String?, obfuscatedAccountId: String): Outcome<Unit>

    /**
     * Acknowledges a verified purchase. Must be called **only after** the server has confirmed
     * entitlement, otherwise we acknowledge a purchase we cannot honour.
     */
    suspend fun acknowledgePurchase(purchaseToken: String): Outcome<Unit>

    /** For one-time consumables, if the product ever becomes consumable. Unused otherwise. */
    suspend fun consumePurchase(purchaseToken: String): Outcome<Unit>

    /** Cold-start and live purchase updates, already de-duplicated. */
    val purchaseEvents: Flow<PurchaseEvent>
}

/** Localized price strings for rendering. Never persisted as truth. */
data class StoreProductDetails(
    val productId: String,
    val basePlanId: String? = null,
    val title: String,
    /** e.g. "€4,99" — localized and formatted by the store. */
    val formattedPrice: String,
    val priceAmountMicros: Long,
    val currencyCode: String,
    val billingPeriodIso8601: String? = null,
    val hasFreeTrial: Boolean = false,
    val isOfferActive: Boolean = true,
)

enum class StorePurchaseState { PURCHASED, PENDING, UNSPECIFIED }

/** Normalized view of a Play `Purchase`; keeps Play types out of the domain. */
data class StorePurchase(
    val purchaseToken: String,
    val productId: String,
    val basePlanId: String? = null,
    val state: StorePurchaseState,
    val acknowledged: Boolean,
    val autoRenewing: Boolean,
    val purchaseTimeMillis: Long,
    /** Store-reported expiry; 0 for non-expiring purchases. */
    val expiryTimeMillis: Long = 0L,
    /** The account the purchase was made with — compared to the signed-in user. */
    val obfuscatedAccountId: String? = null,
    val orderId: String? = null,
    /** True when this purchase came from `queryActivePurchases` rather than a purchase flow. */
    val restored: Boolean = false,
) {
    /** Stable dedupe key: Play redelivers the same purchase many times. */
    val eventKey: String get() = "$purchaseToken:$state:${expiryTimeMillis}:$acknowledged"
}

sealed interface PurchaseEvent {
    data class Purchased(val purchase: StorePurchase) : PurchaseEvent
    data class Pending(val purchase: StorePurchase) : PurchaseEvent
    data class Cancelled(val productId: String?) : PurchaseEvent
    data class Restored(val purchases: List<StorePurchase>) : PurchaseEvent

    /** A long-running purchase that has now failed/settled without entitlement. */
    data class Failed(val productId: String?, val reason: String) : PurchaseEvent
}

/**
 * Collapses Play's noisy, duplicated purchase stream into at most one event per real change.
 *
 * Why this is needed: the same purchase is delivered by `queryPurchasesAsync` on every cold
 * start, by the purchase-flow callback, and by real-time developer notifications forwarded
 * through our backend. Without de-duplication the app would re-verify the same token
 * repeatedly and could double-grant XP or fire duplicate analytics.
 *
 * The ledger is bounded, and it is deliberately **persisted** by the caller between sessions
 * (pass [seed] from storage) so a cold start does not re-process yesterday's purchase.
 */
class PurchaseEventDeduplicator(
    private val capacity: Int = 256,
    seed: Collection<String> = emptyList(),
) {
    private val seen = LinkedHashSet<String>().apply { addAll(seed) }

    /** @return true when this purchase has already been handled in this or a prior session. */
    fun isDuplicate(purchase: StorePurchase): Boolean {
        val key = purchase.eventKey
        if (key in seen) return true
        // Evict oldest first: `LinkedHashSet` keeps insertion order.
        if (seen.size >= capacity) seen.remove(seen.first())
        seen.add(key)
        return false
    }

    fun snapshot(): Set<String> = seen.toSet()
}

/**
 * Outcome of asking the backend to verify a purchase.
 *
 * [PENDING] is not an error: with some payment methods (cash, bank transfer, some
 * carrier billing flows) a purchase can sit unconfirmed for hours. The UI must say
 * "we're confirming your purchase" and keep checking — not show a paywall again.
 */
sealed interface VerificationResult {
    /**
     * The server confirmed the purchase. Only this variant may grant premium.
     *
     * The store purchase object is deliberately **not** carried here: nothing that stores or
     * acknowledges a purchase should be able to obtain it from a verification result.
     */
    data class Granted(val snapshot: EntitlementSnapshot) : VerificationResult

    /** Verified as real but not settled yet (cash payment, bank transfer, carrier billing). */
    data class Pending(val retryAfter: Instant) : VerificationResult

    data class Rejected(val reason: VerificationFailure, val detail: String) : VerificationResult
}

enum class VerificationFailure {
    /** Play says the purchase does not exist / is not valid for this app. */
    INVALID_PURCHASE,

    /** Token already bound to another account. */
    TOKEN_ALREADY_CLAIMED,

    /** Refunded, charged back or revoked. */
    REVOKED,

    /** Subscription lapsed and is not in grace/hold. */
    EXPIRED,

    /** Our verification service is unavailable; retry with backoff, never grant on failure. */
    VERIFIER_UNAVAILABLE,
}

/** Server-side verification port; implemented by a Retrofit client in `:core:network`. */
interface PurchaseVerifier {
    suspend fun verify(
        userId: UserId,
        purchaseToken: String,
        productId: String,
        /** True when the store reports this as a restored purchase (informational). */
        restored: Boolean,
    ): Outcome<VerificationResult>

    /** Server-side entitlement read, used on cold start and after a purchase. */
    suspend fun fetchEntitlement(userId: UserId): Outcome<EntitlementSnapshot>
}

/**
 * The rules that connect store events to entitlement. Pure and explicit, because every branch
 * here is a support ticket waiting to happen.
 *
 * | Store state | Entitlement | UI |
 * |---|---|---|
 * | `PURCHASED`, server-verified, not yet acknowledged | granted | then acknowledge |
 * | `PURCHASED`, verification says `PENDING` | not granted | "confirming your purchase" |
 * | `PENDING` (store) | not granted | "waiting for payment to complete" |
 * | `CANCELLED` | unchanged | silent |
 * | `RESTORED`, verified | granted | silent (or "restored" toast) |
 * | verification `REVOKED`/`EXPIRED` | revoked → free now | explain, with renewal CTA |
 * | verifier unavailable | keep last known cache (within offline window) | retry in background |
 */
object PurchaseEntitlementRules {

    /** Whether a purchase should be sent to the server for verification at all. */
    fun shouldVerify(purchase: StorePurchase, deduplicator: PurchaseEventDeduplicator): Boolean =
        purchase.state == StorePurchaseState.PURCHASED && !deduplicator.isDuplicate(purchase)

    /**
     * Acknowledgement is required for the purchase to be final; an unacknowledged purchase is
     * refunded by the store. We only acknowledge after the server granted entitlement, so a
     * purchase we cannot honour is refunded to the student rather than silently kept.
     */
    fun needsAcknowledgement(purchase: StorePurchase, verification: VerificationResult): Boolean =
        verification is VerificationResult.Granted && !purchase.acknowledged

    /**
     * A purchase made while signed in as someone else must not grant access to this account.
     * The obfuscated account id is what Play returns for the purchasing account, so a mismatch
     * means "wrong account" and needs a clear, non-accusatory message.
     */
    fun matchesSignedInUser(purchase: StorePurchase, signedInObfuscatedAccountId: String): Boolean {
        val claimed = purchase.obfuscatedAccountId ?: return true
        return claimed == signedInObfuscatedAccountId
    }

    /** The purchase to acknowledge once verification granted access, or null if nothing to do. */
    fun purchaseToAcknowledge(
        purchase: StorePurchase,
        verification: VerificationResult,
    ): StorePurchase? = if (needsAcknowledgement(purchase, verification)) purchase else null

    /** Maps a verification failure to a user-facing error taxonomy entry. */
    fun toAppError(failure: VerificationFailure, detail: String): AppError = when (failure) {
        VerificationFailure.INVALID_PURCHASE -> AppError.Billing(
            com.smartstudy.core.common.ErrorKey.BILLING_UNAVAILABLE,
            "Purchase could not be verified: $detail",
        )

        VerificationFailure.TOKEN_ALREADY_CLAIMED -> AppError.Conflict("Purchase already claimed: $detail")

        VerificationFailure.REVOKED -> AppError.Billing(
            com.smartstudy.core.common.ErrorKey.PURCHASE_REVOKED,
            "Purchase revoked: $detail",
        )

        VerificationFailure.EXPIRED -> AppError.Billing(
            com.smartstudy.core.common.ErrorKey.PURCHASE_REVOKED,
            "Subscription expired: $detail",
        )

        VerificationFailure.VERIFIER_UNAVAILABLE -> AppError.Network("Verifier unavailable: $detail")
    }
}
