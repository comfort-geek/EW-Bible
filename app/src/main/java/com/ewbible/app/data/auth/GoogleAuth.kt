package com.ewbible.app.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.ewbible.app.logcat.CrashReporter
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

// FIXED - Unwrap ContextThemeWrapper to find Activity.
// LocalContext.current in Compose is NOT an Activity, it's a wrapper.
// Old: context as? Activity = null -> doSignIn() returned early -> nothing happened.
fun Context.findActivity(): Activity? {
    var ctx: Context = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

class GoogleAuth(context: Context) {

    private val appContext = context.applicationContext

    private val auth = FirebaseAuth.getInstance()

    // FIX - SIGN IN FAILED: getCredentialAsync no provider dependencies found
    // Old: private val credentialManager = CredentialManager.create(appContext)
    // Credential Manager created once with applicationContext cannot discover
    // the Google Play Services provider -> finds 0 providers.
    // New: NO stored manager. Create fresh with Activity inside signInWithGoogle().
    // For clearCredentialState() in signOut(), we create locally with appContext
    // because clear shows no UI.

    private val authOperationMutex = Mutex()

    companion object {
        private const val TAG = "EW_AUTH"
        private const val WEB_CLIENT_ID =
            "449427316381-tqtci4os3eqilpvj8ubmvm72ocjp2ff4.apps.googleusercontent.com"

        private const val DEFAULT_USER_NAME = "Guest"
    }

    val authState: Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            trySend(firebaseAuth.currentUser)
        }
        auth.addAuthStateListener(listener)
        awaitClose {
            auth.removeAuthStateListener(listener)
        }
    }

    fun currentUser(): FirebaseUser? = auth.currentUser

    fun isLoggedIn(): Boolean = auth.currentUser != null

    fun userName(): String {
        return auth.currentUser?.displayName
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_USER_NAME
    }

    fun userEmail(): String? {
        return auth.currentUser?.email?.takeIf { it.isNotBlank() }
    }

    // NEW - For Worker auth: get fresh Firebase ID token to send as Bearer
    // Worker verifies this token. Fake uid/name no longer works.
    suspend fun getIdToken(forceRefresh: Boolean = false): String? {
        return try {
            val user = auth.currentUser ?: return null
            user.getIdToken(forceRefresh).await().token
        } catch (e: Exception) {
            Log.e(TAG, "getIdToken failed", e)
            null
        }
    }

    // NEW - Overload that accepts any Context, unwraps to Activity.
    // Use this from Compose: auth.signInWithGoogle(context)
    // Old code required Activity and Settings passed null -> silent return.
    suspend fun signInWithGoogle(context: Context): Result<String> {
        val activity = context.findActivity()
        if (activity == null) {
            Log.e(TAG, "signInWithGoogle: no Activity found from Context")
            return Result.failure(
                IllegalStateException("Could not open sign-in. Close and reopen Settings.")
            )
        }
        return signInWithGoogle(activity)
    }

    suspend fun signInWithGoogle(activity: Activity): Result<String> {
        CrashReporter.breadcrumb("AUTH: Google sign-in started")
        Log.d(TAG, "Google sign-in started")

        // FIX - Create CredentialManager with Activity, not appContext.
        val credentialManager = CredentialManager.create(activity)

        return try {
            authOperationMutex.withLock {

                CrashReporter.breadcrumb("AUTH: showing Google picker")
                Log.d(TAG, "Showing Google picker")

                // Try the already-authorized account first with auto-select.
                // This skips the extra Google sign-in / Continue as pages
                // when Google already knows this account for the app.
                // First-ever sign-in still shows Google's own consent page;
                // that page is from Google and cannot be removed by the app.
                val result = try {
                    val authorizedOption = GetGoogleIdOption.Builder()
                        .setFilterByAuthorizedAccounts(true)
                        .setServerClientId(WEB_CLIENT_ID)
                        .setAutoSelectEnabled(true)
                        .build()
                    credentialManager.getCredential(
                        context = activity,
                        request = GetCredentialRequest.Builder()
                            .addCredentialOption(authorizedOption)
                            .build()
                    )
                } catch (e: GetCredentialCancellationException) {
                    throw e
                } catch (e: NoCredentialException) {
                    val googleIdOption = GetGoogleIdOption.Builder()
                        .setFilterByAuthorizedAccounts(false)
                        .setServerClientId(WEB_CLIENT_ID)
                        .setAutoSelectEnabled(false)
                        .build()
                    credentialManager.getCredential(
                        context = activity,
                        request = GetCredentialRequest.Builder()
                            .addCredentialOption(googleIdOption)
                            .build()
                    )
                }

                val credential = result.credential

                if (
                    credential !is CustomCredential ||
                    credential.type != TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    throw IllegalStateException(
                        "Unexpected credential type: ${credential.type}"
                    )
                }

                CrashReporter.breadcrumb("AUTH: Google ID token received")

                val googleCredential =
                    GoogleIdTokenCredential.createFrom(credential.data)

                val idToken = googleCredential.idToken

                if (idToken.isBlank()) {
                    throw IllegalStateException(
                        "Google returned an empty ID token"
                    )
                }

                val firebaseCredential = GoogleAuthProvider.getCredential(
                    idToken,
                    null
                )

                CrashReporter.breadcrumb("AUTH: authenticating with Firebase")

                val authResult = auth
                    .signInWithCredential(firebaseCredential)
                    .await()

                val firebaseUser = authResult.user
                    ?: throw IllegalStateException(
                        "Firebase authentication returned no user"
                    )

                val name = firebaseUser.displayName
                    ?.takeIf { it.isNotBlank() }
                    ?: "User"

                CrashReporter.breadcrumb("AUTH: Firebase sign-in successful")
                CrashReporter.bibleLog("AUTH SUCCESS")
                Log.d(TAG, "Firebase sign-in successful: $name")

                Result.success(name)
            }

        } catch (e: CancellationException) {
            throw e

        } catch (e: GetCredentialCancellationException) {
            CrashReporter.breadcrumb("AUTH: user cancelled sign-in")
            Log.d(TAG, "User cancelled sign-in")
            Result.failure(UserCancelledException())

        } catch (e: NoCredentialException) {
            val error = IllegalStateException(
                "No Google account found on this device. " +
                    "Add a Google account in Settings first.",
                e
            )
            CrashReporter.bibleLog("AUTH FAILED: no Google credential available")
            CrashReporter.recordNonFatal("GoogleAuth-NoCredential", e)
            Log.e(TAG, "NoCredential", e)
            Result.failure(error)

        } catch (e: GetCredentialException) {
            CrashReporter.bibleLog(
                "AUTH FAILED: Credential Manager error - ${e.javaClass.simpleName}"
            )
            CrashReporter.recordNonFatal("GoogleAuth-CredentialManager", e)
            Log.e(TAG, "CredentialManager error: ${e.javaClass.simpleName}", e)
            Result.failure(e)

        } catch (e: Exception) {
            CrashReporter.bibleLog("AUTH FAILED: ${e.javaClass.simpleName}")
            CrashReporter.recordNonFatal("GoogleAuth", e)
            Log.e(TAG, "Sign-in failed: ${e.javaClass.simpleName}", e)
            Result.failure(e)
        }
    }

    suspend fun signOut() {
        try {
            authOperationMutex.withLock {

                CrashReporter.breadcrumb("AUTH: sign-out started")

                var firebaseSignOutSucceeded = false
                var credentialClearSucceeded = false

                try {
                    auth.signOut()
                    firebaseSignOutSucceeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CrashReporter.bibleLog("AUTH SIGN-OUT: Firebase sign-out failed")
                    CrashReporter.recordNonFatal("GoogleAuth-FirebaseSignOut", e)
                }

                try {
                    // Clear shows no UI, so appContext is fine here.
                    CredentialManager.create(appContext).clearCredentialState(
                        ClearCredentialStateRequest()
                    )
                    credentialClearSucceeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CrashReporter.bibleLog("AUTH SIGN-OUT: credential clearing failed")
                    CrashReporter.recordNonFatal("GoogleAuth-CredentialClear", e)
                }

                if (firebaseSignOutSucceeded && credentialClearSucceeded) {
                    CrashReporter.breadcrumb("AUTH: sign-out successful")
                    CrashReporter.bibleLog("AUTH SIGN-OUT SUCCESS")
                } else {
                    CrashReporter.breadcrumb("AUTH: sign-out completed with errors")
                }
            }

        } catch (e: CancellationException) {
            throw e

        } catch (e: Exception) {
            CrashReporter.bibleLog("AUTH SIGN-OUT FAILED: ${e.javaClass.simpleName}")
            CrashReporter.recordNonFatal("GoogleAuth-SignOut", e)
        }
    }

    class UserCancelledException : Exception("Sign-in cancelled")
}
