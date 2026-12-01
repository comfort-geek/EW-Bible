package com.ewbible.app.data.util

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

object SyncManager {
    private val db = FirebaseFirestore.getInstance()

    suspend fun syncNow(fontSize: Float, theme: String, keepScreenOn: Boolean): Boolean {
        val user = FirebaseAuthManager.currentUser ?: return false
        return try {
            db.collection("users").document(user.uid)
                .set(mapOf(
                    "name" to (user.displayName ?: ""),
                    "fontSize" to fontSize,
                    "theme" to theme,
                    "keepScreenOn" to keepScreenOn,
                    "lastSync" to System.currentTimeMillis()
                )).await()
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }
}
