package com.smartstudy.app.ui.animation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMotionMathTest {

    @Test fun fraction_isClampedAndSafe() {
        assertEquals(1f, TimerMath.fraction(600, 600), 0f)
        assertEquals(0.5f, TimerMath.fraction(300, 600), 0f)
        assertEquals(0f, TimerMath.fraction(-5, 600), 0f)
        assertEquals(1f, TimerMath.fraction(900, 600), 0f)
        assertEquals(0f, TimerMath.fraction(10, 0), 0f)
    }

    @Test fun phase_followsThresholds() {
        val total = 600
        assertEquals(TimerPhase.Normal, TimerMath.phase(500, total, false))
        assertEquals(TimerPhase.Normal, TimerMath.phase(150, total, false)) // 25% but > 60 s
        assertEquals(TimerPhase.Warning, TimerMath.phase(60, total, false))
        assertEquals(TimerPhase.Warning, TimerMath.phase(11, total, false))
        assertEquals(TimerPhase.Critical, TimerMath.phase(10, total, false))
        assertEquals(TimerPhase.Critical, TimerMath.phase(0, total, false))
    }

    @Test fun phase_timedOutAlwaysExpired() {
        assertEquals(TimerPhase.Expired, TimerMath.phase(300, 600, true))
        assertEquals(TimerPhase.Expired, TimerMath.phase(0, 600, true))
    }

    @Test fun phase_shortRunStaysPrimaryUntilLow() {
        // 40 s run: > 25% left -> Normal even though under 60 s; amber only at <= 25% (10 s, which is Critical)
        assertEquals(TimerPhase.Normal, TimerMath.phase(40, 40, false))
        assertEquals(TimerPhase.Normal, TimerMath.phase(30, 40, false))
        assertEquals(TimerPhase.Critical, TimerMath.phase(10, 40, false))
        // 100 s run: Warning once <= 25 s left
        assertEquals(TimerPhase.Normal, TimerMath.phase(50, 100, false))
        assertEquals(TimerPhase.Warning, TimerMath.phase(25, 100, false))
    }

    @Test fun format_isFixedWidth() {
        assertEquals("00:00", TimerMath.format(0))
        assertEquals("00:09", TimerMath.format(9))
        assertEquals("01:05", TimerMath.format(65))
        assertEquals("10:00", TimerMath.format(600))
        assertEquals("00:00", TimerMath.format(-3))
        assertEquals("100:00", TimerMath.format(6000))
    }

    @Test fun celebration_onlyOnGenuineBeatAndNeverOnFailure() {
        assertTrue(ResultBeats.shouldCelebrate(false, false, newBest = true, streakMilestone = false, firstPerfect = false))
        assertTrue(ResultBeats.shouldCelebrate(false, false, false, streakMilestone = true, firstPerfect = false))
        assertTrue(ResultBeats.shouldCelebrate(false, false, false, false, firstPerfect = true))
        assertFalse(ResultBeats.shouldCelebrate(false, false, false, false, false))
        assertFalse(ResultBeats.shouldCelebrate(timedOut = true, failed = false, newBest = true, streakMilestone = true, firstPerfect = true))
        assertFalse(ResultBeats.shouldCelebrate(timedOut = false, failed = true, newBest = true, streakMilestone = true, firstPerfect = true))
    }
}
