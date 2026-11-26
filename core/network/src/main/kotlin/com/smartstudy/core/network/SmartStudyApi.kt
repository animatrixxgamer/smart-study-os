package com.smartstudy.core.network

import com.smartstudy.core.api.*

import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.ErrorKey
import com.smartstudy.core.common.Outcome
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * The single backend surface. Versioned in the path (`/v1`).
 *
 * ## Design notes
 *  - **No AI provider SDK is used on the client.** `/v1/generate/...` (notes, flashcards, quiz)
 *    and `/v1/tutor/ask` are our
 *    own endpoints; the provider key lives only on the server. This is what makes the free-tier
 *    limit enforceable, protects the key from APK extraction, and lets us swap models freely.
 *  - **Quota is consumed server-side** (`/v1/usage/scan`) *before* the provider call. The client
 *    calls it first so it can fail fast and show an honest message, but the server would apply
 *    the same limit even if the client skipped it.
 *  - **Presigned uploads** (`upload_url` in [CreateMaterialResponse]) keep large documents off
 *    our API and let the client stream them with resume support.
 *  - Auth headers are added by an `Interceptor`, never per-call, so a single place owns token
 *    refresh + `401` retry.
 */
interface SmartStudyApi {

    // ---- session -----------------------------------------------------------------------

    @POST("v1/auth/refresh")
    suspend fun refreshToken(@Body body: RefreshTokenRequest): AuthTokensDto

    /** Exchanges a verified Google id_token for our session tokens. */
    @POST("v1/auth/google")
    suspend fun exchangeGoogleToken(@Body body: GoogleAuthRequest): GoogleAuthResponse

    /** Pushes this device's progress snapshot and returns the merged truth. */
    @POST("v1/sync/progress")
    suspend fun pushProgress(@Body body: ProgressSyncRequest): ProgressSyncResponse

    /** Pulls the merged progress across devices (404 before the first push). */
    @GET("v1/sync/progress")
    suspend fun pullProgress(): ProgressSyncResponse

    @GET("v1/me")
    suspend fun currentUser(): UserProfileDto

    /** Deletes the account and schedules the data purge. Irreversible; requires typed consent. */
    @DELETE("v1/me")
    suspend fun deleteAccount(@Body body: DeleteAccountRequest): DeleteAccountResponse

    /** Kill switches, tier limits and provider selection — fetched on every cold start. */
    @GET("v1/config")
    suspend fun remoteConfig(): RemoteConfigDto

    /** Server-controlled dashboard messages (news, tips, incident notes). Unauthenticated. */
    @GET("v1/announcements")
    suspend fun announcements(): List<AnnouncementDto>

    // ---- materials + extraction --------------------------------------------------------

    @POST("v1/materials")
    suspend fun createMaterial(@Body body: CreateMaterialRequest): CreateMaterialResponse

    /**
     * Kicks off (or fetches) server-side extraction. Idempotent for a given material id, so the
     * client may poll it after a crash without duplicating work.
     */
    @POST("v1/materials/{materialId}/extract")
    suspend fun extractMaterial(@Path("materialId") materialId: String): ExtractionResponse

    @GET("v1/materials/{materialId}/extraction")
    suspend fun extractionStatus(@Path("materialId") materialId: String): ExtractionResponse

    // ---- generation --------------------------------------------------------------------

    @POST("v1/generate/notes")
    suspend fun generateNotes(@Body body: GenerateNotesRequest): GenerateNotesResponse

    @POST("v1/generate/flashcards")
    suspend fun generateFlashcards(@Body body: GenerateFlashcardsRequest): GenerateFlashcardsResponse

    @POST("v1/generate/quiz")
    suspend fun generateQuiz(@Body body: GenerateQuizRequest): GenerateQuizResponse

    @POST("v1/tutor/ask")
    suspend fun askTutor(@Body body: TutorRequestDto): TutorResponseDto

    /**
     * Solves a photographed or typed problem. The photo rides inline as base64: the proxy never
     * runs OCR, so the model keeps the page's layout, diagrams and options.
     */
    @POST("v1/solve")
    suspend fun solveProblem(@Body body: SolveProblemRequestDto): SolveProblemResponseDto

    // ---- usage + entitlement -----------------------------------------------------------

