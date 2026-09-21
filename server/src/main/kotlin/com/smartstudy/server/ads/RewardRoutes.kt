package com.smartstudy.server.ads

import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.model.ClientRequestId
import com.smartstudy.core.network.ApiErrorDto
import com.smartstudy.core.network.ConsumeScanRequest
import com.smartstudy.core.network.ConsumeScanResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.request.queryString
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.time.Instant
import java.time.ZoneId

/** Who the request belongs to. Produced by the JWT auth middleware; never by a request body. */
fun interface SessionResolver {
    suspend fun resolve(call: ApplicationCall): Session?
}

data class Session(val userId: String, val zoneId: ZoneId, val entitlement: ResolvedEntitlement)

/**
 * Analytics hook. Implementations receive identifiers-free properties only: a placement, a
 * reason, a latency bucket. Never a user id, an ad payload or study content.
 */
fun interface ServerTelemetry {
    fun track(event: String, properties: Map<String, String>)
}

/**
 * ## Ad + usage endpoints
 *
 * ### Retry semantics (deliberate, and easy to get wrong)
 * AdMob retries a callback that does not return 2xx. Therefore:
 *  - **2xx** for verified, for duplicates, and for "cap reached" — all mean "delivered, stop
 *    resending". Replying with an error to a duplicate is the classic bug that makes AdMob hammer
 *    the endpoint forever and inflates the rejection rate.
 *  - **4xx** for a bad signature, unattributed payload or unknown account — permanent, no retry.
 *  - **5xx** only for our own failures, where a retry genuinely helps.
 *
 * The callback is unauthenticated by design: Google cannot present a student's bearer token, so
 * the **signature is the authentication**. Nothing is read or credited before it verifies.
 */
fun Route.adRoutes(
    verifier: AdMobRewardVerifier,
    ledger: BonusScanLedger,
    usage: ScanUsageService,
    sessions: SessionResolver,
    userZones: UserZoneLookup = DefaultUserZoneLookup,
    telemetry: ServerTelemetry = ServerTelemetry { _, _ -> },
    fallbackZone: ZoneId = ZoneId.of("UTC"),
) {

    route("/v1") {

        /**
         * AdMob server-side verification callback.
         *
         * Configure this URL as the rewarded ad unit's SSV endpoint in the AdMob console.
         * **Verify** the exact console steps, the required URL parameters and whether SSV must be
         * enabled per ad unit in current AdMob documentation.
         */
        get("/ads/reward-callback") {
            val startedAt = System.nanoTime()
            val rawQuery = call.request.queryString()

            when (val verification = verifier.verify(rawQuery)) {
                is RewardVerification.Rejected -> {
                    telemetry.track("reward_callback_rejected", mapOf("reason" to verification.reason.name.lowercase()))
                    call.respond(HttpStatusCode.Forbidden, ApiErrorDto(code = "invalid_signature"))
                }

                is RewardVerification.Verified -> {
                    val account = verification.callback.accountRef()
                    // Study day comes from OUR clock in the ACCOUNT's zone, never from the callback
                    // and never from a client claim, so nobody can shift their own window.
                    val zone = account?.userId?.let { userZones.zoneOf(it) } ?: fallbackZone

                    when (val credit = ledger.credit(verification.callback, zone)) {
                        is CreditResult.Credited -> {
                            telemetry.track(
                                "reward_credited",
                                mapOf(
                                    "scans" to credit.bonusScans.toString(),
                                    "ads_today" to credit.rewardedAdsToday.toString(),
                                    "network" to (verification.callback.adNetwork ?: "unknown").lowercase(),
                                    "latency_bucket" to latencyBucket(startedAt),
                                ),
                            )
                            call.respond(HttpStatusCode.OK, mapOf("status" to "credited"))
                        }

                        CreditResult.Duplicate -> {
                            telemetry.track("reward_duplicate", mapOf("latency_bucket" to latencyBucket(startedAt)))
                            // Must be 2xx so AdMob stops retrying a callback we already applied.
                            call.respond(HttpStatusCode.OK, mapOf("status" to "duplicate"))
                        }

                        is CreditResult.Rejected -> {
                            telemetry.track("reward_rejected", mapOf("reason" to credit.reason.name.lowercase()))
                            val status = when (credit.reason) {
                                CreditRejection.UNKNOWN_USER,
                                CreditRejection.UNATTRIBUTED,
                                -> HttpStatusCode.Forbidden

                                // Cap reached: terminal for today, but a retry cannot fix it.
                                CreditRejection.DAILY_CAP_REACHED,
                                CreditRejection.TRANSACTION_BELONGS_TO_OTHER_USER,
                                -> HttpStatusCode.OK
                            }
                            call.respond(status, mapOf("status" to credit.reason.name.lowercase()))
                        }
                    }
                }
            }
        }

        /**
         * Usage snapshot. **This is what the app polls after a rewarded ad** — the bonus only
         * appears here once the SSV callback has been applied, so the client never trusts the ad
         * SDK for a credit it did not earn.
         */
        get("/usage") {
            val session = sessions.resolve(call) ?: return@get call.respondUnauthenticated()
            call.respond(usage.usage(session.userId, session.zoneId).toDto())
        }

        /**
         * Atomically consumes one scan. Called before generation, and enforced here regardless of
         * what the client believes its allowance is.
         */
        post("/usage/scan") {
            val session = sessions.resolve(call) ?: return@post call.respondUnauthenticated()
            val body = runCatching { call.receive<ConsumeScanRequest>() }.getOrNull()
                ?: return@post call.respond(
                    HttpStatusCode.BadRequest,
                    ApiErrorDto(code = "invalid_request", detail = "malformed body"),
                )

            when (
                val result = usage.consume(
                    userId = session.userId,
                    zoneId = session.zoneId,
                    requestId = ClientRequestId(body.clientRequestId),
                    entitlement = session.entitlement,
                )
            ) {
                is Outcome.Success -> call.respond(result.value.toDto())

                is Outcome.Failure -> when (val error = result.error) {
                    is AppError.QuotaExceeded -> call.respond(
                        HttpStatusCode.TooManyRequests,
                        ApiErrorDto(
                            code = "quota_exceeded",
                            detail = error.message,
                            limit = error.limit,
                            remaining = 0,
                            resetsAt = Instant.ofEpochMilli(error.resetsAtEpochMillis).toString(),
                        ),
                    )

                    else -> call.respond(
                        HttpStatusCode.InternalServerError,
                        ApiErrorDto(code = "server_error"),
                    )
                }
            }
        }
    }
}

private fun ServerQuotaSnapshot.toDto() = ConsumeScanResponse(
    studyDay = studyDayKey,
    limit = effectiveLimit,
    consumed = consumed,
    remaining = remaining,
    resetsAt = resetsAt.toString(),
    bonusScans = bonusScans,
    rewardedAdsToday = rewardedAdsToday,
    maxRewardedAdsPerDay = maxRewardedAdsPerDay,
)

private suspend fun ApplicationCall.respondUnauthenticated() =
    respond(HttpStatusCode.Unauthorized, ApiErrorDto(code = "unauthenticated"))

/** Buckets, not raw timings: enough to alert on, nothing that fingerprints a session. */
private fun latencyBucket(startedAtNanos: Long): String {
    val millis = (System.nanoTime() - startedAtNanos) / 1_000_000
    return when {
        millis < 100 -> "lt_100ms"
        millis < 500 -> "lt_500ms"
        millis < 2_000 -> "lt_2s"
        else -> "gte_2s"
    }
}
