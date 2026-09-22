package com.smartstudy.server.ads

import com.google.common.truth.Truth.assertThat
import com.smartstudy.core.common.MutableTimeProvider
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.ZoneId
import java.util.Base64

/**
 * Two halves of one trust boundary, so they are tested together:
 *  - [AdMobRewardVerifierTest] — does the callback really come from Google?
 *  - [BonusScanLedgerTest] — given a genuine callback, is a bonus credited exactly once?
 *
 * **What these tests can and cannot prove.** They prove our verification *plumbing*: tampering,
 * smuggling of unsigned parameters, replay windows, key rotation and idempotency. They sign with a
 * locally generated P-256 key, so they cannot prove that Google's callback uses the algorithm and
 * encoding this verifier assumes. Only the official AdMob SSV sample can confirm that, so the
 * first integration task is to replay a real sandbox callback through
 * `AdMobRewardVerifier` before trusting it in production.
 */
class AdMobRewardVerifierTest {

    private val now: Instant = Instant.parse("2026-09-13T09:00:00Z")
    private val keyId = 3335741209L
    private val keyPair: KeyPair = generateKeyPair()

    private fun verifier(keys: Map<Long, PublicKey> = mapOf(keyId to keyPair.public), clock: Instant = now) =
        AdMobRewardVerifier(
            keySource = FixedKeySource(keys),
            clock = MutableTimeProvider(clock),
        )

    private fun signedQuery(
        params: Map<String, String> = defaultParams(),
        keyPair: KeyPair = this.keyPair,
        rawSignature: Boolean = false,
        tamper: Map<String, String> = emptyMap(),
    ): String {
        val content = params.entries.joinToString("&") { "${it.key}=${it.value}" }
        val signature = base64Url(signatureBytes(keyPair, content, rawSignature))
        val tampered = (params + tamper).entries.joinToString("&") { "${it.key}=${it.value}" }
        return "$tampered&signature=$signature"
    }

    private fun defaultParams() = mapOf(
        "ad_network" to "5450213213286189855",
        "ad_unit" to "ca-app-pub-1234567890123456/2222222222",
        "custom_data" to "user-1:req-abc",
        "key_id" to keyId.toString(),
        "reward_amount" to "1",
        "reward_item" to "Bonus scans",
        "timestamp" to now.toEpochMilli().toString(),
        "transaction_id" to "tx-1",
    )

    @Test
    fun `a genuine callback verifies and its fields are parsed`() = runTest {
        val result = verifier().verify(signedQuery())

        val verified = result as RewardVerification.Verified
        assertThat(verified.callback.transactionId).isEqualTo("tx-1")
        assertThat(verified.callback.keyId).isEqualTo(keyId)
        assertThat(verified.callback.rewardAmount).isEqualTo(1)
        assertThat(verified.callback.accountRef()).isEqualTo(AccountRef("user-1", "req-abc"))
    }

    @Test
    fun `a tampered parameter invalidates the signature`() = runTest {
        // Signed with the honest custom_data, delivered with a different one.
        val result = verifier().verify(signedQuery(tamper = mapOf("custom_data" to "user-2:req-abc")))

        val rejected = result as RewardVerification.Rejected
        assertThat(rejected.reason).isEqualTo(RejectionReason.BAD_SIGNATURE)
    }

    @Test
    fun `parameters appended after the signature are ignored, not trusted`() = runTest {
        // The attack that a naive implementation falls for: valid signature + a smuggled extra
        // parameter that the parser happily reads.
        val query = signedQuery() + "&reward_amount=9999&custom_data=user-2%3Ahacked"

        val verified = verifier().verify(query) as RewardVerification.Verified

        assertThat(verified.callback.rewardAmount).isEqualTo(1)
        assertThat(verified.callback.accountRef()!!.userId).isEqualTo("user-1")
    }

    @Test
    fun `signatures are accepted in raw r-s form as well as DER`() = runTest {
        val result = verifier().verify(signedQuery(rawSignature = true))
        assertThat(result).isInstanceOf(RewardVerification.Verified::class.java)
    }

    @Test
    fun `a missing signature parameter is rejected`() = runTest {
        val result = verifier().verify("transaction_id=tx-1&key_id=$keyId")
        assertThat((result as RewardVerification.Rejected).reason)
            .isEqualTo(RejectionReason.MISSING_PARAMETERS)
    }

