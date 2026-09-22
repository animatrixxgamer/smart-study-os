package com.smartstudy.core.ads

import android.app.Activity
import android.content.Context
import com.google.android.ump.ConsentDebugSettings
import com.google.android.ump.ConsentForm
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.FormError
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * GDPR / DMA / US-state privacy consent, via Google's User Messaging Platform (UMP) SDK.
 *
 * ## The ordering rule that people get wrong
 * You must **not** initialise the Mobile Ads SDK or request any ad before the consent decision is
 * known in a region where consent is required. The correct order is:
 *
 * ```
 * updateConsentInformation()  ->  showConsentFormIfRequired()  ->  MobileAds.initialize()
 * ```
 * [MobileAdsInitializer] enforces exactly that order, and
 * [AdPlacementPolicy] refuses to return a placable decision while consent is `UNKNOWN`, so the
 * ordering cannot be accidentally inverted by a future screen.
 *
 * ## Testing
 * `ConsentDebugSettings` lets you simulate EEA behaviour from anywhere. It is wired to the debug
 * build only — shipping debug consent settings would suppress real consent forms for real users.
 * **Verify** the current UMP integration steps and any region-specific requirements (EEA, UK,
 * Switzerland, and the growing set of US state laws) against Google's official docs.
 */
interface ConsentManager {

    suspend fun status(): ConsentStatus

    /** Fetches the form (if any is required for this user's region) and shows it if needed. */
    suspend fun requestConsentIfRequired(activity: Activity): ConsentResult

    /** Entry point for a "Privacy options" item in Settings — required when consent is available. */
    suspend fun showPrivacyOptionsForm(activity: Activity): ConsentResult

    /** True when the SDK reports that a privacy options entry point must be shown to the user. */
    fun isPrivacyOptionsRequired(): Boolean
}

sealed interface ConsentResult {
    data class Resolved(val status: ConsentStatus) : ConsentResult
    /** The form was dismissed without an answer: keep ads off and ask again next launch. */
    data object Dismissed : ConsentResult
    data class Failed(val reason: String) : ConsentResult
}

class UmpConsentManager(
    private val context: Context,
    private val isDebug: Boolean,
) : ConsentManager {

    private val consentInformation: ConsentInformation
        get() = UserMessagingPlatform.getConsentInformation(context)

    override suspend fun status(): ConsentStatus = when {
        !consentInformation.canRequestAds() -> ConsentStatus.UNKNOWN
        consentInformation.consentStatus == ConsentInformation.ConsentStatus.OBTAINED -> ConsentStatus.OBTAINED
        consentInformation.consentStatus == ConsentInformation.ConsentStatus.NOT_REQUIRED -> ConsentStatus.OBTAINED
        consentInformation.consentStatus == ConsentInformation.ConsentStatus.REQUIRED -> ConsentStatus.UNKNOWN
        else -> ConsentStatus.DENIED
    }

    /** Non-suspending read of the current consent state, for use inside SDK callbacks. */
    private fun statusNow(): ConsentStatus = when {
        !consentInformation.canRequestAds() -> ConsentStatus.UNKNOWN
        consentInformation.consentStatus == ConsentInformation.ConsentStatus.OBTAINED -> ConsentStatus.OBTAINED
        consentInformation.consentStatus == ConsentInformation.ConsentStatus.NOT_REQUIRED -> ConsentStatus.OBTAINED
        consentInformation.consentStatus == ConsentInformation.ConsentStatus.REQUIRED -> ConsentStatus.UNKNOWN
        else -> ConsentStatus.DENIED
    }

    override suspend fun requestConsentIfRequired(activity: Activity): ConsentResult {
        val parameters = ConsentRequestParameters.Builder()
            .setTagForUnderAgeOfConsent(false) // set true only if the app is child-directed
            .apply {
                if (isDebug) {
                    // Simulate an EEA user without leaving the country. Debug builds only.
                    setConsentDebugSettings(
                        ConsentDebugSettings.Builder(context)
                            .setDebugGeography(ConsentDebugSettings.DebugGeography.DEBUG_GEOGRAPHY_EEA)
                            .build(),
                    )
                }
            }
            .build()

        val updateResult = suspendCancellableCoroutine { continuation ->
            consentInformation.requestConsentInfoUpdate(
                activity,
                parameters,
                { continuation.resume(Result.success(Unit)) },
                { error: FormError ->
                    continuation.resume(Result.failure(IllegalStateException("${error.errorCode}: ${error.message}")))
                },
            )
        }

        if (updateResult.isFailure) {
            // Consent state unknown: ads stay off. Never guess on a legal question.
            return ConsentResult.Failed(updateResult.exceptionOrNull()?.message ?: "consent update failed")
        }

        if (!consentInformation.isConsentFormAvailable()) {
            return ConsentResult.Resolved(statusNow())
        }

        return suspendCancellableCoroutine { continuation ->
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { formError ->
                if (formError != null) {
                    continuation.resume(ConsentResult.Failed("${formError.errorCode}: ${formError.message}"))
                } else if (consentInformation.consentStatus == ConsentInformation.ConsentStatus.REQUIRED) {
                    continuation.resume(ConsentResult.Dismissed)
                } else {
                    continuation.resume(ConsentResult.Resolved(statusNow()))
                }
            }
        }
    }

    override suspend fun showPrivacyOptionsForm(activity: Activity): ConsentResult =
        suspendCancellableCoroutine { continuation ->
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError: FormError? ->
                if (formError != null) {
                    continuation.resume(ConsentResult.Failed("${formError.errorCode}: ${formError.message}"))
                } else {
                    continuation.resume(ConsentResult.Resolved(statusNow()))
                }
            }
        }

    override fun isPrivacyOptionsRequired(): Boolean =
        consentInformation.privacyOptionsRequirementStatus ==
            ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    /** Exposed for a Settings screen that must explain what is shared. */
    fun consentFormForLogging(): ConsentForm? = null
}
