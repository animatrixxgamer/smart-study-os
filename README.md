# Smart Study OS

An Android study app: scan notes → grounded AI summaries, flashcards and quizzes → SM-2
spaced repetition. Kotlin 2.1 · Jetpack Compose · Hilt · Room · Retrofit · ML Kit (on-device
OCR) · AdMob (rewarded + banner) · Ktor backend for AI proxying and AdMob reward verification.

## Repository layout

| Path | What it is |
|---|---|
| `app/` | Compose UI, navigation, DI, the Scan flow, ad slots, privacy settings |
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
   modules, server tests, and it **uploads an installable `app-debug.apk` artifact**.
   Download it from the run page → *Artifacts*, unzip, sideload onto a device.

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
