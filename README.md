# Smart Study OS

![Smart Study OS logo](site/assets/logo.png)

**Smart Study OS** is an Android study app: solve a problem from a photo, turn notes into grounded
summaries, flashcards and quizzes, and review them on an SM-2 schedule. Practice sessions are
subject-first — pick a subject, then Quiz, Exam or CBT — and all three are real multiple-choice
runs; Exam and CBT are timed at the pace of the student's actual board paper. Every attempt is
scored and kept so the student can see past results and retake.

## Short description

Smart Study OS (Retain) is an Android learning platform featuring AI-powered problem solving,
smart notes, flashcards, CBT practice, exam preparation and spaced repetition. Kotlin 2.1 ·
Jetpack Compose · Hilt · Room · Retrofit · ML Kit (on-device OCR) · AdMob (rewarded + banner) ·
Ktor backend for AI proxying and AdMob reward verification. Min Android 8.0 (API 26), compiled
and targeted at API 36.

## Screenshots

_Screenshots of the running app will be added here._

## Download or demo link

CI builds and publishes an installable debug APK on every push to `main`:

**[⬇ Download app-debug.apk (latest)](https://github.com/animatrixxgamer/smart-study-os/releases/download/debug-latest/app-debug.apk)**

That link is stable and needs no GitHub account — it always resolves to the newest
`debug-latest` release. On the phone, tap it, allow *install unknown apps* for the browser
when prompted, and install. Android 8.0 (API 26) or newer is required.

Ad unit ids are Google's official **test** ids unless release secrets were provided, and AI
generation needs `API_BASE_URL` pointed at a deployed backend; the app installs and runs
either way. Prefer building it yourself? See [Installation instructions](#installation-instructions).

## Main features

- **Solver** — photograph a problem or type it, get a worked, step-by-step solution. The photo goes
  to the model as an image (word problems, diagrams, handwriting and multi-question pages
  included), not through OCR first.
- **Material → subjects** — scans and pasted notes are filed under a subject; generation is
  grounded in that material and cites it.
- **Review** — SM-2 spaced repetition with four modes: Quiz (grade with interval previews),
  Reading (answer always visible), Exam (3 min/card) and CBT (1 min/card). The mode changes the
  pacing, never what is scheduled.
- **Practice hub** — pick a subject before a session, then a mode. **Quiz** grades each answer as
  it is tapped. **Exam** and **CBT** are timed multiple-choice runs: the clock copies the real
  objective paper's seconds per question (see exam timing below) and nothing is revealed — no
  correct option, no explanation — until the run is submitted. Empty subjects are refused honestly
  instead of generating a quiz with nothing behind it.
- **Exam timing by country** — `app/.../data/exam/ExamTiming.kt` carries the objective-paper length
  for every board in the country picker: JAMB UTME (180 questions / 2 h), WAEC and NECO objective
  papers (1 h), WASSCE, KCSE, NSC, CBSE/ICSE, JEE (Main) (75 / 3 h), NEET (180 / 3 h), GCSE,
  A-Level, SAT (98 / 134 min), ACT (131 / 125 min), AP, Abitur, Bac, Gaokao, ENEM, TYT (120 / 2 h 45),
  CSEC English A Paper 01 (60 MCQ / 1 h 30), ZIMSEC O-Level Mathematics Paper 1 (30 / 2 h 30), ECZ,
  Grade 12 National Exam (Ethiopia), GCE (Cameroon), Baccalauréat (Morocco), Qudurat (120 / 2 h 5),
  EmSAT, UPCAT, UTBK, SPM Mathematics Paper 1 (40 / 1 h 30), O-Level (Singapore), SSC/HSC
  (Bangladesh), SEE, ATAR, Leaving Certificate, ЕГЭ, Common Test (Japan) and Suneung mathematics
  (30 / 1 h 40). Each row says whether the length is the board's official figure or a typical paper,
  and an official row names the board document it was checked against — the JAMB manual, the WAEC
  and NECO timetables, the NTA bulletins, the CXC syllabus, the KICE and ÖSYM timetables and so on —
  so the hub never shows false precision. `ExamTimingsTest` fails if any board in the country picker
  loses its row, or if an official row loses its citation or drifts from the paper it was checked
  against.
- **Past questions** — paste a past paper you already have (board and year are tagged) and it is
  stored as `PAST_PAPER` material; exam and CBT runs read those chunks before general notes, so
  "practise the 2023 paper" starts from that paper. The app does not download or scrape board
  papers — those are the boards' copyrighted material — and the hub says so.
- **Past scores** — every finished quiz/exam attempt per subject, with score, correct count and retake.
  Mistakes can be sent to the Mistake Vault; old attempts stay in the list.
- **Tutor, Vault, Voice Notes, XP/levels, exam countdown, Settings** — subject-scoped grounded
  tutor chat (Premium), a lapsed-card Vault that comes up first in Review, on-device dictated notes
  turned into cards, streaks/XP, and theme/accent/country settings.

## Everything the app can do

A complete list, screen by screen. Each line says what the student gets, not how it is built.

**Solve**
- Photograph a problem or type it. The photo goes to the model as an image, so diagrams, word
  problems and handwriting are read directly instead of through OCR first.
- Get a worked, step-by-step solution you can read, copy or share.
- Every solve draws from the same daily free allowance; Premium removes the limit.

**Notes and material**
- Add notes by scanning a page, importing a photo or PDF, or pasting text.
- Every material is filed under one subject, so later quizzes and answers are grounded in it.
- Grounded summaries, flashcards and quizzes cite the material they came from.

**Flashcards and review**
- SM-2 spaced repetition: each card is scheduled from how well you recalled it.
- Four review modes: Quiz (grade with interval previews), Reading (answer always visible),
  Exam (3 minutes a card) and CBT (1 minute a card). The mode changes pacing, never scheduling.
- A lapsed-card Vault opens first in Review, so weak cards come before the rest.
- Streaks, XP and levels track steady study days.

**Practice hub**
- Pick a subject first, then a mode: Quiz, Exam or CBT.
- Quiz grades each answer as it is tapped.
- Exam and CBT are timed multiple-choice runs at the real paper's pace. Nothing is revealed —
  no correct option, no explanation — until you submit.
- The run screen shows a timer ring (green, amber under five minutes, red under one, and a
  warning dialog at both points), a segmented progress bar, and a question palette to jump,
  flag and see answered questions.
- An interrupted run resumes where it stopped, with its original absolute deadline.
- The clock reaching zero closes the run with whatever was answered, like the real paper.
- Empty subjects are refused honestly instead of generating a quiz with nothing behind it.

**Exam timing by board**
- The timer copies the student's chosen board: JAMB UTME (180 questions in 2 hours), WAEC and
  NECO, SAT, ACT, NEET, JEE, and dozens more (see the timing list above).
- Each row says whether it is the board's official figure and, when it is, names the document it
  was checked against, so the hub never shows false precision.

**JAMB mock exam**
- Pick your own four subjects for the mock. Use of English is not forced.
- Follows the real JAMB paper: 60 questions in Use of English and 40 in each other subject,
  180 in all, at 40 seconds a question (120 minutes), whatever board is set in Settings.
- The card says only how many questions your offline bank can actually serve, per subject and
  in total, so it never promises questions that are not there.
- Drawn from the offline past-question bank, so it needs no network and no generation quota.
- The bundled bank holds a whole mock: 62 Use of English questions and 41 or more in each of
  mathematics, physics and chemistry, so a fresh install can sit all 180 questions offline.
  Seed data tops up a bank that is older than the asset, so an existing install gets them too.
- A finished mock is saved like any other attempt: it appears in the past scores list with its
  score, correct count, date and a retake button. Retake rebuilds a fresh mock over the same
  four subjects at the real JAMB pace and starts it straight away, never a one-subject exam.

**Past questions**
- Import a past paper you already own by photo, camera or PDF, tag it with board and year, and
  exam/CBT runs read it before general notes.
- An offline past-question bank ships with the app, filtered by country and exam family, with a
  "Practice offline" button that starts a run with no network.
- Pick the practice year too: the card lists the years the bank holds for the chosen subject
  and exam, and "All years" mixes them at random.
- These are original questions written in the exam style, not real board papers. The card says
  so, and the year marks the practice set. The bank carries 40 each for mathematics, English,
  economics, biology, literature, government, agricultural science, physics and chemistry,
  spread over 2019 to 2024.
- The app does not download or scrape board papers, and says so in the hub.

**Past scores and retakes**
- Every finished quiz, exam and CBT is kept per subject with score, correct count and date.
- Retake an attempt in the same mode it was sat.
- Send missed questions to the Mistake Vault in one tap.

**Mistake Vault**
- Wrong answers become due-now flashcards, so the same mistake comes back before anything else.

**Tutor**
- Subject-scoped chat that answers from that subject's material and cites it (Premium).

**Voice notes**
- Dictate a note on the device and turn it into study cards.

**Exam countdown**
- Set the exam name and date. The dashboard counts the days left and gives a daily target that
  ramps up in the final week.

**Settings and personalisation**
- Theme, accent colour and light/dark mode.
- Country and board, which decide the exam pace and the suggested papers.
- Reduce-motion switch; every animation respects it.

**Ads and plans**
- Free tier with a shared daily solve allowance; rewarded ads add bonus solves.
- Premium removes the scan limit and unlocks the Tutor.
- Ad unit ids are Google's official test ids unless release secrets are provided.

**Account, sharing and legal**
- Sign-in and account screens, a share-the-app action, About, Privacy Policy and Terms of Service.

### Building your own past-question database

For Smart Study OS, build your own past-question database instead of manually copying random PDFs
from the internet. Since the app targets Nigerian students, these are useful places to start.

#### 1. Where to get past questions

- **Myschool** — JAMB, WAEC, NECO and other examination practice materials.
  [Explore Myschool Classroom](https://myschool.ng/classroom?exam_type=waec)
- **SmarTest** — recent past-question papers with answers and practice mode.
  [Explore SmarTest](https://smartest.ng/past-questions/)
- **WAEC e-Learning** — a useful starting point for WAEC learning resources and examination
  preparation. [Visit WAEC e-Learning](https://www.waeconline.org.ng/e-learning/)
- **Varsity CBT** — JAMB, WAEC and NECO practice questions with explanations.
  [Explore Varsity CBT](https://cbt.varsity.ng/)
- **WikiQuestions** — a volunteer-maintained collection of West African examination papers.
  [Explore WikiQuestions](https://wikiquestions.org/)

These are research sources, not permission to copy their question banks into the app. Check
ownership, licensing and reuse permissions first.

#### 2. Other educational content you need

Past questions alone won't make Smart Study OS a complete learning platform.

| Content | Suggested source |
|---|---|
| JAMB syllabus | Official JAMB resources |
| WAEC syllabus | WAEC |
| NECO syllabus | NECO |
| University course materials | Lecturers and openly licensed materials |
| Textbook content | Licensed or open educational resources |
| Practice questions | Your own original questions or licensed question banks |
| Explanations | Your own explanations or properly licensed material |

#### 3. How to organize the database

Recommended structure:

```text
Smart Study OS
│
├── JAMB
│   ├── Mathematics
│   ├── English
│   ├── Physics
│   └── Chemistry
│
├── WAEC
│   ├── Mathematics
│   ├── English
│   ├── Biology
│   └── Chemistry
│
├── NECO
│   ├── Mathematics
│   ├── English
│   └── Other subjects
│
└── University
    ├── Computer Science
    ├── Mathematics
    └── Other courses
```

Each question should have:

- Question text
- Four or five options, where applicable
- Correct answer
- Explanation
- Exam type
- Subject
- Year
- Topic
- Difficulty
- Source and licensing information

#### 4. Biggest recommendation

Don't make Smart Study OS dependent entirely on past questions. Build three content systems:

- **Past Questions** — real historical examination questions with verified answers and permission
  to use them.
- **Practice Questions** — original questions generated or written for each syllabus topic, then
  checked for correctness.
- **Study Materials** — notes, summaries, flashcards and topic explanations.

This gives you content even when you don't have permission to reproduce an entire examination
paper.

#### Which students to target first?

- JAMB candidates
- WAEC and NECO candidates
- University students
- All three

Recommendation: start with JAMB candidates, build a complete and reliable question bank for the
four subjects, then expand.

## Technology stack

- Kotlin 2.1, Jetpack Compose, Hilt, Room, Retrofit, ML Kit (on-device OCR)
- AdMob (rewarded + banner)
- Ktor backend for AI proxying and AdMob reward verification
- Min Android 8.0 (API 26), compiled and targeted at API 36

## Architecture and testing

- `app/` — Compose UI, navigation, DI, Solver, Practice hub, quiz session/results/history, ads, settings
- `core/model` — domain types (pure JVM, no Android)
- `core/common` — Outcome/AppError taxonomy, clock, retry, study-day logic
- `core/srs` — SM-2 scheduler + tests
- `core/ai` — chunker, context selection, grounded generation pipelines (notes, cards, quizzes) + tests
- `core/progress` — XP/level maths
- `app/.../data/exam` — exam countdown store + per-board objective-paper timings used to pace exam/CBT runs
- `core/entitlement` — ScanQuotaPolicy, EntitlementResolver, RewardConfirmation + tests
- `core/api` — wire DTOs shared by client and server
- `core/network` — Retrofit API, server adapters
- `core/database` — Room entities + DAOs
- `core/ads` — AdMob config/policy/consent/rewarded controller + tests
- `server/` — Ktor backend: AI proxy, AdMob SSV reward verification, idempotent bonus-scan ledger, quota endpoints
- `docs/` — `ADS.md`, `TEST_PLAN.md`, `PLAY_STORE.md`, `APP_CHECK.md`, `PASSKEYS.md`, `DEPLOY_CLOUDRUN.md`
- `site/` — static landing page and terms of service
- `deploy/vps/` — Docker Compose + Caddyfile for a VPS deployment
- `scripts/` — local helpers (Hilt binding check, git hooks, debug keystore)
- `.github/workflows/` — CI: tests + debug APK (+ signed AAB) on every push

The daily solve allowance: free solves are one shared allowance, not one per feature — the Solver
and quiz generation draw from the same counter (the Tutor is Premium instead). `GenerationQuotaGate`
owns the protocol — reserve locally → consume on the server → release if generation fails — so the
screens cannot drift apart. A quiz only spends a solve after confirming the subject has material,
and a failed/empty generation or a failed save releases it (a no-op when the server already counted
the scan). Bonus scans earned from rewarded ads count here too, and Premium bypasses the gate. The
gate's JVM tests (`GenerationQuotaGateTest.kt`) cover local denial, a successful server consume and
the release-after-failure path.

## Installation instructions

1. Create an empty GitHub repo and push this folder.
2. Set up the Android SDK (API 36) and JDK 17, or rely on the GitHub Actions workflow.
3. Copy `secrets.properties.example` to `secrets.properties` and fill in your values (or rely on
   test ad unit ids).
4. Point `API_BASE_URL` at a deployed backend for AI generation (optional for running the app).
5. Build: `./gradlew :app:assembleDebug` (or use CI).

Prefer the prebuilt APK: see [Download or demo link](#download-or-demo-link).

## Privacy and support information

- The app does not download or scrape board papers; past papers are provided by the student.
- Ad unit ids are Google's official test ids unless release secrets were provided.
- AI generation needs `API_BASE_URL` pointed at a deployed backend; the app installs and runs
  either way.
- Support and further docs: `docs/` (`ADS.md`, `TEST_PLAN.md`, `PLAY_STORE.md`, `APP_CHECK.md`,
  `PASSKEYS.md`, `DEPLOY_CLOUDRUN.md`).