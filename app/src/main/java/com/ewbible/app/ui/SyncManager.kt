package com.ewbible.app.data.util

import com.ewbible.app.data.auth.GoogleAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

object SyncManager {

    private val db = FirebaseFirestore.getInstance()

    // Syncs ONLY settings for now - no email, no personal data
    suspend fun syncNow(
        googleAuth: GoogleAuth,
        fontSize: Float,
        theme: String, // "Light", "Sepia", "Dark"
        keepScreenOn: Boolean
    ): Result<Boolean> {
        val user = googleAuth.currentUser()
            ?: return Result.failure(IllegalStateException("Not signed in"))

        return try {
            db.collection("users")
                .document(user.uid) // UID only, not email
                .set(
                    mapOf(
                        "name" to (user.displayName ?: "User"),
                        "fontSize" to fontSize,
                        "theme" to theme,
                        "keepScreenOn" to keepScreenOn,
                        "lastSync" to System.currentTimeMillis()
                    )
                ).await()
            Result.success(true)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Optional: Load settings back when user signs in on a new phone
    suspend fun loadSettings(googleAuth: GoogleAuth): Result<Map<String, Any>> {
        val user = googleAuth.currentUser()
            ?: return Result.failure(IllegalStateException("Not signed in"))

        return try {
            val doc = db.collection("users").document(user.uid).get().await()
            if (doc.exists()) Result.success(doc.data ?: emptyMap())
            else Result.success(emptyMap())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
