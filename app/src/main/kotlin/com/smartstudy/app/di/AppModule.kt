package com.smartstudy.app.di

import android.content.Context
import androidx.room.Room
import com.smartstudy.app.BuildConfig
import com.smartstudy.app.data.ai.FirebaseAiClient
import com.smartstudy.core.ai.AiClient
import com.smartstudy.core.ai.FlashcardGenerationPipeline
import com.smartstudy.core.ai.NotesGenerationPipeline
import com.smartstudy.core.ai.QuizGenerationPipeline
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.common.SystemTimeProvider
import com.smartstudy.core.database.AccountDao
import com.smartstudy.core.database.ContentDao
import com.smartstudy.core.database.GeneratedContentDao
import com.smartstudy.core.database.ReviewDao
import com.smartstudy.core.database.StudyDatabase
import com.smartstudy.core.database.SyncQueueDao
import com.smartstudy.core.entitlement.PurchaseVerifier
import com.smartstudy.core.network.ServerAiClient
import com.smartstudy.core.network.ServerPurchaseVerifier
import com.smartstudy.core.entitlement.RewardConfirmationPolicy
import com.smartstudy.core.network.SmartStudyApi
import com.smartstudy.core.srs.FlashcardScheduler
import com.smartstudy.core.srs.Sm2Scheduler
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

