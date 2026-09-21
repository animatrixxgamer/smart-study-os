package com.smartstudy.app.ui.ads

import android.app.Activity
import com.smartstudy.core.ads.AdAnalytics
import com.smartstudy.core.ads.AdAnalyticsSink
import com.smartstudy.core.ads.AdDecision
import com.smartstudy.core.ads.AdPlacement
import com.smartstudy.core.ads.AdPlacementPolicy
import com.smartstudy.core.ads.AdsConfig
import com.smartstudy.core.ads.AdsSdkState
import com.smartstudy.core.ads.ConsentManager
import com.smartstudy.core.ads.ConsentResult
import com.smartstudy.core.ads.ConsentStatus
import com.smartstudy.core.ads.MobileAdsInitializer
import com.smartstudy.core.ads.RewardedAdLedger
import com.smartstudy.core.entitlement.EntitlementRepository
import com.smartstudy.core.entitlement.EntitlementResolver
import com.smartstudy.core.entitlement.ResolvedEntitlement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one place the Compose layer asks "may I show this ad?".
 *
 * ### Safe defaults, deliberately
 * The state starts at **free entitlement + `ConsentStatus.UNKNOWN`**, which means
 * [AdPlacementPolicy] refuses every placement until a real entitlement and a real consent decision
 * arrive. A screen that forgets to call [refresh] therefore shows *no ads* — the failure mode is
 * lost revenue, never an ad shown to a paying student or an ad requested without consent.
 *
 * ### Why not a ViewModel
 * Entitlement, consent and the ads config are process-wide, not screen-scoped. Putting them in a
 * singleton keeps one source of truth and stops a per-screen copy drifting (e.g. an ad rendering
 * after the student subscribed on another screen).
 */
@Singleton
class AdsEnvironment @Inject constructor(
    private val consentManager: ConsentManager,
    private val entitlementRepository: EntitlementRepository,
    private val mobileAdsInitializer: MobileAdsInitializer,
    private val rewardedLedger: RewardedAdLedger,
    private val analytics: AdAnalyticsSink,
    val config: AdsConfig,
) {

    data class State(
        val entitlement: ResolvedEntitlement,
        val consent: ConsentStatus = ConsentStatus.UNKNOWN,
        val sdkState: AdsSdkState = AdsSdkState.IDLE,
        val rewardedAdsToday: Int = 0,
    )

    private val _state = MutableStateFlow(
        State(entitlement = ResolvedEntitlement.free(com.smartstudy.core.model.UserId("unknown"))),
    )
    val state: StateFlow<State> = _state.asStateFlow()

    /** Loads consent + entitlement into state. Cheap and idempotent; call from a screen's effect. */
    suspend fun refresh() {
        val cache = runCatching { entitlementRepository.localCache() }.getOrNull()
        val entitlement = cache?.let {
            EntitlementResolver.resolve(it, Instant.now())
        } ?: _state.value.entitlement

        val consent = runCatching { consentManager.status() }.getOrDefault(ConsentStatus.FAILED)

        _state.value = _state.value.copy(entitlement = entitlement, consent = consent)
    }

    /**
     * Resolves consent (showing the UMP form when required) and only then initialises the ads SDK.
     *
     * Called from the first ad-hosting screen rather than `Application.onCreate`: consent must be
     * settled first, and premium/offline users should not pay cold-start cost for an SDK they will
     * never use.
     */
    suspend fun initialize(activity: Activity) {
        val sdkState = mobileAdsInitializer.ensureInitialized(activity)
        _state.value = _state.value.copy(sdkState = sdkState, consent = consentManager.status())
    }

    suspend fun refreshConsent(activity: Activity) {
        when (val result = consentManager.showPrivacyOptionsForm(activity)) {
            is ConsentResult.Resolved -> {
                _state.value = _state.value.copy(consent = result.status)
                analytics.track(AdAnalytics.privacyOptionsOpened(result.status))
            }

            else -> Unit // dismissed or failed: state unchanged, ads stay as they were
        }
    }

    /** True when the student must be shown an entry point to their ad-privacy choices. */
    fun isPrivacyOptionsRequired(): Boolean =
        runCatching { consentManager.isPrivacyOptionsRequired() }.getOrDefault(false)

    /**
     * The decision for a placement, plus the telemetry for it.
     *
     * Emitting `placement_skipped` here (rather than at the call site) means a forgotten reason is
     * impossible: every refusal is observable, which is how you notice that a premium gate or a
     * consent rule is suppressing ads more than you intended.
     */
    suspend fun decide(placement: AdPlacement, scansRemaining: Int = 0, studyDayKey: String): AdDecision {
        val current = _state.value
        val adsToday = runCatching { rewardedLedger.shownToday(studyDayKey) }.getOrDefault(0)

        val decision = AdPlacementPolicy.decide(
            placement = placement,
            config = config,
            entitlement = current.entitlement,
            consent = current.consent,
            rewardedAdsShownToday = adsToday,
            scansRemaining = scansRemaining,
        )

        when (decision) {
            is AdDecision.Show -> Unit
            is AdDecision.Skip -> analytics.track(AdAnalytics.placementSkipped(placement, decision.reason))
        }

        _state.value = current.copy(rewardedAdsToday = adsToday)
        return decision
    }

    suspend fun recordRewardedShown(studyDayKey: String) {
        runCatching { rewardedLedger.recordShown(studyDayKey) }
        _state.value = _state.value.copy(rewardedAdsToday = _state.value.rewardedAdsToday + 1)
    }

    fun track(event: com.smartstudy.core.ads.AdAnalyticsEvent) = analytics.track(event)
}
