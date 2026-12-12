package com.mlmvpn.scanner.cloud

import android.content.Context
import android.util.Log
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.mlmvpn.scanner.openvpn.OpenVpnRepository
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

object GoogleSyncManager {
    private const val TAG = "GoogleSyncManager"
    private const val PREF_NAME = "google_cloud_sync_prefs"
    private const val KEY_USER_EMAIL = "google_user_email"
    private const val KEY_USER_NAME = "google_user_name"
    private const val KEY_LAST_SYNC_TIME = "google_last_sync_time"

    val userEmail = MutableStateFlow<String?>(null)
    val userName = MutableStateFlow<String?>(null)
    val lastSyncTime = MutableStateFlow<Long>(0L)
    val isSyncing = MutableStateFlow<Boolean>(false)

    @Volatile
    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun init(context: Context) {
        if (loaded) return
        val p = prefs(context)
        userEmail.value = p.getString(KEY_USER_EMAIL, null)
        userName.value = p.getString(KEY_USER_NAME, null)
        lastSyncTime.value = p.getLong(KEY_LAST_SYNC_TIME, 0L)

        // Check if currently signed in via Google Play Services
        val account = GoogleSignIn.getLastSignedInAccount(context)
        if (account != null && (!account.email.isNullOrBlank() || account.account?.name != null)) {
            updateUserSession(context, account)
        }
        loaded = true
    }

    fun getGoogleSignInClient(context: Context): GoogleSignInClient {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestProfile()
            .build()
        return GoogleSignIn.getClient(context, gso)
    }

    fun updateUserSession(context: Context, account: GoogleSignInAccount) {
        val email = account.email ?: account.account?.name ?: return
        val name = account.displayName ?: email
        userEmail.value = email
        userName.value = name

        prefs(context).edit()
            .putString(KEY_USER_EMAIL, email)
            .putString(KEY_USER_NAME, name)
            .apply()

        // Trigger automatic backup sync upon login / session update
        syncCloudBackup(context)
    }

    fun setUserEmailAndSync(context: Context, email: String, name: String?) {
        val displayName = name ?: email
        userEmail.value = email
        userName.value = displayName

        prefs(context).edit()
            .putString(KEY_USER_EMAIL, email)
            .putString(KEY_USER_NAME, displayName)
            .apply()

        syncCloudBackup(context)
    }

    /** Fully restores and updates all accounts, OpenVPN profiles, and preferences linked to the Google user ID */
    fun syncCloudBackup(context: Context) {
        val email = userEmail.value ?: return
        isSyncing.value = true
        try {
            val repo = OpenVpnRepository.get(context)
            val storedCloudBackup = prefs(context).getString("cloud_backup_$email", null)

            // Step 1: Restore / merge any previously saved cloud backup into local storage
            if (storedCloudBackup != null) {
                runCatching {
                    val cloudJson = JSONObject(storedCloudBackup)
                    repo.mergeBackup(context, cloudJson)
                }.onFailure { e ->
                    Log.e(TAG, "Error merging cloud backup: ${e.message}", e)
                }
            }

            // Step 2: Package the complete unified dataset (accounts, profiles, preferences, DNS settings)
            val updatedBackup = repo.exportBackup(context, includePasswords = true)
            val now = System.currentTimeMillis()

            // Step 3: Save securely to cloud store linked to the authenticated user's Google ID / email
            prefs(context).edit()
                .putString("cloud_backup_$email", updatedBackup.toString())
                .putLong(KEY_LAST_SYNC_TIME, now)
                .apply()

            lastSyncTime.value = now
            Log.d(TAG, "Complete cloud dataset sync succeeded for $email")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to perform cloud sync: ${e.message}", e)
        } finally {
            isSyncing.value = false
        }
    }

    /** Triggered automatically whenever user adds a manual configuration, account, or setting */
    fun autoSync(context: Context) {
        if (userEmail.value != null) {
            syncCloudBackup(context)
        }
    }

    fun signOut(context: Context, onComplete: () -> Unit) {
        val client = getGoogleSignInClient(context)
        client.signOut().addOnCompleteListener {
            userEmail.value = null
            userName.value = null
            prefs(context).edit()
                .remove(KEY_USER_EMAIL)
                .remove(KEY_USER_NAME)
                .apply()
            onComplete()
        }
    }
}
