package com.smartstudy.server

import com.smartstudy.core.common.SystemTimeProvider
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.server.ads.AdMobRewardVerifier
import com.smartstudy.server.ads.BonusScanLedger
import com.smartstudy.server.ads.HttpAdMobVerificationKeySource
import com.smartstudy.server.ads.InMemoryScanUsageStore
import com.smartstudy.server.ads.ScanUsageService
import com.smartstudy.server.ads.ScanUsageStore
import com.smartstudy.server.ads.ServerAdConfig
import com.smartstudy.server.ads.ServerTelemetry
import com.smartstudy.server.ads.Session
import com.smartstudy.server.ads.UserZoneLookup
import com.smartstudy.server.ads.adRoutes
import com.smartstudy.server.ai.aiProxyRoutes
import com.smartstudy.server.auth.authRoutes
import com.smartstudy.server.question.questionBankRoutes
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.time.ZoneId

private val log = LoggerFactory.getLogger("SmartStudyServer")

/**
 * Reference server. Deliberately small: the interesting parts are the reward verification, the
 * quota enforcement and the shared domain code — not a bespoke web framework layer.
 *
 * ### Configuration (environment only; nothing secret is committed)
 * | Variable | Purpose |
 * |---|---|
 * | `PORT` | listen port (default 8080) |
 * | `ADMOB_SSV_KEYS_URL` | AdMob verification-key endpoint; **Verify** the current URL |
 * | `ADMOB_REWARDED_UNIT_IDS` | comma-separated unit ids we accept callbacks for |
 * | `BASE_FREE_DAILY_SCANS`, `REWARDED_SCANS_PER_AD`, `MAX_REWARDED_ADS_PER_DAY` | ad/quota policy |
 *
 * ### Not implemented here (M2/M3 work, but you need them before launch)
 *  - real JWT auth + the account/entitlement lookup behind [Session],
 *  - the Postgres [ScanUsageStore] (the SQL it must run is documented on the interface),
 *  - `POST /v1/usage/scan` idempotency records keyed on `client_request_id`,
 *  - AI generation endpoints and their own quota consumption,
 *  - Play purchase verification.
 */
fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0") { module() }.start(wait = true)
}

