package com.smartstudy.server.ads

import com.smartstudy.core.common.TimeProvider
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * ## AdMob rewarded-ad server-side verification (SSV)
 *
 * When a student finishes a rewarded ad, **Google calls this server directly** — not the app. The
 * callback carries the ad's details plus a signature made with one of Google's verification keys.
 * Only after this verifier accepts the callback does the bonus get credited.
 *
 * ### Why the reward cannot be granted on the device
 * `onUserEarnedReward` runs in our own process. Anyone with a debugger, a patched APK or an
 * instrumented emulator can call it in a loop. Because a "scan" spends real money on the AI
 * provider, a forgeable reward is an **unbounded cost bug**, not merely lost ad revenue. The
 * device's only job is to *ask* for a re-sync; the server decides.
 *
 * ### What the signature actually covers
 * Only the parameters that appear **before** `&signature=` are signed. This verifier therefore
 * parses exclusively from the signed portion and ignores anything after it: otherwise an attacker
 * could append `&reward_amount=9999` or a different `custom_data` to a genuine callback and have
 * it pass signature checks. That single ordering rule is the difference between verified and
 * merely plausible.
 *
 * ### Cold-start, replay and time
 *  - Signature checked against Google's published verification keys, fetched once and cached.
 *  - `timestamp` must be inside [maxAgeSeconds] of server time (bounded replay window).
 *  - Idempotency is enforced downstream by `transaction_id` (see [BonusScanLedger]), so a
 *    replayed-but-never-seen callback is the only case the timestamp window exists to stop.
 *
 * ### Verify before launch (I cannot confirm these from here)
 *  1. The exact signature algorithm and encoding (DER vs raw `r‖s`), and the signed content
 *     boundary. This file implements `SHA256withECDSA` over the signed query string with a
 *     raw-signature fallback; confirm against the current AdMob SSV documentation and sample.
 *  2. The verification-keys URL and its JSON shape (`keys[].keyId` + `pem`/`base64`).
 *  3. The full parameter list (`reward_amount` may be absent for some reward types).
 *  4. Whether your AdMob account needs SSV explicitly enabled per ad unit.
 *
 * `AdMobRewardVerifierTest` proves the verification *plumbing* (tampering, replay window, key
 * rotation, parameter smuggling) by signing with a locally generated key. It cannot prove our
 * assumption about Google's encoding; only the official sample can.
 */
