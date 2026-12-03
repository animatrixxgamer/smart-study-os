package com.smartstudy.app.ui.paywall

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.core.entitlement.ProductOffer

/**
 * Paywall.
 *
 * Trust rules rendered here:
 *  - Prices are the **store's** localized strings, never app-side constants.
 *  - A pending purchase shows "confirming" and a restore button — **never** a second buy CTA
 *    (a student on a slow payment method must not be told to pay twice).
 *  - Offline shows the pitch without prices rather than invented ones.
 */
@Composable
fun PaywallRoute(
    onBack: () -> Unit,
    onGranted: () -> Unit,
    reason: PaywallReason = PaywallReason.UPGRADE,
    viewModel: PaywallViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    if (state is PaywallUiState.Granted) {
        onGranted()
    }

    PaywallScreen(
        state = state,
        reason = reason,
        onBack = onBack,
        onBuy = viewModel::buy,
        onRestore = viewModel::restore,
        onRetry = viewModel::refresh,
    )
}

@Composable
fun PaywallScreen(
    state: PaywallUiState,
    reason: PaywallReason = PaywallReason.UPGRADE,
    onBack: () -> Unit,
    onBuy: (ProductOffer) -> Unit,
    onRestore: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.cd_back))
            }
            Text(
                text = stringResource(R.string.paywall_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
        }

        when (state) {
            PaywallUiState.Loading -> Row(
                modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
            }

            is PaywallUiState.Ready -> {
                ReasonCard(reason)
                Text(
                    text = stringResource(R.string.paywall_pitch),
                    style = MaterialTheme.typography.bodyLarge,
                )
                state.offers.forEach { offer ->
                    val product = state.products.firstOrNull { it.productId == offer.productId }
                    OfferCard(
                        offer = offer,
                        priceText = product?.formattedPrice,
                        periodText = product?.billingPeriodIso8601?.toPeriodLabel(),
                        onBuy = { onBuy(offer) },
                    )
                }
                TextButton(onClick = onRestore, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.paywall_restore))
                }
            }

            PaywallUiState.Offline -> {
                ReasonCard(reason)
                Text(stringResource(R.string.paywall_pitch), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(R.string.paywall_offline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.error_retry))
                }
            }

            PaywallUiState.Unavailable -> {
                Text(
                    text = stringResource(R.string.paywall_unavailable_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = stringResource(R.string.paywall_unavailable_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.error_retry))
                }
                TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.paywall_back_to_dashboard))
                }
            }

            PaywallUiState.Buying -> StepIndicator(stringResource(R.string.paywall_opening_store))
            PaywallUiState.Restoring -> StepIndicator(stringResource(R.string.paywall_restoring))
            PaywallUiState.Verifying -> StepIndicator(stringResource(R.string.paywall_pending_title))

            PaywallUiState.PendingPurchase -> {
                Text(
                    text = stringResource(R.string.paywall_pending_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(stringResource(R.string.paywall_pending_body))
                TextButton(onClick = onRestore, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.paywall_restore))
                }
            }

            is PaywallUiState.Failed -> {
                Text(
                    text = stringResource(R.string.paywall_failed_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = state.detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.retryable) {
                    Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.error_retry))
                    }
                }
                TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.paywall_back_to_dashboard))
                }
            }

            PaywallUiState.Granted -> Unit // PaywallRoute handles navigation before this renders
        }
    }
}

/**
 * States *why* this screen opened. [PaywallReason.UPGRADE] has no card: the student tapped an
 * upsell, so the pitch below is already the answer and a second explanation would be noise.
 */
@Composable
private fun ReasonCard(reason: PaywallReason) {
    val (titleRes, bodyRes) = when (reason) {
        PaywallReason.UPGRADE -> return
        PaywallReason.QUOTA_EXHAUSTED ->
            R.string.paywall_reason_quota_title to R.string.paywall_reason_quota_body
        PaywallReason.AI_TUTOR ->
            R.string.paywall_reason_tutor_title to R.string.paywall_reason_tutor_body
        PaywallReason.FLASHCARD_EXPORT ->
            R.string.paywall_reason_export_title to R.string.paywall_reason_export_body
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(bodyRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OfferCard(
    offer: ProductOffer,
    priceText: String?,
    periodText: String?,
    onBuy: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = offerTitle(offer),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = priceText?.let { "$it${periodText?.let { p -> " / $p" } ?: ""}" }
                    ?: stringResource(R.string.paywall_price_unavailable),
                style = MaterialTheme.typography.titleMedium,
                color = if (priceText == null) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurface,
            )
            Button(onClick = onBuy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.paywall_buy))
            }
        }
    }
}

@Composable
private fun StepIndicator(label: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator()
        Text(label, textAlign = TextAlign.Center)
    }
}

private fun offerTitle(offer: ProductOffer): String = when (offer.tier) {
    com.smartstudy.core.model.SubscriptionTier.PREMIUM_MONTHLY -> "Premium monthly"
    com.smartstudy.core.model.SubscriptionTier.PREMIUM_ANNUAL -> "Premium annual"
    com.smartstudy.core.model.SubscriptionTier.LIFETIME_UNLOCK -> "Lifetime unlock"
    com.smartstudy.core.model.SubscriptionTier.FREE -> "Free"
}

/** Renders "mo" / "yr" from ISO-8601 periods (P1M, P1Y); anything else shows the raw code. */
private fun String.toPeriodLabel(): String = when (this) {
    "P1M" -> "mo"
    "P1Y" -> "yr"
    else -> this
}
