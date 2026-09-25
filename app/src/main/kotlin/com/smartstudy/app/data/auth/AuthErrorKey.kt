package com.smartstudy.app.data.auth

/**
 * The four friendly sign-in failure classes the Auth screen maps to localized copy, plus one
 * syntax catch. Lives beside [AuthEvent] so both the ViewModel and the UI speak one vocabulary.
 *
 * Mapping rule: name the *fix*, not the SDK code — "that password doesn't match", never
 * "FirebaseAuthInvalidCredentialsException".
 */
enum class AuthErrorKey {
    /** An account already exists for this email — offer sign-in instead. */
    EMAIL_IN_USE,

    /** Email or password is wrong. */
    WRONG_PASSWORD,

    /** Password fails Firebase policy (min 6 chars). */
    WEAK_PASSWORD,

    /** Device offline / Firebase unreachable. */
    NETWORK,

    /** Email is not a valid address. */
    MALFORMED_EMAIL,

    /** The sign-in method itself is off in the Firebase console (e.g. Email/Password not enabled). */
    PROVIDER_DISABLED,
}
