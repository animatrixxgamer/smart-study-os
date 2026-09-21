# AdMob integration — what to add, where, and how to test it

> **Verify before launch.** Ad formats, SDK versions, consent requirements, Play policies, Data
> safety declarations, eCPM figures, the payment threshold and payout timing are platform facts
> that change. Nothing here is guaranteed; confirm against current official Google documentation.

---

## 1. Accounts and IDs you must create

| # | Step | Where | What you get |
|---|---|---|---|
| 1 | Create an AdMob account | <https://admob.google.com> | Publisher account (needs a Google account + payments profile) |
| 2 | Add your app to AdMob | AdMob → Apps → Add app | **App ID** — looks like `ca-app-pub-1234567890123456~0987654321` (tilde) |
| 3 | Create ad units | AdMob → Apps → your app → Ad units | **Unit IDs** — look like `ca-app-pub-1234567890123456/1234567890` (slash) |
| 4 | Create the units this app expects | two units | `Banner` (used in 4 placements) and `Rewarded` (bonus scans) |
| 5 | Link AdMob ↔ Play Console | AdMob → Apps → App settings → link | Required for ad revenue reporting per store listing and for `app-ads.txt` verification |
| 6 | Publish `app-ads.txt` | Your developer website (must be the site on your Play listing) | Prevents ad fraud/spoofing of your inventory. **Verify** current requirement and format |
| 7 | Payments + identity verification | AdMob → Payments | Ads may serve in a limited way until verification completes. **Verify** the current threshold and payout schedule |

You do **not** need a client-side API key. AdMob identifies the app by the App ID in the manifest.

---

## 2. Files that must change, and what goes in them

| File | Change | Why |
|---|---|---|
| `secrets.properties` (gitignored) | `ADMOB_APP_ID`, `ADMOB_BANNER_UNIT_ID`, `ADMOB_REWARDED_UNIT_ID` | Keeps account ids out of git; see `secrets.properties.example` |
| `app/build.gradle.kts` | ✅ done — `admobAppId` manifest placeholder, `ADMOB_*` BuildConfig fields, release warning if test units are shipped | Manifest + code get the ids without committing them |
| `app/src/main/AndroidManifest.xml` | ✅ done — `<meta-data name="com.google.android.gms.ads.APPLICATION_ID">` + `AD_ID` permission + init flags | Missing App ID = crash on init; `AD_ID` requires a Data safety declaration |
| `gradle/libs.versions.toml` | ✅ done — `play-services-ads`, `user-messaging-platform` | Version pinning in one place |
| `settings.gradle.kts` | ✅ done — `include(":core:ads")` | Module registration |
| `app/build.gradle.kts` deps | ✅ done — `implementation(project(":core:ads"))` | App can host the slots |
| `app/src/main/kotlin/.../di/AdsModule.kt` | ✅ done | Provides `AdsConfig`, `ConsentManager`, `MobileAdsInitializer` |
| `core/ads/.../AdConfig.kt` | ✅ done | Placement taxonomy + pure policy + `AdsConfig` |
| `core/ads/.../ConsentManager.kt` | ✅ done | UMP consent (EEA/UK/DMA) |
| `core/ads/.../MobileAdsInitializer.kt` | ✅ done | Enforces **consent → initialise** ordering, defers off the launch path |
| `core/ads/.../BannerAd.kt` | ✅ done | Compose `AndroidView` wrapper, adaptive size, destroy-on-release, labelled |
| `core/ads/.../RewardedAdController.kt` | ✅ done | Rewarded ad with **server-side verification** for bonus scans |
| `app/src/main/res/values/strings.xml` + `core/ads/.../res/values/strings.xml` | ✅ done | All ad copy externalized |
| `core/model/.../Account.kt` | ✅ done | `PremiumFeature.REMOVE_ADS` + rewarded caps in `RemoteConfig` |

---

## 3. Placement map (enforced by `AdPlacementPolicy`, tested by `AdPlacementPolicyTest`)

**Allowed**

