package com.smartstudy.app.data.onboarding

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.onboardingDataStore by preferencesDataStore(name = "onboarding")

/**
 * Learn-first onboarding state.
 *
 * The flag flips only after the student's first successful generation — not on visiting the
 * scan screen — so the welcome offer reappears until real value was delivered (that is the
 * whole point of learn-first: value before commitment).
 */
@Singleton
class OnboardingStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val firstScanDone = booleanPreferencesKey("first_generation_done")

    /** Carousel seen (finished or skipped) — onboarding never shows again after this. */
    private val seenOnboarding = booleanPreferencesKey("onboarding_carousel_done")

    val hasCompletedFirstScan: Flow<Boolean> = context.onboardingDataStore.data.map { prefs ->
        prefs[firstScanDone] ?: false
    }

    /** True once the student finished or skipped the carousel; splash reads this. */
    val hasSeenOnboarding: Flow<Boolean> = context.onboardingDataStore.data.map { prefs ->
        prefs[seenOnboarding] ?: false
    }

    suspend fun markFirstScanComplete() {
        context.onboardingDataStore.edit { prefs ->
            prefs[firstScanDone] = true
        }
    }

    suspend fun markOnboardingSeen() {
        context.onboardingDataStore.edit { prefs ->
            prefs[seenOnboarding] = true
        }
    }

    /** Clears every flag; used by account deletion so a new account starts as brand-new. */
    suspend fun reset() {
        context.onboardingDataStore.edit { prefs ->
            prefs.remove(firstScanDone)
            prefs.remove(seenOnboarding)
        }
    }
}
