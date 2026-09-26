package com.smartstudy.server.auth

import com.smartstudy.core.api.DeleteAccountRequest
import com.smartstudy.core.api.DeleteAccountResponse
import com.smartstudy.core.api.GoogleAuthRequest
import com.smartstudy.core.api.GoogleAuthResponse
import com.smartstudy.core.api.ProgressSyncRequest
import com.smartstudy.core.api.ProgressSyncResponse
import com.smartstudy.core.common.SystemTimeProvider
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.server.ads.ScanUsageStore
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.log
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Progress snapshots per user. In-memory for the reference server — exactly like
 * [com.smartstudy.server.ads.InMemoryScanUsageStore], the interface is the contract and the SQL
 * (one row per user, upsert on write, read-modify-write guarded) is documented for Postgres.
 *
 * Conflict policy: **elementwise max**. XP, streak and review counts only ever grow, so the
 * merged truth is the maximum of what any device has reported. This makes sync order irrelevant
 * and means a stale device can never clobber real progress with zeros — the failure mode that
 * makes naive last-write-wins lose student data. `updatedAt` is metadata (max), not a vote.
 */
interface ProgressSyncStore {
    suspend fun merge(userId: String, snapshot: ProgressSyncRequest): ProgressSyncRequest
    suspend fun get(userId: String): ProgressSyncRequest?

    /**
     * Deletes the account's synced progress snapshot (account deletion, `DELETE /v1/me`).
     * Returns true when a snapshot existed and was removed.
     */
    suspend fun purgeUser(userId: String): Boolean
}

class InMemoryProgressSyncStore : ProgressSyncStore {
    private val mutex = Mutex()
    private val snapshots = mutableMapOf<String, ProgressSyncRequest>()

    override suspend fun merge(userId: String, snapshot: ProgressSyncRequest): ProgressSyncRequest =
        mutex.withLock {
            val current = snapshots[userId]
            val merged = if (current == null) snapshot else snapshot.copy(
                xpTotal = maxOf(snapshot.xpTotal, current.xpTotal),
                level = maxOf(snapshot.level, current.level),
                streakDays = maxOf(snapshot.streakDays, current.streakDays),
                reviewsTotal = maxOf(snapshot.reviewsTotal, current.reviewsTotal),
                vaultCount = maxOf(snapshot.vaultCount, current.vaultCount),
                updatedAt = maxOf(snapshot.updatedAt, current.updatedAt),
                deviceName = if (snapshot.updatedAt >= current.updatedAt) {
                    snapshot.deviceName ?: current.deviceName
                } else {
                    current.deviceName
                },
            )
            snapshots[userId] = merged
            merged
        }

    override suspend fun get(userId: String): ProgressSyncRequest? = mutex.withLock { snapshots[userId] }

    override suspend fun purgeUser(userId: String): Boolean = mutex.withLock {
        snapshots.remove(userId) != null
    }
}

private fun maxOf(a: Int, b: Int): Int = if (a >= b) a else b

private fun ProgressSyncRequest.toResponse() = ProgressSyncResponse(
    xpTotal = xpTotal,
    level = level,
    streakDays = streakDays,
    reviewsTotal = reviewsTotal,
    vaultCount = vaultCount,
    updatedAt = updatedAt,
    deviceName = deviceName,
)

/**
 * Auth + sync routes.
 *
 *  - `POST v1/auth/google` — verifies the Google id_token, mints our session tokens. This is the
 *    endpoint the app's sign-in flow has been waiting for: the Google token stops being stored
 *    dead weight and becomes a real identity.
 *  - `GET/POST v1/sync/progress` — device pushes its snapshot, pulls the merged truth.
 */
