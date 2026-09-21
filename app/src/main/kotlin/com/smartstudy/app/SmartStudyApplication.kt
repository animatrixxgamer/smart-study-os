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

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            // Never log worker payloads: they can contain study content.
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()
}
