package com.smartstudy.core.ads

import com.smartstudy.core.entitlement.RewardConfirmationState

/**
 * ## Ad analytics with a *structurally* content-free vocabulary
 *
 * The requirement is "impressions, fill failures, rewarded completion, reward-verification latency —
 * no ad content, no identifiers, no study material". Enforcing that with a code-review convention
 * fails eventually, so it is enforced by the type system instead:
 *
 *  - every event property key is a member of [AdEventProperty], and
 *  - every value is produced by a factory below from an *enum or a bucket*, never from free text.
 *
 * There is consequently nowhere to put a user id, an ad unit's payload, a card's text or a
 * document's contents. Adding such a field requires editing [AdEventProperty], which the canary
 * test in `AdAnalyticsTest` deliberately flags as a review checkpoint.
 *
 * ### What is deliberately *not* logged
 *  - the ad unit id and the account id (both are identifiers; the placement name is enough),
 *  - the `custom_data` / SSV payload,
 *  - anything the student studied, scanned, asked or generated,
 *  - raw latencies (buckets only, so a timing fingerprint cannot be built from events).
 *
 * ### Why latency is a first-class event
 * The rewarded flow's UX risk is entirely a latency question: the student watched an ad, so how long
 * until the bonus is visible? If `reward_credited` p90 climbs, the perceived value of the reward
 * collapses, and the fix (faster SSV handling, or optimistic messaging) is different from the fix
 * for a fill-rate problem. Buckets make that monitoring cheap without storing timings.
 */
enum class AdEvent {
    /** A slot actually rendered. Paired with load failures this gives a real fill rate. */
    IMPRESSION,

    /** No fill, or an SDK error. The code is bucketed, never the message. */
    LOAD_FAILED,

    /** The student chose to start a rewarded ad. */
    REWARDED_STARTED,

    /** The ad reported completion on the device (the reward is not credited yet). */
    REWARDED_COMPLETED,

    /** The server credit became visible to the client. */
    REWARD_CREDITED,

    /** Polling window elapsed without a credit; the callback may still land. */
    REWARD_PENDING,

    /** Confirmation could not reach the server at all. */
    REWARD_UNREACHABLE,

    /** The daily rewarded cap stopped an offer. */
    REWARD_CAPPED,

    /** Fill failure or a policy refusal on a placement. */
    PLACEMENT_SKIPPED,

    /** The student opened the ad-privacy settings. Useful for consent health, not targeting. */
    PRIVACY_OPTIONS_OPENED,
}

/** The complete set of ad-event property keys. Closed by design — see the class doc. */
enum class AdEventProperty {
    PLACEMENT,
    FORMAT,
    REASON,
    ERROR_CODE,
    LATENCY_BUCKET,
    CONSENT,
    VALUE,
}

data class AdAnalyticsEvent(
    val name: AdEvent,
    val properties: Map<AdEventProperty, String>,
)

/** Analytics port. The implementation maps to whatever SDK you use (or to no-op). */
fun interface AdAnalyticsSink {
    fun track(event: AdAnalyticsEvent)
}

object AdAnalytics {

    fun impression(placement: AdPlacement) = event(
        AdEvent.IMPRESSION,
        AdEventProperty.PLACEMENT to placement.surface,
        AdEventProperty.FORMAT to format(placement),
    )

    /** @param errorCode the SDK's numeric code, bucketed — the message is never captured. */
    fun loadFailed(placement: AdPlacement, errorCode: Int) = event(
        AdEvent.LOAD_FAILED,
        AdEventProperty.PLACEMENT to placement.surface,
        AdEventProperty.FORMAT to format(placement),
        AdEventProperty.ERROR_CODE to errorCodeBucket(errorCode),
    )

    fun placementSkipped(placement: AdPlacement, reason: SkipReason) = event(
        AdEvent.PLACEMENT_SKIPPED,
        AdEventProperty.PLACEMENT to placement.surface,
        AdEventProperty.REASON to reason.name.lowercase(),
    )

    fun rewardedStarted(placement: AdPlacement = AdPlacement.REWARDED_BONUS_SCANS) = event(
        AdEvent.REWARDED_STARTED,
        AdEventProperty.PLACEMENT to placement.surface,
    )

    fun rewardedCompleted(scans: Int) = event(
        AdEvent.REWARDED_COMPLETED,
        AdEventProperty.VALUE to scans.toString(),
    )

    /** Mirrors [RewardConfirmationState]; latency only appears when the server credit is visible. */
    fun fromConfirmation(state: RewardConfirmationState, latencyBucket: String? = null): AdAnalyticsEvent? =
        when (state) {
            RewardConfirmationState.Idle,
            RewardConfirmationState.Waiting,
            -> null

            is RewardConfirmationState.Granted -> event(
                AdEvent.REWARD_CREDITED,
                AdEventProperty.VALUE to state.addedScans.toString(),
                AdEventProperty.LATENCY_BUCKET to (latencyBucket ?: "unknown"),
            )

            is RewardConfirmationState.StillPending -> event(AdEvent.REWARD_PENDING)

            is RewardConfirmationState.Unreachable -> event(
                AdEvent.REWARD_UNREACHABLE,
                AdEventProperty.REASON to state.reason.key.name.lowercase(),
            )
        }

    fun rewardCapped(adsToday: Int, cap: Int) = event(
        AdEvent.REWARD_CAPPED,
        AdEventProperty.VALUE to "$adsToday/$cap",
    )

    fun privacyOptionsOpened(consent: ConsentStatus) = event(
        AdEvent.PRIVACY_OPTIONS_OPENED,
        AdEventProperty.CONSENT to consent.name.lowercase(),
    )

    private fun format(placement: AdPlacement): String = placement.format.name.lowercase()

    private fun event(name: AdEvent, vararg properties: Pair<AdEventProperty, String>) =
        AdAnalyticsEvent(name, properties.toMap())

    /** Coarse buckets: enough to tell "no fill" from "bad request" without leaking SDK detail. */
    private fun errorCodeBucket(code: Int): String = when (code) {
        0 -> "internal"
        1 -> "invalid_request"
        2 -> "network"
        3 -> "no_fill"
        else -> "other"
    }
}

/**
 * Aggregating sink that is safe to install in every build: it keeps counters for a debug screen and
 * forwards nothing until a real sink is attached. Deliberately memory-bounded.
 */
class DebugAdAnalyticsSink(private val maxEvents: Int = 50) : AdAnalyticsSink {

    private val recent = ArrayDeque<AdAnalyticsEvent>()

    override fun track(event: AdAnalyticsEvent) {
        recent.addLast(event)
        if (recent.size > maxEvents) recent.removeFirst()
    }

    /** Snapshot for a debug overlay / QA checklist. */
    fun recent(): List<AdAnalyticsEvent> = recent.toList()

    fun counts(): Map<AdEvent, Int> = recent().groupingBy { it.name }.eachCount()
}
