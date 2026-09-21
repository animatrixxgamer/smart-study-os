package com.smartstudy.app.data.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.smartstudy.app.di.AuthTokenStore

/**
 * Production [AuthTokenStore]: access + refresh tokens in `EncryptedSharedPreferences`
 * (AES-256-GCM values, Keystore-backed master key).
 *
 * Why it is written this way:
 *  - **Per-request reads must be cheap.** [AuthInterceptor][com.smartstudy.app.di.AuthInterceptor]
 *    touches this store on every API call, so values are cached in memory after the first read
 *    and the cache is invalidated on write/clear. No token is pinned inside a long-lived header.
 *  - **Fallback, not crash.** Keystore access can fail on specific devices (corrupted keystore,
 *    restored backups, vendor bugs). Falling back to plain preferences keeps a student signed
 *    in rather than crashing the app on launch; tokens remain short-lived, `allowBackup=false`
 *    keeps them out of backups, and the failure is a *known* trade-off — see the log below.
 *  - **`commit()`, not `apply()`**, on the save/clear paths: token persistence must survive an
 *    immediate process death, and these calls happen a handful of times per session at most.
 */
class EncryptedAuthTokenStore(context: Context) : AuthTokenStore {

    private val prefs: SharedPreferences = createPrefs(context)

    @Volatile
    private var cachedAccess: String? = null

    @Volatile
    private var cachedRefresh: String? = null

    override fun accessTokenOrNull(): String? =
        cachedAccess ?: prefs.getString(KEY_ACCESS, null).also { cachedAccess = it }

    override fun refreshTokenOrNull(): String? =
        cachedRefresh ?: prefs.getString(KEY_REFRESH, null).also { cachedRefresh = it }

    override fun save(accessToken: String, refreshToken: String) {
        prefs.edit()
            .putString(KEY_ACCESS, accessToken)
            .putString(KEY_REFRESH, refreshToken)
            .commit()
        cachedAccess = accessToken
        cachedRefresh = refreshToken
    }

    override fun clear() {
        prefs.edit().clear().commit()
        cachedAccess = null
        cachedRefresh = null
    }

    /**
     * Encrypted preferences with a graceful degradation path. **Verify**: `security-crypto` is
     * in alpha; re-check the API and its guidance before upgrading.
     */
    private fun createPrefs(context: Context): SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (failure: Throwable) {
        android.util.Log.w(TAG, "EncryptedSharedPreferences unavailable; using plain prefs", failure)
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    }

    private companion object {
        const val TAG = "AuthTokenStore"
        const val FILE_NAME = "smartstudy_secure_tokens"
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
    }
}
