package com.smartstudy.core.ads

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.common.AppError
import com.smartstudy.core.entitlement.RewardConfirmationState
import org.junit.Test

/**
 * "No ad content, no identifiers" is a privacy promise, so it gets a test rather than a convention.
 *
 * Two kinds of assertion here:
 *  1. **Behavioural** — the events we emit contain only placement/reason/bucket values.
 *  2. **Canary** — the property vocabulary and the value shapes are pinned. If someone adds a
 *     property to carry an id, or starts passing raw latency or free text, these fail and force the
 *     change to be reviewed deliberately.
 */
class AdAnalyticsTest {

    private val allowedValuePattern = Regex("^[a-z0-9_./:-]{1,40}$")

    private fun assertValuesAreBuckets(event: AdAnalyticsEvent) {
        event.properties.forEach { (key, value) ->
            assertThat(value).matches(allowedValuePattern.toPattern())
            assertThat(value).doesNotContain("@") // no emails
            assertThat(value).doesNotContain(" ")  // no free text / sentences
        }
    }

    @Test
    fun `impressions carry placement and format only`() {
        val event = AdAnalytics.impression(AdPlacement.QUIZ_RESULTS_BANNER)

        assertThat(event.name).isEqualTo(AdEvent.IMPRESSION)
        assertThat(event.properties).containsExactly(
            AdEventProperty.PLACEMENT, "quiz_results",
            AdEventProperty.FORMAT, "banner",
        )
        assertValuesAreBuckets(event)
    }

    @Test
    fun `load failures report a bucketed code, never the SDK message`() {
        val event = AdAnalytics.loadFailed(AdPlacement.DASHBOARD_FOOTER_BANNER, errorCode = 3)

        assertThat(event.properties[AdEventProperty.ERROR_CODE]).isEqualTo("no_fill")
        assertValuesAreBuckets(event)
    }

    @Test
    fun `skips record the policy reason`() {
        val event = AdAnalytics.placementSkipped(
            AdPlacement.REVIEW_CARD,
            SkipReason.FORBIDDEN_SURFACE,
        )

        assertThat(event.properties[AdEventProperty.REASON]).isEqualTo("forbidden_surface")
        assertValuesAreBuckets(event)
    }

    @Test
    fun `a granted reward reports the delta and a latency bucket`() {
        val state = RewardConfirmationState.Granted(
            addedScans = 2,
            snapshot = com.smartstudy.core.entitlement.QuotaSnapshot(
                studyDay = com.smartstudy.core.common.StudyDay.of(
                    java.time.Instant.parse("2026-09-13T09:00:00Z"),
                    java.time.ZoneId.of("UTC"),
                ),
                limit = 12,
                consumed = 10,
                bonusScans = 2,
                rewardedAdsToday = 1,
                maxRewardedAdsPerDay = 3,
                resetsAt = java.time.Instant.parse("2026-09-14T00:00:00Z"),
            ),
        )

        val event = AdAnalytics.fromConfirmation(state, latencyBucket = "lt_2s")!!

        assertThat(event.name).isEqualTo(AdEvent.REWARD_CREDITED)
        assertThat(event.properties[AdEventProperty.LATENCY_BUCKET]).isEqualTo("lt_2s")
        assertValuesAreBuckets(event)
    }

    @Test
    fun `pending and unreachable are distinguished`() {
        assertThat(AdAnalytics.fromConfirmation(RewardConfirmationState.StillPending(null))!!.name)
            .isEqualTo(AdEvent.REWARD_PENDING)

        val unreachable = AdAnalytics.fromConfirmation(
            RewardConfirmationState.Unreachable(AppError.Network("offline")),
        )!!
        assertThat(unreachable.name).isEqualTo(AdEvent.REWARD_UNREACHABLE)
        assertThat(unreachable.properties[AdEventProperty.REASON]).isEqualTo("network_unavailable")
        assertValuesAreBuckets(unreachable)
    }

    @Test
    fun `no event is emitted while an ad is merely in flight`() {
        assertThat(AdAnalytics.fromConfirmation(RewardConfirmationState.Waiting)).isNull()
        assertThat(AdAnalytics.fromConfirmation(RewardConfirmationState.Idle)).isNull()
    }

    @Test
    fun `canary - the property vocabulary is exactly these seven keys`() {
        // Adding a key is a privacy review checkpoint: it is how an id or a content field would get
        // in. Update this list only with that in mind.
        assertThat(AdEventProperty.entries.map { it.name }).containsExactly(
            "PLACEMENT",
            "FORMAT",
            "REASON",
            "ERROR_CODE",
            "LATENCY_BUCKET",
            "CONSENT",
            "VALUE",
        ).inOrder()
    }

    @Test
    fun `canary - latency is always a bucket, never a raw duration`() {
        val buckets = listOf("lt_100ms", "lt_500ms", "lt_2s", "gte_2s", "unknown")

        buckets.forEach { bucket ->
            val event = AdAnalytics.fromConfirmation(
                RewardConfirmationState.Granted(
                    addedScans = 2,
                    snapshot = com.smartstudy.core.entitlement.QuotaSnapshot(
                        studyDay = com.smartstudy.core.common.StudyDay.of(
                            java.time.Instant.parse("2026-09-13T09:00:00Z"),
                            java.time.ZoneId.of("UTC"),
                        ),
                        limit = 12,
                        consumed = 10,
                        bonusScans = 2,
                        rewardedAdsToday = 1,
                        maxRewardedAdsPerDay = 3,
                        resetsAt = java.time.Instant.parse("2026-09-14T00:00:00Z"),
                    ),
                ),
                latencyBucket = bucket,
            )!!
            assertThat(event.properties[AdEventProperty.LATENCY_BUCKET]).isEqualTo(bucket)
            assertThat(event.properties[AdEventProperty.LATENCY_BUCKET]!!.toIntOrNull()).isNull()
        }
    }

    @Test
    fun `the debug sink is bounded`() {
        val sink = DebugAdAnalyticsSink(maxEvents = 3)
        repeat(10) { sink.track(AdAnalytics.rewardCapped(adsToday = it, cap = 3)) }

        assertThat(sink.recent()).hasSize(3)
        assertThat(sink.counts()[AdEvent.REWARD_CAPPED]).isEqualTo(3)
    }
}
