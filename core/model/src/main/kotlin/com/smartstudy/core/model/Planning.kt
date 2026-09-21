package com.smartstudy.core.model

import java.time.Instant
import java.time.LocalDate

/** Deadlines, generated study plans, focus sessions, gamification. */

enum class DeadlineKind { ASSIGNMENT, EXAM, PROJECT, READING, OTHER }

/** Effort is guessed at creation, refined by the AI planner. */
enum class EffortEstimate { SMALL, MEDIUM, LARGE }

data class Deadline(
    val id: DeadlineId,
    val userId: UserId,
    val subjectId: SubjectId,
    val title: String,
    val kind: DeadlineKind,
    /** Local due date as the student perceives it (not an instant) — avoids TZ bugs. */
    val dueDate: LocalDate,
    val dueTimeLocal: String? = null,
    val weightPercent: Double? = null,
    val effort: EffortEstimate = EffortEstimate.MEDIUM,
    val completed: Boolean = false,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** A single block on the weekly plan. */
data class StudyPlanBlock(
    val id: String,
    val planId: StudyPlanId,
    val subjectId: SubjectId,
    val deadlineId: DeadlineId? = null,
    val title: String,
    val startAt: Instant,
    val durationMinutes: Int,
    val kind: BlockKind = BlockKind.STUDY,
    val completedAt: Instant? = null,
    /** Why the planner chose this slot — shown in a "why?" sheet, not hidden from users. */
    val rationale: String? = null,
) {
    enum class BlockKind { STUDY, REVIEW, PRACTICE_QUIZ, BREAK, BUFFER }
}

/**
 * A generated weekly plan. [revision] increments each time the planner reshuffles after a
 * deadline change, and the client keeps the previous revision until the new one is acked.
 */
data class StudyPlan(
    val id: StudyPlanId,
    val userId: UserId,
    val weekStart: LocalDate,
    val revision: Int,
    val blocks: List<StudyPlanBlock>,
    val generatedAt: Instant,
    val createdBy: Provenance = Provenance.AI,
) {
    enum class Provenance { AI, MANUAL }
}

/**
 * A focus session. `interrupted` distinguishes "student closed the app" from "student gave
 * up" so streak logic is not punishing about life happening.
 */
data class PomodoroSession(
    val id: PomodoroSessionId,
    val userId: UserId,
    val subjectId: SubjectId?,
    val startedAt: Instant,
    val endedAt: Instant?,
    val plannedMinutes: Int,
    val focusedSeconds: Int,
    val interrupted: Boolean,
    val studyDayKey: String,
)

enum class AchievementCode {
    FIRST_SCAN,
    SEVEN_DAY_STREAK,
    THIRTY_DAY_STREAK,
    HUNDRED_CARDS_MASTERED,
    FIRST_QUIZ_PASSED,
    FIVE_HOURS_FOCUSED,
    PLAN_COMPLETED,
}

data class Achievement(
    val id: AchievementId,
    val code: AchievementCode,
    val titleKey: String,
    val descriptionKey: String,
    /** XP granted on unlock; the XP ledger is append-only. */
    val xpReward: Int,
)

data class UserAchievement(
    val achievementId: AchievementId,
    val userId: UserId,
    val unlockedAt: Instant,
    /** Progress toward a locked achievement, for progress bars. */
    val progressCurrent: Int = 0,
    val progressTarget: Int = 0,
)

/** Append-only XP ledger: level and streak are derived, never stored as mutable truth. */
data class XpEvent(
    val id: String,
    val userId: UserId,
    val source: XpSource,
    val amount: Int,
    val occurredAt: Instant,
    /** Idempotency key so a retried sync cannot double-award XP. */
    val idempotencyKey: String,
)

enum class XpSource { FLASHCARD_REVIEWED, CARD_MASTERED, QUIZ_COMPLETED, SCAN_PROCESSED, PLAN_BLOCK_DONE, POMODORO_COMPLETED, ACHIEVEMENT }
