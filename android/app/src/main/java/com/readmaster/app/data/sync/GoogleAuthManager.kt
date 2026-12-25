package com.readmaster.app.data.sync

import android.accounts.Account
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.readmaster.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

data class GoogleAccountProfile(
    val email: String,
    val displayName: String,
    val photoUrl: String?
)

sealed interface GoogleSignInOutcome {
    data class Success(val profile: GoogleAccountProfile) : GoogleSignInOutcome
    data object Cancelled : GoogleSignInOutcome
    data class Error(val message: String) : GoogleSignInOutcome
}

sealed interface DriveAuthOutcome {
    data class Token(val accessToken: String) : DriveAuthOutcome
    data class NeedsConsent(val pendingIntent: PendingIntent) : DriveAuthOutcome
    data class Error(val message: String) : DriveAuthOutcome
}

/**
 * Manages optional Guest vs Google Account authentication and Google Drive AppData OAuth tokens.
 * Guest mode requires zero credentials or network calls; Google Sign-In uses Android Credential Manager
 * paired with Google Play Services `AuthorizationClient` (zero Client Secrets stored in the APK).
 */
object GoogleAuthManager {
    private const val PREF_SYNC = "pageloft_sync_prefs"
    private const val KEY_EMAIL = "signed_in_email"
    private const val KEY_NAME = "signed_in_name"
    private const val KEY_PHOTO = "signed_in_photo"
    private const val KEY_AUTO_SYNC = "sync_auto_enabled"
    private const val KEY_AUTO_DOWNLOAD_PDFS = "sync_auto_download_pdfs"
    private const val KEY_WIFI_ONLY_PDFS = "sync_wifi_only_pdfs"
    private const val KEY_LAST_SYNC_MS = "sync_last_timestamp"
    private const val KEY_DEVICE_ID = "sync_device_id"
    private const val KEY_ID_TOKEN = "signed_in_id_token"
    private const val KEY_ID_TOKEN_EXP_SEC = "signed_in_id_token_exp"

    const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

