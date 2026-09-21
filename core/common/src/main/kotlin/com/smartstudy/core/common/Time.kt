package com.smartstudy.core.common

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * All time-dependent logic goes through this seam. Scheduling, quota windows, streak
 * rollover and entitlement grace periods are otherwise untestable.
 */
fun interface TimeProvider {
    fun now(): Instant
}

object SystemTimeProvider : TimeProvider {
    override fun now(): Instant = Instant.now()
}

/** Test double. Prefer this over mocking a clock library. */
class MutableTimeProvider(private var current: Instant) : TimeProvider {
    override fun now(): Instant = current
    fun advanceSeconds(seconds: Long) { current = current.plusSeconds(seconds) }
    fun advanceDays(days: Long) { current = current.plusSeconds(days * 86_400) }
    fun set(instant: Instant) { current = instant }
}

/**
 * The user's *study day* boundary.
 *
 * Spaced repetition and the free scan allowance both reset at local midnight, so the
 * zone must be explicit and stored per user rather than inferred from the device —
 * otherwise a traveller who crosses timezones can double-spend their daily allowance.
 */
data class StudyDay(
    val date: LocalDate,
    val zone: ZoneId,
) : Comparable<StudyDay> {
    fun startOfDay(): Instant = date.atStartOfDay(zone).toInstant()
    fun endOfDayExclusive(): Instant = date.plusDays(1).atStartOfDay(zone).toInstant()
    override fun compareTo(other: StudyDay): Int = date.compareTo(other.date)

    companion object {
        fun of(instant: Instant, zone: ZoneId): StudyDay =
            StudyDay(instant.atZone(zone).toLocalDate(), zone)

        /** ISO-8601 day key, e.g. `2026-09-13`. Safe to send to the server. */
        fun key(date: LocalDate): String = date.toString()
    }
}
