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
import kotlinx.coroutines.flow.firstOrNull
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
    private val dashboardRepository: DashboardRepository,
    private val vaultRepository: MistakeVaultRepository,
    progressStore: ProgressStore,
    private val onboardingStore: OnboardingStore,
    private val examStore: ExamCountdownStore,
    private val regionStore: com.smartstudy.app.data.region.RegionStore,
    private val accountStore: AccountStore,
    private val progressSyncManager: ProgressSyncManager,
    private val entitlementRepository: EntitlementRepository,
    private val tutorChatStore: com.smartstudy.app.data.tutor.TutorChatStore,
    private val premiumSimulator: com.smartstudy.app.data.repo.PremiumSimulator,
    private val authTokenStore: com.smartstudy.app.di.AuthTokenStore,
    private val api: com.smartstudy.core.network.SmartStudyApi,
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

    /**
     * Re-reads the server's scan quota (cold start, returning from the paywall, and right after
     * the rewarded-scan sheet closes). The card — and the "earn more solves" offer under it —
     * is only honest while this value is fresh.
     */
    fun refreshQuota() {
        viewModelScope.launch { dashboardRepository.refreshQuota() }
    }

    fun setExam(name: String, date: LocalDate) {
        viewModelScope.launch { examStore.setExam(name, date) }
    }

    /** Country + target exam; null until chosen at registration or in the account sheet. */
    val region: StateFlow<com.smartstudy.app.data.region.RegionSelection?> = regionStore.selection
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    fun setCountry(code: String) {
        viewModelScope.launch { regionStore.setCountry(code) }
    }

    fun setExamBoard(boardId: String?) {
        viewModelScope.launch { regionStore.setBoard(boardId) }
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

    /**
     * Deletes the account end-to-end (Play data-safety requirement for apps with sign-in):
     *
     *  1. Server side — `DELETE v1/me` removes the progress snapshot, scan-quota ledger and
     *     bonus-credit rows for this user. (Session tokens are not individually revoked —
     *     the HMAC scheme has no per-user state — but they expire within an hour.)
     *  2. Local side — every device-local store is wiped **regardless of whether the server
     *     call succeeded** (local-first: this device must forget the student even when
     *     offline; the server purge is retried by the user re-requesting deletion if it ever
     *     failed). Firebase's session is signed out last so the AppRoot listener navigates to
     *     the Auth gate once everything is already gone.
     *
     * [onDeleted] fires exactly once after the local wipe completes, for UI feedback.
     */
    fun deleteAccount(onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            val profile = accountStore.profile.firstOrNull()
            val serverOutcome = runCatching {
                api.deleteAccount(
                    com.smartstudy.core.api.DeleteAccountRequest(confirmPhrase = "DELETE"),
                )
            }.isSuccess

            tutorChatStore.clearHistory()
            runCatching { vaultRepository.clearAll() }
            runCatching { examStore.clear() }
            runCatching { regionStore.clear() }
            runCatching { onboardingStore.reset() }
            runCatching { premiumSimulator.setEnabled(false) }
            runCatching { entitlementRepository.wipeLocalEntitlements() }
            authTokenStore.clear()
            accountStore.clear()

            try {
                com.google.firebase.auth.FirebaseAuth.getInstance().signOut()
            } catch (_: Throwable) {
                // No Firebase config in this build: local state is already gone.
            }
            android.util.Log.i(
                "AccountDeletion",
                "account deleted locally (uid=${profile?.uid ?: "?"}, server=$serverOutcome)",
            )
            onDeleted()
        }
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
    val signedIn: StateFlow<Boolean?> = signedInMirror()

    /**
     * Auth-gate signal, deliberately **profile-driven** (DataStore survives rotation AND
     * process death), with the Firebase session as the secondary signal.
     *
     * The naive approach — mirroring `FirebaseAuth.currentUser` alone — logs the student out
     * on every configuration change: while the activity recreates, Firebase's in-memory
     * session momentarily reports null and the gate fired. Here a persisted profile keeps the
     * student signed in through restore windows; only an explicit sign-out or account
     * deletion (both clear [AccountStore]) actually returns them to the Auth screen.
     */
    private fun signedInMirror(): StateFlow<Boolean?> {
        val firebaseMirror = try {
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
        return kotlinx.coroutines.flow.combine(accountStore.profile, firebaseMirror) { profile, firebaseIn ->
            profile != null || firebaseIn
        }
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
            // Quota card numbers come from the server; without this pull the card would keep
            // showing the bundled default limit and never reveal the rewarded-scan offer.
            dashboardRepository.refreshQuota()
            // Best-effort entitlement refresh; offline keeps the cached snapshot (the resolver
            // enforces the offline window). Result intentionally unused here.
            entitlementRepository.refresh()
        }
    }
}
