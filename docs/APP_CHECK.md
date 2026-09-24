# App Check (Play Integrity) — protecting the committed Firebase config

`app/google-services.json` is **committed** so CI builds ship the working Gemini path. That
file is public by design — anyone who extracts it from the APK (or clones this repo) gets a
valid Firebase project config. Without App Check, they can call the Gemini API directly
against this project and burn the free-tier quota the real app depends on.

App Check closes exactly that hole: every Firebase AI Logic (Gemini) request must carry an
attestation token proving it comes from the genuine app running on a Play-recognized device.

## What is wired in code

- `SmartStudyApplication.initializeAppCheck()` installs the **Play Integrity** provider at
  cold start with token auto-refresh on. If Firebase has no config (CI clone), install is
  skipped — it can never crash the app.
- Dependency: `firebase-appcheck-playintegrity` (BOM-managed) in `app/build.gradle.kts`.

## One-time console setup (manual, not codable)

1. **Firebase console → App Check → Apps** → register the Android app with the
   **Play Integrity** provider. Play Integrity requires the app to exist in Play Console;
   link the Play listing when prompted.
2. **Debug builds / emulators**: Play Integrity attestation fails outside Play-signed
   installs. In App Check → *Manage debug tokens*, register a debug token and pass it in
   debug builds if you need attested debug runs:
   ```kotlin
   // Debug-only, before installAppCheckProviderFactory:
   firebaseAppCheck.setDebugAppCheckToken("YOUR_DEBUG_TOKEN")
   ```
   Or simply leave debug builds unattested — enforcement (step 3) applies per-service, and
   you keep it in monitor mode until release.
3. **Enforcement**: App Check starts in **monitor** mode. Watch the metrics dashboard for a
   few days of real traffic, then flip **Enforce** for *Firebase AI Logic*. Until then,
   unattested calls still succeed but are tallied as unverified.

## How it protects the Gemini quota

| Caller | Without App Check | With enforcement on |
|---|---|---|
| Real app (Play install) | works | works (attested by Play Integrity) |
| Extracted config → direct API calls | burns the project's free quota | **rejected** (no valid attestation) |
| Modified APK | works | rejected (signature/cert mismatch) |
| Emulator/debug build | works | rejected unless a debug token is configured |

## Verify after release

- Firebase console → App Check → **Metrics**: verified requests should dominate within days;
  a rising *unverified* share with enforcement off means someone is hammering the config —
  flip enforcement on.
- Keep `ENVIRONMENT=production` release builds on the **server proxy** path
  (`ALLOW_DIRECT_AI_CALLS = false`): the backend then checks the `X-Firebase-AppCheck`
  header server-side for its own AI-proxy endpoints, extending the same guarantee to the
  deployed Ktor server (see `server/DEPLOY_FLYIO.md` for the header-forwarding TODO).
