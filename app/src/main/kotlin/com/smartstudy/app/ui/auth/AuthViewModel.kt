package com.smartstudy.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.smartstudy.app.data.auth.AuthErrorKey
import com.smartstudy.app.data.auth.AccountStore
import com.smartstudy.app.data.auth.AuthEvent
import com.smartstudy.app.data.auth.GoogleSignInManager
import com.smartstudy.app.data.onboarding.OnboardingStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class AuthUiState(
    val busy: Boolean = false,
    val signedIn: Boolean = false,
    val resetEmailSent: Boolean = false,
    val transientEvent: AuthEvent? = null,
    /** Picked on this screen at registration; persisted on success. */
    val country: com.smartstudy.app.data.region.Country =
        com.smartstudy.app.data.region.Regions.DEFAULT,
)

/**
 * Auth gate state holder.
 *
 * Email/password runs through Firebase Auth directly; Google reuses [GoogleSignInManager].
 * Success always flows through the same path: persist the profile to [AccountStore], mark
 * onboarding seen (never show the carousel again after sign-in), then flip [AuthUiState.signedIn].
 * Firebase exceptions are translated into [AuthErrorKey] — no raw SDK message ever reaches the UI.
 */
@HiltViewModel
class AuthViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val accountStore: AccountStore,
    private val onboardingStore: OnboardingStore,
    private val regionStore: com.smartstudy.app.data.region.RegionStore,
) : ViewModel() {

    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    /** Built lazily per attempt: needs an Activity, which only exists at click time. */
    private var signInManager: GoogleSignInManager? = null

    fun attachActivity(activity: androidx.activity.ComponentActivity) {
        if (signInManager == null) {
            signInManager = GoogleSignInManager(activity, accountStore)
        }
    }

    fun signInWithGoogle() {
        val manager = signInManager ?: return
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true, transientEvent = null)
        manager.signIn { event ->
            when (event) {
                // suspend: needs a coroutine — the Play callback is a plain listener lambda.
                is AuthEvent.Success -> viewModelScope.launch { onAuthSuccess(event.idToken) }
                is AuthEvent.Cancelled -> _state.value = _state.value.copy(busy = false)
                // "Not configured" is a different, truthful message from "it failed".
                is AuthEvent.Unavailable -> _state.value =
                    _state.value.copy(busy = false, transientEvent = AuthEvent.Unavailable)
                is AuthEvent.Error -> _state.value =
                    _state.value.copy(busy = false, transientEvent = AuthEvent.Error(event.key))
            }
        }
    }

    fun signInWithEmail(email: String, password: String) = runAuth { auth ->
        auth.signInWithEmailAndPassword(email.trim(), password).await()
    }

    fun signUpWithEmail(email: String, password: String) = runAuth { auth ->
        auth.createUserWithEmailAndPassword(email.trim(), password).await()
    }

    fun sendPasswordReset(email: String) {
        if (email.isBlank()) return
        viewModelScope.launch {
            try {
                FirebaseAuth.getInstance().sendPasswordResetEmail(email.trim()).await()
            } catch (_: Exception) {
                // The dialog confirms dispatch either way — never reveal whether the account exists.
            }
            _state.value = _state.value.copy(resetEmailSent = true)
        }
    }

    fun consumeResetSent() {
        if (_state.value.resetEmailSent) _state.value = _state.value.copy(resetEmailSent = false)
    }

    /** Country picked at registration; only remembered locally until the next successful sign-in. */
    fun chooseCountry(code: String) {
        val country = com.smartstudy.app.data.region.Regions.byCode(code)
        _state.value = _state.value.copy(country = country)
    }

    fun consumeEvent() {
        if (_state.value.transientEvent != null) {
            _state.value = _state.value.copy(transientEvent = null)
        }
    }

    private fun runAuth(block: suspend (FirebaseAuth) -> Unit) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true, transientEvent = null)
        viewModelScope.launch {
            try {
                val auth = FirebaseAuth.getInstance()
                block(auth)
                onAuthSuccess()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Sign-in "just fails" far more often because of console setup than code:
                // Email/Password not enabled under Authentication → Sign-in method surfaces as
                // FirebaseAuthException with OPERATION_NOT_ALLOWED / admin-restricted operation,
                // and a missing SHA fingerprint as API access errors. Log enough to diagnose.
                android.util.Log.w(TAG, "Email auth failed: ${failure.javaClass.simpleName}: ${failure.message}")
                _state.value = _state.value.copy(
                    busy = false,
                    transientEvent = AuthEvent.Error(failure.toErrorKey()),
                )
            }
        }
    }

    private suspend fun onAuthSuccess(idToken: String? = null) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            _state.value = _state.value.copy(busy = false, transientEvent = AuthEvent.Error(null))
            return
        }
        // The Google idToken must survive: the dashboard exchanges it for our own session
        // tokens. It used to be overwritten with null here, which silently broke sync after
        // every Google sign-in.
        accountStore.save(
            uid = user.uid,
            email = user.email,
            displayName = user.displayName,
            idToken = idToken,
        )
        // Country chosen at registration; harmless when the student already set one.
        regionStore.setCountryIfUnset(_state.value.country.code)
        onboardingStore.markOnboardingSeen()
        _state.value = _state.value.copy(busy = false, signedIn = true)
    }

    private fun Exception.toErrorKey(): AuthErrorKey? = when (this) {
        is FirebaseAuthUserCollisionException -> AuthErrorKey.EMAIL_IN_USE
        is FirebaseAuthInvalidCredentialsException -> AuthErrorKey.WRONG_PASSWORD
        is FirebaseAuthWeakPasswordException -> AuthErrorKey.WEAK_PASSWORD
        is FirebaseAuthInvalidUserException -> AuthErrorKey.WRONG_PASSWORD
        else -> when {
            message?.contains("network", ignoreCase = true) == true -> AuthErrorKey.NETWORK
            // Email/Password provider disabled in the console surfaces as
            // "The given sign-in provider is disabled for this Firebase project" (or the
            // OPERATION_NOT_ALLOWED code): the fix is in the console, not on the device.
            message?.contains("operation-not-allowed", ignoreCase = true) == true ||
                message?.contains("admin-restricted", ignoreCase = true) == true ||
                message?.contains("disabled", ignoreCase = true) == true -> AuthErrorKey.PROVIDER_DISABLED
            else -> null
        }
    }

    private companion object {
        const val TAG = "AuthViewModel"
    }
}
