package com.smartstudy.core.network

import com.smartstudy.core.api.*

import com.smartstudy.core.ai.AiTask
import com.smartstudy.core.ai.AiUsage
import com.smartstudy.core.ai.RawCitation
import com.smartstudy.core.ai.RawClaim
import com.smartstudy.core.ai.RawFlashcard
import com.smartstudy.core.ai.RawGeneration
import com.smartstudy.core.ai.RawQuizQuestion
import com.smartstudy.core.ai.TutorTurn
import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.entitlement.QuotaSnapshot
import com.smartstudy.core.model.EntitlementSnapshot
import com.smartstudy.core.model.EntitlementSource
import com.smartstudy.core.model.GenerationProvenance
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.RemoteConfig
import com.smartstudy.core.model.ScanQuotaState
import com.smartstudy.core.model.SubscriptionTier
import com.smartstudy.core.model.UserId
import java.time.Instant
import java.time.ZoneId

/**
 * DTO → domain mapping.
 *
 * Two rules keep old clients alive against a newer server:
 *  1. **Unknown enum values degrade, they do not crash.** A server that adds a `PREMIUM_TEAM`
 *     tier must not break an installed app; it becomes the safe default (`FREE`).
 *  2. **Timestamps are parsed leniently.** A malformed instant becomes `null`/`0` rather than
 *     throwing in a mapper, because a parsing crash on the paywall screen is worse than a
 *     slightly wrong date.
 */
object ApiMappings {

    fun decodeEnum(raw: String?, fallback: PremiumFeature?): PremiumFeature? =
        PremiumFeature.entries.firstOrNull { it.serverFlag.equals(raw, ignoreCase = true) } ?: fallback

    fun decodeTier(raw: String?): SubscriptionTier =
        SubscriptionTier.entries.firstOrNull { it.serverFlag.equals(raw, ignoreCase = true) }
            ?: SubscriptionTier.FREE

    fun decodeSource(raw: String?): EntitlementSource = when (raw?.lowercase()) {
        "active_subscription" -> EntitlementSource.ACTIVE_SUBSCRIPTION
        "grace_period" -> EntitlementSource.GRACE_PERIOD
        "account_hold" -> EntitlementSource.ACCOUNT_HOLD
        "lifetime_purchase" -> EntitlementSource.LIFETIME_PURCHASE
        "cached_offline" -> EntitlementSource.CACHED_OFFLINE
        else -> EntitlementSource.NONE
    }

    /** Features are intersected with the known enum: an unknown flag is simply dropped. */
    fun decodeFeatures(raw: List<String>): Set<PremiumFeature> =
        raw.mapNotNull { flag -> PremiumFeature.entries.firstOrNull { it.serverFlag == flag } }.toSet()

    fun EntitlementResponse.toDomain(userId: UserId): EntitlementSnapshot = EntitlementSnapshot(
        userId = userId,
        tier = decodeTier(tier),
        source = decodeSource(source),
        features = decodeFeatures(features),
        issuedAtEpochMillis = System.currentTimeMillis(),
        validUntilEpochMillis = validUntilEpochMillis,
        storeExpiryTimeMillis = storeExpiryEpochMillis,
        autoRenewing = autoRenewing,
        revision = revision,
        inGracePeriod = inGracePeriod,
    )

    fun ConsumeScanResponse.toDomain(zone: ZoneId): ScanQuotaState = ScanQuotaState(
        studyDay = parseStudyDay(studyDay, zone),
        limit = limit,
        consumed = consumed,
        pendingReservations = 0,
        syncedAtEpochMillis = System.currentTimeMillis(),
    )

    /**
     * Maps to the reward-aware snapshot. `study_day` is a calendar date (not an instant), so it is
     * parsed with the user's zone rather than assumed to be UTC.
     */
    fun ConsumeScanResponse.toQuotaSnapshot(zone: ZoneId): QuotaSnapshot = QuotaSnapshot(
        studyDay = parseStudyDay(studyDay, zone),
        limit = limit,
        consumed = consumed,
        bonusScans = bonusScans,
        rewardedAdsToday = rewardedAdsToday,
        maxRewardedAdsPerDay = maxRewardedAdsPerDay,
        resetsAt = parseInstant(resetsAt) ?: Instant.now(),
    )

    fun parseStudyDay(value: String, zone: ZoneId): StudyDay =
        StudyDay(runCatching { java.time.LocalDate.parse(value) }.getOrNull() ?: java.time.LocalDate.now(zone), zone)

    fun RemoteConfigDto.toDomain(): RemoteConfig = RemoteConfig(
        freeDailyScanLimit = freeDailyScanLimit,
        maxMaterialPagesPerScan = maxMaterialPagesPerScan,
        maxMaterialBytes = maxMaterialBytes,
        tutorEnabledForFreeTier = tutorEnabledForFreeTier,
        aiProviderPrimary = aiProviderPrimary,
        minimumSupportedAppVersion = minimumSupportedAppVersion,
    )

    fun ProvenanceDto.toDomain(): GenerationProvenance = GenerationProvenance(
        provider = provider,
        model = model,
        promptTemplateId = promptTemplateId,
        promptVersion = promptVersion,
        generatedAtEpochMillis = generatedAtEpochMillis,
        contextChunkIds = contextChunkIds.map { com.smartstudy.core.model.ChunkId(it) },
        serverRequestId = null,
    )

    fun GeneratedClaimDto.toDomain(): RawClaim = RawClaim(
        id = id,
        text = text,
        citations = citations.map { RawCitation(chunkId = it.chunkId, quote = it.quote) },
        confidence = confidence,
    )

    fun List<GeneratedClaimDto>.toGeneration(
        task: AiTask,
        provenance: ProvenanceDto,
        serverRequestId: String?,
    ): RawGeneration = RawGeneration(
        task = task,
        claims = map { it.toDomain() },
        provenance = provenance.toDomain().copy(serverRequestId = serverRequestId),
        usage = AiUsage(inputTokens = provenance.inputTokens, outputTokens = provenance.outputTokens),
    )

    fun RawFlashcardDto.toDomain(): RawFlashcard = RawFlashcard(
        front = front.toDomain(),
        back = back.toDomain(),
    )

    fun RawQuizQuestionDto.toDomain(): RawQuizQuestion = RawQuizQuestion(
        stem = stem.toDomain(),
        options = options,
        correctIndex = correctIndex,
        explanation = explanation.toDomain(),
    )

    fun List<TutorTurnDto>.toDomain(): List<TutorTurn> = map {
        TutorTurn(
            role = if (it.role.equals("student", ignoreCase = true)) TutorTurn.Role.STUDENT else TutorTurn.Role.TUTOR,
            text = it.text,
        )
    }

    fun List<TutorTurn>.toDto(): List<TutorTurnDto> = map {
        TutorTurnDto(
            role = if (it.role == TutorTurn.Role.STUDENT) "student" else "tutor",
            text = it.text,
        )
    }

    fun parseInstant(value: String?): Instant? =
        value?.let { runCatching { Instant.parse(it) }.getOrNull() }

    fun parseZone(value: String?): ZoneId =
        value?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.of("UTC")
}
