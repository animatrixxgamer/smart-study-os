package com.smartstudy.app.data.study

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studyModeDataStore by preferencesDataStore(name = "study_mode")

/**
 * How a review session behaves.
 *
 * The same cards and the same SM-2 scheduler drive all four, so switching mode never changes
 * what is scheduled — only how it is presented:
 *  - [QUIZ]    reveal, then grade with interval previews (the default).
 *  - [READING] answer always visible, "next" marks it reviewed (Good).
 *  - [EXAM]    three minutes per question, no interval hints — exam pace.
 *  - [CBT]     one minute per question, no hints, timed like a computer-based test.
 *
 * Persisted so the student's chosen mode survives a restart; it is a preference, not study data.
 */
enum class StudyMode {
    QUIZ,
    READING,
    EXAM,
    CBT;

    val isTimed: Boolean get() = this == EXAM || this == CBT

    /** Seconds allowed per card, or 0 when the mode is untimed. */
    val secondsPerCard: Int
        get() = when (this) {
            EXAM -> 180
            CBT -> 60
            else -> 0
        }

    /** Exam-style sessions deliberately hide the "Good · 6 d" previews. */
    val showsIntervalHints: Boolean get() = this == QUIZ
}

@Singleton
class StudyModeStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val modeKey = stringPreferencesKey("mode")

    val mode: Flow<StudyMode> = context.studyModeDataStore.data.map { prefs ->
        prefs[modeKey]?.let { stored -> StudyMode.entries.firstOrNull { it.name == stored } }
            ?: StudyMode.QUIZ
    }

    suspend fun setMode(mode: StudyMode) {
        context.studyModeDataStore.edit { prefs -> prefs[modeKey] = mode.name }
    }
}
