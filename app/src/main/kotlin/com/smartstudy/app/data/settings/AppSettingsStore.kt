package com.smartstudy.app.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appSettingsDataStore by preferencesDataStore(name = "app_settings")

/** Light / dark / follow the phone. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Accent palette. The labels are localized in the UI; only the identity lives here so the theme
 * layer owns every actual colour value.
 */
enum class AppPalette { VIOLET, AQUA, SUNSET, FOREST, ROSE }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val palette: AppPalette = AppPalette.VIOLET,
    /**
     * The student's own "reduce motion" preference. OR'd with the system animator scale by
     * `ProvideMotion`, so either one turning motion off is enough.
     */
    val reduceMotion: Boolean = false,
    /**
     * When true, Retain animates even if the phone's system animator scale is 0. Never overrides
     * [reduceMotion]: a student who asked for less motion still gets none.
     */
    val forceMotion: Boolean = false,
)

/**
 * Appearance preferences, device-local.
 *
 * Deliberately not synced: a phone in a dark lecture hall should stay dark regardless of what a
 * student picked on their tablet, and appearance must work before sign-in.
 */
@Singleton
class AppSettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val themeKey = stringPreferencesKey("theme_mode")
    private val paletteKey = stringPreferencesKey("palette")
    private val reduceMotionKey = booleanPreferencesKey("reduce_motion")
    private val forceMotionKey = booleanPreferencesKey("force_motion")

    val settings: Flow<AppSettings> = context.appSettingsDataStore.data.map { prefs ->
        AppSettings(
            themeMode = ThemeMode.entries.firstOrNull { it.name == prefs[themeKey] } ?: ThemeMode.SYSTEM,
            palette = AppPalette.entries.firstOrNull { it.name == prefs[paletteKey] } ?: AppPalette.VIOLET,
            reduceMotion = prefs[reduceMotionKey] ?: false,
            forceMotion = prefs[forceMotionKey] ?: false,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.appSettingsDataStore.edit { prefs -> prefs[themeKey] = mode.name }
    }

    suspend fun setPalette(palette: AppPalette) {
        context.appSettingsDataStore.edit { prefs -> prefs[paletteKey] = palette.name }
    }

    suspend fun setReduceMotion(enabled: Boolean) {
        context.appSettingsDataStore.edit { prefs -> prefs[reduceMotionKey] = enabled }
    }

    suspend fun setForceMotion(enabled: Boolean) {
        context.appSettingsDataStore.edit { prefs -> prefs[forceMotionKey] = enabled }
    }
}
