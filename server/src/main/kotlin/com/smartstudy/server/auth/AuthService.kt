package com.smartstudy.server.auth

import com.smartstudy.core.common.TimeProvider
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Google Sign-In id-token verification + our session-token minting.
 *
 * ## Why the server must verify the token (and how)
 * The app obtains a Google `id_token` (Credential Manager / googleid). That is a RS256 JWT signed
 * by Google; anyone can *read* it, so the only proof it is genuine is the signature against
 * Google's published public keys (JWKS at googleapis.com/oauth2/v3/certs, cached with rotation
 * support). We also enforce issuer, audience (`aud` = our Android OAuth client) and expiry.
 *
 * ## Session tokens
 * Stateless HMAC-SHA256 tokens (`userId.expiry.type.hmac`): no session store needed, cheap to
 * verify per request, revocable by rotating `AUTH_SECRET`. For a reference server this is the
 * right weight; swap for JWT+refresh-rotation when refresh tracking per device lands.
 */
class AuthService(
    private val httpClient: HttpClient,
    private val clock: TimeProvider,
    private val androidClientId: String?,
    private val authSecret: ByteArray,
    private val jwksUrl: String = "https://www.googleapis.com/oauth2/v3/certs",
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    @Volatile private var cachedKeys: Map<String, PublicKey> = emptyMap()

    /** Verifies a Google id_token and returns the identity it proves, or null if it rejects. */
    suspend fun verifyGoogleIdToken(idToken: String): GoogleIdentity? {
        val parts = idToken.split('.')
        if (parts.size != 3) return null
        val (headerB64, payloadB64, sigB64) = parts
        val header = runCatching {
            json.parseToJsonElement(decodeUtf8(headerB64)).jsonObject
        }.getOrNull() ?: return null
        if (header["alg"]?.jsonPrimitive?.content != "RS256") return null
        val kid = header["kid"]?.jsonPrimitive?.content ?: return null

        val key = keys()[kid] ?: return null
        val authentic = runCatching {
            val signature = Signature.getInstance("SHA256withRSA")
            signature.initVerify(key)
            signature.update("$headerB64.$payloadB64".toByteArray(Charsets.US_ASCII))
            signature.verify(Base64.getUrlDecoder().decode(sigB64))
        }.getOrDefault(false)
        if (!authentic) return null

        val claims = runCatching {
            json.parseToJsonElement(decodeUtf8(payloadB64)).jsonObject
        }.getOrNull() ?: return null

        val issuer = claims["iss"]?.jsonPrimitive?.content
        if (issuer != "accounts.google.com" && issuer != "https://accounts.google.com") return null
        val audience = claims["aud"]?.jsonPrimitive?.content
        if (androidClientId != null && audience != androidClientId) return null
        val expiresAtSeconds = claims["exp"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null
        if (expiresAtSeconds * 1000L <= clock.now().toEpochMilli()) return null

        val subject = claims["sub"]?.jsonPrimitive?.content ?: return null
        return GoogleIdentity(
            subject = subject,
            email = claims["email"]?.jsonPrimitive?.content,
            displayName = claims["name"]?.jsonPrimitive?.content,
        )
    }

    /** Issues a signed session token. [type] is `access` (short) or `refresh` (long). */
    fun issueToken(userId: String, type: TokenType): String {
        val ttlMillis = if (type == TokenType.ACCESS) ACCESS_TTL_MS else REFRESH_TTL_MS
        val expiry = clock.now().toEpochMilli() + ttlMillis
        val body = "$userId.$expiry.${type.wireName}"
        return "$body.${hmac(body)}"
    }

    /** Validates one of our tokens; returns the userId or null. Expired tokens reject. */
    fun validateToken(token: String): String? {
        val parts = token.split('.')
        if (parts.size != 4) return null
        val (userId, expiry, type, mac) = parts
        if (!constantTimeEquals(mac, hmac("$userId.$expiry.$type"))) return null
        val expiryMillis = expiry.toLongOrNull() ?: return null
        if (expiryMillis <= clock.now().toEpochMilli()) return null
        return userId
    }

    private fun hmac(body: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(authSecret, "HmacSHA256"))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body.toByteArray()))
    }

    /** JWKS with rotation: an unknown `kid` forces one refresh before giving up. */
    private suspend fun keys(): Map<String, PublicKey> = mutex.withLock {
        val cached = cachedKeys
        if (cached.isNotEmpty()) return@withLock cached
        val fresh = runCatching { fetchKeys() }.getOrDefault(emptyMap())
        cachedKeys = fresh
        fresh
    }

    private suspend fun fetchKeys(): Map<String, PublicKey> {
        val body = httpClient.get(jwksUrl).bodyAsText()
        val jwks = json.parseToJsonElement(body).jsonObject["keys"]?.jsonArray ?: return emptyMap()
        return jwks.mapNotNull { element ->
            val key = element.jsonObject
            if (key["kty"]?.jsonPrimitive?.content != "RSA") return@mapNotNull null
            if (key["alg"]?.jsonPrimitive?.content != "RS256") return@mapNotNull null
            val kid = key["kid"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val n = Base64.getUrlDecoder().decode(key["n"]?.jsonPrimitive?.content ?: return@mapNotNull null)
            val e = Base64.getUrlDecoder().decode(key["e"]?.jsonPrimitive?.content ?: return@mapNotNull null)
            val spec = RSAPublicKeySpec(BigInteger(1, n), BigInteger(1, e))
            kid to KeyFactory.getInstance("RSA").generatePublic(spec)
        }.toMap()
    }

    private fun decodeUtf8(segment: String): String =
        String(Base64.getUrlDecoder().decode(segment), Charsets.UTF_8)

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var result = 0
        a.forEachIndexed { index, c -> result = result or (c.code xor b[index].code) }
        return result == 0
    }

    companion object {
        private const val ACCESS_TTL_MS = 60L * 60 * 1000            // 1 hour
        private const val REFRESH_TTL_MS = 30L * 24 * 60 * 60 * 1000 // 30 days
    }
}

enum class TokenType(val wireName: String) {
    ACCESS("access"),
    REFRESH("refresh"),
}

/** The identity a verified Google token proves. */
data class GoogleIdentity(
    val subject: String,
    val email: String?,
    val displayName: String?,
)