class AdMobRewardVerifier(
    private val keySource: AdMobVerificationKeySource,
    private val clock: TimeProvider,
    private val maxAgeSeconds: Long = 300,
) {

    suspend fun verify(rawQuery: String): RewardVerification {
        val signatureIndex = rawQuery.indexOf(SIGNATURE_MARKER)
        if (signatureIndex <= 0) {
            return RewardVerification.Rejected(
                RejectionReason.MISSING_PARAMETERS,
                "no signature parameter",
            )
        }

        // Everything before "&signature=" is the signed payload. Nothing after it is trusted.
        val signedContent = rawQuery.substring(0, signatureIndex)
        val parameters = parseQuery(signedContent)
        val signatureValue = rawQuery.substring(signatureIndex + SIGNATURE_MARKER.length)
            .substringBefore('&')

        val callback = try {
            RewardCallback(
                transactionId = parameters.require("transaction_id"),
                keyId = parameters.requireLong("key_id"),
                rewardAmount = parameters["reward_amount"]?.toIntOrNull() ?: 1,
                rewardItem = parameters["reward_item"].orEmpty(),
                adNetwork = parameters["ad_network"],
                adUnitId = parameters["ad_unit"],
                customData = parameters["custom_data"],
                timestampMillis = parameters.requireLong("timestamp"),
                signedContent = signedContent,
            )
        } catch (missing: IllegalArgumentException) {
            return RewardVerification.Rejected(
                RejectionReason.MISSING_PARAMETERS,
                "missing ${missing.message}",
            )
        }

        val ageMillis = clock.now().toEpochMilli() - callback.timestampMillis
        if (ageMillis > maxAgeSeconds * 1_000) {
            return RewardVerification.Rejected(
                RejectionReason.TIMESTAMP_OUT_OF_WINDOW,
                "callback is ${ageMillis / 1000}s old (max ${maxAgeSeconds}s)",
            )
        }
        // Small negative skew is tolerated (clock drift between Google and us); large is not.
        if (ageMillis < -CLOCK_SKEW_TOLERANCE_MS) {
            return RewardVerification.Rejected(
                RejectionReason.TIMESTAMP_OUT_OF_WINDOW,
                "callback timestamp is in the future",
            )
        }

        val key = keySource.publicKey(callback.keyId)
            ?: return RewardVerification.Rejected(
                RejectionReason.UNKNOWN_KEY,
                "no verification key for key_id=${callback.keyId}",
            )

        return when (val signature = decodeSignature(signatureValue)) {
            null -> RewardVerification.Rejected(RejectionReason.MALFORMED_SIGNATURE, "undecodable signature")
            else -> if (verifySignature(key, callback.signedContent.toByteArray(Charsets.UTF_8), signature)) {
                RewardVerification.Verified(callback)
            } else {
                // Do not echo the payload: this runs on attacker-controlled input.
                RewardVerification.Rejected(
                    RejectionReason.BAD_SIGNATURE,
                    "signature mismatch for transaction ${callback.transactionId}",
                )
            }
        }
    }

    /** True when the signature is valid for the content under the given key. */
    private fun verifySignature(key: PublicKey, content: ByteArray, signature: ByteArray): Boolean {
        // Primary path: DER-encoded ECDSA as produced by most SSV samples.
        if (attemptVerify(KEY_ALGORITHM, key, content, signature)) return true
        // Fallback: fixed-width raw r‖s (64 bytes for P-256), converted to DER before verifying.
        if (signature.size == RAW_ECDSA_SIGNATURE_LENGTH) {
            val der = rawToDer(signature)
            if (attemptVerify(KEY_ALGORITHM, key, content, der)) return true
        }
        return false
    }

    private fun attemptVerify(algorithm: String, key: PublicKey, content: ByteArray, signature: ByteArray): Boolean =
        runCatching {
            Signature.getInstance(algorithm).apply {
                initVerify(key)
                update(content)
            }.verify(signature)
        }.getOrDefault(false)

    /** Wraps a raw `r‖s` ECDSA signature in the DER SEQUENCE that `SHA256withECDSA` expects. */
    private fun rawToDer(raw: ByteArray): ByteArray {
        val half = raw.size / 2
        fun encodeInteger(value: ByteArray): ByteArray {
            var start = 0
            while (start < value.size - 1 && value[start] == 0.toByte()) start++
            val trimmed = value.copyOfRange(start, value.size)
            val needsPad = trimmed[0].toInt() and 0x80 != 0
            val out = ByteArray(if (needsPad) trimmed.size + 1 else trimmed.size)
            if (needsPad) out[0] = 0 else trimmed.copyInto(out)
            if (needsPad) trimmed.copyInto(out, 1)
            return byteArrayOf(0x02, out.size.toByte()) + out
        }

        val r = encodeInteger(raw.copyOfRange(0, half))
        val s = encodeInteger(raw.copyOfRange(half, raw.size))
        val body = r + s
        val lengthByteCount = if (body.size < 0x80) 1 else 2
        return if (lengthByteCount == 1) {
            byteArrayOf(0x30, body.size.toByte()) + body
        } else {
            byteArrayOf(0x30, 0x81.toByte(), body.size.toByte()) + body
        }
    }

    private fun decodeSignature(value: String): ByteArray? =
        runCatching { Base64.getUrlDecoder().decode(value) }
            .recoverCatching { Base64.getDecoder().decode(value) }
            .getOrNull()

    private fun parseQuery(query: String): Map<String, String> =
        query.split('&')
            .filter { it.isNotBlank() }
            .mapNotNull { part ->
                val separator = part.indexOf('=')
                if (separator <= 0) null
                else part.substring(0, separator) to urlDecode(part.substring(separator + 1))
            }
            .toMap()

    private fun urlDecode(value: String): String =
        runCatching { java.net.URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)

    private fun Map<String, String>.require(key: String): String =
        this[key]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException(key)

    private fun Map<String, String>.requireLong(key: String): Long =
        require(key).toLongOrNull() ?: throw IllegalArgumentException(key)

    private companion object {
        const val SIGNATURE_MARKER = "&signature="
        const val KEY_ALGORITHM = "SHA256withECDSA"
        const val RAW_ECDSA_SIGNATURE_LENGTH = 64
        const val CLOCK_SKEW_TOLERANCE_MS = 30_000L
    }
}