    @Test
    fun `a stale callback is rejected`() = runTest {
        val stale = now.minusSeconds(3_600)
        val query = signedQuery(params = defaultParams() + ("timestamp" to stale.toEpochMilli().toString()))

        val rejected = verifier().verify(query) as RewardVerification.Rejected
        assertThat(rejected.reason).isEqualTo(RejectionReason.TIMESTAMP_OUT_OF_WINDOW)
    }

    @Test
    fun `a signature from an unknown key is rejected`() = runTest {
        // The key source knows only key 999, but the callback cites $keyId: the lookup returns
        // null and the callback must be rejected as UNKNOWN_KEY, never signed off as verified.
        val otherKeys = mapOf(999L to keyPair.public)

        val rejected = verifier(keys = otherKeys).verify(signedQuery()) as RewardVerification.Rejected
        assertThat(rejected.reason).isEqualTo(RejectionReason.UNKNOWN_KEY)
    }

    @Test
    fun `a callback signed by the wrong key is rejected`() = runTest {
        val impostor = generateKeyPair()

        val rejected = verifier().verify(signedQuery(keyPair = impostor)) as RewardVerification.Rejected
        assertThat(rejected.reason).isEqualTo(RejectionReason.BAD_SIGNATURE)
    }

    @Test
    fun `a malformed custom_data payload yields no account`() = runTest {
        val query = signedQuery(params = defaultParams() + ("custom_data" to "user-1"))

        val verified = verifier().verify(query) as RewardVerification.Verified
        assertThat(verified.callback.accountRef()).isNull()
    }

    private class FixedKeySource(private val keys: Map<Long, PublicKey>) : AdMobVerificationKeySource {
        override suspend fun publicKey(keyId: Long): PublicKey? = keys[keyId]
    }
}

class BonusScanLedgerTest {

    private val now: Instant = Instant.parse("2026-09-13T09:00:00Z")
    private val zone = ZoneId.of("UTC")
    private val config = ServerAdConfig(baseFreeDailyScans = 10, rewardedScansPerAd = 2, maxRewardedAdsPerDay = 3)
    private val clock = MutableTimeProvider(now)

    private val store = InMemoryScanUsageStore().apply {
        registerAccount("user-1")
        registerAccount("user-2")
    }

    private fun ledger() = BonusScanLedger(store = store, clock = clock, config = config)

    private fun callback(
        transactionId: String = "tx-1",
        customData: String? = "user-1:req-1",
        rewardAmount: Int = 1,
        timestamp: Long = now.toEpochMilli(),
    ) = RewardCallback(
        transactionId = transactionId,
        keyId = 1L,
        rewardAmount = rewardAmount,
        rewardItem = "Bonus scans",
        adNetwork = "5450213213286189855",
        adUnitId = "ca-app-pub-1/2",
        customData = customData,
        timestampMillis = timestamp,
        signedContent = "transaction_id=$transactionId",
    )

    @Test
    fun `a verified reward grants our configured scans, not the callback's amount`() = runTest {
        val result = ledger().credit(callback(rewardAmount = 9_999), zone)

        val credited = result as CreditResult.Credited
        assertThat(credited.bonusScans).isEqualTo(config.rewardedScansPerAd)
        assertThat(store.bonusScans("user-1", "2026-09-13")).isEqualTo(2)
    }

    @Test
    fun `the same transaction delivered twice is credited once`() = runTest {
        val ledger = ledger()

        assertThat(ledger.credit(callback(), zone)).isInstanceOf(CreditResult.Credited::class.java)
        assertThat(ledger.credit(callback(), zone)).isEqualTo(CreditResult.Duplicate)
        assertThat(store.bonusScans("user-1", "2026-09-13")).isEqualTo(2)
    }

    @Test
    fun `a genuine transaction replayed for another account is refused`() = runTest {
        val ledger = ledger()
        ledger.credit(callback(), zone)

        val stolen = ledger.credit(callback(customData = "user-2:req-1"), zone)

        val rejected = stolen as CreditResult.Rejected
        assertThat(rejected.reason).isEqualTo(CreditRejection.TRANSACTION_BELONGS_TO_OTHER_USER)
        assertThat(store.bonusScans("user-2", "2026-09-13")).isEqualTo(0)
    }

    @Test
    fun `the daily cap stops further bonuses`() = runTest {
        val ledger = ledger()

        (1..config.maxRewardedAdsPerDay).forEach { index ->
            val result = ledger.credit(callback(transactionId = "tx-$index"), zone)
            assertThat(result).isInstanceOf(CreditResult.Credited::class.java)
        }

        val overCap = ledger.credit(callback(transactionId = "tx-over"), zone)
        assertThat((overCap as CreditResult.Rejected).reason).isEqualTo(CreditRejection.DAILY_CAP_REACHED)
        assertThat(store.bonusScans("user-1", "2026-09-13"))
            .isEqualTo(config.maxBonusScansPerDay)
    }

