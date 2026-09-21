package com.smartstudy.core.entitlement

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.model.EntitlementSnapshot
import com.smartstudy.core.model.EntitlementSource
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.SubscriptionTier
import com.smartstudy.core.model.UserId
import org.junit.Test
import java.time.Instant

/**
 * Entitlement bugs are the most expensive kind in a subscription app: they either give away
 * premium or break a paying customer. Every branch of [EntitlementResolver] is pinned here.
 */
class EntitlementResolverTest {

    private val userId = UserId("user-1")
    private val now: Instant = Instant.parse("2026-09-13T09:00:00Z")
    private val allFeatures = PremiumFeature.entries.toSet()

    private fun snapshot(
        tier: SubscriptionTier = SubscriptionTier.PREMIUM_MONTHLY,
        features: Set<PremiumFeature> = allFeatures,
        source: EntitlementSource = EntitlementSource.ACTIVE_SUBSCRIPTION,
        validUntil: Instant = now.plusSeconds(3_600),
        inGracePeriod: Boolean = false,
        storeExpiry: Long = 0L,
        autoRenewing: Boolean = true,
    ) = EntitlementSnapshot(
        userId = userId,
        tier = tier,
        source = source,
        features = features,
        issuedAtEpochMillis = now.minusSeconds(600).toEpochMilli(),
        validUntilEpochMillis = validUntil.toEpochMilli(),
        storeExpiryTimeMillis = storeExpiry,
        autoRenewing = autoRenewing,
        inGracePeriod = inGracePeriod,
    )

    @Test
    fun `no cached entitlement means free tier`() {
        val resolved = EntitlementResolver.resolve(LocalEntitlementCache(userId), now)

        assertThat(resolved.tier).isEqualTo(SubscriptionTier.FREE)
        assertThat(resolved.features).isEmpty()
        assertThat(resolved.isPremium).isFalse()
    }

    @Test
    fun `a fresh snapshot grants exactly the features the server named`() {
        val cache = LocalEntitlementCache(
            userId = userId,
            snapshot = snapshot(features = setOf(PremiumFeature.AI_TUTOR, PremiumFeature.FLASHCARD_EXPORT)),
        )

        val resolved = EntitlementResolver.resolve(cache, now)

        assertThat(resolved.has(PremiumFeature.AI_TUTOR)).isTrue()
        assertThat(resolved.has(PremiumFeature.GPA_PREDICTOR)).isFalse()
        assertThat(resolved.needsRevalidation).isFalse()
    }

    @Test
    fun `a revoked purchase removes access immediately even with a fresh snapshot`() {
        val cache = LocalEntitlementCache(
            userId = userId,
            snapshot = snapshot(),
            revokedTokens = setOf("token-abc"),
        )

        val resolved = EntitlementResolver.resolve(cache, now)

        assertThat(resolved.isPremium).isFalse()
        assertThat(EntitlementResolver.decide(resolved, PremiumFeature.AI_TUTOR))
            .isInstanceOf(AccessDecision.Denied::class.java)
    }

    @Test
    fun `a pending purchase on a free account is not granted and is flagged for re-check`() {
        val cache = LocalEntitlementCache(
            userId = userId,
            snapshot = snapshot(tier = SubscriptionTier.FREE, features = emptySet(), source = EntitlementSource.NONE),
            pendingTokens = setOf("token-pending"),
        )

        val resolved = EntitlementResolver.resolve(cache, now)
        val decision = EntitlementResolver.decideWithPending(resolved, PremiumFeature.AI_TUTOR, cache.pendingTokens)

        assertThat(resolved.isPremium).isFalse()
        assertThat(resolved.needsRevalidation).isTrue()
        assertThat((decision as AccessDecision.Denied).reason).isEqualTo(DenialReason.PURCHASE_PENDING)
    }

    @Test
    fun `an expired snapshot is honoured offline inside the tolerance window`() {
        val cache = LocalEntitlementCache(
            userId = userId,
            snapshot = snapshot(validUntil = now.minusSeconds(3_600)),
        )

        val resolved = EntitlementResolver.resolve(cache, now)

        assertThat(resolved.isPremium).isTrue()
        assertThat(resolved.needsRevalidation).isTrue()
        assertThat(resolved.source).isEqualTo(EntitlementSource.ACTIVE_SUBSCRIPTION)
    }

