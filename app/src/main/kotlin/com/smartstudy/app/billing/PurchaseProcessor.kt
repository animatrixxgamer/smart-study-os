package com.smartstudy.app.billing

import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.AccountDao
import com.smartstudy.core.database.PurchaseTokenEntity
import com.smartstudy.core.entitlement.BillingGateway
import com.smartstudy.core.entitlement.PurchaseEntitlementRules
import com.smartstudy.core.entitlement.PurchaseEvent
import com.smartstudy.core.entitlement.PurchaseEventDeduplicator
import com.smartstudy.core.entitlement.PurchaseVerifier
import com.smartstudy.core.entitlement.StorePurchase
import com.smartstudy.core.entitlement.VerificationResult
import com.smartstudy.core.entitlement.EntitlementRepository
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The rules engine between a store purchase and premium access.
 *
 * Pipeline for every purchase, exactly once (dedupe key survives cold starts via the
 * `purchase_tokens` table):
 *
 * ```
 * store event → shouldVerify? → server verify ─┬─ granted  → cache snapshot → persist token → acknowledge
 *                                              ├─ pending  → persist token (unverified) → "confirming" UI
 *                                              └─ rejected → REVOKED ⇒ markTokenRevoked (access ends now)
 * ```
 *
 * Nothing here grants access directly — only the server-verified snapshot cached via
 * [EntitlementRepository] does. Acknowledgement happens **after** the grant, so a purchase we
 * cannot honour is refunded by the store instead of silently kept.
 */
@Singleton
class PurchaseProcessor @Inject constructor(
    private val gateway: BillingGateway,
    private val verifier: PurchaseVerifier,
    private val entitlementRepository: EntitlementRepository,
    private val accountDao: AccountDao,
    private val timeProvider: TimeProvider,
) {

    private val _state = MutableStateFlow<PurchaseUiState>(PurchaseUiState.Idle)
    val state: StateFlow<PurchaseUiState> = _state.asStateFlow()

    /**
     * In-memory for this session; the durable dedupe ledger is `purchase_tokens.last_event_key`,
     * checked in [alreadyProcessed] before any server call.
     */
    private val deduplicator = PurchaseEventDeduplicator()

    /**
     * Stable, non-reversible account identifier sent with the purchase so the store and the
     * server can bind the purchase to *this* account. **Assumption (auth pending):** derived
     * from the local identity; sign-in replaces the seed.
     */
    suspend fun obfuscatedAccountId(): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("local-user".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(64)
    }

    /** Restore path: runs on every paywall open and after "Restore purchases". */
    suspend fun processRestoredPurchases() {
        when (val active = gateway.queryActivePurchases()) {
            is com.smartstudy.core.common.Outcome.Failure -> {
                _state.value = PurchaseUiState.Failed(retryable = true, detail = "Could not reach the store")
            }

            is com.smartstudy.core.common.Outcome.Success -> {
                val purchases = active.value
                val pending = purchases.filter { it.state == com.smartstudy.core.entitlement.StorePurchaseState.PENDING }
                if (pending.isNotEmpty()) {
                    _state.value = PurchaseUiState.Pending
                }
                purchases
                    .filter { it.state == com.smartstudy.core.entitlement.StorePurchaseState.PURCHASED }
                    .forEach { handlePurchase(it) }
                if (pending.isEmpty() && _state.value is PurchaseUiState.Idle) {
                    _state.value = PurchaseUiState.Idle
                }
            }
        }
    }

    /** Handles one purchase event (from the flow or the restore query). */
    suspend fun handlePurchase(purchase: StorePurchase) {
        if (!PurchaseEntitlementRules.shouldVerify(purchase, deduplicator)) return
        if (alreadyProcessed(purchase)) return

        _state.value = PurchaseUiState.Verifying
        // verify() returns Outcome<VerificationResult>: a transport failure is retryable, while
        // the inner result carries the store's own verdict (granted / pending / rejected).
        when (val verificationOutcome = verifier.verify(
            userId = com.smartstudy.core.model.UserId("local-user"),
            purchaseToken = purchase.purchaseToken,
            productId = purchase.productId,
            restored = purchase.restored,
        )) {
            is com.smartstudy.core.common.Outcome.Failure -> {
                _state.value = PurchaseUiState.Failed(retryable = true, detail = "Could not reach the verifier")
            }

            is com.smartstudy.core.common.Outcome.Success -> when (val verification = verificationOutcome.value) {
                is VerificationResult.Granted -> {
                    entitlementRepository.cacheSnapshot(verification.snapshot)
                    persistToken(purchase, verified = true, eventKey = purchase.eventKey)
                    // Acknowledge only after the grant: an unacknowledged purchase is refunded by
                    // the store, which is the correct outcome if we could not honour it.
                    if (PurchaseEntitlementRules.needsAcknowledgement(purchase, verification)) {
                        gateway.acknowledgePurchase(purchase.purchaseToken)
                    }
                    _state.value = PurchaseUiState.Granted
                }

                is VerificationResult.Pending -> {
                    persistToken(purchase, verified = false, eventKey = purchase.eventKey)
                    _state.value = PurchaseUiState.Pending
                }

                is VerificationResult.Rejected -> {
                    if (verification.reason == com.smartstudy.core.entitlement.VerificationFailure.REVOKED) {
                        entitlementRepository.markTokenRevoked(purchase.purchaseToken)
                    }
                    _state.value = PurchaseUiState.Failed(
                        retryable = verification.reason ==
                            com.smartstudy.core.entitlement.VerificationFailure.VERIFIER_UNAVAILABLE,
                        detail = verification.detail,
                    )
                }
            }
        }
    }

    /** Consumes the granted state after the UI has shown it. */
    fun consumeTerminalState() {
        if (_state.value is PurchaseUiState.Granted || _state.value is PurchaseUiState.Failed) {
            _state.value = PurchaseUiState.Idle
        }
    }

    private suspend fun alreadyProcessed(purchase: StorePurchase): Boolean =
        accountDao.purchaseTokens().any { it.token == purchase.purchaseToken && it.lastEventKey == purchase.eventKey }

    private suspend fun persistToken(purchase: StorePurchase, verified: Boolean, eventKey: String) {
        accountDao.upsertPurchaseToken(
            PurchaseTokenEntity(
                token = purchase.purchaseToken,
                productId = purchase.productId,
                basePlanId = purchase.basePlanId,
                purchaseTime = purchase.purchaseTimeMillis,
                expiryTime = purchase.expiryTimeMillis,
                acknowledged = purchase.acknowledged,
                revoked = false,
                verifiedAt = if (verified) timeProvider.now().toEpochMilli() else null,
                lastEventKey = eventKey,
            ),
        )
    }
}

/** What the paywall should render while purchases are in flight. */
sealed interface PurchaseUiState {
    data object Idle : PurchaseUiState

    /** Server verification in progress; keep the student on a "confirming" state, not a paywall. */
    data object Verifying : PurchaseUiState

    /** Real purchase, unfinished payment (cash/bank/carrier billing): never re-prompt to buy. */
    data object Pending : PurchaseUiState

    /** Server-verified and acknowledged. The paywall's job is done. */
    data object Granted : PurchaseUiState

    data class Failed(val retryable: Boolean, val detail: String) : PurchaseUiState
}