| Placement | Format | Surface |
|---|---|---|
| `DASHBOARD_FOOTER_BANNER` | banner | bottom of the dashboard, below study content |
| `SUBJECT_LIST_FOOTER_BANNER` | banner | bottom of the subject list |
| `QUIZ_RESULTS_BANNER` | banner | quiz results screen (never on a question) |
| `REVIEW_SUMMARY_BANNER` | banner | after a review session ends (never on a card) |
| `REWARDED_BONUS_SCANS` | rewarded | user-initiated: watch an ad → bonus scans |

**Forbidden (named in the enum so the policy can refuse them, and unit-tested)**

`REVIEW_CARD`, `QUIZ_QUESTION`, `NOTES_READING`, `SCAN_CAPTURE`, `GENERATION_PROGRESS`,
`PAYWALL`, `ONBOARDING`, `TUTOR`.

**Always suppressed:** any student holding `PremiumFeature.REMOVE_ADS` (or any paid tier that
includes it), and everything when `RemoteConfig.adsEnabled == false`.

---

## 4. How to wire a slot

```kotlin
// Any screen that hosts a banner — e.g. DashboardScreen in MainActivity.kt
val context = LocalContext.current
val initializer = remember { /* injected */ }
val adsConfig = remember { /* injected */ }
var consent by remember { mutableStateOf(ConsentStatus.UNKNOWN) }

LaunchedEffect(Unit) {
    // Idempotent; resolves consent first, then initialises the SDK off the launch path.
    initializer.ensureInitialized(activity)
    consent = /* consentManager.status() */
}

val decision = AdPlacementPolicy.decide(
    placement = AdPlacement.DASHBOARD_FOOTER_BANNER,
    config = adsConfig,
    entitlement = entitlement,          // from EntitlementRepository / EntitlementGate
    consent = consent,
)
AdBanner(decision = decision, modifier = Modifier.padding(top = 16.dp))
// Telemetry: AdPlacementPolicy.telemetryLabel(placement, decision) — placement + reason only.
```

The rewarded flow is the same shape but with `REWARDED_BONUS_SCANS`, `RewardedAdController.load()`
(needs `userId` + a `clientRequestId`) and `show(activity)`.

---

## 5. Where to test it

| What | Where | Notes |
|---|---|---|
| Build & run the app | **Android Studio** (see §6) | Requires the Android SDK + an emulator or a real device |
| Banner / rewarded rendering | Emulator or **physical device** | Ads sometimes fail to fill on emulators; test on a real device before shipping |
| Ad loading problems | **Logcat** with tag `AdBanner` / `RewardedAd` | Codes only — no ad payloads are logged by design |
| Real AdMob requests | Test ad units (default in debug) | Never click your own live ads |
| Consent form | Debug build (`UMP` debug geography = EEA) | `UmpConsentManager` sets this only when `BuildConfig.DEBUG` |
| Server-side reward verification | Your backend callback logs | The device cannot credit scans — this is the abuse boundary |
| Revenue / fill / eCPM | AdMob dashboard + linked Play Console app | Reporting lags; **Verify** current definitions |

**Never** do these: click your own ads, ask friends to click them, or incentivise clicks. That is
invalid traffic and it gets AdMob accounts disabled — including the rewarded flow, where the
incentive must be the *reward*, never the click.

---

## 6. Which app/tool to use for building, running and deploying

1. **Android Studio** (JetBrains, free) — the practical answer. It bundles the JDK, the Android
   SDK manager, the emulator (Device Manager → create a Pixel with API 34/35), Logcat, the layout
   inspector, and the **Run ▶** button. Open the project folder, let Gradle sync, pick a device,
   press Run.
2. **Command line alternative** (if you prefer no IDE): install JDK 17 + Android SDK command-line
   tools, then `./gradlew installDebug` to install on a connected device, and `adb logcat` for
   output. `./gradlew :core:ads:test` runs the placement-policy tests without a device.
3. **Physical phone** — enable Developer options → USB debugging, connect, `adb devices` should
   list it. Real-device testing matters for ads, camera/OCR and battery.
