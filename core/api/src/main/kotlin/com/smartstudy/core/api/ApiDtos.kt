package com.smartstudy.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Wire contracts. Versioned by URI prefix (`/v1/...`); never rename a field in place — add a
 * new field and keep the old one until the client population has moved on.
 *
 * Rules that keep the client resilient:
 *  - every field the client can live without is optional with a documented default,
 *  - the server never sends `null` for a collection; it sends `[]`,
 *  - enums are sent as strings and decoded with a fallback so an unknown server value does not
 *    crash an old client (see `decodeEnum` in `Mappings.kt`),
 *  - no user content appears in error payloads.
 *
 * **Verify**: the real request/response shapes against the backend's generated OpenAPI spec —
 * this file is the client's view of the contract, and the two must be diffed in CI.
 */
@Serializable
data class ApiErrorDto(
    val code: String,
    /** Machine-readable, non-sensitive detail. */
    val detail: String = "",
    /** Only set for `quota_exceeded`. */
    @SerialName("limit") val limit: Int? = null,
    @SerialName("remaining") val remaining: Int? = null,
    @SerialName("resets_at") val resetsAt: String? = null,
    @SerialName("retry_after_seconds") val retryAfterSeconds: Long? = null,
    @SerialName("required_feature") val requiredFeature: String? = null,
    @SerialName("request_id") val requestId: String? = null,
)

// ---- auth ------------------------------------------------------------------------------

@Serializable
data class RefreshTokenRequest(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class AuthTokensDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresInSeconds: Long,
)

@Serializable
data class UserProfileDto(
    val id: String,
    @SerialName("display_name") val displayName: String? = null,
    val email: String? = null,
    @SerialName("zone_id") val zoneId: String = "UTC",
    @SerialName("locale") val localeTag: String = "en",
)

/** Client → server: exchange a Google id_token (from Credential Manager) for our session tokens. */
@Serializable
data class GoogleAuthRequest(@SerialName("google_id_token") val googleIdToken: String)

@Serializable
data class GoogleAuthResponse(
    @SerialName("user_id") val userId: String,
    val email: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresInSeconds: Long,
)

/** One device's progress snapshot for cross-device sync (last-write-wins by [updatedAt]). */
@Serializable
data class ProgressSyncRequest(
    @SerialName("xp_total") val xpTotal: Int,
    val level: Int,
    @SerialName("streak_days") val streakDays: Int,
    @SerialName("reviews_total") val reviewsTotal: Int,
    @SerialName("vault_count") val vaultCount: Int = 0,
    @SerialName("updated_at") val updatedAt: Long,
    @SerialName("device_name") val deviceName: String? = null,
)

@Serializable
data class ProgressSyncResponse(
    @SerialName("xp_total") val xpTotal: Int,
    val level: Int,
    @SerialName("streak_days") val streakDays: Int,
    @SerialName("reviews_total") val reviewsTotal: Int,
    @SerialName("vault_count") val vaultCount: Int = 0,
    @SerialName("updated_at") val updatedAt: Long,
    @SerialName("device_name") val deviceName: String? = null,
)

// ---- materials -------------------------------------------------------------------------

@Serializable
data class CreateMaterialRequest(
    @SerialName("client_request_id") val clientRequestId: String,
    @SerialName("subject_id") val subjectId: String,
    val title: String,
    /** CAMERA_SCAN | IMAGE_UPLOAD | PDF | PASTED_TEXT | DOCX */
    val kind: String,
    @SerialName("page_count") val pageCount: Int? = null,
    @SerialName("content_sha256") val contentSha256: String? = null,
    @SerialName("byte_size") val byteSize: Long? = null,
    @SerialName("language_tag") val languageTag: String? = null,
)

@Serializable
data class CreateMaterialResponse(
    @SerialName("material_id") val materialId: String,
    /** Presigned PUT URL. Short-lived; request a new one rather than caching it. */
    @SerialName("upload_url") val uploadUrl: String? = null,
    @SerialName("upload_expires_at") val uploadExpiresAt: String? = null,
    @SerialName("object_key") val objectKey: String? = null,
)

@Serializable
data class ExtractedChunkDto(
    val id: String,
    val ordinal: Int,
    val text: String,
    val page: Int? = null,
    @SerialName("char_start") val charStart: Int = 0,
    @SerialName("char_end") val charEnd: Int = 0,
    @SerialName("token_estimate") val tokenEstimate: Int = 0,
    /** Server-computed retrieval score for this material's query. */
    val score: Double = 0.0,
)

