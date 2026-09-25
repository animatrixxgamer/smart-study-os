package com.smartstudy.app.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.ErrorKey
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.entitlement.BillingGateway
import com.smartstudy.core.entitlement.PurchaseEvent
import com.smartstudy.core.entitlement.StoreProductDetails
import com.smartstudy.core.entitlement.StorePurchase
import com.smartstudy.core.entitlement.StorePurchaseState
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Google Play Billing adapter behind the platform-agnostic [BillingGateway] port.
 *
 * The domain asked for outcomes and events, never for `BillingClient`; every Play-specific
 * detail (connection lifecycle, callback→suspend bridging, result-code mapping, offer tokens)
 * lives here so a Billing Library upgrade touches exactly one class. **Verify** the exact
 * Billing API signatures against the current official docs when upgrading the library.
 *
 * The paywall calls [attachActivity] before [launchPurchaseFlow]: the store UI must be started
 * from an Activity, and the port deliberately stays Activity-free.
 */
@Singleton
class PlayBillingGateway @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
) : BillingGateway {

    private var hostActivity: Activity? = null

    fun attachActivity(activity: Activity) {
        hostActivity = activity
    }

    fun detachActivity(activity: Activity) {
        if (hostActivity === activity) hostActivity = null
    }

    private val _purchaseEvents = kotlinx.coroutines.flow.MutableSharedFlow<PurchaseEvent>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    override val purchaseEvents = _purchaseEvents

    private val purchasesListener = PurchasesUpdatedListener { billingResult, purchases ->
        when {
            billingResult.responseCode == BillingClient.BillingResponseCode.OK &&
                purchases != null && purchases.isNotEmpty() ->
                purchases.forEach { _purchaseEvents.tryEmit(PurchaseEvent.Purchased(it.toStorePurchase())) }

            billingResult.responseCode == BillingClient.BillingResponseCode.OK ||
                billingResult.responseCode == BillingClient.BillingResponseCode.USER_CANCELED ->
                _purchaseEvents.tryEmit(PurchaseEvent.Cancelled(purchases?.firstOrNull()?.products?.firstOrNull()))

            else -> _purchaseEvents.tryEmit(
                PurchaseEvent.Failed(
                    productId = purchases?.firstOrNull()?.products?.firstOrNull(),
                    reason = "Play flow failed (code ${billingResult.responseCode}): ${billingResult.debugMessage}",
                ),
            )
        }
    }

    private val client: BillingClient by lazy {
        BillingClient.newBuilder(context)
            .setListener(purchasesListener)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().build())
            .build()
    }

    private suspend fun connect(): Outcome<Unit> = withContext(Dispatchers.IO) {
        try {
            if (client.isReady) return@withContext Outcome.Success(Unit)
            suspendCancellableCoroutine<Outcome<Unit>> { continuation ->
                client.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(billingResult: BillingResult) {
                        if (continuation.isActive) {
                            continuation.resume(
                                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                                    Outcome.Success(Unit)
                                } else {
                                    Outcome.Failure(billingResult.toAppError("connection"))
                                },
                            )
                        }
                    }

                    override fun onBillingServiceDisconnected() {
                        // Play retries automatically; the next gateway call re-enters startConnection.
                    }
                })
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            // DeadObjectException and friends: the Play process died mid-handshake. Never crash.
            Outcome.Failure(
                AppError.Billing(ErrorKey.BILLING_UNAVAILABLE, "Billing connection failed: ${failure.message}"),
            )
        }
    }

    override suspend fun isAvailable(): Boolean = connect() is Outcome.Success

    override suspend fun queryProducts(productIds: List<String>): Outcome<List<StoreProductDetails>> =
        withContext(Dispatchers.IO) {
            try {
                when (val connection = connect()) {
                    is Outcome.Failure -> return@withContext connection
                    is Outcome.Success -> Unit
                }

                // Classic per-id query (stable since Billing 5); flattened in id order.
                val details = mutableListOf<StoreProductDetails>()
                for (productId in productIds) {
                    // Billing 7 groups the product descriptor under QueryProductDetailsParams.Product;
                    // the outer builder only has setProductList.
                    val params = QueryProductDetailsParams.newBuilder()
                        .setProductList(
                            listOf(
                                QueryProductDetailsParams.Product.newBuilder()
                                    .setProductId(productId)
                                    .setProductType(BillingClient.ProductType.SUBS)
                                    .build(),
                            ),
                        )
                        .build()
                    val result = suspendCancellableCoroutine<Pair<BillingResult, List<ProductDetails>>> { continuation ->
                        client.queryProductDetailsAsync(params) { billingResult, list ->
                            if (continuation.isActive) continuation.resume(billingResult to list)
                        }
                    }
                    if (result.first.responseCode != BillingClient.BillingResponseCode.OK) {
                        return@withContext Outcome.Failure(result.first.toAppError("queryProducts($productId)"))
                    }
                    // Retain the raw Play objects: offer tokens for launchPurchaseFlow must come from
                    // the same ProductDetails instance the store validated.
                    rawDetails += result.second
                    details += result.second.map { it.toStoreDetails() }
                }
                Outcome.Success(details)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Outcome.Failure(
                    AppError.Billing(ErrorKey.BILLING_UNAVAILABLE, "Product query crashed: ${failure.message}"),
                )
            }
        }

    override suspend fun queryActivePurchases(): Outcome<List<StorePurchase>> = withContext(Dispatchers.IO) {
        try {
            when (val connection = connect()) {
                is Outcome.Failure -> return@withContext connection
                is Outcome.Success -> Unit
            }
            val result = suspendCancellableCoroutine<Pair<BillingResult, List<Purchase>>> { continuation ->
                client.queryPurchasesAsync(
                    QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build(),
                ) { billingResult, purchases ->
                    if (continuation.isActive) continuation.resume(billingResult to purchases.orEmpty())
                }
            }
            if (result.first.responseCode == BillingClient.BillingResponseCode.OK) {
                Outcome.Success(result.second.map { it.toStorePurchase(restored = true) })
            } else {
                Outcome.Failure(result.first.toAppError("queryPurchases"))
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Outcome.Failure(
                AppError.Billing(ErrorKey.BILLING_UNAVAILABLE, "Purchase query crashed: ${failure.message}"),
            )
        }
    }

    override suspend fun launchPurchaseFlow(
        productId: String,
        basePlanId: String?,
        obfuscatedAccountId: String,
    ): Outcome<Unit> = withContext(Dispatchers.IO) {
        try {
            val activity = hostActivity
                ?: return@withContext Outcome.Failure(
                    AppError.Billing(ErrorKey.BILLING_UNAVAILABLE, "No activity attached for the purchase flow"),
                )

            // Re-query for the exact ProductDetails + offer token: tokens are short-lived.
            val details = when (val queried = queryProducts(listOf(productId))) {
                is Outcome.Failure -> return@withContext Outcome.Failure(queried.error)
                is Outcome.Success -> queried.value.firstOrNull()
                    ?: return@withContext Outcome.Failure(AppError.NotFound("Product $productId not found in Play"))
            }

            val offerToken = details.subscriptionOfferToken(basePlanId)
                ?: return@withContext Outcome.Failure(
                    AppError.NotFound("No subscription offer for $productId:${basePlanId ?: "<base>"}"),
                )

            val flowParams = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(
                    listOf(
                        BillingFlowParams.ProductDetailsParams.newBuilder()
                            .setProductDetails(details.raw)
                            .setOfferToken(offerToken)
                            .build(),
                    ),
                )
                .setObfuscatedAccountId(obfuscatedAccountId)
                .build()

            // launchBillingFlow must run on the main thread (Play UI contract); everything
            // around it stays on IO.
            val billingResult = kotlinx.coroutines.withContext(Dispatchers.Main) {
                client.launchBillingFlow(activity, flowParams)
            }
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                Outcome.Success(Unit)
            } else {
                Outcome.Failure(billingResult.toAppError("launchBillingFlow"))
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Outcome.Failure(
                AppError.Billing(ErrorKey.BILLING_UNAVAILABLE, "Purchase flow crashed: ${failure.message}"),
            )
        }
    }

    override suspend fun acknowledgePurchase(purchaseToken: String): Outcome<Unit> = withContext(Dispatchers.IO) {
        try {
            val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchaseToken).build()
            suspendCancellableCoroutine<Outcome<Unit>> { continuation ->
                client.acknowledgePurchase(params) { billingResult ->
                    if (continuation.isActive) {
                        continuation.resume(
                            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                                Outcome.Success(Unit)
                            } else {
                                Outcome.Failure(billingResult.toAppError("acknowledgePurchase"))
                            },
                        )
                    }
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Outcome.Failure(
                AppError.Billing(ErrorKey.BILLING_UNAVAILABLE, "Acknowledge crashed: ${failure.message}"),
            )
        }
    }

    override suspend fun consumePurchase(purchaseToken: String): Outcome<Unit> = withContext(Dispatchers.IO) {
        try {
            val params = ConsumeParams.newBuilder().setPurchaseToken(purchaseToken).build()
            suspendCancellableCoroutine<Outcome<Unit>> { continuation ->
                client.consumeAsync(params) { billingResult, _ ->
                    if (continuation.isActive) {
                        continuation.resume(
                            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                                Outcome.Success(Unit)
                            } else {
                                Outcome.Failure(billingResult.toAppError("consumePurchase"))
                            },
                        )
                    }
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Outcome.Failure(
                AppError.Billing(ErrorKey.BILLING_UNAVAILABLE, "Consume crashed: ${failure.message}"),
            )
        }
    }

    // ---- mapping ------------------------------------------------------------------------

    private fun BillingResult.toAppError(operation: String): AppError = when (responseCode) {
        BillingClient.BillingResponseCode.USER_CANCELED ->
            AppError.Unknown("User cancelled $operation")

        BillingClient.BillingResponseCode.SERVICE_DISCONNECTED,
        BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
        -> AppError.Network("Play Billing unavailable during $operation (code $responseCode)")

        BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
        BillingClient.BillingResponseCode.ITEM_UNAVAILABLE,
        -> AppError.Billing(ErrorKey.BILLING_UNAVAILABLE, "$operation unavailable (code $responseCode)")

        else -> AppError.Billing(ErrorKey.BILLING_UNAVAILABLE, "$operation failed (code $responseCode)")
    }

    private fun Purchase.toStorePurchase(restored: Boolean = false): StorePurchase = StorePurchase(
        purchaseToken = purchaseToken,
        productId = products.firstOrNull().orEmpty(),
        basePlanId = null, // resolved from the product catalog by the purchase processor
        state = when (purchaseState) {
            Purchase.PurchaseState.PURCHASED -> StorePurchaseState.PURCHASED
            Purchase.PurchaseState.PENDING -> StorePurchaseState.PENDING
            else -> StorePurchaseState.UNSPECIFIED
        },
        acknowledged = isAcknowledged,
        autoRenewing = isAutoRenewing,
        purchaseTimeMillis = purchaseTime,
        // Play's Purchase object carries no expiry for subs; the server mirrors storeExpiry from
        // the Play Developer API and the cached entitlement snapshot carries it back down.
        expiryTimeMillis = 0L,
        obfuscatedAccountId = accountIdentifiers?.obfuscatedAccountId,
        orderId = orderId,
        restored = restored,
    )

    private fun ProductDetails.toStoreDetails(): StoreProductDetails {
        val offer = subscriptionOfferDetails?.firstOrNull()
        val phase = offer?.pricingPhases?.pricingPhaseList
            ?.firstOrNull { it.priceAmountMicros > 0 }
        return StoreProductDetails(
            productId = productId,
            basePlanId = offer?.basePlanId,
            title = title.substringBefore('(').trim(), // Play appends "(App Name)"
            formattedPrice = phase?.formattedPrice.orEmpty(),
            priceAmountMicros = phase?.priceAmountMicros ?: 0L,
            currencyCode = phase?.priceCurrencyCode.orEmpty(),
            billingPeriodIso8601 = phase?.billingPeriod,
            hasFreeTrial = phase == null ||
                (subscriptionOfferDetails?.firstOrNull()?.pricingPhases?.pricingPhaseList
                    ?.any { it.priceAmountMicros == 0L } == true),
            isOfferActive = true,
        )
    }

    /** Holds the raw Play object so [launchPurchaseFlow] can pass it back with an offer token. */
    private val StoreProductDetails.raw: ProductDetails
        get() = rawDetails.firstOrNull { it.productId == productId }
            ?: error("Raw ProductDetails for $productId not retained")

    private val rawDetails = mutableListOf<ProductDetails>()

    private fun StoreProductDetails.subscriptionOfferToken(basePlanId: String?): String? {
        val pd = raw
        val offers = pd.subscriptionOfferDetails ?: return null
        return offers.firstOrNull { basePlanId == null || it.basePlanId == basePlanId }?.offerToken
            ?: offers.firstOrNull()?.offerToken
    }
}
