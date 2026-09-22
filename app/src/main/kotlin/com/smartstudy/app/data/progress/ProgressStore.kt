package com.smartstudy.app.data.progress

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartstudy.core.progress.ProgressEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.progressDataStore by preferencesDataStore(name = "progress")

/**
 * Local study-progress store (XP total).
 *
 * Kept client-side for now: XP is a motivational layer, not an entitlement, so losing it on
 * reinstall is acceptable for M2 and the server sync can layer on later without changing
 * call sites (the Flow becomes server-reconciled, rules stay in [ProgressEngine]).
 */
@Singleton
class ProgressStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val totalXp = longPreferencesKey("total_xp")

    val state: Flow<ProgressEngine.State> = context.progressDataStore.data.map { prefs ->
        ProgressEngine.stateFor(prefs[totalXp] ?: 0L)
    }

    /** Returns (before, after) so the caller can detect a level-up crossing exactly once. */
    suspend fun addXp(xp: Int): Pair<ProgressEngine.State, ProgressEngine.State> {
        var before = ProgressEngine.stateFor(0)
        var after = before
        context.progressDataStore.edit { prefs ->
            before = ProgressEngine.stateFor(prefs[totalXp] ?: 0L)
            after = ProgressEngine.addXp(before, xp).first
            prefs[totalXp] = after.totalXp
        }
        return before to after
    }
}
