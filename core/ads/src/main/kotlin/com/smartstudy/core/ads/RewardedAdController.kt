package com.smartstudy.core.ads

import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.OnUserEarnedRewardListener
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * ## Rewarded ads, with the reward verified on the server
 *
 * The naive implementation is a hole: `onUserEarnedReward` fires on the device, so a patched or
 * instrumented client can call it in a loop and mint unlimited scans. Since scans cost real
 * provider money, that is an unbounded cost bug — not just a monetisation leak.
 *
 * So the reward is credited like everything else in this app: **by the server**.
 *
 * ```
 * 1. load()  -> RewardedAd.load(...)  with ServerSideVerificationOptions
 *                customData = "<userId>:<clientRequestId>"
 * 2. show(activity)
 * 3. Google calls OUR backend directly (server-to-server) when the reward is earned,
 *    carrying the customData + a signature our backend verifies with the AdMob
 *    verification keys. Only then does the backend credit bonus scans.
 * 4. Client asks for a quota re-sync (EntitlementSyncWorker / /v1/usage/scan) and shows
 *    "adding your scans…" until the credit appears.
 * ```
 *
 * Consequence, and it is intentional: the UI may briefly show "confirming" — a few seconds of
 * honest latency beats a trivially forgeable reward. If the callback never arrives, nothing is
 * credited and the student is told so with a retry.
 *
 * **Verify** in current AdMob documentation: the server-side verification setup (key URL,
 * signature verification, `custom_data` limits), and whether the reward callback needs additional
 * configuration for your account.
 */
class RewardedAdController(
    private val context: Context,
    private val config: AdsConfig,
    /** Called after the ad completes, so the caller can re-sync quota from the server. */
    private val onRewardEarned: (clientRequestId: String) -> Unit,
) {

    private val _state = MutableStateFlow<RewardedState>(RewardedState.Idle)
    val state: StateFlow<RewardedState> = _state.asStateFlow()

    private var loaded: RewardedAd? = null

    /**
     * The request id we sent through SSV. Held until the reward callback fires, because the
     * callback happens asynchronously *after* [show] returns — a local variable captured in the
     * listener would still be null at that point.
     */
    private var pendingRequestId: String? = null

    /**
     * @param userId opaque account id (never an email or a token).
     * @param clientRequestId also sent as SSV `custom_data` so the backend can correlate the
     *        callback with the request that produced it, and reject replays.
     */
    fun load(userId: String, clientRequestId: String) {
        if (_state.value is RewardedState.Loading || loaded != null) return
        _state.value = RewardedState.Loading
        pendingRequestId = clientRequestId

        val request = AdRequest.Builder().build()
        RewardedAd.load(
            context,
            config.rewardedUnitId,
            request,
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) {
                    ad.setServerSideVerificationOptions(
                        ServerSideVerificationOptions.Builder()
                            .setCustomData("$userId:$clientRequestId")
                            .build(),
                    )
                    loaded = ad
                    _state.value = RewardedState.Ready(scansGranted = config.rewardedScansPerAd)
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    // Fill failures are normal (no inventory). Degrade to "no ad right now".
                    Log.d(TAG, "rewarded load failed: code=${error.code}")
                    loaded = null
                    _state.value = RewardedState.Unavailable
                }
            },
        )
    }

    /** Shows the loaded ad. No-op when nothing is loaded — callers should check [state] first. */
    fun show(activity: Activity) {
        val ad = loaded ?: return
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                loaded = null
                // Keep the request id until the caller has re-synced quota; it clears on release().
                if (_state.value !is RewardedState.Confirming) {
                    _state.value = RewardedState.Idle
                }
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                Log.d(TAG, "rewarded show failed: code=${error.code}")
                loaded = null
                _state.value = RewardedState.Unavailable
            }
        }

        ad.show(activity, OnUserEarnedRewardListener {
            // The device merely *reports* that the reward was earned; a patched client can fire
            // this in a loop. Nothing is credited here — we only move the UI into "confirming"
            // and ask the quota layer to re-sync, because the backend credits bonus scans solely
            // when AdMob's signed server-to-server callback arrives for this request id.
            _state.value = RewardedState.Confirming(scans = config.rewardedScansPerAd)
            pendingRequestId?.let(onRewardEarned)
        })
    }

    /** Call from the hosting screen's disposal so a loaded ad does not linger. */
    fun release() {
        loaded = null
        pendingRequestId = null
        _state.value = RewardedState.Idle
    }

    private companion object {
        const val TAG = "RewardedAd"
    }
}

sealed interface RewardedState {
    data object Idle : RewardedState
    data object Loading : RewardedState
    data class Ready(val scansGranted: Int) : RewardedState
    /** Ad finished; waiting for the server's verification to land. */
    data class Confirming(val scans: Int) : RewardedState

    /** No inventory, or SSV never confirmed. Nothing was credited. */
    data object Unavailable : RewardedState
}