fun Route.authRoutes(
    authService: AuthService,
    progressStore: ProgressSyncStore,
    clock: TimeProvider = SystemTimeProvider,
    usageStore: ScanUsageStore? = null,
) {

    post("/v1/auth/google") {
        val request = call.receive<GoogleAuthRequest>()
        val identity = authService.verifyGoogleIdToken(request.googleIdToken)
        if (identity == null) {
            call.respond(HttpStatusCode.Unauthorized, mapOf("code" to "invalid_google_token"))
            return@post
        }
        val userId = "google-${identity.subject}"
        call.respond(
            GoogleAuthResponse(
                userId = userId,
                email = identity.email,
                displayName = identity.displayName,
                accessToken = authService.issueToken(userId, TokenType.ACCESS),
                refreshToken = authService.issueToken(userId, TokenType.REFRESH),
                expiresInSeconds = ACCESS_TTL_SECONDS,
            ),
        )
    }

    post("/v1/sync/progress") {
        val userId = authenticate(call, authService)
        if (userId == null) {
            call.respond(HttpStatusCode.Unauthorized, mapOf("code" to "unauthenticated"))
            return@post
        }
        val snapshot = call.receive<ProgressSyncRequest>()
        val merged = progressStore.merge(userId, snapshot)
        call.respond(HttpStatusCode.OK, merged.toResponse())
    }

    get("/v1/sync/progress") {
        val userId = authenticate(call, authService)
        if (userId == null) {
            call.respond(HttpStatusCode.Unauthorized, mapOf("code" to "unauthenticated"))
            return@get
        }
        val snapshot = progressStore.get(userId)
        if (snapshot == null) {
            call.respond(HttpStatusCode.NotFound, mapOf("code" to "no_synced_progress"))
        } else {
            call.respond(snapshot.toResponse())
        }
    }

    /**
     * Account deletion (Play data-safety + erasure requests).
     *
     * Purges every server-side trace of the account: progress snapshot, scan-quota rows and
     * the bonus-credit ledger. **Token revocation caveat:** the HMAC session tokens carry no
     * per-user state (see [AuthService]), so existing tokens stay cryptographically valid
     * until they expire — access within an hour. Rotate `AUTH_SECRET` for instant revocation.
     * Idempotent: a repeat call still answers 200 with `already_deleted`.
     */
    delete("/v1/me") {
        val userId = authenticate(call, authService)
        if (userId == null) {
            call.respond(HttpStatusCode.Unauthorized, mapOf("code" to "unauthenticated"))
            return@delete
        }
        val request = call.receive<DeleteAccountRequest>()
        if (request.confirmPhrase.trim().uppercase() != "DELETE") {
            call.respond(HttpStatusCode.BadRequest, mapOf("code" to "confirm_phrase_required"))
            return@delete
        }

        var purgedRows = 0
        if (usageStore != null) {
            try {
                purgedRows += usageStore.purgeUser(userId)
            } catch (failure: Throwable) {
                // Never fail the request half-done: report and continue, so the client gets a
                // definite answer and can retry the row cleanup by re-running deletion.
                call.application.log.warn("purge: usage store cleanup failed: {}", failure.message)
            }
        }
        val hadProgress = try {
            progressStore.purgeUser(userId)
        } catch (failure: Throwable) {
            call.application.log.warn("purge: progress cleanup failed: {}", failure.message)
            false
        }

        call.application.log.info("account deleted: rows={} progress={}", purgedRows, hadProgress)
        call.respond(
            DeleteAccountResponse(
                status = if (hadProgress || purgedRows > 0) "deleted" else "already_deleted",
                purgeScheduledAt = Instant.ofEpochMilli(clock.now().toEpochMilli()).toString(),
            ),
        )
    }
}

const val ACCESS_TTL_SECONDS = 3600L

/** Extracts the bearer token and validates it; returns the userId or null. */
suspend fun authenticate(call: ApplicationCall, authService: AuthService): String? {
    val header = call.request.headers["Authorization"] ?: return null
    if (!header.startsWith("Bearer ", ignoreCase = true)) return null
    return authService.validateToken(header.removePrefix("Bearer ").trim())
}
