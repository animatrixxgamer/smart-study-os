package com.smartstudy.core.ads

import android.util.Log
import android.widget.FrameLayout
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.smartstudy.core.ads.R

/**
 * A banner ad, wrapped so the rest of the app never touches AdMob types.
 *
 * ## Implementation notes that matter
 *  - **AdMob is a View-based SDK**, so Compose needs [AndroidView]. Wrap it, never call it from
 *    screens directly, so placements stay policy-checked and testable.
 *  - **Adaptive size**: use an anchored adaptive banner measured from the available width.
 *    A fixed `320x50` banner letterboxes on tablets and folds on small phones.
 *  - **`onRelease` destroys the view.** A leaked `AdView` keeps polling in the background and
 *    burns the student's data; this is the most common AdMob bug in Compose apps.
 *  - **One request per composition.** `factory` loads once; do not call `loadAd` from `update`,
 *    which would re-request on every recomposition.
 *  - **Failure is silent and non-blocking.** If an ad fails to fill, the slot collapses to
 *    nothing. Ads must never gate content, and the layout must not reserve empty space.
 *  - **Labelled for accessibility and for the AdMob policy.** Ads are wrapped with an "Ad" label
 *    so they are distinguishable from study content (and screen readers announce them as ads
 *    rather than as part of the student's material).
 */
@Composable
fun AdBanner(
    decision: AdDecision,
    modifier: Modifier = Modifier,
    /** Injected by tests/design tools so no real ad request is made in previews. */
    adFactory: (android.content.Context, String, Int) -> AdView = ::defaultAdViewFactory,
) {
    val show = decision as? AdDecision.Show ?: return
    if (LocalInspectionMode.current) {
        AdBannerPlaceholder(modifier)
        return
    }

    val context = LocalContext.current
    val isTestAd = remember(decision) { show.unitId.startsWith("ca-app-pub-3940256099942544") }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // Width must be given in dp for the SDK to pick an appropriate adaptive height.
        val widthDp = maxWidth.value.toInt().coerceAtLeast(320)

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .semantics { contentDescription = "Advertisement" },
            tonalElevation = 1.dp,
        ) {
            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { ctx -> adFactory(ctx, show.unitId, widthDp) },
                onRelease = { adView ->
                    // Required: stops the refresh timer and frees the WebView-like resources.
                    adView.destroy()
                },
            )
        }
        if (isTestAd) {
            Text(
                text = stringResource(R.string.ads_test_placement_label),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

private fun defaultAdViewFactory(context: android.content.Context, unitId: String, widthDp: Int): AdView =
    AdView(context).apply {
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
        )
        adUnitId = unitId
        setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, widthDp))
        adListener = object : AdListener() {
            override fun onAdFailedToLoad(error: com.google.android.gms.ads.LoadAdError) {
                // Deliberately terse: never log ad payloads or user content. Codes only.
                Log.d("AdBanner", "banner failed: code=${error.code}")
            }
        }
        loadAd(AdRequest.Builder().build())
    }

@Composable
private fun AdBannerPlaceholder(modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 1.dp) {
        Text(
            text = stringResource(R.string.ads_preview_label),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(12.dp),
        )
    }
}
