package com.smartstudy.core.ads

import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * The single place where the Mobile Ads SDK is initialised.
 *
 * ## Why this is not done in `Application.onCreate`
 *  - The SDK init does disk/network work; doing it on the launch path costs cold-start time for
 *    every user, including premium users who will never see an ad.
 *  - Consent must be resolved **before** initialisation in regions where it is required. Doing it
 *    in `onCreate` makes that ordering impossible to guarantee.
 *  - Ads are not needed for the app to be useful: the dashboard, review, notes and offline study
 *    all work without them, so init is deferred until the first screen that can actually host an
 *    ad, or until consent is settled.
 *
 * Call [ensureInitialized] from the first ad-hosting screen (`LaunchedEffect`) — it is idempotent
 * and safe to call repeatedly.
 *
 * ## A crash everyone hits once
 * A missing `com.google.android.gms.ads.APPLICATION_ID` `<meta-data>` entry (or a Play Console app
 * id used in a debug build) makes `MobileAds.initialize` crash with "Missing application ID".
 * The id is injected via the `admobAppId` manifest placeholder, so keep `secrets.properties` and
 * the manifest in sync.
 */
class MobileAdsInitializer(
    private val context: Context,
    private val consentManager: ConsentManager,
    private val config: AdsConfig,
) {

    private val _state = MutableStateFlow(AdsSdkState.IDLE)
    val state: StateFlow<AdsSdkState> = _state.asStateFlow()

    /** Resolves consent, then initialises the SDK, then loads nothing yet. Idempotent. */
    suspend fun ensureInitialized(activity: Activity): AdsSdkState {
        if (_state.value == AdsSdkState.READY) return _state.value
        if (!config.adsEnabled) {
            _state.value = AdsSdkState.DISABLED
            return _state.value
        }

        _state.value = AdsSdkState.RESOLVING_CONSENT
        when (val result = consentManager.requestConsentIfRequired(activity)) {
            is ConsentResult.Resolved -> Unit // carry on
            ConsentResult.Dismissed -> {
                // No answer yet: keep ads off this launch. Do not nag; the form is shown again
                // on the next launch by the SDK.
                _state.value = AdsSdkState.CONSENT_PENDING
                return _state.value
            }

            is ConsentResult.Failed -> {
                Log.w(TAG, "Consent resolution failed: ${result.reason}")
                _state.value = AdsSdkState.CONSENT_PENDING
                return _state.value
            }
        }

        _state.value = AdsSdkState.INITIALIZING
        configureRequestDefaults()
        val initialized = suspendCancellableCoroutine { continuation ->
            MobileAds.initialize(context) { continuation.resume(true) }
        }
        _state.value = if (initialized) AdsSdkState.READY else AdsSdkState.FAILED
        return _state.value
    }

    /**
     * Content rating and (optionally) child-directed treatment.
     *
     * [AdsConfig.childDirected] changes which ad requests are permitted. Only set it true if the
     * app is genuinely directed at children — misdeclaring it is a policy violation in both
     * directions. **Verify** current Families/COPPA requirements against your store listing.
     */
    private fun configureRequestDefaults() {
        val builder = RequestConfiguration.Builder()
            .setMaxAdContentRating(
                when (config.maxAdContentRating.uppercase()) {
                    "G" -> RequestConfiguration.MAX_AD_CONTENT_RATING_G
                    "PG" -> RequestConfiguration.MAX_AD_CONTENT_RATING_PG
                    "T" -> RequestConfiguration.MAX_AD_CONTENT_RATING_T
                    else -> RequestConfiguration.MAX_AD_CONTENT_RATING_MA
                },
            )

        if (config.childDirected) {
            builder.setTagForChildDirectedTreatment(RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_TRUE)
            builder.setTagForUnderAgeOfConsent(RequestConfiguration.TAG_FOR_UNDER_AGE_OF_CONSENT_TRUE)
        }

        MobileAds.setRequestConfiguration(builder.build())
    }

    private companion object {
        const val TAG = "MobileAdsInitializer"
    }
}

enum class AdsSdkState {
    IDLE,
    RESOLVING_CONSENT,
    /** Consent form shown but unanswered: ads stay off until the next launch. */
    CONSENT_PENDING,
    INITIALIZING,
    READY,
    DISABLED,
    FAILED,
}
