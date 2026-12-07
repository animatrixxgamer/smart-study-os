# Smart Study OS (Retain)

An Android study app: solve a problem from a photo, turn notes into grounded summaries,
flashcards and quizzes, and review them on an SM-2 schedule. Practice sessions are subject-first —
pick a subject, then Quiz, Exam or CBT — and all three are real multiple-choice runs; Exam and CBT
are timed at the pace of the student's actual board paper. Every attempt is scored and kept so the
student can see past results and retake. Kotlin 2.1 · Jetpack Compose · Hilt · Room · Retrofit · ML Kit
(on-device OCR) · AdMob (rewarded + banner) · Ktor backend for AI proxying and AdMob reward
verification. Min Android 8.0 (API 26), compiled and targeted at API 36.

## Download the app

CI builds and publishes an installable debug APK on every push to `main`:

**[⬇ Download app-debug.apk (latest)](https://github.com/animatrixxgamer/smart-study-os/releases/download/debug-latest/app-debug.apk)**

That link is stable and needs no GitHub account — it always resolves to the newest
`debug-latest` release. On the phone, tap it, allow *install unknown apps* for the browser
when prompted, and install. Android 8.0 (API 26) or newer is required.

Ad unit ids are Google's official **test** ids unless release secrets were provided, and AI
generation needs `API_BASE_URL` pointed at a deployed backend; the app installs and runs
either way. Prefer building it yourself? See [Run it locally](#run-it-locally).

## What's in the app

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
  objective paper's seconds per question (see below) and nothing is revealed — no correct option,
  no explanation — until the run is submitted. Empty subjects are refused honestly instead of
  generating a quiz with nothing behind it.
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

## The daily solve allowance

Free solves are one shared allowance, not one per feature: the Solver and quiz generation draw
from the same counter (the Tutor is Premium instead). `app/.../data/quota/GenerationQuotaGate` owns the protocol —
reserve locally → consume on the server → release if generation fails — so the screens cannot
drift apart. A quiz only spends a solve after confirming the subject has material, and a
failed/empty generation or a failed save releases it (a no-op when the server already counted the
scan). Bonus scans earned from rewarded ads count here too, and Premium bypasses the gate. The gate's
JVM tests (`app/src/test/.../GenerationQuotaGateTest.kt`) cover local denial, a successful server
consume and the release-after-failure path.

## Repository layout

| Path | What it is |
|---|---|
| `app/` | Compose UI, navigation, DI, Solver, Practice hub, quiz session/results/history, ads, settings |
| `core/model` | Domain types (pure JVM, no Android) |
| `core/common` | Outcome/AppError taxonomy, clock, retry, study-day logic |
| `core/srs` | SM-2 scheduler + tests |
| `core/ai` | Chunker, context selection, grounded generation pipelines (notes, cards, quizzes) + tests |
| `core/progress` | XP/level maths |
| `app/.../data/exam` | Exam countdown store + per-board objective-paper timings used to pace exam/CBT runs |
| `core/entitlement` | ScanQuotaPolicy, EntitlementResolver, RewardConfirmation + tests |
| `core/api` | Wire DTOs shared by client and server |
| `core/network` | Retrofit API, server adapters |
| `core/database` | Room entities + DAOs |
| `core/ads` | AdMob config/policy/consent/rewarded controller + tests |
| `server/` | Ktor backend: AI proxy, AdMob SSV reward verification, idempotent bonus-scan ledger, quota endpoints |
| `docs/` | `ADS.md`, `TEST_PLAN.md`, `PLAY_STORE.md`, `APP_CHECK.md`, `PASSKEYS.md`, `DEPLOY_CLOUDRUN.md` |
| `site/` | Static landing page and terms of service |
| `deploy/vps/` | Docker Compose + Caddyfile for a VPS deployment |
| `scripts/` | Local helpers (Hilt binding check, git hooks, debug keystore) |
| `.github/workflows/` | CI: tests + debug APK (+ signed AAB) on every push |

## Run it on GitHub (no local Android toolchain needed)

1. Create an empty GitHub repo and push this folder:

   ```bash
   git remote add origin git@github.com:YOU/REPO.git
   git add -A && git commit -m "Smart Study OS initial import"
   git push -u origin main
   ```

2. GitHub Actions runs automatically on push (`android-ci` workflow): unit tests for all
   modules (including the quota-gate suite), server tests, and it **publishes an installable
   `app-debug.apk` as a GitHub Release asset**. Download it from the repo's *Releases* page
   (tag `debug-latest`, the newest main build; it is a prerelease so it never shows up as
   "Latest") and sideload it onto a device. The URL is stable between builds:
   `https://github.com/OWNER/REPO/releases/download/debug-latest/app-debug.apk`.
   Release assets are used instead of run artifacts because the Actions artifact quota is
   small and shared per account, and a spent quota blocks every new artifact upload.

3. Optional repo secrets (`Settings → Secrets and variables → Actions`) feed the real
   values at build time — without them CI uses Google's official **test** ad ids:

   | Secret | Purpose |
   |---|---|
   | `ADMOB_APP_ID` | real AdMob App ID (`ca-app-pub-…~…`) |
   | `ADMOB_BANNER_UNIT_ID` / `ADMOB_REWARDED_UNIT_ID` | real ad unit IDs (`ca-app-pub-…/…`) |
   | `API_BASE_URL` | your backend base URL |
   | `ENVIRONMENT` | build environment label |

## Run it locally

Requirements: JDK 17 (Android Studio's embedded JDK works), Android SDK 36 via Studio
(platform 36 + build-tools 36).

```bash
cp secrets.properties.example secrets.properties   # then paste your AdMob ids
./gradlew :app:assembleDebug                        # APK at app/build/outputs/apk/debug/
./gradlew test                                      # full unit-test suite
```

To run a single suite, e.g. the quota gate:

```bash
./gradlew :app:testDebugUnitTest --tests "*GenerationQuotaGateTest"
```

Open in Android Studio for the emulator: Run → `app`. First Gradle sync downloads
dependencies; the wrapper (Gradle 8.11.1) is committed, so nothing else is needed.

## AI: two paths, one port

Every generation call — notes, flashcards, quizzes, the tutor and the Solver — goes through the
`AiClient` port. Two implementations exist:

| Client | When it's used | Needs |
|---|---|---|
| `ServerAiClient` (default) | Release builds always; any build without Firebase config | The backend deployed (`API_BASE_URL`) |
| `FirebaseAiClient` | Debug builds with `google-services.json` present | Gemini API enabled on the Firebase project |

**To make the AI work without deploying anything (dev builds):**
1. In the Firebase console: *AI services → Gemini API → enable* (Spark free tier works).
2. Drop your `google-services.json` into `app/` (already gitignored).
3. Build & install the **debug** APK — Tutor/Solver/flashcards/quiz now answer from the student's own notes.

### Solver (vision, not OCR)

The Solver tab sends the photo **itself** to the model (`POST /v1/solve`, or Firebase AI Logic in
debug builds) instead of extracting text first. That is deliberate: character extraction loses the
layout, diagrams, chart axes, options and handwriting that word problems, multiple-choice items,
worksheets and chemistry questions are made of. The photo is downscaled on-device before upload,
the same daily allowance as generation applies, and `core/ai/ProblemSolver.kt` owns the prompt and
the `PROBLEM / ANSWER / WORKING` parser both clients share. "Make flashcards from this" (Premium) persists
the generated cards to the chosen subject, so Review and Practice pick them up immediately.

### Practice quizzes

`QuizGenerationPipeline` writes multiple-choice questions from the subject's newest material, so
the grounding check applies exactly as it does to summaries and flashcards. Every mode uses the
same pipeline and the same full-screen route
(`quiz?subjectId=&mode=QUIZ|EXAM|CBT&board=<boardId>`), not a bottom-bar tab: a run has a
beginning, a score and an end. Finished attempts are stored per subject and listed under **Past
scores** (`quiz_history?subjectId=`), where Retake starts a fresh run and leaves the old attempt in
place. Quiz generation spends the shared daily allowance only after the subject is confirmed to
have material.

Exam and CBT sessions differ in three ways, all driven by `ExamTiming`:

1. **Pace.** The timer is `secondsPerQuestion` × the number of grounded questions, where
   `secondsPerQuestion` comes from the board's real paper — 40 s for JAMB (180 questions in 2 h),
   about 72 s for WAEC, 82 s for the SAT. The question count is capped at 12 because every
   question must be written from the student's own material; the pace is what the run rehearses.
2. **No feedback until the end.** A tap records the answer but reveals neither correctness nor
   explanation; the attempt is scored against the full paper, so an unanswered question is wrong,
   and the clock reaching zero closes the attempt with whatever was answered, as the real exam
   would.
3. **Past papers first.** If the subject has imported past questions, those chunks are used
   instead of the newest general material, so the run is grounded in the paper being revised.

Client-side grounding: the tutor retrieves the student's chunks on-device (`ContextSelector`),
prompts Gemini to cite them as `[cN]`, and `GroundingValidator` drops any citation that does
not resolve — identical guarantees to the server path.

### Deploying the backend (production path)

The Ktor server in `server/` is a drop-in replacement once deployed (any VPS — see
[`server/DEPLOY_VPS.md`](server/DEPLOY_VPS.md) for the Oracle Cloud Always Free walkthrough,
or Fly.io / Railway / Render; `deploy/vps/` has a Compose + Caddy setup):

1. `docker build -f server/Dockerfile -t retain-api . && docker run -p 8080:8080 retain-api`
   (build context is the repo root) to test locally.
2. Set env vars: `GOOGLE_ANDROID_CLIENT_ID` (Firebase → Authentication → Google → Web client id),
   `AUTH_SECRET` (random base64), and your provider API key(s) — never in the APK.
3. Deploy, then set `API_BASE_URL=https://<your-host>/v1/` in `secrets.properties`.

## Backend

The Ktor server is a **separate Gradle build** (`server/`) that shares the pure-JVM core
modules:

```bash
cd server && ../gradlew run      # config via env vars, see server/src/.../Application.kt
```

Until the real backend is deployed, the app still runs: scan works end-to-end (OCR is
on-device), and generation calls fail honestly with a retryable error when the API is
unreachable.

## Verify before release

- Version catalog versions are all **Verify** items (`gradle/libs.versions.toml`) — confirm
  current stable AGP/Kotlin/Billing/ads versions before the first store build.
- Play Console: Data safety form (AD_ID collection + sharing), privacy policy, content rating.
- AdMob: link the app, replace test unit ids in `secrets.properties`, verify the SSV
  signature algorithm against current Google documentation (see `server/.../AdMobRewardVerifier.kt`).
- Walk `docs/TEST_PLAN.md` on a device — the CI build proves compilation and unit tests, not UI.
