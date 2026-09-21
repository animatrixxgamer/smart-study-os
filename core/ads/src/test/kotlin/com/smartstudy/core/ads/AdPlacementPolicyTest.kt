package com.smartstudy.core.ads

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.model.EntitlementSource
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.SubscriptionTier
import com.smartstudy.core.model.UserId
import org.junit.Test

/**
 * "No ads during a study session" and "never advertise to a paying student" are product promises,
 * not preferences. Turning them into unit tests means a future screen cannot quietly break them by
 * asking for the wrong placement.
 */
class AdPlacementPolicyTest {

    private val userId = UserId("user-1")
    private val config = AdsConfig(useTestAds = true)

    private fun free() = ResolvedEntitlement.free(userId)

    private fun premium(features: Set<PremiumFeature> = PremiumFeature.entries.toSet()) =
        ResolvedEntitlement(
            userId = userId,
            tier = SubscriptionTier.PREMIUM_MONTHLY,
            features = features,
            source = EntitlementSource.ACTIVE_SUBSCRIPTION,
            validUntil = null,
        )

    private fun decide(
        placement: AdPlacement,
        entitlement: ResolvedEntitlement = free(),
        consent: ConsentStatus = ConsentStatus.OBTAINED,
        rewardedToday: Int = 0,
        scansRemaining: Int = 0,
        config: AdsConfig = this.config,
    ) = AdPlacementPolicy.decide(placement, config, entitlement, consent, rewardedToday, scansRemaining)

    // ---- allowed surfaces ---------------------------------------------------------------

    @Test
    fun `an allowed banner is shown to a consenting free student`() {
        val decision = decide(AdPlacement.DASHBOARD_FOOTER_BANNER) as AdDecision.Show

        assertThat(decision.unitId).isEqualTo(config.bannerUnitId)
        assertThat(decision.nonPersonalisedOnly).isFalse()
    }

    @Test
    fun `declined consent still allows non-personalised ads`() {
        val decision = decide(
            AdPlacement.DASHBOARD_FOOTER_BANNER,
            consent = ConsentStatus.DENIED,
        ) as AdDecision.Show

        assertThat(decision.nonPersonalisedOnly).isTrue()
    }

    // ---- suppression --------------------------------------------------------------------

    @Test
    fun `paying students never see an ad on any surface`() {
        AdPlacement.entries.forEach { placement ->
            val decision = decide(placement, entitlement = premium())
            assertThat(decision).isInstanceOf(AdDecision.Skip::class.java)
            assertThat((decision as AdDecision.Skip).reason).isEqualTo(SkipReason.PREMIUM_NO_ADS)
        }
    }

    @Test
    fun `the remove-ads entitlement alone is enough to suppress ads`() {
        val adFreeOnly = premium(features = setOf(PremiumFeature.REMOVE_ADS))

        assertThat(decide(AdPlacement.QUIZ_RESULTS_BANNER, entitlement = adFreeOnly))
            .isInstanceOf(AdDecision.Skip::class.java)
    }

    @Test
    fun `study surfaces are refused by name`() {
        val forbidden = listOf(
            AdPlacement.REVIEW_CARD,
            AdPlacement.QUIZ_QUESTION,
            AdPlacement.NOTES_READING,
            AdPlacement.SCAN_CAPTURE,
            AdPlacement.GENERATION_PROGRESS,
            AdPlacement.PAYWALL,
            AdPlacement.ONBOARDING,
            AdPlacement.TUTOR,
        )

        forbidden.forEach { placement ->
            val decision = decide(placement) as AdDecision.Skip
            assertThat(decision.reason).isEqualTo(SkipReason.FORBIDDEN_SURFACE)
        }
    }

    @Test
    fun `no ad is requested before the consent question is answered`() {
        val decision = decide(
            AdPlacement.DASHBOARD_FOOTER_BANNER,
            consent = ConsentStatus.UNKNOWN,
        ) as AdDecision.Skip

        assertThat(decision.reason).isEqualTo(SkipReason.CONSENT_UNRESOLVED)
    }

    @Test
    fun `a consent failure is treated as not consented`() {
        val decision = decide(
            AdPlacement.DASHBOARD_FOOTER_BANNER,
            consent = ConsentStatus.FAILED,
        ) as AdDecision.Show

        assertThat(decision.nonPersonalisedOnly).isTrue()
    }

    @Test
    fun `the server kill switch disables every placement`() {
        val disabled = config.copy(adsEnabled = false)

        assertThat(decide(AdPlacement.DASHBOARD_FOOTER_BANNER, config = disabled))
            .isEqualTo(AdDecision.Skip(SkipReason.ADS_DISABLED))
        assertThat(decide(AdPlacement.REWARDED_BONUS_SCANS, config = disabled))
            .isEqualTo(AdDecision.Skip(SkipReason.ADS_DISABLED))
    }

    // ---- rewarded -----------------------------------------------------------------------

    @Test
    fun `rewarded ads are offered when the student is out of scans`() {
        val decision = decide(
            AdPlacement.REWARDED_BONUS_SCANS,
            scansRemaining = 0,
        ) as AdDecision.Show

        assertThat(decision.unitId).isEqualTo(config.rewardedUnitId)
    }

    @Test
    fun `rewarded ads stop once the daily cap is reached`() {
        val decision = decide(
            AdPlacement.REWARDED_BONUS_SCANS,
            rewardedToday = config.maxRewardedAdsPerDay,
        ) as AdDecision.Skip

        assertThat(decision.reason).isEqualTo(SkipReason.DAILY_CAP_REACHED)
    }

    @Test
    fun `a student with plenty of scans is not offered an ad`() {
        val decision = decide(
            AdPlacement.REWARDED_BONUS_SCANS,
            scansRemaining = 8,
        ) as AdDecision.Skip

        assertThat(decision.reason).isEqualTo(SkipReason.NOTHING_TO_REWARD)
    }

    // ---- telemetry ----------------------------------------------------------------------

    @Test
    fun `telemetry labels carry placement and reason but nothing personal`() {
        val label = AdPlacementPolicy.telemetryLabel(
            AdPlacement.DASHBOARD_FOOTER_BANNER,
            AdDecision.Skip(SkipReason.PREMIUM_NO_ADS),
        )

        assertThat(label).isEqualTo("skipped:dashboard_footer:premium_no_ads")
    }
}