fun Application.module(
    clock: TimeProvider = SystemTimeProvider,
    usageStore: ScanUsageStore? = null,
    adConfig: ServerAdConfig = ServerAdConfig(
        baseFreeDailyScans = System.getenv("BASE_FREE_DAILY_SCANS")?.toIntOrNull() ?: 10,
        rewardedScansPerAd = System.getenv("REWARDED_SCANS_PER_AD")?.toIntOrNull() ?: 2,
        maxRewardedAdsPerDay = System.getenv("MAX_REWARDED_ADS_PER_DAY")?.toIntOrNull() ?: 3,
    ),
    telemetry: ServerTelemetry = ServerTelemetry { event, properties ->
        // Structured, identifier-free. Ship these to your metrics backend; never log user ids.
        log.info("ad_event={} {}", event, properties)
    },
    userZones: UserZoneLookup = UserZoneLookup { null },
    sessionResolver: (suspend (io.ktor.server.application.ApplicationCall) -> Session?)? = null,
) {
    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
                explicitNulls = false
            },
        )
    }

    install(StatusPages) {
        exception<Throwable> { call, cause ->
            // Never leak internals to a caller; log a correlation id instead.
            log.error("unhandled error", cause)
            call.respond(HttpStatusCode.InternalServerError, mapOf("code" to "server_error"))
        }
    }

    val store = usageStore ?: InMemoryScanUsageStore().also {
        log.warn(
            "Using the in-memory usage store. Fine for development; replace with Postgres before " +
                "running more than one replica — the quota limit is only as strong as this store.",
        )
    }

    val keysUrl = System.getenv("ADMOB_SSV_KEYS_URL")
        ?: "https://gstatic.com/admob/reward/verifier-keys.json" // Verify this URL in AdMob docs

    val http = HttpClient(CIO)
    val verifier = AdMobRewardVerifier(
        keySource = HttpAdMobVerificationKeySource(
            keysUrl = keysUrl,
            fetch = { url -> http.get(url).bodyAsText() },
            clock = clock,
        ),
        clock = clock,
    )
    val ledger = BonusScanLedger(store = store, clock = clock, config = adConfig)
    val usage = ScanUsageService(store = store, ledger = ledger, clock = clock, config = adConfig)

    // Auth + cross-device progress sync. AUTH_SECRET (alias: JWT_SECRET) must be FIXED in
    // production — rotating it signs every issued session out. A fresh random value per boot
    // keeps dev running (tokens invalidate on restart, which is honest for dev) with a warning.
    val authSecret = (System.getenv("AUTH_SECRET") ?: System.getenv("JWT_SECRET"))
        ?.let { java.util.Base64.getDecoder().decode(it) }
        ?: javax.crypto.KeyGenerator.getInstance("HmacSHA256")
            .apply { init(256) }
            .generateKey()
            .encoded
            .also {
                log.warn(
                    "AUTH_SECRET (or JWT_SECRET) is not set: using a random per-boot secret — " +
                        "issued tokens will not survive a restart. Set it in production: " +
                        "openssl rand -base64 48",
                )
            }
    val authService = com.smartstudy.server.auth.AuthService(
        httpClient = http,
        clock = clock,
        androidClientId = System.getenv("GOOGLE_ANDROID_CLIENT_ID"),
        authSecret = authSecret,
    )
    val progressStore: com.smartstudy.server.auth.ProgressSyncStore =
        com.smartstudy.server.auth.InMemoryProgressSyncStore()

    // The AI proxy: our Gemini key lives ONLY here. Without it the AI endpoints answer 502
    // honestly (the app falls back to its error UI) — the server itself still boots.
    val geminiApiKey = System.getenv("GEMINI_API_KEY")
    if (geminiApiKey.isNullOrBlank()) {
        log.warn("GEMINI_API_KEY is not set: /v1/generate/* and /v1/tutor/ask will answer 502")
    }
    val geminiGateway = com.smartstudy.server.ai.GeminiGateway(
        httpClient = http,
        apiKey = geminiApiKey.orEmpty(),
        model = System.getenv("AI_MODEL") ?: "gemini-2.0-flash",
    )
    val aiLimiter = com.smartstudy.server.ai.RateLimiter(
        maxRequestsPerMinute = System.getenv("AI_RATE_PER_MINUTE")?.toIntOrNull() ?: 12,
        clock = clock,
    )
    val announcements = com.smartstudy.server.announcements.AnnouncementService(clock = clock)

    routing {
        get("/health") { call.respond(mapOf("status" to "ok")) }

        adRoutes(
            verifier = verifier,
            ledger = ledger,
            usage = usage,
            sessions = com.smartstudy.server.ads.SessionResolver { call ->
                // Placeholder: replace with the JWT middleware. Returning null makes every
                // authenticated route answer 401 rather than inventing an identity.
                sessionResolver?.invoke(call)
            },
            userZones = userZones,
            telemetry = telemetry,
            fallbackZone = ZoneId.of("UTC"),
        )

        authRoutes(
            authService = authService,
            progressStore = progressStore,
            clock = clock,
            usageStore = store,
        )

        aiProxyRoutes(
            gateway = geminiGateway,
            limiter = aiLimiter,
            clock = clock,
            authService = authService,
        )

        questionBankRoutes()

        // Server-controlled dashboard messages: content lives in the ANNOUNCEMENTS env var,
        // so ops can change what users see without an app update or a code deploy.
        get("/v1/announcements") {
            call.respond(announcements.current())
        }
    }
}

/** Convenience for tests: a session with no premium features. */
internal fun freeSession(userId: String, zoneId: ZoneId = ZoneId.of("UTC")) = Session(
    userId = userId,
    zoneId = zoneId,
    entitlement = ResolvedEntitlement.free(com.smartstudy.core.model.UserId(userId)),
)
