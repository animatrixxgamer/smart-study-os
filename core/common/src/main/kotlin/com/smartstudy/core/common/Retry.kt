package com.smartstudy.core.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Retry helper for transient failures (network blips, provider 5xx, OCR flake).
 *
 * Rules that matter for this product:
 *  - **Cancellation is never retried** — a user who leaves the screen must not leave a
 *    background retry loop burning quota. [CancellationException] always propagates.
 *  - **Only [AppError.isRetryable] errors retry.** Quota, policy and validation failures are
 *    terminal by definition; retrying them wastes battery and can look like abuse.
 *  - **Idempotency keys are the caller's job.** The same [ClientRequestIdRecorder] key must be
 *    reused across attempts so a retried generation does not bill the user twice.
 */
object Retry {

    data class Policy(
        val maxAttempts: Int = 3,
        val initialDelayMs: Long = 500,
        val maxDelayMs: Long = 8_000,
        val backoffFactor: Double = 2.0,
        /** Full jitter, to avoid a thundering herd when a provider recovers. */
        val jitterFraction: Double = 0.3,
    ) {
        init {
            require(maxAttempts >= 1)
            require(initialDelayMs > 0 && maxDelayMs >= initialDelayMs)
            require(backoffFactor >= 1.0)
        }

        companion object {
            val DEFAULT = Policy()
            /** For latency-sensitive UI-blocking calls. */
            val AGGRESSIVE = Policy(maxAttempts = 2, initialDelayMs = 250, maxDelayMs = 1_000)
            val NONE = Policy(maxAttempts = 1)
        }
    }

    /** Deterministic delay sequence for tests (no jitter, no sleeping). */
    fun delaysFor(policy: Policy, random: () -> Double = { 0.5 }): List<Long> =
        (0 until policy.maxAttempts - 1).map { attempt ->
            val base = (policy.initialDelayMs * Math.pow(policy.backoffFactor, attempt.toDouble())).toLong()
            val jitter = 1.0 + policy.jitterFraction * (2 * random() - 1)
            (base * jitter).toLong().coerceIn(1, policy.maxDelayMs)
        }

    /**
     * Runs [block], retrying only retryable failures.
     *
     * @param onAttempt invoked before each attempt with the 1-based attempt number; use it
     *        for analytics (`generation_retried`) and for UI status text.
     */
    suspend fun <T> withRetry(
        policy: Policy = Policy.DEFAULT,
        onAttempt: (attempt: Int) -> Unit = {},
        random: () -> Double = { Math.random() },
        block: suspend (attempt: Int) -> Outcome<T>,
    ): Outcome<T> {
        var lastFailure: AppError? = null
        for (attempt in 1..policy.maxAttempts) {
            onAttempt(attempt)
            val result = try {
                block(attempt)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (unexpected: Throwable) {
                Outcome.Failure(AppError.Unknown("Unhandled failure in retried block", unexpected))
            }
            when (result) {
                is Outcome.Success -> return result
                is Outcome.Failure -> {
                    lastFailure = result.error
                    if (!result.error.isRetryable || attempt == policy.maxAttempts) return result
                    val delayMs = delaysFor(policy, random)[attempt - 1]
                    delay(delayMs)
                }
            }
        }
        return Outcome.Failure(lastFailure ?: AppError.Unknown("Retry exhausted without a recorded error"))
    }
}
