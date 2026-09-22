package com.smartstudy.core.progress

/**
 * XP and level rules.
 *
 * Deliberately pure and tiny: the same numbers must run in the app (to show progress) and on
 * the server (to keep accounts consistent), so nothing here may depend on Android, coroutines
 * or storage.
 *
 * Curve: level N requires [BASE_XP] * N^1.5 total-ish — implemented as per-level costs that
 * grow slowly, so early levels land in minutes (goal-gradient effect) and later ones stay
 * meaningful without becoming a grind wall.
 */
object ProgressEngine {

    /** XP awarded per graded review card. Rating-weighted: honest effort earns more. */
    object XpRewards {
        const val AGAIN = 2
        const val HARD = 5
        const val GOOD = 10
        const val EASY = 8
    }

    const val BASE_XP_PER_LEVEL = 100
    const val LEVEL_GROWTH_NUMERATOR = 3
    const val LEVEL_GROWTH_DENOMINATOR = 2

    /** XP needed to advance *from* level [level] to level+1. */
    fun xpForLevel(level: Int): Int =
        (BASE_XP_PER_LEVEL * Math.pow(level.toDouble(), LEVEL_GROWTH_NUMERATOR / LEVEL_GROWTH_DENOMINATOR.toDouble()))
            .toInt().coerceAtLeast(BASE_XP_PER_LEVEL)

    fun levelFor(totalXp: Long): Int {
        var level = 1
        var remaining = totalXp
        while (remaining >= xpForLevel(level)) {
            remaining -= xpForLevel(level)
            level++
        }
        return level
    }

    data class State(
        val totalXp: Long = 0,
        val level: Int = 1,
        val xpIntoLevel: Int = 0,
        val xpForNextLevel: Int = xpForLevel(1),
    ) {
        val fractionToNextLevel: Float get() = if (xpForNextLevel <= 0) 0f else xpIntoLevel.toFloat() / xpForNextLevel
    }

    fun stateFor(totalXp: Long): State {
        var level = 1
        var remaining = totalXp
        while (remaining >= xpForLevel(level)) {
            remaining -= xpForLevel(level)
            level++
        }
        return State(totalXp = totalXp, level = level, xpIntoLevel = remaining.toInt(), xpForNextLevel = xpForLevel(level))
    }

    /**
     * Adds XP and returns the new state plus whether this addition crossed a level boundary
     * (the UI celebrates exactly once per crossing, keyed on this flag — never on level value,
     * or a re-render would re-trigger the confetti).
     */
    fun addXp(state: State, xp: Int): Pair<State, Boolean> {
        if (xp <= 0) return state to false
        val total = state.totalXp + xp
        val before = state.level
        val after = stateFor(total)
        return after to (after.level > before)
    }
}
