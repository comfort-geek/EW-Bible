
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

class GoogleAuth(context: Context) {

    private val appContext = context.applicationContext

    private val auth = FirebaseAuth.getInstance()

    private val credentialManager = CredentialManager.create(appContext)

    private val authOperationMutex = Mutex()

    companion object {
        private const val WEB_CLIENT_ID =
            "449427316381-tqtci4os3eqilpvj8ubmvm72ocjp2ff4.apps.googleusercontent.com"

        private const val DEFAULT_USER_NAME = "Guest"
    }

    /**
     * Emits the current Firebase user whenever authentication state changes.
     */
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

    /**
     * Returns the user's display name only.
     * Email addresses are not exposed through this method.
     */
    fun userName(): String {
        return auth.currentUser?.displayName
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_USER_NAME
    }

    /**
     * Google Credential Manager sign-in followed by Firebase authentication.
     */
    suspend fun signInWithGoogle(activity: Activity): Result<String> {
        CrashReporter.breadcrumb("AUTH: Google sign-in started")

        return try {
            authOperationMutex.withLock {

                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(WEB_CLIENT_ID)
                    .build()

                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()

                CrashReporter.breadcrumb("AUTH: showing Google picker")

                val result = credentialManager.getCredential(
                    context = activity,
                    request = request
                )

                val credential = result.credential

                if (
                    credential !is CustomCredential ||
                    credential.type != TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    throw IllegalStateException(
                        "Unexpected credential type: ${credential.type}"
                    )
                }

                CrashReporter.breadcrumb(
                    "AUTH: Google ID token received"
                )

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

                CrashReporter.breadcrumb(
                    "AUTH: authenticating with Firebase"
                )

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

                CrashReporter.breadcrumb(
                    "AUTH: Firebase sign-in successful"
                )

                CrashReporter.bibleLog(
                    "AUTH SUCCESS"
                )

                Result.success(name)
            }

        } catch (e: CancellationException) {
            // Never swallow coroutine cancellation.
            throw e

        } catch (e: GetCredentialCancellationException) {
            CrashReporter.breadcrumb(
                "AUTH: user cancelled sign-in"
            )

            Result.failure(UserCancelledException())

        } catch (e: NoCredentialException) {
            val error = IllegalStateException(
                "No Google account found on this device. " +
                    "Add a Google account in Settings first.",
                e
            )

            CrashReporter.bibleLog(
                "AUTH FAILED: no Google credential available"
            )

            CrashReporter.recordNonFatal(
                "GoogleAuth-NoCredential",
                e
            )

            Result.failure(error)

        } catch (e: GetCredentialException) {
            CrashReporter.bibleLog(
                "AUTH FAILED: Credential Manager error - ${e.javaClass.simpleName}"
            )

            CrashReporter.recordNonFatal(
                "GoogleAuth-CredentialManager",
                e
            )

            Result.failure(e)

        } catch (e: Exception) {
            CrashReporter.bibleLog(
                "AUTH FAILED: ${e.javaClass.simpleName}"
            )

            CrashReporter.recordNonFatal(
                "GoogleAuth",
                e
            )

            Result.failure(e)
        }
    }

    /**
     * Signs out of Firebase and clears Credential Manager state.
     *
     * Both operations are attempted independently so a failure in one
     * does not prevent the other from being attempted.
     */
    suspend fun signOut() {
        try {
            authOperationMutex.withLock {

                CrashReporter.breadcrumb(
                    "AUTH: sign-out started"
                )

                var firebaseSignOutSucceeded = false
                var credentialClearSucceeded = false

                try {
                    auth.signOut()
                    firebaseSignOutSucceeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CrashReporter.bibleLog(
                        "AUTH SIGN-OUT: Firebase sign-out failed"
                    )

                    CrashReporter.recordNonFatal(
                        "GoogleAuth-FirebaseSignOut",
                        e
                    )
                }

                try {
                    credentialManager.clearCredentialState(
                        ClearCredentialStateRequest()
                    )

                    credentialClearSucceeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CrashReporter.bibleLog(
                        "AUTH SIGN-OUT: credential clearing failed"
                    )

                    CrashReporter.recordNonFatal(
                        "GoogleAuth-CredentialClear",
                        e
                    )
                }

                if (firebaseSignOutSucceeded && credentialClearSucceeded) {
                    CrashReporter.breadcrumb(
                        "AUTH: sign-out successful"
                    )

                    CrashReporter.bibleLog(
                        "AUTH SIGN-OUT SUCCESS"
                    )
                } else {
                    CrashReporter.breadcrumb(
                        "AUTH: sign-out completed with errors"
                    )
                }
            }

        } catch (e: CancellationException) {
            throw e

        } catch (e: Exception) {
            CrashReporter.bibleLog(
                "AUTH SIGN-OUT FAILED: ${e.javaClass.simpleName}"
            )

            CrashReporter.recordNonFatal(
                "GoogleAuth-SignOut",
                e
            )
        }
    }

    class UserCancelledException : Exception("Sign-in cancelled")
}