@Serializable
data class ExtractionResponse(
    @SerialName("material_id") val materialId: String,
    val status: String,
    val chunks: List<ExtractedChunkDto> = emptyList(),
    @SerialName("page_count") val pageCount: Int? = null,
    /** UNKNOWN | HIGH | MEDIUM | LOW — drives the "check this scan" nudge. */
    val quality: String = "UNKNOWN",
    @SerialName("detected_language") val detectedLanguage: String? = null,
)

// ---- generation ------------------------------------------------------------------------

@Serializable
data class CitationDto(
    @SerialName("chunk_id") val chunkId: String,
    val quote: String? = null,
)

@Serializable
data class GeneratedClaimDto(
    val id: String = "",
    val text: String,
    val citations: List<CitationDto> = emptyList(),
    val confidence: Double = 0.0,
)

@Serializable
data class ProvenanceDto(
    val provider: String,
    val model: String,
    @SerialName("prompt_template_id") val promptTemplateId: String,
    @SerialName("prompt_version") val promptVersion: Int,
    @SerialName("generated_at") val generatedAtEpochMillis: Long,
    @SerialName("context_chunk_ids") val contextChunkIds: List<String> = emptyList(),
    @SerialName("input_tokens") val inputTokens: Int = 0,
    @SerialName("output_tokens") val outputTokens: Int = 0,
)

/** One source chunk, sent with its text: the AI proxy is stateless (nothing is stored). */
@Serializable
data class ContextChunkDto(
    val id: String,
    val text: String,
)

@Serializable
data class GenerateNotesRequest(
    @SerialName("client_request_id") val clientRequestId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("subject_id") val subjectId: String,
    @SerialName("source_title") val sourceTitle: String,
    @SerialName("language_tag") val languageTag: String,
    @SerialName("context_chunks") val contextChunks: List<ContextChunkDto>,
    @SerialName("strict_grounding") val strictGrounding: Boolean = false,
)

@Serializable
data class GenerateNotesResponse(
    val title: String,
    val claims: List<GeneratedClaimDto>,
    val provenance: ProvenanceDto,
    @SerialName("server_request_id") val serverRequestId: String? = null,
)

@Serializable
data class GenerateFlashcardsRequest(
    @SerialName("client_request_id") val clientRequestId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("deck_name") val deckName: String,
    @SerialName("requested_card_count") val requestedCardCount: Int,
    @SerialName("language_tag") val languageTag: String,
    @SerialName("context_chunks") val contextChunks: List<ContextChunkDto>,
    @SerialName("strict_grounding") val strictGrounding: Boolean = false,
)

@Serializable
data class RawFlashcardDto(val front: GeneratedClaimDto, val back: GeneratedClaimDto)

@Serializable
data class GenerateFlashcardsResponse(
    val cards: List<RawFlashcardDto>,
    /** Server-side clamp applied for the user's tier, for honest UI. */
    @SerialName("cards_allowed") val cardsAllowed: Int,
    val provenance: ProvenanceDto,
    @SerialName("server_request_id") val serverRequestId: String? = null,
)

@Serializable
data class GenerateQuizRequest(
    @SerialName("client_request_id") val clientRequestId: String,
    @SerialName("material_id") val materialId: String,
    @SerialName("question_count") val questionCount: Int,
    val difficulty: String = "MIXED",
    @SerialName("language_tag") val languageTag: String,
    @SerialName("context_chunks") val contextChunks: List<ContextChunkDto>,
    @SerialName("strict_grounding") val strictGrounding: Boolean = false,
)

@Serializable
data class RawQuizQuestionDto(
    val stem: GeneratedClaimDto,
    val options: List<String>,
    @SerialName("correct_index") val correctIndex: Int,
    val explanation: GeneratedClaimDto,
)

@Serializable
data class GenerateQuizResponse(
    val questions: List<RawQuizQuestionDto>,
    val provenance: ProvenanceDto,
    @SerialName("server_request_id") val serverRequestId: String? = null,
)

@Serializable
data class TutorTurnDto(val role: String, val text: String)

@Serializable
data class TutorRequestDto(
    @SerialName("client_request_id") val clientRequestId: String,
    @SerialName("subject_id") val subjectId: String,
    val question: String,
    val history: List<TutorTurnDto> = emptyList(),
    @SerialName("language_tag") val languageTag: String,
    /** Grounding chunks scanned/typed in this session; the proxy stores nothing. */
    @SerialName("context_chunks") val contextChunks: List<ContextChunkDto> = emptyList(),
)

@Serializable
data class TutorResponseDto(
    val answer: GeneratedClaimDto,
    /** Server retrieval found nothing usable: the UI must label the answer as unsourced. */
    @SerialName("answered_without_sources") val answeredWithoutSources: Boolean,
    val provenance: ProvenanceDto,
    @SerialName("server_request_id") val serverRequestId: String? = null,
)

// ---- solver ----------------------------------------------------------------------------

