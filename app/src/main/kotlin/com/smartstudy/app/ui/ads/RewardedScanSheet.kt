package com.smartstudy.app.ui.ads

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.core.ads.AdAnalytics
import com.smartstudy.core.ads.RewardedAdController
import com.smartstudy.core.ads.RewardedState
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.entitlement.RewardConfirmationPolicy
import com.smartstudy.core.entitlement.RewardConfirmationState
import com.smartstudy.core.entitlement.RewardConfirmationUseCase
import com.smartstudy.core.model.RequestIds
import com.smartstudy.core.network.ServerPurchaseVerifier
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * The rewarded-ad flow: the one place a student deliberately trades attention for scans.
 *
 * ### Why a bottom sheet rather than an interstitial
 * The student arrives here because they hit the free-tier limit and tapped a labelled button. An
 * interstitial appearing on its own would be the same revenue with a worse experience, and a policy
 * risk under "disruptive ads" rules. The offer states the numbers up front: how many scans, how many
 * ads remain today, and that Premium removes the limit.
 *
 * ### States, and why each exists
 * | State | Situation | Copy |
 * |---|---|---|
 * | [Offer] | normal entry, allowance exists | "watch a short ad for N more scans" |
 * | [LoadingAd] | SDK is fetching inventory | "loading a short ad…" |
 * | [Confirming] | ad finished, **server credit not visible yet** | "adding your N scans…" |
 * | [Granted] | server confirmed the credit | "+N scans added" |
 * | [Pending] | polling window elapsed; the callback may still land | "they'll appear shortly" |
 * | [Capped] | daily ad cap reached | "that's the last bonus today" + Premium CTA |
 * | [Unavailable] | no fill / SDK error | "no ad right now" |
 * | [Unreachable] | we could not reach the server at all | "your scans didn't change" + retry |
 *
 * [Pending] is deliberately not an error. AdMob retries callbacks that do not receive a 2xx, and
 * mobile networks drop them, so "not visible in 10 seconds" usually resolves itself. Accusing the
 * app of failing would be wrong, and the correct recovery is a re-check on resume.
 */
sealed interface RewardedScanUiState {
    data class Offer(val scansPerAd: Int, val adsRemainingToday: Int) : RewardedScanUiState
    data object LoadingAd : RewardedScanUiState
    data class Confirming(val scans: Int) : RewardedScanUiState
    data class Granted(val scans: Int) : RewardedScanUiState
    data class Pending(val scans: Int, val adsRemainingToday: Int) : RewardedScanUiState
    data class Capped(val scansPerAd: Int, val cap: Int) : RewardedScanUiState
    data object Unavailable : RewardedScanUiState
    data class Unreachable(val scansPerAd: Int) : RewardedScanUiState
}

