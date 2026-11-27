package com.smartstudy.app.data.auth

import androidx.activity.ComponentActivity
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Google sign-in via Credential Manager + Firebase Auth.
 *
 * Handles three environments without crashing:
 *  1. **Fully configured** (google-services.json + default_web_client_id): Credential Manager
 *     flow, Firebase exchange, profile persisted to [AccountStore].
 *  2. **Firebase SDK present but unconfigured** (our CI builds): resolving the web client id
 *     or the default Firebase app throws IllegalStateException → surfaced as
 *     [AuthEvent.Unavailable], never a crash.
 *  3. **Credential Manager classes absent** (guard-rail builds): NoClassDefFoundError →
 *     same fallback path.
 *
 * The backend currently has no `POST v1/auth/google`, so the Google `idToken` is stored for
 * the future token exchange rather than sent today. Screens only ever see [AccountProfile].
 */
class GoogleSignInManager(
    private val activity: ComponentActivity,
    private val accountStore: AccountStore,
) {
    private val executor = Executors.newSingleThreadExecutor()

    /**
     * Launches the Google account picker and completes Firebase sign-in.
     * Results are delivered exactly once through [onResult]; [AuthEvent.Unavailable] means
     * "this build cannot sign in" and the UI shows the static explanation string.
     */
    fun signIn(onResult: (AuthEvent) -> Unit) {
        val clientId = try {
            serverClientId()
        } catch (state: IllegalStateException) {
            onResult(AuthEvent.Unavailable)
            return
        }

        val credentialManager = try {
            CredentialManager.create(activity)
        } catch (linkage: NoClassDefFoundError) {
            onResult(AuthEvent.Unavailable)
            return
        }

        // Auto-select stays OFF deliberately: if the Google provider is not yet enabled in
        // the Firebase console, the failure should happen at a visible picker, not silently.
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(clientId).build())
            .build()

        credentialManager.getCredentialAsync(
            activity,
            request,
            null,
            executor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(response: GetCredentialResponse) {
                    val idToken = (response.credential as? GoogleIdTokenCredential)?.idToken
                    activity.runOnUiThread {
                        if (idToken == null) onResult(AuthEvent.Cancelled)
                        else exchangeWithFirebase(idToken, onResult)
                    }
                }

                override fun onError(error: GetCredentialException) {
                    activity.runOnUiThread {
                        onResult(
                            if (error is NoCredentialException) {
                                AuthEvent.Cancelled
                            } else {
                                AuthEvent.Unavailable
                            },
                        )
                    }
                }
            },
        )
    }

    private fun exchangeWithFirebase(idToken: String, onResult: (AuthEvent) -> Unit) {
        try {
            val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
            FirebaseAuth.getInstance()
                .signInWithCredential(firebaseCredential)
                .addOnCompleteListener(activity) { task ->
                    val user = task.result?.user
                    if (task.isSuccessful && user != null) {
                        // Persist BEFORE reporting success. Reporting first raced the write: the
                        // auth gate saved its own profile with idToken = null and the backend
                        // session exchange then had no Google token to spend.
                        activity.lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                accountStore.save(
                                    uid = user.uid,
                                    email = user.email,
                                    displayName = user.displayName,
                                    idToken = idToken,
                                )
                            }
                            onResult(AuthEvent.Success(idToken))
                        }
                    } else {
                        // Most common real cause: the Android OAuth client's SHA-1 is missing from
                        // the Firebase project, which surfaces as a generic credential error.
                        android.util.Log.w(
                            "GoogleSignIn",
                            "Firebase credential exchange failed: ${task.exception?.javaClass?.simpleName}: ${task.exception?.message}",
                        )
                        onResult(AuthEvent.Error())
                    }
                }
        } catch (state: IllegalStateException) {
            // Firebase default app not initialised (no google-services.json in this build).
            onResult(AuthEvent.Unavailable)
        }
    }

    /**
     * The OAuth web client id. `default_web_client_id` is generated by the Google Services
     * Gradle plugin from google-services.json — but only when the file's `oauth_client`
     * array actually contains a client with `client_type: 3` (a WEB client). A config file
     * whose `oauth_client` is empty (Android client only) generates nothing, so we fail fast
     * here and translate that into [AuthEvent.Unavailable].
     */
    private fun serverClientId(): String {
        val resId = activity.resources.getIdentifier("default_web_client_id", "string", activity.packageName)
        if (resId == 0) throw IllegalStateException("google-services.json not configured")
        return activity.getString(resId)
    }
}

sealed interface AuthEvent {
    /** Signed in and profile persisted. [idToken] is the Google token for the backend exchange. */
    data class Success(val idToken: String? = null) : AuthEvent

    /** The student closed the picker / no account chosen. Not an error. */
    data object Cancelled : AuthEvent

    /** This build cannot sign in (no Firebase config). UI shows a static notice. */
    data object Unavailable : AuthEvent

    /** Firebase rejected the credential; [key] classifies the failure for friendly copy. */
    data class Error(val key: AuthErrorKey? = null) : AuthEvent
}