/**
 * A photographed problem. The image is the input — deliberately **not** OCR text — so the model
 * still sees layout, diagrams, chart axes, options and handwriting.
 */
@Serializable
data class SolveImageDto(
    @SerialName("mime_type") val mimeType: String,
    /** Base64 with no `data:` prefix. Downscaled on-device; the proxy rejects oversized payloads. */
    val base64: String,
)

@Serializable
data class SolveProblemRequestDto(
    @SerialName("client_request_id") val clientRequestId: String,
    @SerialName("subject_id") val subjectId: String,
    /** Optional typed question; null when the student only photographed a page. */
    val question: String? = null,
    val image: SolveImageDto? = null,
    @SerialName("language_tag") val languageTag: String,
)

@Serializable
data class SolveProblemResponseDto(
    /** Raw solver output in the `PROBLEM / ANSWER / WORKING` layout, parsed on the client. */
    val text: String,
    val provenance: ProvenanceDto,
    @SerialName("server_request_id") val serverRequestId: String? = null,
)

// ---- quota, entitlement, billing -------------------------------------------------------

@Serializable
data class ConsumeScanRequest(
    @SerialName("client_request_id") val clientRequestId: String,
    /** ISO-8601 day in the *user's* zone, so the server and client agree on the window. */
    @SerialName("study_day") val studyDay: String,
    val timezone: String,
)

/**
 * Usage snapshot, returned by `POST /v1/usage/scan` and `GET /v1/usage`.
 *
 * `limit` already **includes** rewarded-ad bonus scans, so the client needs no separate bonus
 * concept: after an ad it simply re-fetches this and the allowance grew. Written with defaults so
 * an older server (or an older client) can omit the bonus fields without breaking the contract.
 */
@Serializable
data class ConsumeScanResponse(
    @SerialName("study_day") val studyDay: String,
    val limit: Int,
    val consumed: Int,
    val remaining: Int,
    @SerialName("resets_at") val resetsAt: String,
    /** Scans granted by rewarded ads today; `limit = base + bonus`. */
    @SerialName("bonus_scans") val bonusScans: Int = 0,
    @SerialName("rewarded_ads_today") val rewardedAdsToday: Int = 0,
    @SerialName("max_rewarded_ads_per_day") val maxRewardedAdsPerDay: Int = 0,
)

@Serializable
data class EntitlementResponse(
    val tier: String,
    val source: String,
    val features: List<String> = emptyList(),
    @SerialName("valid_until") val validUntilEpochMillis: Long,
    @SerialName("store_expiry") val storeExpiryEpochMillis: Long = 0L,
    @SerialName("auto_renewing") val autoRenewing: Boolean = false,
    @SerialName("in_grace_period") val inGracePeriod: Boolean = false,
    val revision: String = "",
)

@Serializable
data class VerifyPurchaseRequest(
    @SerialName("purchase_token") val purchaseToken: String,
    @SerialName("product_id") val productId: String,
    @SerialName("base_plan_id") val basePlanId: String? = null,
    val restored: Boolean = false,
)

@Serializable
data class VerifyPurchaseResponse(
    val status: String, // granted | pending | rejected
    val entitlement: EntitlementResponse? = null,
    @SerialName("retry_after_seconds") val retryAfterSeconds: Long? = null,
    @SerialName("failure") val failure: String? = null,
)

/** One server-controlled dashboard message (GET /v1/announcements, unauthenticated). */
@Serializable
data class AnnouncementDto(
    val id: String,
    val message: String,
    val url: String? = null,
    @SerialName("expires_at_epoch_millis") val expiresAtEpochMillis: Long = 0,
)

@Serializable
data class RemoteConfigDto(
    @SerialName("free_daily_scan_limit") val freeDailyScanLimit: Int,
    @SerialName("max_material_pages_per_scan") val maxMaterialPagesPerScan: Int,
    @SerialName("max_material_bytes") val maxMaterialBytes: Long,
    @SerialName("tutor_enabled_for_free_tier") val tutorEnabledForFreeTier: Boolean = false,
    @SerialName("ai_provider_primary") val aiProviderPrimary: String = "unset",
    @SerialName("minimum_supported_app_version") val minimumSupportedAppVersion: Int = 1,
)

// ---- account deletion (privacy requirement) --------------------------------------------

@Serializable
data class DeleteAccountRequest(
    /** Typed confirmation, so an accidental tap cannot delete an account. */
    @SerialName("confirm_phrase") val confirmPhrase: String,
)

@Serializable
data class DeleteAccountResponse(
    val status: String,
    /** When the purge completes. Legal/holding requirements may extend this. **Verify**. */
    @SerialName("purge_scheduled_at") val purgeScheduledAt: String,
)
