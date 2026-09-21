package com.smartstudy.core.ads

import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.model.PremiumFeature

/**
 * ## Ad configuration and placement policy
 *
 * ### Why placement is a *policy object* and not just "put a banner here"
 * The product's promise is "we turn your material into study resources". Interrupting a student
 * mid-review to show them an ad is the fastest way to lose the retention the ads were meant to
 * monetise, and ads rendered on top of AI-generated content derived from a student's own uploaded
 * textbook pages is a stored-data/consent question you do not want to answer later.
 *
 * So the surfaces where ads may appear are enumerated here, the forbidden surfaces are named
 * explicitly (so a caller that asks for one gets a documented refusal instead of shipping it),
 * and [AdPlacementPolicy] is a **pure function** that the UI calls before constructing any ad.
 * That makes "no ads during a study session" a unit-tested rule rather than a code-review habit.
 *
 * ### Rewarded ads are the right format for this app
 * The free tier is scan-limited, so a student who has run out of scans has an obvious, voluntary
 * trade: watch a short ad for more scans. It is user-initiated (better UX than an interstitial),
 * it converts the hard paywall into a soft one, and it typically monetises better than banners.
 *
 * The reward is **never granted on the device**. See [RewardedAdController]: it completes the ad
 * with Google's server-side verification (SSV) options and then asks our backend to re-sync the
 * quota. A patched client cannot award itself scans, because the bonus is credited by a signed
 * server-to-server callback.
 */
enum class AdFormat { BANNER, REWARDED }

enum class AdPlacement(
    val format: AdFormat,
    val surface: String,
    /** True for surfaces that must never carry an ad. Kept as enum entries so they are nameable. */
    val forbidden: Boolean = false,
) {
    /** Below the due-count card, above the fold is left for study content. */
    DASHBOARD_FOOTER_BANNER(AdFormat.BANNER, "dashboard_footer"),

    /** Bottom of the subject list, after the student's own content. */
    SUBJECT_LIST_FOOTER_BANNER(AdFormat.BANNER, "subject_list_footer"),

    /** After a quiz is graded, on the results screen — never on a question. */
    QUIZ_RESULTS_BANNER(AdFormat.BANNER, "quiz_results"),

    /** After a review session ends and the summary is shown — never on a card. */
    REVIEW_SUMMARY_BANNER(AdFormat.BANNER, "review_summary"),

    /** Optional, user-initiated: watch an ad, get bonus scans for today. */
    REWARDED_BONUS_SCANS(AdFormat.REWARDED, "rewarded_bonus_scans"),

    // ---- explicitly forbidden surfaces (documented, and enforced by the policy) ----------
    /** While the student is grading flashcards: an ad here destroys the review loop. */
    REVIEW_CARD(AdFormat.BANNER, "review_card", forbidden = true),

    /** While a quiz question is on screen: distracting and reads as clickbait. */
    QUIZ_QUESTION(AdFormat.BANNER, "quiz_question", forbidden = true),

    /** While reading AI-generated notes: ads adjacent to generated text are confusing. */
    NOTES_READING(AdFormat.BANNER, "notes_reading", forbidden = true),

    /** During capture/OCR: the camera surface must stay clean. */
    SCAN_CAPTURE(AdFormat.BANNER, "scan_capture", forbidden = true),

    /** While a generation is in progress: the student is waiting on paid compute. */
    GENERATION_PROGRESS(AdFormat.BANNER, "generation_progress", forbidden = true),

    /** The paywall must sell Premium, not sell ads. */
    PAYWALL(AdFormat.BANNER, "paywall", forbidden = true),

    /** First-run onboarding: no ads before the student has seen the product work. */
    ONBOARDING(AdFormat.BANNER, "onboarding", forbidden = true),

    /** The AI tutor is a premium feature; never mix it with ads. */
    TUTOR(AdFormat.BANNER, "tutor", forbidden = true),
}

/** Whether consent for personalised ads has been resolved. */
enum class ConsentStatus {
    /** Not yet asked, or the student has not answered. */
    UNKNOWN,
    /** Consent form shown; the student agreed (or EEA consent obtained). */
    OBTAINED,
    /** Student declined personalised ads: only non-personalised ads may be requested. */
    DENIED,
    /** UMP SDK unavailable/error: treat as not-consented and do not request personalised ads. */
    FAILED,
}

data class AdsConfig(
    /** Master switch, server-controlled so ads can be killed remotely without an app release. */
    val adsEnabled: Boolean = true,
    /** True in debug builds or when no real ad unit ids are configured. */
    val useTestAds: Boolean = true,
    val bannerUnitId: String = AdUnitIds.TEST_BANNER,
    val rewardedUnitId: String = AdUnitIds.TEST_REWARDED,
    /**
     * Scans granted per completed rewarded ad.
     *
     * This is a **display/copy** value: the amount actually credited is decided by the server
     * (`ServerAdConfig.rewardedScansPerAd`) at SSV time. Keep the two in step, and let
     * `RemoteConfig` overwrite this at runtime so the app never promises a number the server will
     * not honour.
     */
    val rewardedScansPerAd: Int = 2,
    /** Per-day cap so the free tier is still a tier. Enforced server-side; mirrored for copy. */
    val maxRewardedAdsPerDay: Int = 3,
    /** At most one banner per screen; enforced structurally, recorded here for clarity. */
    val maxBannersPerScreen: Int = 1,
    /** AdMob content rating ceiling: keep ads appropriate for a study context. */
    val maxAdContentRating: String = "G",
    /**
     * Set true only if the app is directed at children. Changes which ad requests are legal
     * (COPPA / Play Families policy). **Verify** the current Families requirements and the age
     * range in your store listing before choosing.
     */
    val childDirected: Boolean = false,
)