@HiltViewModel
class RewardedScanViewModel @Inject constructor(
    @ApplicationContext private val context: android.content.Context,
    private val adsEnvironment: AdsEnvironment,
    private val quotaApi: ServerPurchaseVerifier,
    private val timeProvider: TimeProvider,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val confirmationPolicy: RewardConfirmationPolicy = RewardConfirmationPolicy.DEFAULT,
) : ViewModel() {

    private val _state = MutableStateFlow<RewardedScanUiState>(initialOffer())
    val state: StateFlow<RewardedScanUiState> = _state.asStateFlow()

    /** Baseline captured before showing an ad, so only *this* ad's delta is ever reported. */
    private var baselineBonusScans: Int = 0

    private val studyDayKey: String get() = LocalDate.now(zone).toString()

    private val controller: RewardedAdController by lazy {
        RewardedAdController(
            context = context,
            config = adsEnvironment.config,
            onRewardEarned = { confirmCredit() },
        )
    }

    private fun initialOffer() = RewardedScanUiState.Offer(
        scansPerAd = adsEnvironment.config.rewardedScansPerAd,
        adsRemainingToday = adsEnvironment.config.maxRewardedAdsPerDay,
    )

    /** Called when the sheet opens: refreshes the cap state and captures the credit baseline. */
    fun refreshOffer() {
        viewModelScope.launch {
            adsEnvironment.refresh()
            val config = adsEnvironment.config
            val adsToday = adsEnvironment.state.value.rewardedAdsToday

            _state.value = if (adsToday >= config.maxRewardedAdsPerDay) {
                RewardedScanUiState.Capped(config.rewardedScansPerAd, config.maxRewardedAdsPerDay)
            } else {
                RewardedScanUiState.Offer(
                    scansPerAd = config.rewardedScansPerAd,
                    adsRemainingToday = config.maxRewardedAdsPerDay - adsToday,
                )
            }

            baselineBonusScans = when (val snapshot = quotaApi.fetchQuota(zone)) {
                is Outcome.Success -> snapshot.value.bonusScans
                // Offline: fall back to the local mirror so a concurrent credit is not double-counted.
                is Outcome.Failure -> adsToday * config.rewardedScansPerAd
            }
        }
    }

    /** Starts the flow. [activity] is required by the AdMob SDK to host the full-screen ad. */
    fun watchAd(activity: Activity) {
        if (_state.value is RewardedScanUiState.Capped) return

        viewModelScope.launch {
            _state.value = RewardedScanUiState.LoadingAd
            adsEnvironment.track(AdAnalytics.rewardedStarted())

            val requestId = RequestIds.new("reward").value
            val userId = adsEnvironment.state.value.entitlement.userId.value
            controller.load(userId = userId, clientRequestId = requestId)

            when (controller.state.value) {
                is RewardedState.Ready -> {
                    adsEnvironment.recordRewardedShown(studyDayKey)
                    controller.show(activity)
                }

                // Fill failures are routine. Say so plainly rather than retrying invisibly.
                else -> _state.value = RewardedScanUiState.Unavailable
            }
        }
    }

    /**
     * Runs once the ad reports completion.
     *
     * **Nothing is credited here.** This polls the server until AdMob's signed callback has been
     * applied — which is exactly why the sheet shows a confirming state instead of instantly
     * claiming "+N scans". A client that trusted `onUserEarnedReward` could be patched to mint
     * unlimited scans, and scans cost real provider money.
     */
    private fun confirmCredit() {
        viewModelScope.launch {
            val scansPerAd = adsEnvironment.config.rewardedScansPerAd
            _state.value = RewardedScanUiState.Confirming(scansPerAd)
            adsEnvironment.track(AdAnalytics.rewardedCompleted(scansPerAd))

            val startedAtMillis = timeProvider.now().toEpochMilli()
            val confirmation = RewardConfirmationUseCase(
                fetchQuota = { quotaApi.fetchQuota(zone) },
                clock = timeProvider,
                policy = confirmationPolicy,
            ).awaitCredit(baselineBonusScans = baselineBonusScans)

            val latency = latencyBucket(timeProvider.now().toEpochMilli() - startedAtMillis)
            AdAnalytics.fromConfirmation(confirmation, latency)?.let(adsEnvironment::track)

            _state.value = when (confirmation) {
                is RewardConfirmationState.Granted -> {
                    baselineBonusScans = confirmation.snapshot.bonusScans
                    RewardedScanUiState.Granted(confirmation.addedScans)
                }

                is RewardConfirmationState.StillPending -> RewardedScanUiState.Pending(
                    scans = scansPerAd,
                    adsRemainingToday = remainingAdsToday(),
                )

                is RewardConfirmationState.Unreachable -> RewardedScanUiState.Unreachable(scansPerAd)

                // Waiting/Idle cannot occur here: awaitCredit only returns the three above.
                RewardConfirmationState.Waiting,
                RewardConfirmationState.Idle,
                -> RewardedScanUiState.Unreachable(scansPerAd)
            }
        }
    }

    private fun remainingAdsToday(): Int {
        val config = adsEnvironment.config
        return (config.maxRewardedAdsPerDay - adsEnvironment.state.value.rewardedAdsToday).coerceAtLeast(0)
    }

    override fun onCleared() {
        controller.release()
        super.onCleared()
    }

    private fun latencyBucket(millis: Long): String = when {
        millis < 1_000 -> "lt_1s"
        millis < 3_000 -> "lt_3s"
        millis < 8_000 -> "lt_8s"
        else -> "gte_8s"
    }
}

