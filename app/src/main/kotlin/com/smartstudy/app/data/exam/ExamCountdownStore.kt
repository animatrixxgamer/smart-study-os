package com.smartstudy.app.data.exam

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.examDataStore by preferencesDataStore(name = "exam_countdown")

/** The exam the dashboard counts down to; null until the student sets one. */
data class ExamTarget(
    val name: String,
    /** Local calendar date of the exam (midnight-based countdown, not instants). */
    val date: LocalDate,
) {
    /** Whole days between today and the exam; 0 on exam day, negative once passed. */
    fun daysUntil(today: LocalDate): Int = java.time.temporal.ChronoUnit.DAYS.between(today, date).toInt()
}

@Singleton
class ExamCountdownStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val nameKey = stringPreferencesKey("exam_name")
    private val epochDayKey = longPreferencesKey("exam_epoch_day")

    val exam: Flow<ExamTarget?> = context.examDataStore.data.map { prefs ->
        val name = prefs[nameKey] ?: return@map null
        val epochDay = prefs[epochDayKey] ?: return@map null
        ExamTarget(name = name, date = LocalDate.ofEpochDay(epochDay))
    }

    suspend fun setExam(name: String, date: LocalDate) {
        context.examDataStore.edit { prefs ->
            prefs[nameKey] = name
            prefs[epochDayKey] = date.toEpochDay()
        }
    }

    suspend fun clear() {
        context.examDataStore.edit { prefs ->
            prefs.remove(nameKey)
            prefs.remove(epochDayKey)
        }
    }

    companion object {
        fun today(zoneId: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.now().atZone(zoneId).toLocalDate()
    }
}