/**
 * Dependency graph.
 *
 * Deliberately explicit rather than annotation-heavy: every binding here is a **boundary** the
 * architecture depends on (clock, HTTP, database, AI port, billing port, scheduler), and a
 * reviewer should be able to audit them in one screen.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    // ---- platform seams ----------------------------------------------------------------

    @Provides
    @Singleton
    fun timeProvider(): TimeProvider = SystemTimeProvider

    @Provides
    @Singleton
    fun json(): Json = Json {
        ignoreUnknownKeys = true   // a newer server must not crash an older client
        explicitNulls = false
        encodeDefaults = true
    }

    /**
     * ONE scheduler instance for the whole app.
     *
     * Review scheduling must be deterministic and identical everywhere (client, server-side
     * recomputation, export). Injecting the interface rather than using the object directly is
     * what lets premium tuning (`SchedulingConfig.ADVANCED`) be swapped in without touching
     * call sites.
     */
    @Provides
    @Singleton
    fun flashcardScheduler(): FlashcardScheduler = Sm2Scheduler

    /**
     * Token storage. Production binding: Keystore-backed encrypted preferences. The interface
     * lives in this file so tests can substitute an in-memory store without an Android context.
     */
    @Provides
    @Singleton
    fun authTokenStore(@ApplicationContext context: Context): AuthTokenStore =
        com.smartstudy.app.data.auth.EncryptedAuthTokenStore(context)

    @Provides
    @Singleton
    fun authInterceptor(tokenStore: AuthTokenStore): AuthInterceptor = AuthInterceptor(tokenStore)

    @Provides
    @Singleton
    fun tokenRefreshAuthenticator(
        tokenStore: AuthTokenStore,
        api: dagger.Lazy<SmartStudyApi>,
    ): TokenRefreshAuthenticator = TokenRefreshAuthenticator(tokenStore, api)

    // ---- database ----------------------------------------------------------------------

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): StudyDatabase =
        Room.databaseBuilder(context, StudyDatabase::class.java, StudyDatabase.NAME)
            .addMigrations(*StudyDatabase.MIGRATIONS)
            // WAL keeps the review screen responsive while a background sync writes.
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .apply {
                // A debug-only escape hatch. `schema` diffing + migration tests are the real
                // protection; this only prevents a developer from being stuck mid-refactor.
                if (BuildConfig.DEBUG) fallbackToDestructiveMigration()
            }
            .build()

    @Provides fun contentDao(db: StudyDatabase): ContentDao = db.contentDao()
    @Provides fun generatedContentDao(db: StudyDatabase): GeneratedContentDao = db.generatedContentDao()
    @Provides fun reviewDao(db: StudyDatabase): ReviewDao = db.reviewDao()
    @Provides fun accountDao(db: StudyDatabase): AccountDao = db.accountDao()
    @Provides fun syncQueueDao(db: StudyDatabase): SyncQueueDao = db.syncQueueDao()
    @Provides fun quizDao(db: StudyDatabase): com.smartstudy.core.database.QuizDao = db.quizDao()
    @Provides fun tutorChatDao(db: StudyDatabase): com.smartstudy.core.database.TutorChatDao = db.tutorChatDao()
    @Provides fun pastQuestionDao(db: StudyDatabase): com.smartstudy.core.database.PastQuestionDao = db.pastQuestionDao()

    @Provides
    @Singleton
    fun pastQuestionRepository(
        @ApplicationContext context: Context,
        dao: com.smartstudy.core.database.PastQuestionDao,
        quizDao: com.smartstudy.core.database.QuizDao,
    ): com.smartstudy.app.data.repo.PastQuestionRepository =
        com.smartstudy.app.data.repo.PastQuestionRepository(context, dao, quizDao)

    // ---- network -----------------------------------------------------------------------

    @Provides
    @Singleton
    fun okHttp(
        authInterceptor: AuthInterceptor,
        tokenRefresher: TokenRefreshAuthenticator,
    ): OkHttpClient = OkHttpClient.Builder()
        // Timeouts are generous for uploads but short for reads: a hung generation must surface
        // as a retryable error, not a spinner forever.
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor(authInterceptor)
        .authenticator(tokenRefresher)
        .addInterceptor(
            HttpLoggingInterceptor().apply {
                // BODY logging would print student material into logcat and bug reports.
                level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC
                else HttpLoggingInterceptor.Level.NONE
            },
        )
        .build()

    @Provides
    @Singleton
    fun retrofit(client: OkHttpClient, json: Json): Retrofit = Retrofit.Builder()
        .baseUrl(BuildConfig.API_BASE_URL)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    @Provides
    @Singleton
    fun api(retrofit: Retrofit): SmartStudyApi = retrofit.create(SmartStudyApi::class.java)

    /**
     * Production binding: every generation call goes through our backend.
     *
     * `BuildConfig.ALLOW_DIRECT_AI_CALLS` exists for offline development only and is `false` in
     * release; a direct-to-provider client would need a key in the APK, which is exactly what
     * this architecture forbids.
     */
    @Provides
    @Singleton
    fun aiClient(
        @ApplicationContext context: Context,
        api: SmartStudyApi,
    ): AiClient {
        // Direct Gemini (Firebase AI Logic) when the app actually has a Firebase config and the
        // build allows direct provider calls (debug). CI/clones build without google-services.json,
        // and release builds always go through the server proxy — no key, no client-side quota bypass.
        val firebaseReady = try {
            com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()
        } catch (_: Throwable) {
            false
        }
        return if (firebaseReady && BuildConfig.ALLOW_DIRECT_AI_CALLS) {
            FirebaseAiClient()
        } else {
            ServerAiClient(api)
        }
    }

    /**
     * Grounded generation pipelines: pure orchestrators over [AiClient] with no mutable state
     * (see `core/ai/GenerationPipelines.kt`), so one instance each is safe for the whole app.
     * Binding them in one place keeps grounding/retry tuning identical for every call site:
     * the Solver persists flashcards, Voice Notes writes notes plus cards, and the quiz session
     * generates multiple-choice questions.
     */
    @Provides
    @Singleton
    fun notesGenerationPipeline(aiClient: AiClient, clock: TimeProvider): NotesGenerationPipeline =
        NotesGenerationPipeline(aiClient, clock)

    @Provides
    @Singleton
    fun flashcardGenerationPipeline(aiClient: AiClient, clock: TimeProvider): FlashcardGenerationPipeline =
        FlashcardGenerationPipeline(aiClient, clock)

    @Provides
    @Singleton
    fun quizGenerationPipeline(aiClient: AiClient, clock: TimeProvider): QuizGenerationPipeline =
        QuizGenerationPipeline(aiClient, clock)

    /**
     * Bound twice on purpose: domain code depends on the port, while the rewarded-ad flow needs the
     * concrete type because the quota poll (`/v1/usage`) is not part of the purchase-verification
     * port. That keeps `PurchaseVerifier` focused on purchases.
     */
    @Provides
    @Singleton
    fun serverPurchaseVerifier(api: SmartStudyApi): ServerPurchaseVerifier = ServerPurchaseVerifier(api)

    @Provides
    @Singleton
    fun purchaseVerifier(impl: ServerPurchaseVerifier): PurchaseVerifier = impl

    /** The Play adapter behind the platform-agnostic billing port used by the purchase processor. */
    @Provides
    @Singleton
    fun billingGateway(
        impl: com.smartstudy.app.billing.PlayBillingGateway,
    ): com.smartstudy.core.entitlement.BillingGateway = impl

    /**
     * The user's IANA zone. Today it is the device zone; M2 replaces it with the zone stored on the
     * profile, because study-day boundaries and the rewarded cap must not shift when a student
     * travels or changes the device clock.
     */
    @Provides
    @Singleton
    fun zoneId(): java.time.ZoneId = java.time.ZoneId.systemDefault()

    @Provides
    @Singleton
    fun rewardedAdLedger(): com.smartstudy.core.ads.RewardedAdLedger =
        com.smartstudy.core.ads.InMemoryRewardedAdLedger()

    /**
     * How long the app waits for a server-credited reward before telling the student "shortly".
     * Bounded on purpose: six attempts spanning ~20 s covers the common case without leaving a
     * spinner on screen while AdMob retries a callback for minutes.
     */
    @Provides
    @Singleton
    fun rewardConfirmationPolicy(): RewardConfirmationPolicy = RewardConfirmationPolicy.DEFAULT

    /**
     * Ad telemetry. The debug sink keeps a bounded ring buffer for QA; production should delegate to
     * the real analytics client. Either way the property vocabulary is closed (see `AdAnalytics`),
     * so nothing here can carry study content or identifiers.
     */
    @Provides
    @Singleton
    fun adAnalyticsSink(@Named("isDebug") isDebug: Boolean): com.smartstudy.core.ads.AdAnalyticsSink =
        com.smartstudy.core.ads.DebugAdAnalyticsSink()

    /**
     * Review state: the Room-backed implementation replaced the milestone-1 stub. The port is
     * still [com.smartstudy.app.ui.review.ReviewRepository], so the screen and its tests are
     * untouched by the swap.
     */
    @Provides
    @Singleton
    fun reviewRepository(
        impl: com.smartstudy.app.data.repo.RoomReviewRepository,
    ): com.smartstudy.app.ui.review.ReviewRepository = impl

    /** Entitlement cache over Room; resolution stays in the pure `EntitlementResolver`. */
    @Provides
    @Singleton
    fun entitlementRepository(
        impl: com.smartstudy.app.data.repo.RoomEntitlementRepository,
    ): com.smartstudy.core.entitlement.EntitlementRepository = impl

    @Provides
    @Singleton
    @Named("isDebug")
    fun isDebug(): Boolean = BuildConfig.DEBUG
}

