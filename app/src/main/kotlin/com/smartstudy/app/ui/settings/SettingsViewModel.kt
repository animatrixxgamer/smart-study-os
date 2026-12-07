package com.smartstudy.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.region.RegionSelection
import com.smartstudy.app.data.region.RegionStore
import com.smartstudy.app.data.settings.AppPalette
import com.smartstudy.app.data.settings.AppSettings
import com.smartstudy.app.data.settings.AppSettingsStore
import com.smartstudy.app.data.settings.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Settings state: appearance (theme + accent) and the country/exam preference. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsStore: AppSettingsStore,
    private val regionStore: RegionStore,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsStore.settings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AppSettings(),
        )

    val region: StateFlow<RegionSelection?> = regionStore.selection
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsStore.setThemeMode(mode) }
    }

    fun setPalette(palette: AppPalette) {
        viewModelScope.launch { settingsStore.setPalette(palette) }
    }

    fun setReduceMotion(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setReduceMotion(enabled) }
    }

    fun setForceMotion(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setForceMotion(enabled) }
    }

    fun setCountry(code: String) {
        viewModelScope.launch { regionStore.setCountry(code) }
    }

    fun setExamBoard(boardId: String?) {
        viewModelScope.launch { regionStore.setBoard(boardId) }
    }
}
