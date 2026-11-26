# 10-minute manual test plan — release candidate APK

Install: download `app-debug.apk` from the latest green CI run (or `fly`-built release),
sideload onto a device, allow "install unknown apps". Sign in with a test account you can
reset. Total: ~10 minutes. Every step names the pass condition — stop and file if it fails.

## 0. Cold start & splash (0:00–0:30)
1. Launch the app.
2. **Pass:** pulsing indigo→purple gradient; "Retain" letters fade+scale in staggered;
   "Don't cram" tagline fades in after; ~1.8 s total, then navigation.
   First install → onboarding carousel; force-stop and relaunch → carousel skipped.
3. Toggle system dark mode, relaunch: splash text stays readable on the gradient in **both**
   modes.

## 1. Onboarding carousel (0:30–1:30)
1. Swipe and tap through all 4 pages (hand scanning → three cards → calendar → chat bubble).
2. **Pass:** illustrations render (webp), page dots advance, "Next" becomes "Get Started" on
   page 4. "Skip" (top-right) jumps to the Sign-in screen.
3. Kill the app, relaunch: **Pass:** carousel never shows again (splash → sign-in).

## 2. Sign-in gate (1:30–3:00)
1. Try "Continue with Google" — **Pass:** account picker opens (or a clear "not set up"
   notice on CI builds).
2. Email flow: "New here? Sign up" toggles to sign-up; create account with a fresh email and
   a 6+ char password.
3. **Pass:** friendly errors for: existing email (`auth_error_email_in_use`), wrong password,
   <6 char password (button disabled), airplane mode (network message).
4. "Forgot password?" with an email — **Pass:** neutral "check your inbox" dialog either way.
5. After success — **Pass:** lands on Dashboard; back button does **not** return to Auth.
6. Pull the account sheet (avatar icon, top bar) → "Sign out" — **Pass:** returns to Auth;
   relaunch lands on Auth, never the dashboard.

## 3. Solve a problem (3:00–4:30)
1. Tap the Solver tab → pick a photo of a page with two questions on it (good light).
2. **Pass:** "Reading the whole page…" → one card per question, each with an Answer block and
   numbered Working. No OCR/\"detected text\" step appears anywhere.
3. Type a word problem instead. **Pass:** the same result layout for the typed question.
4. From a result, tap "Make flashcards from this" — **Pass:** cards appear; Review picks them up
   after the quota/XP flow behaves as in section 5.
5. **Pass:** quota-blocked state explains the reset and offers no retry loop; a failed request
   offers Retry and "Got it" without losing the typed question.

## 4. Tutor questions with citations (4:30–6:00)
1. Ask a question about the scanned page. **Pass:** answer arrives with source quotes, or
   the honest unsourced banner.
2. Ask a follow-up referencing the first answer ("explain that simpler") — **Pass:**
   context carries over.
3. Tap the **New chat** icon (top bar). **Pass:** thread clears.
4. Kill and relaunch, open Tutor: **Pass:** the pre-"New chat" history is gone, the current
   thread persisted (last 50 messages).
5. Account sheet → "Clear chat history": **Pass:** tutor tab is empty after.

## 5. Review + level-up celebration (6:00–7:00)
1. Review flashcards from step 3; answer ~10 cards, mix of Again/Good/Easy.
2. **Pass:** XP ring on the dashboard animates up; crossing a level boundary shows the
   confetti overlay with the new level and dismisses on tap.
3. Mistake Vault: answer a card with "Again" — **Pass:** vault count on the dashboard
   increments; vault banner blocks new content until cleared.

## 6. Vault + share-as-image (7:00–8:00)
1. Open the Mistake Vault from the banner. **Pass:** missed cards listed with lapse counts;
   "I've dealt with these" empties it.
2. On any flashcard, tap Share. **Pass:** system share sheet offers a rendered card image
   (brand colors), not plain text; sharing to a chat app shows the image.

## 7. Voice Notes → Flashcards (8:00–9:00)
1. Dashboard → "Record a lecture". **Pass:** mic permission asked once; denying shows the
   explanation with a retry, granting shows the record UI.
2. Record a few spoken sentences. **Pass:** live transcript grows; Stop keeps the text
   (editable). Tap Generate.
3. **Pass:** summary + flashcards generated from the spoken words with citations — same
   pipeline as Scan; airplane-mode attempt fails with the honest retryable error, not a
   crash.

## 8. About screen links + Premium guard (9:00–10:00)
1. Dashboard → About (info icon). **Pass:** version, developer, contact; "Privacy Policy"
   and "Terms of Service" open in an in-app browser tab and load real content (no 404).
2. Paywall ("See Premium"): on a device without Play billing setup — **Pass:** the
   "Premium unavailable — try again later" screen with Retry and Back. The app never crashes
   (this is the fixed regression; try it twice, also in airplane mode).
3. Debug builds only: account sheet shows "Simulate Premium" — toggle on, **Pass:** premium
   surfaces (unlimited scans, no ads) activate; toggle off returns to free.

## Quick regression sweep (if time remains)
- Bottom tabs: Dashboard / Solver / Review / Tutor all navigate; no bottom bar on
  splash/carousel/auth screens.
- Both orientations of every screen above (no cut-off CTA on landscape).
- All strings visible in at least one non-English locale (device language = e.g. German):
  splash tagline, carousel, auth errors, voice notes.
- **Account deletion** (Account sheet → Delete account): confirm dialog → local data gone
  (chat, vault, exam countdown, onboarding resets), Firebase signed out, Auth gate shown;
  server purge verified via a follow-up `DELETE /v1/me` answering `already_deleted`.
- Auth screen consent line renders in every locale without truncating the legal links row.
