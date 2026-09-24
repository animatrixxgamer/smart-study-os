package com.smartstudy.app.data.repo

import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.AccountDao
import com.smartstudy.core.database.EntitlementCacheEntity
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.model.EntitlementSnapshot
import com.smartstudy.core.model.EntitlementSource
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.SubscriptionTier
import com.smartstudy.core.model.UserId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private const val SIM_VALIDITY_MILLIS = 24L * 60 * 60 * 1000

/**
 * Debug-only Premium simulator (see the account sheet toggle).
 *
 * It writes the **same cached snapshot row a server-verified purchase would write**
 * (`entitlement_cache`), so every premium surface downstream — quota policy, paywall gates,
 * ad suppression — exercises the exact code path production uses. Nothing else in the app
 * can tell a simulated premium from a real one; that is the point, and also why this class
 * must only ever be reachable from a debug build's UI.
 *
 * Toggling off wipes the cached snapshot, which resolves back to free (the resolver's
 * "no snapshot → free" branch). A real purchase later simply overwrites the row.
 */
@Singleton
class PremiumSimulator @Inject constructor(
    private val accountDao: AccountDao,
    private val timeProvider: TimeProvider,
) {
    /** Observable mirror of the toggle for the sheet's Switch. */
    val active: Flow<Boolean> = accountDao.observeEntitlement().map { entity ->
        entity != null && entity.tier != SubscriptionTier.FREE.name
    }

    /** Convenience for gate checks; resolves straight from the cache row. */
    @Suppress("unused")
    fun toResolved(entity: EntitlementCacheEntity?): ResolvedEntitlement =
        if (entity != null && entity.tier != SubscriptionTier.FREE.name) {
            ResolvedEntitlement(
                userId = UserId("local-user"),
                tier = SubscriptionTier.PREMIUM_MONTHLY,
                features = PremiumFeature.entries.toSet(),
                source = EntitlementSource.ACTIVE_SUBSCRIPTION,
                validUntil = java.time.Instant.ofEpochMilli(entity.validUntil),
                needsRevalidation = false,
            )
        } else {
            ResolvedEntitlement.free(UserId("local-user"))
        }

    suspend fun setEnabled(enabled: Boolean) {
        if (enabled) {
            val now = timeProvider.now()
            accountDao.cacheEntitlement(
                EntitlementCacheEntity(
                    id = 1,
                    tier = SubscriptionTier.PREMIUM_MONTHLY.name,
                    source = EntitlementSource.ACTIVE_SUBSCRIPTION.name,
                    features = PremiumFeature.entries.joinToString(",") { it.serverFlag },
                    issuedAt = now.toEpochMilli(),
                    validUntil = now.toEpochMilli() + SIM_VALIDITY_MILLIS,
                    storeExpiry = 0L,
                    autoRenewing = true,
                    inGracePeriod = false,
                    revision = "debug-simulated",
                    lastSyncedAt = now.toEpochMilli(),
                    syncFailures = 0,
                ),
            )
        } else {
            accountDao.wipeEntitlement()
        }
    }
}