/**
 * Supplies the access token on every request except the refresh call itself.
 *
 * The token is read from [AuthTokenStore] **per request** (cheap in-memory cache in front of
 * encrypted storage) so a refresh mid-session takes effect immediately and no stale token is
 * pinned in a long-lived header.
 */
class AuthInterceptor(
    private val tokenStore: AuthTokenStore,
) : okhttp3.Interceptor {

    override fun intercept(chain: okhttp3.Interceptor.Chain): okhttp3.Response {
        val request = chain.request()
        val isRefreshCall = request.url.encodedPath.endsWith("/auth/refresh")
        val token = tokenStore.accessTokenOrNull()
        return if (token == null || isRefreshCall) {
            chain.proceed(request)
        } else {
            chain.proceed(
                request.newBuilder()
                    .header("Authorization", "Bearer $token")
                    .header("X-Client-Version", BuildConfig.VERSION_NAME)
                    .header("X-Client-Platform", "android")
                    .build(),
            )
        }
    }
}

/**
 * Refreshes an expired access token once, then replays the request.
 *
 * Using OkHttp's `Authenticator` (rather than retrying inside an interceptor) is what prevents
 * the classic refresh storm: OkHttp serialises authenticator calls per connection, and returning
 * `null` on a failed refresh stops the retry loop instead of hammering the backend.
 *
 * Refresh tokens live in [AuthTokenStore] — encrypted at rest, never in plain SharedPreferences,
 * never in a log, never in a crash report.
 */
class TokenRefreshAuthenticator(
    private val tokenStore: AuthTokenStore,
    private val api: dagger.Lazy<SmartStudyApi>,
) : okhttp3.Authenticator {

    override fun authenticate(route: okhttp3.Route?, response: okhttp3.Response): okhttp3.Request? {
        if (response.request.header("Authorization") == null) return null
        if (responseCount(response) >= 2) return null // already retried once: give up

        val refreshToken = tokenStore.refreshTokenOrNull() ?: return null
        val tokens = try {
            // Interceptors and authenticators run on OkHttp's background threads, so blocking
            // here is safe. The alternative (a suspend Authenticator) does not exist in OkHttp.
            kotlinx.coroutines.runBlocking {
                api.get().refreshToken(com.smartstudy.core.api.RefreshTokenRequest(refreshToken))
            }
        } catch (failure: Throwable) {
            tokenStore.clear() // refresh token is dead: force a clean sign-in rather than looping
            return null
        }

        tokenStore.save(tokens.accessToken, tokens.refreshToken)
        return response.request.newBuilder()
            .header("Authorization", "Bearer ${tokens.accessToken}")
            .build()
    }

    private fun responseCount(response: okhttp3.Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}

/**
 * Token storage port.
 *
 * Production implementation wraps `EncryptedSharedPreferences`/`EncryptedFile` (Android Keystore
 * backed) — bound above via `EncryptedAuthTokenStore`. It is an interface so tests can
 * substitute an in-memory store, and so the storage mechanism can move to a Keystore-wrapped
 * DataStore without touching the network layer.
 *
 * **Assumption**: `[AUTHENTICATION_METHOD]` was not supplied. The blueprint assumes our own
 * backend issues short-lived access tokens + rotating refresh tokens, with optional federated
 * sign-in (Google/Apple) as an *identity provider on top of* the same token exchange, so the
 * client never depends on a specific SDK. If Firebase Auth is chosen instead, replace this store
 * with `FirebaseAuth.currentUser.getIdToken()` and keep the rest of the graph unchanged.
 */
interface AuthTokenStore {
    fun accessTokenOrNull(): String?
    fun refreshTokenOrNull(): String?
    fun save(accessToken: String, refreshToken: String)
    fun clear()
}
