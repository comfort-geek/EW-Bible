package com.ewbible.app.data.auth

import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.ewbible.app.logcat.CrashReporter
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class GoogleAuth(context: Context) {

    private val appContext = context.applicationContext
    private val auth = FirebaseAuth.getInstance()
    private val credentialManager = CredentialManager.create(appContext)

    private val WEB_CLIENT_ID =
        "449427316381-tqtci4os3eqilpvj8ubmvm72ocjp2ff4.apps.googleusercontent.com"

    val authState: Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            trySend(firebaseAuth.currentUser)
        }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    fun currentUser(): FirebaseUser? = auth.currentUser
    fun isLoggedIn(): Boolean = auth.currentUser != null
    // Only name, NO email for UI
    fun userName(): String = auth.currentUser?.displayName ?: "Guest"

    suspend fun signInWithGoogle(activity: Activity): Result<String> {
        CrashReporter.breadcrumb("AUTH: Google sign-in started")
        return try {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(WEB_CLIENT_ID)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            CrashReporter.breadcrumb("AUTH: showing Google picker")
            val result = credentialManager.getCredential(context = activity, request = request)
            val credential = result.credential

            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                CrashReporter.breadcrumb("AUTH: got Google ID token, signing into Firebase")
                val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val firebaseCredential = GoogleAuthProvider.getCredential(googleCredential.idToken, null)
                val authResult = auth.signInWithCredential(firebaseCredential).await()
                val name = authResult.user?.displayName ?: "User"
                CrashReporter.breadcrumb("AUTH: sign-in success user=$name")
                CrashReporter.bibleLog("AUTH SUCCESS user=$name")
                Result.success(name) // <-- only name, no email
            } else {
                // FIX: Unexpected type was silent before - now logged
                val e = IllegalStateException("Unexpected credential type: ${credential.type}")
                CrashReporter.bibleLog("AUTH FAILED - Unexpected credential type: ${credential.type}")
                CrashReporter.recordNonFatal("GoogleAuth", e)
                Result.failure(e)
            }
        } catch (e: GetCredentialCancellationException) {
            // User cancelled - normal, don't log as crash, just breadcrumb
            CrashReporter.breadcrumb("AUTH: user cancelled sign-in")
            Result.failure(UserCancelledException())
        } catch (e: NoCredentialException) {
            // FIX: No account was silent before - now logged
            val msg = "No Google account found on this device. Add a Google account in Settings first."
            CrashReporter.bibleLog("AUTH FAILED - NoCredential: ${e.message}")
            CrashReporter.recordNonFatal("GoogleAuth-NoCredential", e)
            Result.failure(IllegalStateException(msg))
        } catch (e: GetCredentialException) {
            // FIX: Credential Manager error now logged
            CrashReporter.bibleLog("AUTH FAILED - GetCredential: ${e.message}")
            CrashReporter.recordNonFatal("GoogleAuth", e)
            Result.failure(e)
        } catch (e: Exception) {
            // FIX: Firebase / other error now logged
            CrashReporter.bibleLog("AUTH FAILED - ${e.javaClass.simpleName}: ${e.message}")
            CrashReporter.recordNonFatal("GoogleAuth", e)
            Result.failure(e)
        }
    }

    // FIXED: also clears Google credential so next sign-in shows picker again
    suspend fun signOut() {
        try {
            CrashReporter.breadcrumb("AUTH: sign-out started user=${userName()}")
            auth.signOut()
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
            CrashReporter.breadcrumb("AUTH: sign-out success")
            CrashReporter.bibleLog("AUTH SIGN-OUT SUCCESS")
        } catch (e: Exception) {
            // FIX: was just printStackTrace() before - now logged to CrashReporter
            CrashReporter.bibleLog("AUTH SIGN-OUT FAILED: ${e.message}")
            CrashReporter.recordNonFatal("GoogleAuth-SignOut", e)
        }
    }

    class UserCancelledException : Exception("Sign-in cancelled")
}