/**
 * Client-side mirror of how many rewarded ads were shown today.
 *
 * Used only for **UX**: deciding whether to offer the placement at all, and which copy to show. The
 * authority is the server (`maxRewardedAdsPerDay` enforced at credit time), because a client counter
 * is trivially reset. Anything that changes what the student *receives* is server-decided.
 *
 * The production implementation persists to DataStore and resets on study-day rollover.
 */
interface RewardedAdLedger {
    suspend fun shownToday(studyDayKey: String): Int
    suspend fun recordShown(studyDayKey: String)
}

class InMemoryRewardedAdLedger : RewardedAdLedger {
    private val counts = mutableMapOf<String, Int>()
    override suspend fun shownToday(studyDayKey: String): Int = counts[studyDayKey] ?: 0
    override suspend fun recordShown(studyDayKey: String) {
        counts[studyDayKey] = (counts[studyDayKey] ?: 0) + 1
    }
}

/** Google's official test ids. Using them during development is required, not optional. */
object AdUnitIds {
    const val TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
    const val TEST_BANNER = "ca-app-pub-3940256099942544/6300978111"
    const val TEST_REWARDED = "ca-app-pub-3940256099942544/5224354917"
}

sealed interface AdDecision {
    /** [unitId] is the id to request; [nonPersonalisedOnly] must be honoured in the AdRequest. */
    data class Show(val unitId: String, val nonPersonalisedOnly: Boolean) : AdDecision

    data class Skip(val reason: SkipReason) : AdDecision
}

enum class SkipReason {
    /** Server kill switch. */
    ADS_DISABLED,
    /** Premium (or the remove-ads purchase): never show ads to a paying student. */
    PREMIUM_NO_ADS,
    /** Placement is on the forbidden list. */
    FORBIDDEN_SURFACE,
    /** Consent not resolved: do not request ads until the student has answered/was not required. */
    CONSENT_UNRESOLVED,
    /** Daily rewarded cap reached. */
    DAILY_CAP_REACHED,
    /** Fewer scans would be granted than the minimum worth an ad. */
    NOTHING_TO_REWARD,
}

/**
 * Pure placement decision. Called before any ad object is created.
 *
 * Order of checks mirrors the reasons a reviewer would ask about: kill switch, paying user,
 * forbidden surface, consent, then per-format caps.
 */
object AdPlacementPolicy {

    fun decide(
        placement: AdPlacement,
        config: AdsConfig,
        entitlement: ResolvedEntitlement,
        consent: ConsentStatus,
        rewardedAdsShownToday: Int = 0,
        /** Remaining scans today, used only for the rewarded placement. */
        scansRemaining: Int = 0,
    ): AdDecision {
        if (!config.adsEnabled) return AdDecision.Skip(SkipReason.ADS_DISABLED)

        if (entitlement.has(PremiumFeature.REMOVE_ADS)) return AdDecision.Skip(SkipReason.PREMIUM_NO_ADS)

        if (placement.forbidden) return AdDecision.Skip(SkipReason.FORBIDDEN_SURFACE)

        // A banner cannot be requested before the consent question has been answered; in the
        // EEA/UK that is a legal requirement, elsewhere it is still the polite default.
        if (consent == ConsentStatus.UNKNOWN) return AdDecision.Skip(SkipReason.CONSENT_UNRESOLVED)

        val nonPersonalisedOnly = consent != ConsentStatus.OBTAINED

        return when (placement.format) {
            AdFormat.BANNER ->
                AdDecision.Show(config.unitIdFor(placement), nonPersonalisedOnly)

            AdFormat.REWARDED -> when {
                placement != AdPlacement.REWARDED_BONUS_SCANS ->
                    AdDecision.Skip(SkipReason.FORBIDDEN_SURFACE)

                rewardedAdsShownToday >= config.maxRewardedAdsPerDay ->
                    AdDecision.Skip(SkipReason.DAILY_CAP_REACHED)

                // Offering an ad when the student does not need one is just noise.
                scansRemaining >= config.rewardedScansPerAd ->
                    AdDecision.Skip(SkipReason.NOTHING_TO_REWARD)

                else -> AdDecision.Show(config.rewardedUnitId, nonPersonalisedOnly)
            }
        }
    }

    private fun AdsConfig.unitIdFor(placement: AdPlacement): String =
        if (placement.format == AdFormat.REWARDED) rewardedUnitId else bannerUnitId

    /** Human-readable, non-sensitive label for telemetry (never includes the ad's content). */
    fun telemetryLabel(placement: AdPlacement, decision: AdDecision): String =
        when (decision) {
            is AdDecision.Show -> "shown:${placement.surface}:${placement.format.name.lowercase()}"
            is AdDecision.Skip -> "skipped:${placement.surface}:${decision.reason.name.lowercase()}"
        }
}