    @Test
    fun `an expired snapshot beyond the tolerance window locks premium features`() {
        val beyond = now.minusSeconds(EntitlementDefaults.MAX_OFFLINE_AGE_HOURS * 3_600 + 60)
        val cache = LocalEntitlementCache(userId = userId, snapshot = snapshot(validUntil = beyond))

        val resolved = EntitlementResolver.resolve(cache, now)

        assertThat(resolved.isPremium).isFalse()
        assertThat(resolved.needsRevalidation).isTrue()
        assertThat(
            (EntitlementResolver.decideWithPending(resolved, PremiumFeature.AI_TUTOR, emptySet()) as AccessDecision.Denied).reason,
        ).isEqualTo(DenialReason.CACHE_EXPIRED)
    }

    @Test
    fun `grace period keeps a paying student working while the store retries payment`() {
        val cache = LocalEntitlementCache(
            userId = userId,
            snapshot = snapshot(
                source = EntitlementSource.GRACE_PERIOD,
                inGracePeriod = true,
                autoRenewing = false,
            ),
        )

        val resolved = EntitlementResolver.resolve(cache, now)

        assertThat(resolved.isPremium).isTrue()
        assertThat(resolved.inPaymentGracePeriod).isTrue()
        assertThat(resolved.autoRenewing).isFalse()
    }

    @Test
    fun `a lifetime purchase with no expiry stays entitled`() {
        val cache = LocalEntitlementCache(
            userId = userId,
            snapshot = snapshot(
                tier = SubscriptionTier.LIFETIME_UNLOCK,
                features = setOf(PremiumFeature.FLASHCARD_EXPORT),
                source = EntitlementSource.LIFETIME_PURCHASE,
                validUntil = now.plusSeconds(3_600),
                autoRenewing = false,
            ),
        )

        val resolved = EntitlementResolver.resolve(cache, now)

        assertThat(resolved.tier).isEqualTo(SubscriptionTier.LIFETIME_UNLOCK)
        assertThat(resolved.storeExpiry).isNull()
        assertThat(resolved.has(PremiumFeature.FLASHCARD_EXPORT)).isTrue()
    }

    @Test
    fun `an expired snapshot source of NONE is never honoured offline`() {
        val cache = LocalEntitlementCache(
            userId = userId,
            snapshot = snapshot(
                tier = SubscriptionTier.FREE,
                features = emptySet(),
                source = EntitlementSource.NONE,
                validUntil = now.minusSeconds(3_600),
            ),
        )

        val resolved = EntitlementResolver.resolve(cache, now)
        assertThat(resolved.isPremium).isFalse()
    }

    @Test
    fun `access decisions name the feature so the paywall can highlight it`() {
        val denied = EntitlementResolver.decide(
            ResolvedEntitlement.free(userId),
            PremiumFeature.GPA_PREDICTOR,
        ) as AccessDecision.Denied

        assertThat(denied.feature).isEqualTo(PremiumFeature.GPA_PREDICTOR)
        assertThat(denied.paywallHint).isEqualTo(PremiumFeature.GPA_PREDICTOR)
    }

    // ---- product catalog ---------------------------------------------------------------

    @Test
    fun `catalog lookup matches products with and without a base plan`() {
        val catalog = ProductCatalog.FallbackCatalog

        assertThat(catalog.offerFor("smartstudy_premium_monthly", "monthly-auto")?.tier)
            .isEqualTo(SubscriptionTier.PREMIUM_MONTHLY)
        // A base plan we do not know about still resolves to the product's offer.
        assertThat(catalog.offerFor("smartstudy_premium_monthly", "unknown-plan")?.tier)
            .isEqualTo(SubscriptionTier.PREMIUM_MONTHLY)
        assertThat(catalog.offerFor("does_not_exist", null)).isNull()
    }

    // ---- purchase event handling -------------------------------------------------------