    /** Atomically consumes one scan from the user's daily allowance. */
    @POST("v1/usage/scan")
    suspend fun consumeScan(@Body body: ConsumeScanRequest): ConsumeScanResponse

    /**
     * Current usage without consuming anything.
     *
     * This is the endpoint the app polls after a rewarded ad: the bonus scan is credited by
     * AdMob's signed server callback, so the app learns about it here — never from the ad SDK.
     */
    @GET("v1/usage")
    suspend fun usage(): ConsumeScanResponse

    @GET("v1/entitlement")
    suspend fun entitlement(): EntitlementResponse

    /** Server-side Play purchase verification; the only path that can grant premium. */
    @POST("v1/billing/verify")
    suspend fun verifyPurchase(@Body body: VerifyPurchaseRequest): VerifyPurchaseResponse
}

/**
 * Translates transport failures into the typed [AppError] taxonomy.
 *
 * The server's error body carries a machine-readable `code` plus non-sensitive detail; the
 * client switches on the code, never on the message text.
 */
object ApiErrors {

    private val json = Json { ignoreUnknownKeys = true }

    fun Throwable.toAppError(): AppError = when (this) {
        is UnknownHostException -> AppError.Network("No route to host", this)
        is SocketTimeoutException -> AppError.Timeout("Request timed out", this)
        is IOException -> AppError.Network("Transport failure", this)
        is HttpException -> fromHttp(this)
        else -> AppError.Unknown("Unhandled API failure: ${this::class.simpleName}", this)
    }

    private fun fromHttp(exception: HttpException): AppError {
        val body = runCatching {
            exception.response()?.errorBody()?.string()?.let { json.decodeFromString(ApiErrorDto.serializer(), it) }
        }.getOrNull()

        return when (exception.code()) {
            401 -> AppError.Unauthenticated()
            403 -> AppError.Forbidden(body?.detail ?: "Forbidden")
            404 -> AppError.NotFound(body?.detail ?: "Not found")
            409 -> AppError.Conflict(body?.detail ?: "Conflict")
            422 -> AppError.InvalidInput(body?.detail ?: "invalid_request", body?.detail ?: "Invalid request")
            429 -> when (body?.code) {
                "quota_exceeded" -> AppError.QuotaExceeded(
                    limit = body.limit ?: 0,
                    resetsAtEpochMillis = body.resetsAt?.let { parseInstantMillis(it) } ?: 0L,
                    message = body.detail.ifBlank { "Daily allowance used" },
                )

                else -> AppError.RateLimited(body?.retryAfterSeconds ?: 30)
            }

            else -> when (body?.code) {
                "upgrade_required" -> AppError.UpgradeRequired(body.detail)
                "content_rejected" -> AppError.AiProvider("Provider rejected the content: ${body.detail}")
                "ungrounded_output" -> AppError.UngroundedOutput(coverage = 0.0, message = body.detail)
                "unsupported_document" -> AppError.UnsupportedDocument(body.detail)
                "purchase_revoked" -> AppError.Billing(ErrorKey.PURCHASE_REVOKED, body.detail)
                "purchase_pending" -> AppError.Billing(ErrorKey.PURCHASE_PENDING, body.detail)
                "unauthenticated" -> AppError.Unauthenticated(body.detail)
                else -> if (exception.code() >= 500) {
                    AppError.AiProvider("Server error ${exception.code()}", exception)
                } else {
                    AppError.Unknown("HTTP ${exception.code()} code=${body?.code}", exception)
                }
            }
        }
    }

    private fun parseInstantMillis(value: String): Long =
        runCatching { java.time.Instant.parse(value).toEpochMilli() }.getOrDefault(0L)
}

/**
 * Runs an API call and converts any failure into [Outcome.Failure].
 *
 * Cancellation is **always** rethrown: a coroutine cancelled because the student left the screen
 * must not be turned into a user-visible error.
 */
internal suspend fun <T> safeApiCall(block: suspend () -> T): Outcome<T> = try {
    Outcome.Success(block())
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (failure: Throwable) {
    // toAppError is a member extension of ApiErrors; safeApiCall is file-top-level.
    Outcome.Failure(with(ApiErrors) { failure.toAppError() })
}
