package com.smartstudy.core.common

/**
 * Transport-agnostic result type used across domain, data, AI and billing boundaries.
 *
 * Deliberately not kotlin.Result: we need a *typed, serializable-safe* error taxonomy
 * that the presentation layer can map to localized strings (see [ErrorKey]) and that
 * analytics can bucket without leaking user content.
 */
sealed interface Outcome<out T> {
    data class Success<T>(val value: T) : Outcome<T>
    data class Failure(val error: AppError) : Outcome<Nothing>
}

inline fun <T, R> Outcome<T>.map(transform: (T) -> R): Outcome<R> = when (this) {
    is Outcome.Success -> Outcome.Success(transform(value))
    is Outcome.Failure -> this
}

inline fun <T, R> Outcome<T>.flatMap(transform: (T) -> Outcome<R>): Outcome<R> = when (this) {
    is Outcome.Success -> transform(value)
    is Outcome.Failure -> this
}

fun <T> Outcome<T>.getOrNull(): T? = (this as? Outcome.Success)?.value

fun <T> Outcome<T>.errorOrNull(): AppError? = (this as? Outcome.Failure)?.error

inline fun <T> Outcome<T>.onSuccess(action: (T) -> Unit): Outcome<T> {
    if (this is Outcome.Success) action(value)
    return this
}

inline fun <T> Outcome<T>.onFailure(action: (AppError) -> Unit): Outcome<T> {
    if (this is Outcome.Failure) action(error)
    return this
}

/**
 * Stable, non-sensitive error taxonomy.
 *
 * [ErrorKey] is what the UI switches on to resolve a localized message; [AppError.message]
 * is diagnostic only (never shown verbatim to end users) and MUST NOT contain user study
 * content, prompts, tokens, or textbook excerpts.
 */
enum class ErrorKey {
    NETWORK_UNAVAILABLE,
    NETWORK_TIMEOUT,
    UNAUTHENTICATED,
    FORBIDDEN,
    NOT_FOUND,
    CONFLICT,
    INVALID_INPUT,
    QUOTA_EXCEEDED,
    RATE_LIMITED,
    UPGRADE_REQUIRED,
    PURCHASE_PENDING,
    PURCHASE_REVOKED,
    BILLING_UNAVAILABLE,
    AI_PROVIDER_UNAVAILABLE,
    AI_CONTENT_REJECTED,
    AI_UNGROUNDED_OUTPUT,
    OCR_FAILED,
    UNSUPPORTED_DOCUMENT,
    STORAGE_FULL,
    CORRUPT_LOCAL_DATA,
    UNKNOWN,
}

sealed class AppError(
    val key: ErrorKey,
    /** Developer-facing diagnostic. Sanitize before logging to crash reporting. */
    val message: String,
    val cause: Throwable? = null,
) {
    /** Offline-safe errors can be retried when connectivity returns. */
    open val isRetryable: Boolean get() = false

    class Network(message: String, cause: Throwable? = null) :
        AppError(ErrorKey.NETWORK_UNAVAILABLE, message, cause) {
        override val isRetryable = true
    }

    class Timeout(message: String, cause: Throwable? = null) :
        AppError(ErrorKey.NETWORK_TIMEOUT, message, cause) {
        override val isRetryable = true
    }

    class Unauthenticated(message: String = "Session expired") :
        AppError(ErrorKey.UNAUTHENTICATED, message)

    class Forbidden(message: String = "Not permitted") : AppError(ErrorKey.FORBIDDEN, message)

    class NotFound(message: String) : AppError(ErrorKey.NOT_FOUND, message)

    class Conflict(message: String) : AppError(ErrorKey.CONFLICT, message)

    class InvalidInput(val field: String, message: String) :
        AppError(ErrorKey.INVALID_INPUT, message)

    /** Free-tier allowance exhausted. [resetsAtEpochMillis] drives the "try again at" copy. */
    class QuotaExceeded(
        val limit: Int,
        val resetsAtEpochMillis: Long,
        message: String = "Daily allowance used",
    ) : AppError(ErrorKey.QUOTA_EXCEEDED, message)

    class RateLimited(val retryAfterSeconds: Long) :
        AppError(ErrorKey.RATE_LIMITED, "Throttled by server") {
        override val isRetryable = true
    }

    /** Premium feature requested without entitlement. UI routes to the paywall. */
    class UpgradeRequired(message: String = "Premium feature") :
        AppError(ErrorKey.UPGRADE_REQUIRED, message)

    class Billing(key: ErrorKey, message: String) : AppError(key, message)

    class AiProvider(message: String, cause: Throwable? = null) :
        AppError(ErrorKey.AI_PROVIDER_UNAVAILABLE, message, cause) {
        override val isRetryable = true
    }

    /**
     * Model output failed grounding validation and was not persisted as-is.
     *
     * [retryableShortfall] distinguishes "the model had too little to work with and can be
     * asked again with a tighter prompt" from "the model actively fabricated sources or echoed
     * injected instructions", where retrying is pointless and rewards the attacker.
     */
    class UngroundedOutput(
        val coverage: Double,
        message: String,
        val retryableShortfall: Boolean = false,
    ) : AppError(ErrorKey.AI_UNGROUNDED_OUTPUT, message)

    class Ocr(message: String, cause: Throwable? = null) :
        AppError(ErrorKey.OCR_FAILED, message, cause) {
        override val isRetryable = true
    }

    class UnsupportedDocument(message: String) :
        AppError(ErrorKey.UNSUPPORTED_DOCUMENT, message)

    class Storage(message: String, cause: Throwable? = null) :
        AppError(ErrorKey.STORAGE_FULL, message, cause)

    class Unknown(message: String, cause: Throwable? = null) :
        AppError(ErrorKey.UNKNOWN, message, cause) {
        override val isRetryable = true
    }
}
