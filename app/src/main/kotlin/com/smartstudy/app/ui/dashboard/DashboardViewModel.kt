package com.smartstudy.app.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.onboarding.OnboardingStore
import com.smartstudy.app.data.progress.ProgressStore
import com.smartstudy.app.data.repo.DashboardRepository
import com.smartstudy.app.data.repo.DashboardSnapshot
import com.smartstudy.app.data.repo.MistakeVaultRepository
import com.smartstudy.app.data.repo.VaultGating
import com.smartstudy.core.entitlement.EntitlementRepository
import com.smartstudy.core.progress.ProgressEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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
    onboardingStore: OnboardingStore,
    private val entitlementRepository: EntitlementRepository,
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

    /** Learn-first onboarding: flips only after the first successful generation. */
    val hasCompletedFirstScan: StateFlow<Boolean> = onboardingStore.hasCompletedFirstScan
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false,
        )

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
