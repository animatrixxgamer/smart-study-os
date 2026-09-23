package com.smartstudy.app.data.auth

import com.smartstudy.app.data.progress.ProgressStore
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.network.SmartStudyApi
import com.smartstudy.core.api.GoogleAuthRequest
import com.smartstudy.core.api.ProgressSyncRequest
import com.smartstudy.app.di.AuthTokenStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Connects sign-in to the backend: exchanges the Google id_token for session tokens the whole
 * app's networking stack already knows how to use (the [com.smartstudy.app.di.AuthInterceptor]
 * picks them up automatically), then pushes/pulls progress so a second device continues where
 * the first stopped.
 *
 * Merge policy is **max-per-field** (server-side): XP, streaks and review counts only grow, so
 * merging elementwise maxima is always correct, regardless of which device pushes last.
 */
@Singleton
class ProgressSyncManager @Inject constructor(
    private val api: SmartStudyApi,
    private val accountStore: AccountStore,
    private val tokenStore: AuthTokenStore,
    private val progressStore: ProgressStore,
    private val timeProvider: TimeProvider,
) {
    /**
     * Trades the Google id_token for our session tokens.
     *
     * On success the Google token is replaced in [AccountStore] (it is single-use and already
     * spent), and the session tokens land in [AuthTokenStore] where the interceptor picks them
     * up. Returns false if the exchange was rejected — the student stays locally signed in.
     */
    suspend fun exchangeGoogleToken(googleIdToken: String): Boolean {
        val response = try {
            api.exchangeGoogleToken(GoogleAuthRequest(googleIdToken))
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            return false
        }
        tokenStore.save(response.accessToken, response.refreshToken)
        accountStore.save(
            uid = response.userId,
            email = response.email,
            displayName = response.displayName,
            idToken = null,
        )
        return true
    }

    /** Pushes local progress and adopts the merged truth. Returns false when offline/unauthenticated. */
    suspend fun pushNow(deviceName: String): Boolean {
        val state = progressStore.state.first()
        val response = try {
            api.pushProgress(
                ProgressSyncRequest(
                    xpTotal = state.totalXp.toInt(),
                    level = state.level,
                    streakDays = 0, // streak lives in Room; filled by the caller when available
                    reviewsTotal = 0,
                    updatedAt = timeProvider.now().toEpochMilli(),
                    deviceName = deviceName,
                ),
            )
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            return false
        }
        return adoptServerState(response)
    }

    /** Pulls cross-device progress after a fresh sign-in on a new device. */
    suspend fun pullNow(): Boolean {
        val response = try {
            api.pullProgress()
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            return false
        }
        return adoptServerState(response)
    }

    /** Applies the server's state if it is ahead of local (never regresses XP). */
    private suspend fun adoptServerState(response: com.smartstudy.core.api.ProgressSyncResponse): Boolean {
        val local = progressStore.state.first()
        if (response.xpTotal > local.totalXp) {
            val delta = response.xpTotal - local.totalXp
            progressStore.addXp(delta.toInt())
        }
        return true
    }
}
