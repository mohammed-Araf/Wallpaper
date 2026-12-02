package com.alancruse.wallpaper.auth

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.alancruse.wallpaper.R
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class GoogleAuthManager(private val context: Context) {

    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
    private val credentialManager: CredentialManager = CredentialManager.create(context)

    @Volatile
    var lastError: String? = null
        private set

    suspend fun signIn(activity: Activity): FirebaseUser? {
        lastError = null
        return try {
            val response = try {
                requestGoogleCredential(activity, filterByAuthorizedAccounts = true, autoSelect = true)
            } catch (_: NoCredentialException) {
                requestGoogleCredential(activity, filterByAuthorizedAccounts = false, autoSelect = false)
            }
            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val firebaseCredential = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
                val authResult = awaitTask(auth.signInWithCredential(firebaseCredential))
                authResult.user ?: auth.currentUser
            } else {
                Log.e(TAG, "Unexpected credential type: ${credential.type}")
                lastError = "Unsupported credential type"
                null
            }
        } catch (_: GetCredentialCancellationException) {
            null
        } catch (e: GoogleIdTokenParsingException) {
            Log.e(TAG, "Failed to parse Google ID token", e)
            lastError = e.localizedMessage ?: "Invalid Google ID token"
            null
        } catch (e: GetCredentialException) {
            Log.e(TAG, "Credential Manager sign-in failed", e)
            lastError = e.localizedMessage ?: "Sign in failed"
            null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Firebase sign-in failed", e)
            lastError = e.localizedMessage ?: "Sign in failed"
            null
        }
    }

    private suspend fun requestGoogleCredential(
        activity: Activity,
        filterByAuthorizedAccounts: Boolean,
        autoSelect: Boolean,
    ) = credentialManager.getCredential(
        activity,
        GetCredentialRequest.Builder()
            .addCredentialOption(
                GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(filterByAuthorizedAccounts)
                    .setServerClientId(context.getString(R.string.default_web_client_id))
                    .setAutoSelectEnabled(autoSelect)
                    .build()
            )
            .build()
    )

    private suspend fun <T> awaitTask(task: Task<T>): T =
        suspendCancellableCoroutine { cont ->
            task.addOnCompleteListener { completed ->
                if (!cont.isActive) return@addOnCompleteListener
                val ex = completed.exception
                when {
                    completed.isSuccessful -> cont.resume(completed.result)
                    ex != null -> cont.resumeWithException(ex)
                    else -> cont.resumeWithException(IllegalStateException("Task failed without exception"))
                }
            }
        }

    fun getCurrentUser() = auth.currentUser

    suspend fun signOut() {
        com.alancruse.wallpaper.live.LiveTrackerService.stop(context)
        auth.signOut()
        try {
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Failed to clear credential state", e)
        }
    }

    companion object {
        private const val TAG = "GoogleAuthManager"
    }
}