    @Test
    fun `the same purchase delivered repeatedly is only verified once`() {
        val dedupe = PurchaseEventDeduplicator()
        val purchase = storePurchase("token-1")

        assertThat(PurchaseEntitlementRules.shouldVerify(purchase, dedupe)).isTrue()
        assertThat(PurchaseEntitlementRules.shouldVerify(purchase, dedupe)).isFalse()
    }

    @Test
    fun `a changed purchase state is verified again`() {
        val dedupe = PurchaseEventDeduplicator()
        val first = storePurchase("token-1")
        val afterRenewal = storePurchase("token-1", expiryTimeMillis = first.expiryTimeMillis + 86_400_000)

        assertThat(PurchaseEntitlementRules.shouldVerify(first, dedupe)).isTrue()
        assertThat(PurchaseEntitlementRules.shouldVerify(afterRenewal, dedupe)).isTrue()
    }

    @Test
    fun `pending purchases are never sent for verification as if they were complete`() {
        val dedupe = PurchaseEventDeduplicator()
        val pending = storePurchase("token-1").copy(state = StorePurchaseState.PENDING)

        assertThat(PurchaseEntitlementRules.shouldVerify(pending, dedupe)).isFalse()
    }

    @Test
    fun `the dedupe ledger is bounded and can be persisted across sessions`() {
        val dedupe = PurchaseEventDeduplicator(capacity = 3)
        (1..5).forEach { dedupe.isDuplicate(storePurchase("token-$it")) }

        assertThat(dedupe.snapshot()).hasSize(3)

        val restored = PurchaseEventDeduplicator(seed = dedupe.snapshot())
        assertThat(restored.isDuplicate(storePurchase("token-5"))).isTrue()
    }

    @Test
    fun `acknowledgement only happens after the server granted entitlement`() {
        val purchase = storePurchase("token-1")

        assertThat(
            PurchaseEntitlementRules.needsAcknowledgement(purchase, VerificationResult.Granted(snapshot())),
        ).isTrue()
        assertThat(
            PurchaseEntitlementRules.needsAcknowledgement(
                purchase,
                VerificationResult.Rejected(VerificationFailure.INVALID_PURCHASE, "unknown token"),
            ),
        ).isFalse()
        assertThat(
            PurchaseEntitlementRules.needsAcknowledgement(
                purchase.copy(acknowledged = true),
                VerificationResult.Granted(snapshot()),
            ),
        ).isFalse()
        assertThat(
            PurchaseEntitlementRules.purchaseToAcknowledge(purchase, VerificationResult.Pending(now)),
        ).isNull()
    }

    @Test
    fun `a purchase made on a different account does not grant access`() {
        val purchase = storePurchase("token-1").copy(obfuscatedAccountId = "other-account")

        assertThat(PurchaseEntitlementRules.matchesSignedInUser(purchase, "signed-in-account")).isFalse()
        assertThat(PurchaseEntitlementRules.matchesSignedInUser(purchase, "other-account")).isTrue()
        // Purchases made before we started passing an account id have no claim to check.
        assertThat(
            PurchaseEntitlementRules.matchesSignedInUser(storePurchase("token-2"), "signed-in-account"),
        ).isTrue()
    }

    @Test
    fun `revocation and verifier outages map to different error classes`() {
        assertThat(PurchaseEntitlementRules.toAppError(VerificationFailure.REVOKED, "refunded").isRetryable)
            .isFalse()
        assertThat(PurchaseEntitlementRules.toAppError(VerificationFailure.VERIFIER_UNAVAILABLE, "503").isRetryable)
            .isTrue()
    }

    private fun storePurchase(token: String, expiryTimeMillis: Long = 1_800_000_000_000L) = StorePurchase(
        purchaseToken = token,
        productId = "smartstudy_premium_monthly",
        basePlanId = "monthly-auto",
        state = StorePurchaseState.PURCHASED,
        acknowledged = false,
        autoRenewing = true,
        purchaseTimeMillis = now.toEpochMilli(),
        expiryTimeMillis = expiryTimeMillis,
    )
}
