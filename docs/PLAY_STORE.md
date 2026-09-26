# Play Store listing — Retain

Everything Play Console asks for during "Create app" + "Store listing", ready to paste.
Package: `com.smartstudy.app` · Version: 1.0.0 (versionCode 1) · Target SDK: 36.

## App title (30 chars max)

```
Retain: Scan, Learn, Remember
```

(29 chars. Alternative if you want the category word: `Retain - Smart Study Notes`.)

## Short description (80 chars max)

```
Scan notes. Get flashcards. Remember more. Don't cram.
```

(54 chars — leave room; shorter reads better in search.)

## Full description (4000 chars max)

```
Retain turns the notes you already have into the grades you want.

Stop re-reading. Start remembering.

Snap a photo of any page — a textbook, a handwritten lecture note, a slide — and Retain cleans it up with AI, organizes it into readable notes, and turns it into flashcards and quizzes that schedule themselves so you review exactly when you're about to forget.

WHAT RETAIN DOES

SCAN ANY PAGE
Point your camera at a page and get clean, readable text — even from handwriting, glare, or a crooked photo. Retain fixes spelling, restores formatting, and puts everything in order.

LEARN IT YOUR WAY
Turn any page into flashcards, quizzes, or structured revision notes. Every card cites the exact line of your material it came from — no made-up facts.

REMEMBER FOREVER
Retain uses spaced repetition, the technique behind apps like Anki, to schedule each card right before you'd forget it. Ten minutes a day beats an all-nighter.

ASK YOUR AI TUTOR
Stuck on a concept? Ask, and get answers grounded in YOUR notes — with citations back to the exact page. When your notes don't cover it, the tutor tells you honestly.

SOLVE WITH A PHOTO
Math problem? Paste a photo and get a worked, step-by-step solution — like Google Lens for your homework, with the reasoning shown.

STUDY PROOF MOTIVATION
Earn XP, keep a streak alive, and level up as you review. Export your notes to PDF and share flashcard images with your study group.

PRIVACY FIRST
Your notes stay yours. AI answers are computed per request and never stored on our servers. No account data is sold, ever.

WHY STUDENTS PICK RETAIN
• Works with handwriting, textbooks, and slides
• Citations on every AI answer — trust but verify
• Built for real exams: WAEC, JAMB, SAT, GCSE, university courses
• Free to start — no card required

Don't cram. Retain.
```

## Graphics checklist

| Asset | Spec | Status |
|---|---|---|
| App icon | 512×512 PNG | From launcher icon, no transparency |
| Feature graphic | 1024×500 JPG/PNG | TODO — brand gradient (#4F46E5→#7C3AED), phone mockup + "Don't cram." |
| Phone screenshots | 8–16, min 320px, 16:9 or 9:16 | TODO — capture on device |
| 7" / 10" tablet shots | Optional at launch | Skip (phone-only claim) |

Screenshot shot-list (in order):
1. Scan: camera view over a textbook page (hero)
2. Scan result: cleaned text with "AI cleaned this up" note
3. Flashcards deck: card stack with due counts
4. Review: flip-card mid-flip with rating buttons + intervals
5. Tutor: a Q&A with the citations box visible
6. Dashboard: XP, level ring, streak flame, quota bar
7. Level-up celebration overlay
8. Vault or share-as-image

## Data Safety form (the one that gets apps rejected — answer honestly)

Data collected **in transit only** (the server is stateless for AI; sync stores minimal progress):

| Question | Answer |
|---|---|
| Does your app collect or share user data? | **Yes** |
| Data types collected | **Personal info** (email address, user IDs — from sign-in), **App activity** (in-app actions: reviews, scans count), **App info and performance** (crash logs via Firebase) |
| Purpose | Account management, app functionality, analytics |
| Is data collected/shared? | Collected only — **no sharing with third parties** (AdMob receives ad data under Google's own disclosure; declare under "Advertising" if asked: Advertising ID, App interactions, shared with Google for ads) |
| Is data encrypted in transit? | **Yes** (HTTPS everywhere) |
| Can users request data deletion? | **Yes** — in-app: Account sheet → **Delete account** (purges server data + local store). Also "Clear chat history" for tutor logs. |
| Temporary data? | AI request text is processed per request and discarded; nothing about the student's notes is persisted server-side. |

**Ads declaration:** Yes, app contains ads (AdMob banner + rewarded). Privacy policy URL must be live: `https://animatrixxgamer.github.io/retain-privacy/` — **publish the `site/` folder to GitHub Pages first.**

## Other console forms

- **Content rating questionnaire:** Education; no violence, no user-generated sharing between users, no gambling. Expect **Everyone** (or PEGI 3).
- **Target audience:** 13+ (do NOT select "children" — AI features + ads would trigger Families-policy review).
- **Ads:** Yes, contains ads. In-app purchases: Yes (premium subscriptions).
- **App access:** All functionality available without restrictions (credentials not needed).
- **Category:** Education. Tags: study, flashcards, notes.
- **Contact email:** animatrixxgamer@gmail.com

## Pre-upload gates (must be done BEFORE the first AAB upload)

1. **Release signing secrets** — generate one keystore, add 4 repo secrets (`ANDROID_SIGNING_KEY_B64`, `ANDROID_KEY_ALIAS`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_PASSWORD`), rebuild. Play binds your app to the first certificate it sees.
2. **Privacy + Terms live** — push `site/` to GitHub Pages (`retain-privacy` repo).
3. **Firebase**: Google + Email providers enabled, App Check (Play Integrity) registered for release.
4. **Play requirements**: targetSdk 36 ✓ · account deletion in-app ✓ · 12-testers-for-14-days applies to personal accounts before production.
