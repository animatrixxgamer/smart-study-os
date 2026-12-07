# Real Exam section — scope & plan (planning only, not implemented)

Status: **draft / not started**. This document scopes the third brainstorm item
("Real Exam" as a top-level section) so it can be implemented in a focused PR later.
Nothing here has been coded yet; no files were changed for this plan.

## 1. Goal

Give exam practice its own top-level home, the way Tutor and Review already have one,
instead of living inside two other places (Review's mode chips and the Practice hub).
The new **Exam** tab is where a student goes when they have a paper coming up:

- see their real board's paper timing (already shipped in `ExamTimings`),
- import a past paper they already own,
- run a board-paced multiple-choice session grounded in that paper or their notes,
- see past exam scores and retake.

At the same time, **remove Exam and CBT from Review's mode selector** so Review keeps
only Quiz (spaced repetition with grading) and Reading (always-visible answers).
Review's timed Exam/CBT pacing was a misuse of the spaced-repetition queue; exam
practice belongs in its own section.

Exam and CBT runs still reuse the existing `quiz?subjectId=&mode=&board=` session,
results and history routes and `StudyMode.EXAM`/`CBT`. No new run engine is needed.

## 2. Navigation changes (`app/.../MainActivity.kt`)

### 2.1 Destination

Add to the `Destination` enum:

```kotlin
/** Real exam practice: board timing, imported past papers, board-paced runs. */
EXAM("exam"),
```

### 2.2 Bottom bar

```kotlin
private val bottomTabs = listOf(
    Destination.DASHBOARD,
    Destination.SOLVER,
    Destination.REVIEW,
    Destination.EXAM,
    Destination.TUTOR,
)
```

Five tabs is tight on small phones but matches the existing floating bar; labels are
short. If crowding becomes a problem, the fallback is to drop Solver to a dashboard
action (it already is one) — decide at implementation time, not now.

`TabVisual` mapping for `Destination.EXAM`:

```kotlin
Destination.EXAM -> TabVisual(Icons.Filled.Timer, Icons.Outlined.Timer, R.string.nav_exam)
```

(Extended material icons are already a dependency, so `Icons.Filled.Timer` is available.)

### 2.3 NavHost

```kotlin
composable(Destination.EXAM.route) {
    com.smartstudy.app.ui.exam.ExamRoute(
        onOpenHistory = { subjectId ->
            navController.navigateWithSlide("quiz_history?subjectId=$subjectId")
        },
        onStart = { subjectId, mode, boardId ->
            navController.navigateWithSlide(
                "quiz?subjectId=$subjectId&mode=${mode.name}&board=$boardId",
            )
        },
        onOpenSettings = { navController.navigateWithSlide(Destination.SETTINGS.route) },
    )
}
```

### 2.4 Practice hub disposition

The existing `Destination.PRACTICE` route and `PracticeScreen` already do
subject-first Exam/CBT runs and past-paper import. To avoid two parallel hubs,
**convert** `ui/practice` into `ui/exam` (rename package + `PracticeViewModel` →
`ExamViewModel`, `PracticeScreen` → `ExamScreen`) and re-point the dashboard's
"Practice" card (`onOpenPractice`) at `Destination.EXAM.tabRoute`. Keep
`Destination.PRACTICE` as a one-release alias that navigates to `Destination.EXAM`
so any in-flight deep links do not break, then remove it. This is the smallest
change that does not leave a duplicate screen.

## 3. Review changes (`app/.../ui/review/ReviewScreen.kt`)

In `ModeSelector`, stop iterating `StudyMode.entries`. Render only `QUIZ` and
`READING`:

```kotlin
listOf(StudyMode.QUIZ, StudyMode.READING).forEach { candidate -> ... }
```

Keep the `StudyMode` enum, `isTimed`, `secondsPerCard`, `showsIntervalHints` and
the `TimedBadge`/interval-hint branches in `ReviewingCard` untouched — they are
still used by the Exam section via the quiz session. Removing them would be a
larger, riskier change with no benefit. The dead branches simply never trigger
from Review again.

`ReviewViewModel` keeps its `mode` flow and `setMode`; default stays `QUIZ`.

Strings `review_mode_exam` / `review_mode_cbt` stay in `strings.xml` (still used by
the Exam section's mode chips).

## 4. Exam home — screen design (`ui/exam/ExamScreen.kt`)

Scrollable `Column`, same spacing/enter-animation conventions as `PracticeScreen`.
Sections, top to bottom:

1. **Header** — title `exam_title` ("Exam"), subtitle `exam_subtitle`
   ("Real papers, real pace."), plus an exam-countdown line when an exam target
   is set (reuse `ExamCountdownCard` data, read-only here).

2. **Board & timing card** (reuse `ExamTimingCard`) — board name from `RegionStore`,
   paper name, minutes, questions, seconds/question, source citation, verified badge.
   A "Change board" link opens Settings (country/board picker lives there). Honest
   copy when `verified == false`.

3. **Mode chips** — `StudyMode.EXAM` and `StudyMode.CBT` only (no Quiz/Reading).
   Body text per mode (`practice_mode_exam_body` / `practice_mode_cbt_body`).

4. **Subject picker** — same list as today (due counts, "General" only when it has
   cards), selected-subject highlight.

5. **Run card** — selected subject name, `runQuestions`, `runMinutes`, source line
   ("Questions from: imported paper (2023) / your notes"), Start button (enabled
   when a subject is selected and has material; disabled honestly otherwise).

6. **Imported past papers card** (reuse `PastQuestionsCard`) — list papers for the
   selected subject; paste import (year + text) with the existing 120-char minimum.
   Future: camera/PDF capture feeds the same `PastPaperRepository.save` path.

7. **Past exam scores card** — attempts for the selected subject filtered to
   exam/CBT modes (see §5), newest first, each with date, score, correct/total,
   mode badge, and "Retake" → starts a fresh run over the same subject/mode.
   Empty state explains there are no exam attempts yet.

8. **Honesty footer** — `exam_sources_body`: the app never downloads or scrapes
   board papers; import a paper you own or practise board-style questions generated
   from your notes; timing figures come from official board documents (see source
   line).

## 5. Data / model changes

### 5.1 Mode on attempts (schema migration v4 → v5)

`QuizAttemptEntity` has no `mode` column, so past exam scores cannot be filtered
today. Add:

```kotlin
@ColumnInfo(name = "mode") val mode: String = StudyMode.QUIZ.name,
```

with a migration:

```kotlin
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db) {
        db.execSQL("ALTER TABLE quiz_attempts ADD COLUMN mode TEXT NOT NULL DEFAULT 'QUIZ'")
    }
}
```

and register it in `MIGRATIONS`. Update `QuizSessionViewModel` to pass
`mode = mode.name` into `QuizAttemptEntity`. Bump `version = 5`.

`QuizHistoryRow` / `completedAttempts` query should also surface `mode` so the
Exam home can filter. Either add `mode` to `QuizHistoryRow` and the SQL select,
or add a dedicated `completedExamAttempts(subjectId, limit)` query. Prefer the
dedicated query to keep the migration's read surface small.

### 5.2 ExamViewModel

Mirror `PracticeViewModel` but add:
- `examCountdown` from `ExamCountdownStore` (optional; read-only).
- `pastExamAttempts: List<QuizHistoryRow>` for the selected subject, observed via
  the new DAO query.
- `retake(attempt)` → emits a `PracticeStart`-style start request with the
  attempt's mode. (Retake currently always uses `QUIZ`; needs to carry mode.)

`PracticeStart` already carries `mode`; reuse it. `ExamViewModel.start()` keeps
the current behaviour of persisting mode to `StudyModeStore` first.

### 5.3 PastPaperRepository

No change needed; `observe(subjectId)` and `save(...)` already cover import.
Future camera/PDF capture lands as a new importer that produces text and calls
`save`, so this plan does not touch the repository.

## 6. Strings to add (`app/.../res/values/strings.xml`)

Navigation: `nav_exam`.

Exam home: `exam_title`, `exam_subtitle`, `exam_countdown_line`,
`exam_mode_label`, `exam_subject_label`, `exam_run_source`, `exam_start`,
`exam_start_hint`, `exam_past_scores_title`, `exam_past_scores_empty`,
`exam_past_score_row` (format: mode · score · correct/total · date),
`exam_retake`, `exam_sources_title`, `exam_sources_body`, `exam_change_board`.

Reuse existing: `practice_timing_*`, `practice_past_*`, `practice_subject_*`,
`practice_mode_*_body`, `review_mode_exam`, `review_mode_cbt`.

## 7. Files touched (when implemented)

Create:
- `app/src/main/kotlin/com/smartstudy/app/ui/exam/ExamRoute.kt`
- `app/src/main/kotlin/com/smartstudy/app/ui/exam/ExamScreen.kt`
- `app/src/main/kotlin/com/smartstudy/app/ui/exam/ExamViewModel.kt`

Modify:
- `MainActivity.kt` — Destination, bottomTabs, TabVisual, NavHost composable.
- `ReviewScreen.kt` — `ModeSelector` chip list.
- `PracticeScreen.kt` / `PracticeViewModel` — rename to `ui/exam` (or keep and
  have ExamRoute delegate; decision at implementation).
- `QuizSessionViewModel.kt` — pass mode into `QuizAttemptEntity`.
- `Entities.kt` / `Daos.kt` / `StudyDatabase.kt` — mode column + migration.
- `strings.xml` — new strings.
- `DashboardRoute` — re-point `onOpenPractice` (or add `onOpenExam`).

Tests:
- `ExamTimingsTest` already guards the timing table; no change.
- Add `ExamViewModelTest` (or reuse `PracticeViewModel` tests if renamed) covering
  subject selection, mode switching, start request carries mode/board, past-paper
  list follows selected subject.
- Add a migration test for v4→v5 (mode column default `QUIZ`) if the project's
  test infra supports Room migration tests; otherwise note as manual.

## 8. Risks & open questions

- **Five bottom tabs** on 360 dp-wide phones. Mitigation: short labels and the
  existing floating bar; revisit if it looks cramped.
- **Practice vs Exam duplication**: the plan recommends converting Practice into
  Exam rather than keeping both. If the team wants to keep a separate
  subject-first "Practice" entry point, instead keep Practice as-is and make the
  Exam tab a thinner "exam home" that links into Practice. Decide before coding.
- **Mode persistence on attempts**: adding a column requires a migration and
  updating every `insertAttempt` call site. There is only one call site today
  (`QuizSessionViewModel`), so the blast radius is small, but it must not be
  forgotten or exam scores will all read as `QUIZ`.
- **Retake carrying mode**: `QuizHistoryRoute.onRetake` currently hard-codes
  `StudyMode.QUIZ`. Exam retakes need the attempt's mode; update that route to
  accept/pass mode (or add a separate exam retake path).
- **Question sourcing**: this plan keeps the existing stance — student-imported
  past papers (legal, personal use) plus AI board-style questions from the
  student's own material. It does not add licensed banks or a syllabus blueprint;
  those are separate follow-ups in the brainstorm. The Exam home's honesty footer
  must keep stating that the app never downloads or scrapes board papers.
- **No visual verification possible here**: no emulator; UI work will need a
  device check.

## 9. Out of scope (explicitly not part of this plan)

- Camera/PDF past-paper capture (brainstorm item 3).
- Syllabus blueprint + board-style mock generator (brainstorm item 4).
- Exam palette, flagging, time warnings, resume (brainstorm item 5).
- Unused animation helper wiring (brainstorm item 6).
- Tutor citations sheet, stop/regenerate, attachments (brainstorm item 7).
- Accessibility + haptics pass (brainstorm item 8).
- Any change to `StudyMode` enum values or the quiz session engine.

## 10. Suggested implementation order (for later)

1. Navigation skeleton: add `Destination.EXAM`, bottom tab, empty `ExamRoute`,
   wire dashboard card → tab. Build + tests green.
2. Review: remove Exam/CBT chips from `ModeSelector`.
3. Rename `ui/practice` → `ui/exam`, update references, keep behaviour identical.
4. Schema migration: add `mode` to `QuizAttemptEntity`, update `QuizSessionViewModel`.
5. Add past exam scores card to Exam home + retake carrying mode.
6. Strings + honesty footer; device check of layout.

Stop after each step and run `:app:compileDebugKotlin` and `:app:testDebugUnitTest`.