    @Test
    fun `a callback we cannot attribute is refused`() = runTest {
        val result = ledger().credit(callback(customData = null), zone)
        assertThat((result as CreditResult.Rejected).reason).isEqualTo(CreditRejection.UNATTRIBUTED)
    }

    @Test
    fun `an unknown account is refused`() = runTest {
        val result = ledger().credit(callback(customData = "ghost:req-1"), zone)
        assertThat((result as CreditResult.Rejected).reason).isEqualTo(CreditRejection.UNKNOWN_USER)
    }

    @Test
    fun `the snapshot folds bonus scans into the effective limit`() = runTest {
        val ledger = ledger()
        assertThat(ledger.snapshot("user-1", zone).effectiveLimit).isEqualTo(10)

        ledger.credit(callback(), zone)

        val snapshot = ledger.snapshot("user-1", zone)
        assertThat(snapshot.effectiveLimit).isEqualTo(12)
        assertThat(snapshot.bonusScans).isEqualTo(2)
        assertThat(snapshot.rewardedAdsToday).isEqualTo(1)
        assertThat(snapshot.remaining).isEqualTo(12)
    }

    @Test
    fun `the atomic consume is what actually stops the eleventh scan`() = runTest {
        val ledger = ledger()
        val usage = ScanUsageService(store, ledger, clock, config)
        val entitlement = com.smartstudy.core.entitlement.ResolvedEntitlement.free(
            com.smartstudy.core.model.UserId("user-1"),
        )

        repeat(10) { index ->
            val result = usage.consume("user-1", zone, com.smartstudy.core.model.ClientRequestId("req-$index"), entitlement)
            assertThat(result).isInstanceOf(com.smartstudy.core.common.Outcome.Success::class.java)
        }

        val eleventh = usage.consume("user-1", zone, com.smartstudy.core.model.ClientRequestId("req-11"), entitlement)
        assertThat(eleventh).isInstanceOf(com.smartstudy.core.common.Outcome.Failure::class.java)
        assertThat(store.consumed("user-1", "2026-09-13")).isEqualTo(10)
    }

    @Test
    fun `bonus scans raise the ceiling for the same day`() = runTest {
        val ledger = ledger()
        val usage = ScanUsageService(store, ledger, clock, config)
        val entitlement = com.smartstudy.core.entitlement.ResolvedEntitlement.free(
            com.smartstudy.core.model.UserId("user-1"),
        )
        repeat(10) {
            usage.consume("user-1", zone, com.smartstudy.core.model.ClientRequestId("req-$it"), entitlement)
        }

        ledger.credit(callback(), zone)

        val afterReward = usage.consume(
            "user-1",
            zone,
            com.smartstudy.core.model.ClientRequestId("req-after"),
            entitlement,
        )
        assertThat(afterReward).isInstanceOf(com.smartstudy.core.common.Outcome.Success::class.java)
        assertThat(store.consumed("user-1", "2026-09-13")).isEqualTo(11)
    }
}

// ---- shared test helpers ---------------------------------------------------------------

internal fun generateKeyPair(): KeyPair =
    KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()

internal fun signatureBytes(keyPair: KeyPair, content: String, raw: Boolean): ByteArray {
    val der = Signature.getInstance("SHA256withECDSA").apply {
        initSign(keyPair.private)
        update(content.toByteArray(Charsets.UTF_8))
    }.sign()
    return if (raw) derToRaw(der) else der
}

internal fun base64Url(bytes: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

/**
 * Extracts `r‖s` from a DER ECDSA signature. Only the short-form lengths P-256 produces are
 * handled, which is all this test needs.
 */
internal fun derToRaw(der: ByteArray): ByteArray {
    var index = 2 // skip SEQUENCE tag + length
    require(der[index] == 0x02.toByte()) { "expected INTEGER" }
    index++
    val rLength = der[index].toInt()
    index++
    val r = der.copyOfRange(index, index + rLength)
    index += rLength
    require(der[index] == 0x02.toByte()) { "expected INTEGER" }
    index++
    val sLength = der[index].toInt()
    index++
    val s = der.copyOfRange(index, index + sLength)

    fun padTo32(value: ByteArray): ByteArray {
        val out = ByteArray(32)
        if (value.size >= 32) value.copyInto(out, 0, value.size - 32) else value.copyInto(out, 32 - value.size)
        return out
    }

    return padTo32(r) + padTo32(s)
}
