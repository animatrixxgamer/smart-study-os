# Smart Study OS

An Android study app: photograph a problem → worked, step-by-step AI solution; scan notes →
grounded AI summaries, flashcards and quizzes → SM-2 spaced repetition. Kotlin 2.1 · Jetpack Compose · Hilt · Room · Retrofit · ML Kit (on-device
OCR) · AdMob (rewarded + banner) · Ktor backend for AI proxying and AdMob reward verification.

## Repository layout

| Path | What it is |
|---|---|
| `app/` | Compose UI, navigation, DI, the Solver flow, ad slots, privacy settings |
| `core/model` | Domain types (pure JVM, no Android) |
| `core/common` | Outcome/AppError taxonomy, clock, retry, study-day logic |
| `core/srs` | SM-2 scheduler + tests |
| `core/ai` | Chunker, context selection, grounded generation pipelines + tests |
| `core/entitlement` | ScanQuotaPolicy, EntitlementResolver, RewardConfirmation + tests |
| `core/network` | Retrofit API, wire DTOs, server adapters |
| `core/database` | Room entities + DAOs |
| `core/ads` | AdMob config/policy/consent/rewarded controller + tests |
| `server/` | Ktor backend: AdMob SSV reward verification, idempotent bonus-scan ledger, quota endpoints |
| `docs/ADS.md` | AdMob setup checklist, placement policy, SSV trust rules |
| `.github/workflows/` | CI: tests + debug APK on every push |

## Run it on GitHub (no local Android toolchain needed)

1. Create an empty GitHub repo and push this folder:

   ```bash
   git remote add origin git@github.com:YOU/REPO.git
   git add -A && git commit -m "Smart Study OS initial import"
   git push -u origin main
   ```

2. GitHub Actions runs automatically on push (`android-ci` workflow): unit tests for all
   modules, server tests, and it **publishes an installable `app-debug.apk` as a GitHub
   Release asset**. Download it from the repo's *Releases* page (tag `debug-latest`, the
   newest main build; it is a prerelease so it never shows up as "Latest") and sideload it
   onto a device. The URL is stable between builds:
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

Requirements: JDK 17 (Android Studio's embedded JDK works), Android SDK 35 via Studio.

```bash
cp secrets.properties.example secrets.properties   # then paste your AdMob ids
./gradlew :app:assembleDebug                        # APK at app/build/outputs/apk/debug/
./gradlew test                                      # full unit-test suite
```

Open in Android Studio for the emulator: Run → `app`. First Gradle sync downloads
dependencies; the wrapper (Gradle 8.10.2) is committed, so nothing else is needed.

## AI: two paths, one port

Every generation call goes through the `AiClient` port. Two implementations exist:

| Client | When it's used | Needs |
|---|---|---|
| `ServerAiClient` (default) | Release builds always; any build without Firebase config | The backend deployed (`API_BASE_URL`) |
| `FirebaseAiClient` | Debug builds with `google-services.json` present | Gemini API enabled on the Firebase project |

**To make the AI work without deploying anything (dev builds):**
1. In the Firebase console: *AI services → Gemini API → enable* (Spark free tier works).
2. Drop your `google-services.json` into `app/` (already gitignored).
3. Build & install the **debug** APK — Tutor/Solver/flashcards now answer from the student's own notes.

### Solver (vision, not OCR)

The Solver tab sends the photo **itself** to the model (`POST /v1/solve`, or Firebase AI Logic in
debug builds) instead of extracting text first. That is deliberate: character extraction loses the
layout, diagrams, chart axes, options and handwriting that word problems, multiple-choice items,
worksheets and chemistry questions are made of. The photo is downscaled on-device before upload,
the same daily allowance as generation applies, and `core/ai/ProblemSolver.kt` owns the prompt and
the `PROBLEM / ANSWER / WORKING` parser both clients share.

Client-side grounding: the tutor retrieves the student's chunks on-device (`ContextSelector`),
prompts Gemini to cite them as `[cN]`, and `GroundingValidator` drops any citation that does
not resolve — identical guarantees to the server path.

### Deploying the backend (production path)

The Ktor server in `server/` is a drop-in replacement once deployed (any VPS — see
[`server/DEPLOY_VPS.md`](server/DEPLOY_VPS.md) for the Oracle Cloud Always Free walkthrough,
or Fly.io / Railway / Render):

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
