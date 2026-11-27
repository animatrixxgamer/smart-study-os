package com.smartstudy.app.data.region

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.regionDataStore by preferencesDataStore(name = "region")

/**
 * Country + target exam, persisted on the device.
 *
 * Deliberately local-only for now: this is a preference, not study data, so it does not need a
 * server round-trip and must still work offline. Signing out does NOT clear it — the next
 * student on the same phone should still see their own country's exams until they change it.
 */
@Singleton
class RegionStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val countryKey = stringPreferencesKey("country_code")
    private val boardKey = stringPreferencesKey("exam_board_id")

    /** Null until the student has chosen a country (registration or settings). */
    val selection: Flow<RegionSelection?> = context.regionDataStore.data.map { prefs ->
        val code = prefs[countryKey] ?: return@map null
        val country = Regions.byCode(code)
        RegionSelection(country = country, board = Regions.board(country, prefs[boardKey]))
    }

    suspend fun setCountry(code: String) {
        context.regionDataStore.edit { prefs ->
            prefs[countryKey] = code
            // A board belongs to one country: switching country drops the stale one.
            prefs.remove(boardKey)
        }
    }

    /** Registration sets a country only when the student has not chosen one on this device. */
    suspend fun setCountryIfUnset(code: String) {
        context.regionDataStore.edit { prefs ->
            if (prefs[countryKey] == null) prefs[countryKey] = code
        }
    }

    suspend fun setBoard(boardId: String?) {
        context.regionDataStore.edit { prefs ->
            if (boardId == null) prefs.remove(boardKey) else prefs[boardKey] = boardId
        }
    }

    /** Account deletion: the next account starts with no assumed country. */
    suspend fun clear() {
        context.regionDataStore.edit { prefs ->
            prefs.remove(countryKey)
            prefs.remove(boardKey)
        }
    }
}
