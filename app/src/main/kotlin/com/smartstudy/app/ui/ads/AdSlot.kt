package com.smartstudy.app.ui.ads

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.smartstudy.app.ui.ads.AdsEntryPoint
import com.smartstudy.core.ads.AdAnalytics
import com.smartstudy.core.ads.AdBanner
import com.smartstudy.core.ads.AdDecision
import com.smartstudy.core.ads.AdPlacement
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Hilt entry point for the Compose layer.
 *
 * `AdSlot` is presentational and needs one process-wide singleton, so an entry point is used
 * instead of a ViewModel per screen: no per-screen state to lose, and no risk of a screen holding a
 * stale ad decision after the student subscribes elsewhere in the app.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AdsEntryPoint {
    fun adsEnvironment(): AdsEnvironment
}

@Composable
private fun rememberAdsEnvironment(): AdsEnvironment {
    val context = LocalContext.current
    return remember(context) {
        EntryPointAccessors.fromApplication(context, AdsEntryPoint::class.java).adsEnvironment()
    }
}

/**
 * A policy-checked banner slot.
 *
 * This is the **only** composable a screen should use to show a banner. It resolves the decision,
 * reports the impression or the skip reason, and renders nothing when refused — so a screen cannot
 * accidentally place an ad on a surface the policy forbids, or show one to a premium student.
 *
 * ### States
 *  - **Resolving** — nothing is drawn while entitlement/consent load (no placeholder flicker; ads
 *    must never steal layout space before they are permitted).
 *  - **Shown** — the banner, with the SDK's own failure handling (a fill failure collapses silently).
 *  - **Skipped** — nothing drawn, `placement_skipped` reported.
 */
@Composable
fun AdSlot(
    placement: AdPlacement,
    modifier: Modifier = Modifier,
    /** Remaining scans, used only to decide whether a rewarded offer makes sense. */
    scansRemaining: Int = 0,
) {
    val environment = rememberAdsEnvironment()
    var decision by remember(placement) { mutableStateOf<AdDecision?>(null) }

    LaunchedEffect(placement, scansRemaining) {
        decision = environment.decide(placement, scansRemaining, studyDayKey = java.time.LocalDate.now().toString())
    }

    val resolved = decision ?: return
    if (resolved is AdDecision.Show) {
        LaunchedEffect(resolved.unitId) { environment.track(AdAnalytics.impression(placement)) }
    }

    AdSlotContent(decision = resolved, modifier = modifier)
}

/**
 * Pure variant used by previews, UI tests and anything that already resolved the decision itself.
 * Keeping this separate is what makes ad layout testable without a Play-services emulator.
 */
@Composable
fun AdSlotContent(
    decision: AdDecision,
    modifier: Modifier = Modifier.fillMaxWidth(),
) {
    AdBanner(decision = decision, modifier = modifier)
}
