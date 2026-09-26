package com.smartstudy.app.data.repo

import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.AccountDao
import com.smartstudy.core.database.EntitlementCacheEntity
import com.smartstudy.core.database.PurchaseTokenEntity
import com.smartstudy.core.entitlement.EntitlementRepository
import com.smartstudy.core.entitlement.LocalEntitlementCache
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.entitlement.EntitlementResolver
import com.smartstudy.core.model.EntitlementSnapshot
import com.smartstudy.core.model.EntitlementSource
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.SubscriptionTier
import com.smartstudy.core.model.UserId
import com.smartstudy.core.network.ServerPurchaseVerifier
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Room-cached [EntitlementRepository].
 *
 * The trust model is unchanged from the blueprint: **only a server-issued snapshot grants
 * premium**; this class makes that snapshot *durable and observable*. All resolution logic
 * (fresh / offline-tolerant / revoked / pending precedence) stays in the pure
 * [EntitlementResolver], so it remains unit-testable without a database.
 *
 * Note on [observe]: it reflects the cached snapshot live, but revocation is picked up by
 * [localCache] (used by `EntitlementGate` and every access decision) — revoked tokens are
 * checked there on each decision, so a revoke takes effect on the next gate check without
 * waiting for a new snapshot.
 */
@Singleton
class RoomEntitlementRepository @Inject constructor(
    private val accountDao: AccountDao,
    private val server: ServerPurchaseVerifier,
    private val timeProvider: TimeProvider,
) : EntitlementRepository {

    /** **Assumption (auth milestone pending):** single local identity, as everywhere else. */
    private val userId = UserId("local-user")

    override fun observe(): Flow<ResolvedEntitlement> =
        accountDao.observeEntitlement().map { entity ->
            val snapshot = entity?.toSnapshot(userId)
            EntitlementResolver.resolve(
                cache = LocalEntitlementCache(
                    userId = userId,
                    snapshot = snapshot,
                    revokedTokens = emptySet(), // live revocation is handled in localCache()
                    pendingTokens = emptySet(),
                    lastSyncedAt = entity?.let { java.time.Instant.ofEpochMilli(it.lastSyncedAt) },
                    consecutiveSyncFailures = entity?.syncFailures ?: 0,
                ),
                now = timeProvider.now(),
            )
        }

    override suspend fun refresh(): Outcome<ResolvedEntitlement> {
        val refreshed = server.fetchEntitlement(userId)
        return when (refreshed) {
            is Outcome.Success -> {
                cacheSnapshot(refreshed.value)
                Outcome.Success(resolveNow())
            }

            is Outcome.Failure -> {
                // Keep the cache as-is (the resolver decides staleness); surface the failure so
                // callers can show "working offline" rather than pretending it refreshed.
                accountDao.entitlement()?.let { cached ->
                    accountDao.cacheEntitlement(cached.copy(syncFailures = cached.syncFailures + 1))
                }
                Outcome.Failure(refreshed.error)
            }
        }
    }

    override suspend fun cacheSnapshot(snapshot: EntitlementSnapshot): Outcome<Unit> = try {
        accountDao.cacheEntitlement(
            EntitlementCacheEntity(
                id = 1,
                tier = snapshot.tier.name,
                source = snapshot.source.name,
                features = snapshot.features.joinToString(",") { it.serverFlag },
                issuedAt = snapshot.issuedAtEpochMillis,
                validUntil = snapshot.validUntilEpochMillis,
                storeExpiry = snapshot.storeExpiryTimeMillis,
                autoRenewing = snapshot.autoRenewing,
                inGracePeriod = snapshot.inGracePeriod,
                revision = snapshot.revision,
                lastSyncedAt = timeProvider.now().toEpochMilli(),
                syncFailures = 0,
            ),
        )
        Outcome.Success(Unit)
    } catch (failure: Throwable) {
        Outcome.Failure(
            com.smartstudy.core.common.AppError.Storage("Entitlement cache write failed: ${failure.message}", failure),
        )
    }

    override suspend fun markTokenRevoked(token: String): Outcome<Unit> = try {
        accountDao.markRevoked(token)
        Outcome.Success(Unit)
    } catch (failure: Throwable) {
        Outcome.Failure(
            com.smartstudy.core.common.AppError.Storage("Revoke mark failed: ${failure.message}", failure),
        )
    }

    override suspend fun markTokenPending(token: String, pending: Boolean): Outcome<Unit> = try {
        accountDao.purchaseTokens()
            .firstOrNull { it.token == token }
            ?.let { existing ->
                accountDao.upsertPurchaseToken(
                    if (pending) {
                        // Not yet verified with the server: clear the verification stamp.
                        existing.copy(verifiedAt = null)
                    } else {
                        existing.copy(verifiedAt = timeProvider.now().toEpochMilli())
                    },
                )
            }
        Outcome.Success(Unit)
    } catch (failure: Throwable) {
        Outcome.Failure(
            com.smartstudy.core.common.AppError.Storage("Pending mark failed: ${failure.message}", failure),
        )
    }

    override suspend fun localCache(): LocalEntitlementCache {
        val entity = accountDao.entitlement()
        val tokens = accountDao.purchaseTokens()
        return LocalEntitlementCache(
            userId = userId,
            snapshot = entity?.toSnapshot(userId),
            revokedTokens = tokens.filter { it.revoked }.map { it.token }.toSet(),
            // Seen locally but never confirmed by the server = pending.
            pendingTokens = tokens.filter { !it.revoked && it.verifiedAt == null }.map { it.token }.toSet(),
            lastSyncedAt = entity?.let { java.time.Instant.ofEpochMilli(it.lastSyncedAt) },
            consecutiveSyncFailures = entity?.syncFailures ?: 0,
        )
    }

    override suspend fun wipeLocalEntitlements(): Outcome<Unit> = try {
        accountDao.wipeAccountTables()
        Outcome.Success(Unit)
    } catch (failure: Throwable) {
        Outcome.Failure(
            com.smartstudy.core.common.AppError.Storage("Entitlement wipe failed: ${failure.message}", failure),
        )
    }

    private suspend fun resolveNow(): ResolvedEntitlement =
        EntitlementResolver.resolve(localCache(), timeProvider.now())

    private fun EntitlementCacheEntity.toSnapshot(userId: UserId): EntitlementSnapshot? = try {
        EntitlementSnapshot(
            userId = userId,
            tier = SubscriptionTier.valueOf(tier),
            source = EntitlementSource.valueOf(source),
            features = features.split(',').filter { it.isNotBlank() }
                .mapNotNull { flag -> PremiumFeature.entries.firstOrNull { it.serverFlag == flag } }
                .toSet(),
            issuedAtEpochMillis = issuedAt,
            validUntilEpochMillis = validUntil,
            storeExpiryTimeMillis = storeExpiry,
            autoRenewing = autoRenewing,
            revision = revision,
            inGracePeriod = inGracePeriod,
        )
    } catch (failure: IllegalArgumentException) {
        // Unknown enum name from an older build: fail to free rather than crash on launch.
        null
    }
}
