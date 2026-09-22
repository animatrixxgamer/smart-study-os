package com.smartstudy.app.ui.paywall

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.billing.PlayBillingGateway
import com.smartstudy.app.billing.PurchaseProcessor
import com.smartstudy.app.billing.PurchaseUiState
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.onFailure
import com.smartstudy.core.entitlement.ProductCatalog
import com.smartstudy.core.entitlement.ProductOffer
import com.smartstudy.core.entitlement.StoreProductDetails
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Paywall state.
 *
 * Prices come **only** from the store ([PlayBillingGateway.queryProducts] → localized price
 * strings). The bundled fallback catalog supplies product *ids* so the paywall knows what to
 * query; when the store is unreachable the screen shows the pitch with copy explaining that
 * prices need a connection — never invented numbers.
 */
@HiltViewModel
class PaywallViewModel @Inject constructor(
    private val gateway: PlayBillingGateway,
    private val processor: PurchaseProcessor,
) : ViewModel() {

    private val _state = MutableStateFlow<PaywallUiState>(PaywallUiState.Loading)
    val state: StateFlow<PaywallUiState> = _state.asStateFlow()

    private val offers: List<ProductOffer> = ProductCatalog.FallbackCatalog.offers

    init {
        observeProcessorState()
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.value = when (val result = gateway.queryProducts(offers.map { it.productId })) {
                is Outcome.Failure -> PaywallUiState.Offline
                is Outcome.Success ->
                    if (result.value.isEmpty()) PaywallUiState.Offline
                    else PaywallUiState.Ready(products = result.value, offers = offers)
            }
            // Restore runs on every paywall open: a reinstall or a second device must light up
            // premium without the student hunting for a button.
            processor.processRestoredPurchases()
        }
    }

    fun buy(offer: ProductOffer) {
        viewModelScope.launch {
            _state.value = PaywallUiState.Buying
            gateway.launchPurchaseFlow(
                productId = offer.productId,
                basePlanId = offer.basePlanId,
                obfuscatedAccountId = processor.obfuscatedAccountId(),
            ).onFailure {
                _state.value = PaywallUiState.Failed(
                    retryable = true,
                    detail = "The store could not start this purchase",
                )
            }
        }
    }

    fun restore() {
        viewModelScope.launch {
            _state.value = PaywallUiState.Restoring
            processor.processRestoredPurchases()
            // The processor's state stream maps the outcome into _state below.
        }
    }

    /** Maps the processor's durable state machine onto one-shot paywall states. */
    private fun observeProcessorState() {
        viewModelScope.launch {
            processor.state.collect { purchaseState ->
                when (purchaseState) {
                    PurchaseUiState.Verifying -> _state.value = PaywallUiState.Verifying
                    PurchaseUiState.Pending -> _state.value = PaywallUiState.PendingPurchase
                    PurchaseUiState.Granted -> {
                        processor.consumeTerminalState()
                        _state.value = PaywallUiState.Granted
                    }

                    is PurchaseUiState.Failed ->
                        _state.value = PaywallUiState.Failed(purchaseState.retryable, purchaseState.detail)

                    else -> Unit
                }
            }
        }
    }
}

/** What the paywall renders; every store failure mode has an explicit state. */
sealed interface PaywallUiState {
    data object Loading : PaywallUiState

    /** Products loaded; `products` carry the store's localized prices. */
    data class Ready(
        val products: List<StoreProductDetails>,
        val offers: List<ProductOffer>,
    ) : PaywallUiState

    /** Store unreachable: render the pitch without prices, plus a retry. */
    data object Offline : PaywallUiState

    data object Buying : PaywallUiState
    data object Restoring : PaywallUiState

    /** Server verification in progress: "confirming your purchase". */
    data object Verifying : PaywallUiState

    /** Real purchase, unfinished payment: never re-prompt to buy. */
    data object PendingPurchase : PaywallUiState

    data object Granted : PaywallUiState

    data class Failed(val retryable: Boolean, val detail: String) : PaywallUiState
}
