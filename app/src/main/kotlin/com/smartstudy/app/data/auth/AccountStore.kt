package com.smartstudy.app.data.auth

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.accountDataStore by preferencesDataStore(name = "account")

/** The signed-in profile the rest of the app reads; null while signed out. */
data class AccountProfile(
    val uid: String,
    val email: String?,
    val displayName: String?,
    val idToken: String?,
)

/**
 * Account state backed by DataStore.
 *
 * **Design note (matches `AuthTokenStore` in AppModule):** the blueprint assumes our backend
 * issues short-lived access tokens + rotating refresh tokens, with federated sign-in layered
 * on top. Firebase gives us exactly that shape: the Google `idToken` is the credential the
 * backend will exchange (`POST v1/auth/google`, once its JWT middleware lands), so this store
 * keeps it and the sync layer consumes it. Nothing else in the app needs to know Firebase
 * exists — screens see [AccountProfile].
 */
@Singleton
class AccountStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val uidKey = stringPreferencesKey("uid")
    private val emailKey = stringPreferencesKey("email")
    private val displayNameKey = stringPreferencesKey("display_name")
    private val idTokenKey = stringPreferencesKey("id_token")

    val profile: Flow<AccountProfile?> = context.accountDataStore.data.map { prefs ->
        val uid = prefs[uidKey] ?: return@map null
        AccountProfile(
            uid = uid,
            email = prefs[emailKey],
            displayName = prefs[displayNameKey],
            idToken = prefs[idTokenKey],
        )
    }

    suspend fun save(uid: String, email: String?, displayName: String?, idToken: String?) {
        context.accountDataStore.edit { prefs ->
            prefs[uidKey] = uid
            prefs[emailKey] = email ?: ""
            prefs[displayNameKey] = displayName ?: ""
            prefs[idTokenKey] = idToken ?: ""
        }
    }

    suspend fun clear() {
        context.accountDataStore.edit { prefs ->
            prefs.remove(uidKey)
            prefs.remove(emailKey)
            prefs.remove(displayNameKey)
            prefs.remove(idTokenKey)
        }
    }
}
