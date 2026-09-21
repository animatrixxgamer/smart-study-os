package com.smartstudy.app.data.repo

import com.smartstudy.core.common.StudyDay
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.AccountDao
import com.smartstudy.core.database.ReviewDao
import com.smartstudy.core.entitlement.QuotaDefaults
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Everything the dashboard renders, as one observable snapshot.
 *
 * Combining **four independent sources into one Flow** is what keeps the dashboard honest
 * under concurrency: a review finishing in the background, a rewarded-ad bonus landing, and a
 * streak rollover at midnight each update their own table, and this stream re-emits the
 * combination. The alternative — reading four numbers once in `init` — is how dashboards end
 * up showing yesterday's data.
 */
@Singleton
class DashboardRepository @Inject constructor(
    private val reviewDao: ReviewDao,
    private val accountDao: AccountDao,
    private val timeProvider: TimeProvider,
    private val zone: ZoneId,
) {

    /**
     * Live snapshot. `limit == null` means the server has never been reached (fresh install,
     * offline) — the UI shows no quota banner rather than an invented number.
     */
    fun observeDashboard(): Flow<DashboardSnapshot> {
        val now = timeProvider.now()
        val endOfToday = StudyDay.of(now, zone).endOfDayExclusive().toEpochMilli()

        val dueCount = reviewDao.observeDueCount(dueBefore = endOfToday)
        val streak = accountDao.observeStreak()
        val vaultCount = reviewDao.observeVaultCount()
        val quota = accountDao.observeQuota()

        return combine(dueCount, streak, vaultCount, quota) { due, streakRow, vault, quotaRow ->
            DashboardSnapshot(
                dueToday = due,
                streakDays = streakRow?.currentDays ?: 0,
                vaultCount = vault,
                scansUsed = quotaRow?.consumed ?: 0,
                scansLimit = quotaRow?.limit,
            )
        }
    }

    /**
     * Streak rollover at first launch of a new study day.
     *
     * Rules: studying today keeps the streak; yesterday was the last allowed gap (a streak
     * counts *consecutive* days, so a missed day resets it); going **back** in time never
     * increases anything. Called once per cold start — cheap, idempotent, and it means the
     * dashboard never renders a stale streak after a day away.
     */
    suspend fun rollStreakIfNeeded() {
        val today = StudyDay.of(timeProvider.now(), zone)
        val todayKey = StudyDay.key(today.date)
        val current = accountDao.streak()

        when {
            current == null -> accountDao.upsertStreak(
                com.smartstudy.core.database.StudyStreakEntity(
                    currentDays = 0,
                    longestDays = 0,
                    lastStudyDayKey = null,
                ),
            )

            current.lastStudyDayKey == todayKey -> Unit // already counted today

            else -> {
                val yesterdayKey = StudyDay.key(today.date.minusDays(1))
                val continued = current.lastStudyDayKey == yesterdayKey
                val newCurrent = if (continued) current.currentDays + 1 else 1
                accountDao.upsertStreak(
                    current.copy(
                        currentDays = newCurrent,
                        longestDays = maxOf(current.longestDays, newCurrent),
                        lastStudyDayKey = todayKey,
                    ),
                )
            }
        }
    }
}

/** Pure projection for the dashboard screen; no Room types leak past this point. */
data class DashboardSnapshot(
    val dueToday: Int,
    val streakDays: Int,
    val vaultCount: Int,
    val scansUsed: Int,
    /** Null until the first successful server sync: show no banner rather than a guess. */
    val scansLimit: Int?,
) {
    val scansRemaining: Int?
        get() = scansLimit?.let { (it - scansUsed).coerceAtLeast(0) }

    /** Vault rule surfaced as data, so the dashboard can nudge before review does the blocking. */
    val vaultBlocksNewContent: Boolean get() = vaultCount > 0

    companion object {
        /** Fallback when the server has never synced: [QuotaDefaults.FREE_DAILY_SCANS]. */
        val DEFAULT_LIMIT = QuotaDefaults.FREE_DAILY_SCANS
    }
}