/** Parsed, signature-verified callback. */
data class RewardCallback(
    val transactionId: String,
    val keyId: Long,
    val rewardAmount: Int,
    val rewardItem: String,
    val adNetwork: String?,
    val adUnitId: String?,
    /** `"<userId>:<clientRequestId>"`, echoed back from the client's SSV options. */
    val customData: String?,
    val timestampMillis: Long,
    val signedContent: String,
) {
    /**
     * Splits our `custom_data` payload. The user id is what actually ties the reward to an
     * account, so a callback we cannot attribute is rejected rather than credited to nobody.
     */
    fun accountRef(): AccountRef? {
        val parts = customData?.split(':') ?: return null
        if (parts.size < 2 || parts[0].isBlank() || parts[1].isBlank()) return null
        return AccountRef(userId = parts[0], clientRequestId = parts[1])
    }
}

data class AccountRef(val userId: String, val clientRequestId: String)

sealed interface RewardVerification {
    data class Verified(val callback: RewardCallback) : RewardVerification
    data class Rejected(val reason: RejectionReason, val detail: String) : RewardVerification
}

enum class RejectionReason {
    MISSING_PARAMETERS,
    MALFORMED_SIGNATURE,
    BAD_SIGNATURE,
    UNKNOWN_KEY,
    TIMESTAMP_OUT_OF_WINDOW,
}

/** Supplies AdMob's public verification keys by `key_id`, with caching. */
interface AdMobVerificationKeySource {
    suspend fun publicKey(keyId: Long): PublicKey?
}

/**
 * Fetches and caches the verification keys.
 *
 * Keys rotate without notice, so an unknown `key_id` triggers exactly one forced refresh rather
 * than a permanent rejection — otherwise every reward would silently stop being credited the day
 * Google adds a key.
 */
class HttpAdMobVerificationKeySource(
    private val keysUrl: String,
    private val fetch: suspend (String) -> String,
    private val cacheTtlSeconds: Long = 6 * 3_600,
    private val clock: TimeProvider,
) : AdMobVerificationKeySource {

    private val mutex = Mutex()
    private var keys: Map<Long, PublicKey> = emptyMap()
    private var fetchedAtMillis: Long = 0

    override suspend fun publicKey(keyId: Long): PublicKey? {
        // Fast path: a fresh cache that already knows this key. NOTE: `refresh()` takes the same
        // mutex, so it must never be called while holding it (Mutex is not reentrant).
        mutex.withLock { if (isFresh()) keys[keyId] else null }?.let { return it }

        // Stale or unknown (keys rotate): refresh once, then look again.
        refresh()
        return mutex.withLock { keys[keyId] }
    }

    private suspend fun refresh() {
        val body = runCatching { fetch(keysUrl) }.getOrNull() ?: return
        val parsed = parseKeys(body)
        if (parsed.isNotEmpty()) {
            mutex.withLock {
                keys = parsed
                fetchedAtMillis = clock.now().toEpochMilli()
            }
        }
    }

    private fun isFresh(): Boolean {
        if (fetchedAtMillis == 0L) return false
        return clock.now().toEpochMilli() - fetchedAtMillis < cacheTtlSeconds * 1_000
    }

    /**
     * Parses `{"keys":[{"keyId":123,"pem":"-----BEGIN PUBLIC KEY-----\n..."}]}`.
     *
     * Intentionally tolerant: an unparseable entry is skipped instead of failing the whole set, so
     * one odd key cannot take rewards down.
     */
    internal fun parseKeys(body: String): Map<Long, PublicKey> {
        val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body) }.getOrNull() ?: return emptyMap()
        val array = (root as? kotlinx.serialization.json.JsonObject)
            ?.get("keys") as? kotlinx.serialization.json.JsonArray ?: return emptyMap()

        return array.mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val keyId = obj["keyId"]?.toString()?.trim('"')?.toLongOrNull() ?: return@mapNotNull null
            val pem = obj["pem"]?.toString()?.trim('"') ?: obj["base64"]?.toString()?.trim('"')
            ?: return@mapNotNull null
            pemToPublicKey(pem)?.let { keyId to it }
        }.toMap()
    }

    /** Accepts a PEM body with or without the BEGIN/END envelope lines. */
    internal fun pemToPublicKey(pem: String): PublicKey? = runCatching {
        val base64 = pem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace("\\n", "")
            .filterNot { it.isWhitespace() }
        val encoded = Base64.getDecoder().decode(base64)
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded))
    }.getOrNull()
}