@Composable
fun RewardedScanRoute(
    onUpgrade: () -> Unit,
    onDismiss: () -> Unit,
    viewModel: RewardedScanViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? Activity

    LaunchedEffect(Unit) { viewModel.refreshOffer() }

    RewardedScanSheet(
        state = state,
        onWatchAd = { activity?.let(viewModel::watchAd) },
        onUpgrade = onUpgrade,
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RewardedScanSheet(
    state: RewardedScanUiState,
    onWatchAd: () -> Unit,
    onUpgrade: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state) {
                is RewardedScanUiState.Offer -> {
                    Text(
                        stringResource(R.string.ads_rewarded_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.testTag("rewarded_offer"),
                    )
                    Text(
                        stringResource(R.string.ads_rewarded_body, state.scansPerAd, state.adsRemainingToday),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        onClick = onWatchAd,
                        modifier = Modifier.fillMaxWidth().testTag("rewarded_watch"),
                    ) {
                        Text(stringResource(R.string.ads_rewarded_cta, state.scansPerAd))
                    }
                    // The paid alternative is always visible: ads must never be the only way out.
                    TextButton(onClick = onUpgrade) {
                        Text(stringResource(R.string.dashboard_upgrade_cta))
                    }
                }

                RewardedScanUiState.LoadingAd -> StatusRow(
                    icon = { CircularProgressIndicator(Modifier.size(24.dp)) },
                    text = stringResource(R.string.ads_rewarded_loading),
                    tag = "rewarded_loading",
                )

                is RewardedScanUiState.Confirming -> StatusRow(
                    icon = { CircularProgressIndicator(Modifier.size(24.dp)) },
                    text = stringResource(R.string.ads_rewarded_confirming, state.scans),
                    tag = "rewarded_confirming",
                )

                is RewardedScanUiState.Granted -> StatusRow(
                    icon = { Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(24.dp)) },
                    text = stringResource(R.string.ads_rewarded_granted, state.scans),
                    tag = "rewarded_granted",
                )

                is RewardedScanUiState.Pending -> {
                    StatusRow(
                        icon = { Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(24.dp)) },
                        text = stringResource(R.string.ads_rewarded_pending, state.scans),
                        tag = "rewarded_pending",
                    )
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.ads_rewarded_dismiss)) }
                }

                is RewardedScanUiState.Capped -> {
                    StatusRow(
                        icon = { Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(24.dp)) },
                        text = stringResource(R.string.ads_rewarded_cap_reached),
                        tag = "rewarded_capped",
                    )
                    Button(onClick = onUpgrade, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.dashboard_upgrade_cta))
                    }
                }

                RewardedScanUiState.Unavailable -> StatusRow(
                    icon = { Icon(Icons.Outlined.CloudOff, contentDescription = null, modifier = Modifier.size(24.dp)) },
                    text = stringResource(R.string.ads_rewarded_unavailable),
                    tag = "rewarded_unavailable",
                )

                is RewardedScanUiState.Unreachable -> {
                    StatusRow(
                        icon = { Icon(Icons.Outlined.CloudOff, contentDescription = null, modifier = Modifier.size(24.dp)) },
                        text = stringResource(R.string.ads_rewarded_failed),
                        tag = "rewarded_unreachable",
                    )
                    Button(onClick = onWatchAd, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.error_retry))
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusRow(icon: @Composable () -> Unit, text: String, tag: String) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon()
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Preview(showBackground = true)
@Composable
private fun RewardedOfferPreview() {
    SmartStudyTheme {
        RewardedScanSheet(
            state = RewardedScanUiState.Offer(scansPerAd = 2, adsRemainingToday = 3),
            onWatchAd = {},
            onUpgrade = {},
            onDismiss = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun RewardedPendingPreview() {
    SmartStudyTheme {
        RewardedScanSheet(
            state = RewardedScanUiState.Pending(scans = 2, adsRemainingToday = 1),
            onWatchAd = {},
            onUpgrade = {},
            onDismiss = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun RewardedCappedPreview() {
    SmartStudyTheme {
        RewardedScanSheet(
            state = RewardedScanUiState.Capped(scansPerAd = 2, cap = 3),
            onWatchAd = {},
            onUpgrade = {},
            onDismiss = {},
        )
    }
}