4. **Deploying to testers** — Play Console → your app → **Internal testing** track: upload the
   `.aab` (`./gradlew bundleRelease`), add tester emails, share the opt-in link. This is the
   fastest path to real-device testing with real (not test) ads and real Play Billing.
   Alternative for faster iteration: **Firebase App Distribution**.
5. **Deploying to users** — Play Console: Internal → Closed → Open/Production, with the Data
   safety form, privacy policy URL, content rating questionnaire and store listing filled in.
   Ads commonly serve **nothing** until the app is published on a track, so "no ads in debug" is
   expected, not a bug.
6. **Verify the app is on the Play Store** before expecting revenue: AdMob requires the linked,
   published app for normal serving and for `app-ads.txt` verification.

---

## 6b. Server-side reward verification (required for the rewarded flow)

The bonus scan is credited **only** by AdMob's signed server-to-server callback, never by the app.

Files: `server/src/main/kotlin/com/smartstudy/server/ads/AdMobRewardVerifier.kt`,
`BonusScanLedger.kt`, `RewardRoutes.kt`, and `server/src/main/kotlin/com/smartstudy/server/Application.kt`.
Run it with `cd server && ./gradlew run` (it reuses the shared pure-JVM core modules).

| Step | Where | Notes |
|---|---|---|
| Create an SSV verification key | AdMob console, on the rewarded ad unit | Gives a verification-key URL the server fetches |
| Set `ADMOB_SSV_KEYS_URL` | server environment | Defaults to Google's published keys URL; verify it |
| Set the SSV callback URL | AdMob console, same unit | Must be `https://<host>/v1/ads/reward-callback` |
| Pass `custom_data` | App code: `RewardedAdController.load()` | `userId:clientRequestId`, echoed back by Google |
| Implement a real `ScanUsageStore` | Postgres | Unique index on `transaction_id`; conditional `UPDATE ... WHERE consumed < limit` |
| Poll `/v1/usage` after the ad | App code: `RewardConfirmationUseCase` | The bonus appears here once the callback lands |

### Trust rules the server enforces (all unit-tested in `RewardPipelineTest`)

1. Only parameters **before** `&signature=` are read, so a genuine callback cannot be replayed with
   extra parameters appended.
2. The study day is computed from the server clock in the **account's** timezone, never from the
   callback or a client claim.
3. `transaction_id` is unique per credit: a duplicate is answered `200` (so AdMob stops retrying),
   and a genuine transaction replayed for another account is refused.
4. The granted amount is **our** configuration, not the callback's `reward_amount`.
5. The daily cap is enforced before crediting.
6. Expired or unverifiable callbacks are answered `4xx`; only our own failures return `5xx`.

**Verify** against current AdMob documentation: the signature algorithm and encoding, the signed
content boundary, the verification-keys URL and JSON shape, and whether SSV must be enabled per ad
unit. `RewardPipelineTest` proves our verification plumbing; it signs with a locally generated key,
so it cannot confirm Google's encoding. Replay a real sandbox callback before trusting it.

## 7. Before you ship — checklist

- [ ] `ADMOB_APP_ID` / banner / rewarded ids in `secrets.properties` for the release build (the
      build now warns if test ids leak into a release).
- [ ] Play **Data safety** declares device/other-IDs collection and sharing for advertising.
- [ ] Privacy policy names AdMob/Google, explains personalised vs non-personalised ads and how to
      change the choice (Settings → Ad privacy options → `showPrivacyOptionsForm`).
- [ ] Consent form shows for new EEA/UK users; the "Ad privacy options" entry point appears when
      the SDK says it is required.
- [ ] No ad on any forbidden placement (the test suite covers this — keep it passing).
- [ ] Premium students see no ads at all.
- [ ] Rewarded bonus scans are credited **only** by the server-side verification callback.
- [ ] `app-ads.txt` published on the developer website listed in the store listing.
- [ ] Confirmed current AdMob **policies**, **payment threshold and payout schedule**, and the
      Families/COPPA rules for your target age range.