    fun getDeviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun getSignedInProfile(context: Context): GoogleAccountProfile? {
        val prefs = context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE)
        val email = prefs.getString(KEY_EMAIL, null) ?: return null
        val name = prefs.getString(KEY_NAME, email) ?: email
        val photo = prefs.getString(KEY_PHOTO, null)
        return GoogleAccountProfile(email = email, displayName = name, photoUrl = photo)
    }

    fun saveSignedInProfile(context: Context, profile: GoogleAccountProfile, idToken: String? = null) {
        val prefs = context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE).edit()
            .putString(KEY_EMAIL, profile.email)
            .putString(KEY_NAME, profile.displayName)
            .putString(KEY_PHOTO, profile.photoUrl)
        if (!idToken.isNullOrBlank()) {
            prefs.putString(KEY_ID_TOKEN, idToken)
            prefs.putLong(KEY_ID_TOKEN_EXP_SEC, extractJwtExpirySec(idToken))
        }
        prefs.apply()
    }

    private fun extractJwtExpirySec(jwt: String): Long {
        return runCatching {
            val parts = jwt.split(".")
            if (parts.size < 2) return 0L
            val decoded = android.util.Base64.decode(
                parts[1],
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
            )
            org.json.JSONObject(String(decoded, Charsets.UTF_8)).optLong("exp", 0L)
        }.getOrDefault(0L)
    }

    suspend fun getFreshIdToken(context: Context): String? {
        val prefs = context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE)
        val cached = prefs.getString(KEY_ID_TOKEN, null)
        val expSec = prefs.getLong(KEY_ID_TOKEN_EXP_SEC, 0L)
        val nowSec = System.currentTimeMillis() / 1000L
        if (!cached.isNullOrBlank() && expSec > nowSec + 120L) {
            return cached
        }
        // Silently refresh ID token via Credential Manager without disturbing user
        return withContext(Dispatchers.Main) {
            runCatching {
                val cm = CredentialManager.create(context)
                val opt = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(true)
                    .setServerClientId(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                    .setAutoSelectEnabled(true)
                    .build()
                val res = cm.getCredential(
                    context,
                    GetCredentialRequest.Builder().addCredentialOption(opt).build()
                )
                val cred = GoogleIdTokenCredential.createFrom(res.credential.data)
                prefs.edit()
                    .putString(KEY_ID_TOKEN, cred.idToken)
                    .putLong(KEY_ID_TOKEN_EXP_SEC, extractJwtExpirySec(cred.idToken))
                    .apply()
                cred.idToken
            }.getOrNull()
        }
    }

    fun isAutoSyncEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_SYNC, true)

    fun setAutoSyncEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_SYNC, enabled).apply()
    }

    fun isAutoDownloadPdfsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_DOWNLOAD_PDFS, true)

    fun setAutoDownloadPdfsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_DOWNLOAD_PDFS, enabled).apply()
    }

    fun isWifiOnlyPdfs(context: Context): Boolean =
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE).getBoolean(KEY_WIFI_ONLY_PDFS, false)

    fun setWifiOnlyPdfs(context: Context, wifiOnly: Boolean) {
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE).edit().putBoolean(KEY_WIFI_ONLY_PDFS, wifiOnly).apply()
    }

    fun getLastSyncTimeMs(context: Context): Long =
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE).getLong(KEY_LAST_SYNC_MS, 0L)

    fun setLastSyncTimeMs(context: Context, timestamp: Long) {
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE).edit().putLong(KEY_LAST_SYNC_MS, timestamp).apply()
    }

    suspend fun signInWithGoogle(activityContext: Context): GoogleSignInOutcome = withContext(Dispatchers.Main) {
        try {
            val credentialManager = CredentialManager.create(activityContext)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                .setAutoSelectEnabled(false)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result = credentialManager.getCredential(activityContext, request)
            val googleCred = GoogleIdTokenCredential.createFrom(result.credential.data)
            val profile = GoogleAccountProfile(
                email = googleCred.id,
                displayName = googleCred.displayName ?: googleCred.id,
                photoUrl = googleCred.profilePictureUri?.toString()
            )
            saveSignedInProfile(activityContext, profile, googleCred.idToken)
            GoogleSignInOutcome.Success(profile)
        } catch (_: GetCredentialCancellationException) {
            GoogleSignInOutcome.Cancelled
        } catch (_: NoCredentialException) {
            GoogleSignInOutcome.Error("No Google account found on this device or account is not added under Test Users.")
        } catch (e: Exception) {
            GoogleSignInOutcome.Error(e.localizedMessage ?: "Google Sign-In failed.")
        }
    }

    suspend fun signOut(context: Context) {
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_EMAIL)
            .remove(KEY_NAME)
            .remove(KEY_PHOTO)
            .remove(KEY_ID_TOKEN)
            .remove(KEY_ID_TOKEN_EXP_SEC)
            .apply()
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
    }

    suspend fun requestDriveToken(activityOrContext: Context, email: String): DriveAuthOutcome =
        suspendCancellableCoroutine { cont ->
            val request = AuthorizationRequest.Builder()
                .setRequestedScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
                .setAccount(Account(email, "com.google"))
                .build()

            val client = if (activityOrContext is Activity) {
                Identity.getAuthorizationClient(activityOrContext)
            } else {
                Identity.getAuthorizationClient(activityOrContext.applicationContext)
            }

            client.authorize(request)
                .addOnSuccessListener { result ->
                    if (!cont.isActive) return@addOnSuccessListener
                    val token = result.accessToken
                    if (!result.hasResolution() && !token.isNullOrBlank()) {
                        cont.resume(DriveAuthOutcome.Token(token))
                    } else if (result.hasResolution() && result.pendingIntent != null) {
                        cont.resume(DriveAuthOutcome.NeedsConsent(result.pendingIntent!!))
                    } else {
                        cont.resume(DriveAuthOutcome.Error("Google Drive access token was empty."))
                    }
                }
                .addOnFailureListener { e ->
                    if (!cont.isActive) return@addOnFailureListener
                    cont.resume(DriveAuthOutcome.Error(e.localizedMessage ?: "Drive authorization failed."))
                }
        }

    fun extractTokenFromConsentResult(context: Context, resultCode: Int, data: Intent?): DriveAuthOutcome {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return DriveAuthOutcome.Error("Google Drive permission was cancelled.")
        }
        return try {
            val authResult = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            val token = authResult.accessToken
            if (!token.isNullOrBlank()) {
                DriveAuthOutcome.Token(token)
            } else {
                DriveAuthOutcome.Error("Google Drive permission did not return an access token.")
            }
        } catch (e: Exception) {
            DriveAuthOutcome.Error(e.localizedMessage ?: "Failed to read Google Drive authorization.")
        }
    }
}
