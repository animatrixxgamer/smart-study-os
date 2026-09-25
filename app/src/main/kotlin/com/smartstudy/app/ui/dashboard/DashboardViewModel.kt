package com.smartstudy.app.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.auth.AccountStore
import com.smartstudy.app.data.auth.ProgressSyncManager
import com.smartstudy.app.data.exam.ExamCountdownStore
import com.smartstudy.app.data.exam.ExamTarget
import com.smartstudy.app.data.onboarding.OnboardingStore
import com.smartstudy.app.data.progress.ProgressStore
import com.smartstudy.app.data.repo.DashboardRepository
import com.smartstudy.app.data.repo.DashboardSnapshot
import com.smartstudy.app.data.repo.MistakeVaultRepository
import com.smartstudy.app.data.repo.VaultGating
import com.smartstudy.core.entitlement.EntitlementRepository
import com.smartstudy.core.progress.ProgressEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Dashboard state holder.
 *
 * Both streams are Room-backed Flows: the dashboard keeps rendering real numbers as reviews,
 * scans and vault changes land, without any manual refresh path.
 */
@HiltViewModel
class DashboardViewModel @Inject constructor(
    dashboardRepository: DashboardRepository,
    vaultRepository: MistakeVaultRepository,
    progressStore: ProgressStore,
    private val onboardingStore: OnboardingStore,
    private val examStore: ExamCountdownStore,
    private val accountStore: AccountStore,
    private val progressSyncManager: ProgressSyncManager,
    private val entitlementRepository: EntitlementRepository,
    private val tutorChatStore: com.smartstudy.app.data.tutor.TutorChatStore,
    private val premiumSimulator: com.smartstudy.app.data.repo.PremiumSimulator,
) : ViewModel() {

    val snapshot: StateFlow<DashboardSnapshot> = dashboardRepository.observeDashboard()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DashboardSnapshot(dueToday = 0, streakDays = 0, vaultCount = 0, scansUsed = 0, scansLimit = null),
        )

    val vaultGating: StateFlow<VaultGating> = vaultRepository.observeVaultGating()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = VaultGating(vaultCount = 0, blocksNewContent = false),
        )

    /** XP/level state for the dashboard ring; pure client-side until server sync lands. */
    val progress: StateFlow<ProgressEngine.State> = progressStore.state
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ProgressEngine.stateFor(0),
        )

    /** Exam countdown target; null until the student sets one. */
    val exam: StateFlow<ExamTarget?> = examStore.exam
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    fun setExam(name: String, date: LocalDate) {
        viewModelScope.launch { examStore.setExam(name, date) }
    }

    /** Signed-in profile for the account row; null while signed out. */
    val account = accountStore.profile
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    /** Debug-only Premium simulator mirror (account sheet toggle). */
    val simulatePremium: StateFlow<Boolean> = premiumSimulator.active
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = false,
        )

    /**
     * Sign out everywhere: Firebase session, the local profile mirror, and the local-only chat
     * history (chat is device-local by design and must not outlive the account on this device).
     * The AppRoot auth-state listener then forces navigation to the Auth gate.
     */
    fun signOut() {
        viewModelScope.launch {
            try {
                com.google.firebase.auth.FirebaseAuth.getInstance().signOut()
            } catch (_: Throwable) {
                // No Firebase config in this build: still clear the local mirror below.
            }
            tutorChatStore.clearHistory()
            accountStore.clear()
        }
    }

    /** Carousel finished/skipped: persisted so it never shows again. */
    fun markOnboardingSeen() {
        viewModelScope.launch { onboardingStore.markOnboardingSeen() }
    }

    /** Wipes the local chat thread (device-local data, irrecoverable by design). */
    fun clearChatHistory() {
        viewModelScope.launch { tutorChatStore.clearHistory() }
    }

    /** Debug builds only: flips the simulated premium snapshot. */
    fun setSimulatePremium(enabled: Boolean) {
        viewModelScope.launch { premiumSimulator.setEnabled(enabled) }
    }

    /** Emits exactly once per sign-in attempt with its outcome; UI consumes and clears. */
    private val _authEvents = kotlinx.coroutines.flow.MutableSharedFlow<AuthUiEvent>(extraBufferCapacity = 1)
    val authEvents: kotlinx.coroutines.flow.SharedFlow<AuthUiEvent> = _authEvents

    fun onSignInResult(event: com.smartstudy.app.data.auth.AuthEvent) {
        viewModelScope.launch {
            when (event) {
                is com.smartstudy.app.data.auth.AuthEvent.Success -> {
                    val profile = accountStore.profile.first()
                    // The Google idToken is single-use: spend it on our backend session now.
                    profile?.idToken?.let { token ->
                        progressSyncManager.exchangeGoogleToken(token)
                        progressSyncManager.pullNow()
                    }
                    _authEvents.emit(AuthUiEvent.SignedIn)
                }

                is com.smartstudy.app.data.auth.AuthEvent.Cancelled -> _authEvents.emit(AuthUiEvent.Dismissed)

                is com.smartstudy.app.data.auth.AuthEvent.Unavailable -> _authEvents.emit(AuthUiEvent.Unavailable)

                is com.smartstudy.app.data.auth.AuthEvent.Error -> _authEvents.emit(AuthUiEvent.Failed)
            }
        }
    }

    sealed interface AuthUiEvent {
        data object SignedIn : AuthUiEvent
        data object Dismissed : AuthUiEvent
        data object Unavailable : AuthUiEvent
        data object Failed : AuthUiEvent
    }

    /** Learn-first onboarding: flips only after the first successful generation. */
    val hasCompletedFirstScan: StateFlow<Boolean> = onboardingStore.hasCompletedFirstScan
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false,
        )

    /**
     * Carousel gate, tri-state until DataStore answers: null = still reading. The splash
     * navigation depends on this, so it must not guess `false` while disk I/O is in flight.
     */
    val hasSeenOnboarding: StateFlow<Boolean?> = onboardingStore.hasSeenOnboarding
        .map<Boolean, Boolean?> { it }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null,
        )

    /**
     * Firebase session mirror for the AppRoot guard: null = not yet resolved, true/false once
     * the first auth state lands. Kept here (not a separate gate ViewModel) so the dashboard
     * already holds the cold-start state when it becomes the start destination.
     */
    val signedIn: StateFlow<Boolean?> = firebaseAuthMirror()

    private fun firebaseAuthMirror(): StateFlow<Boolean?> {
        val flow = try {
            val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
            kotlinx.coroutines.flow.callbackFlow {
                val listener = com.google.firebase.auth.FirebaseAuth.AuthStateListener { firebaseAuth ->
                    trySend(firebaseAuth.currentUser != null)
                }
                trySend(auth.currentUser != null)
                awaitClose { auth.removeAuthStateListener(listener) }
            }
        } catch (_: Throwable) {
            // No Firebase config in this build: treat as signed-in so the gate doesn't trap
            // the app on Auth in CI builds (sign-in surfaces as unavailable, as before).
            kotlinx.coroutines.flow.flowOf(true)
        }
        return flow
            .map<Boolean, Boolean?> { it }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = null,
            )
    }

    init {
        viewModelScope.launch {
            // One-shot, idempotent maintenance on cold start.
            dashboardRepository.rollStreakIfNeeded()
            // Best-effort entitlement refresh; offline keeps the cached snapshot (the resolver
            // enforces the offline window). Result intentionally unused here.
            entitlementRepository.refresh()
        }
    }
}
