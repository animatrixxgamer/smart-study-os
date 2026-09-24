package com.smartstudy.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * Application entry point.
 *
 * WorkManager is initialised **on demand** (`androidx.startup` initializer removed in the
 * manifest) so that [HiltWorkerFactory] can inject into workers and so startup does not
 * schedule background work before the student has signed in.
 *
 * Background work registered here (details in blueprint section 8):
 *  - `SyncQueueWorker`      — pushes queued reviews/sessions, constrained to network + battery
 *                             not-low, with exponential backoff,
 *  - `EntitlementSyncWorker`— refreshes entitlement every 12 h and after every purchase,
 *  - `StudyReminderWorker`  — optional, opt-in only, cancelled when the student opts out,
 *  - `IntegrityWorker`      — weekly orphan-claim sweep (see `GeneratedContentDao`).
 */
@HiltAndroidApp
class SmartStudyApplication : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    override fun onCreate() {
        super.onCreate()
        initializeAppCheck()
    }

    /**
     * App Check (Play Integrity) — the guard for the committed google-services config.
     *
     * The config file is public by design; without attestation anyone could lift it, call the
     * Gemini API directly against this project, and burn the free-tier quota the real app
     * depends on. With App Check: only requests from the genuine, Play-recognized app build
     * are accepted; everything else is rejected at the Firebase AI Logic (Gemini) boundary.
     *
     * Setup this release:
     *  1. Firebase console → App Check → register the Android app with **Play Integrity**.
     *  2. Play Console → App integrity → link the Play listing (release attestation).
     *  3. Firebase console → also register the **debug** provider with this app's debug
     *     fingerprint so emulator/debug builds keep working (see docs/APP_CHECK.md).
     *  4. Enforcement: start in monitor mode; flip "Enforce" for Firebase AI Logic once the
     *     dashboard shows real traffic passing. `setTokenAutoRefreshEnabled(true)` keeps
     *     attestations fresh so cold starts never block on a token fetch.
     */
    private fun initializeAppCheck() {
        try {
            // FirebaseApp may be absent in CI clones (no google-services.json): guard, don't crash.
            if (com.google.firebase.FirebaseApp.getApps(this).isEmpty()) return
            com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
                .getInstance()
                .let { factory ->
                    com.google.firebase.appcheck.FirebaseAppCheck.getInstance()
                        .installAppCheckProviderFactory(factory, /* isTokenAutoRefreshEnabled = */ true)
                }
        } catch (_: Throwable) {
            // App Check is a protection, not a feature: a failure to install it must never
            // block the app. Firebase AI Logic simply runs unattested (and is rejected if the
            // project has enforcement on — the honest signal that setup is incomplete).
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            // Never log worker payloads: they can contain study content.
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()
}
