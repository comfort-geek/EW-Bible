package com.ewbible.app.data.sync

import com.ewbible.app.data.auth.GoogleAuth
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.ewbible.app.logcat.CrashReporter
import kotlinx.coroutines.tasks.await

data class CloudNote(
    val bookId: Int = 0,
    val chapter: Int = 0,
    val verse: Int = 0,
    val noteText: String = "",
    val timestamp: Long = 0
)

data class CloudHighlight(
    val bookId: Int = 0,
    val chapter: Int = 0,
    val verse: Int = 0,
    val color: String = ""
)

data class CloudProgress(
    val mode: String = "New King James Version",
    val book: String = "Genesis",
    val chapter: Int = 1,
    val verse: Int = 1,
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
    val updatedAt: Long = 0
)

data class CloudReadingPlan(
    val planId: String = "bible_1yr",
    val currentDay: Int = 1,
    val doneDays: List<Int> = emptyList(),
    val updatedAt: Long = 0
)

data class CloudDailyVerse(
    val date: String = "",
    val bookId: Int = 1,
    val chapter: Int = 1,
    val verse: Int = 1,
    val text: String = "",
    val ref: String = "Genesis 1:1",
    val isRead: Boolean = false,
    val isFavorite: Boolean = false,
    val updatedAt: Long = 0
)

data class CloudReminder(
    val enabled: Boolean = false,
    val hour: Int = 7,
    val minute: Int = 0,
    val updatedAt: Long = 0
)

data class CloudChat(
    val chatId: String = "",
    val title: String = "",
    val type: String = "general",
    val context: String = "",
    val bibleRef: String = "",
    val translation: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0
)

data class CloudMessage(
    val messageId: String = "",
    val chatId: String = "",
    val role: String = "user",
    val type: String = "text",
    val text: String = "",
    val context: String = "",
    val bibleRef: String = "",
    val imageUrl: String = "",
    val timestamp: Long = 0
)

data class CloudSettings(
    val fontSize: Float = 18f,
    val theme: String = "Light",
    val keepScreenOn: Boolean = false,
    val updatedAt: Long = 0
)

// What came back from the cloud on a full sync - Settings applies this
data class SyncDownloadResult(
    val settings: CloudSettings? = null,
    val progress: CloudProgress? = null,
    val readingPlan: CloudReadingPlan? = null,
    val reminder: CloudReminder? = null,
    val notes: List<CloudNote> = emptyList(),
    val highlights: List<CloudHighlight> = emptyList()
)

// What the app has locally to push up
data class LocalSyncData(
    val notes: List<CloudNote> = emptyList(),
    val highlights: List<CloudHighlight> = emptyList(),
    val progress: CloudProgress? = null,
    val readingPlan: CloudReadingPlan? = null,
    val dailyVerse: CloudDailyVerse? = null,
    val reminder: CloudReminder? = null,
    val settings: CloudSettings? = null,
    val chats: List<CloudChat> = emptyList(),
    val messagesByChat: Map<String, List<CloudMessage>> = emptyMap()
)

class SyncManager {

    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseFirestore.getInstance()

    private fun userId(): String? = auth.currentUser?.uid

    private fun logFail(op: String, e: Throwable) {
        CrashReporter.bibleLog("SYNC FAILED $op: ${e.message}")
        CrashReporter.recordNonFatal("Sync-$op", e)
    }

    private fun notLoggedIn(op: String): Result<Nothing> {
        CrashReporter.breadcrumb("SYNC SKIPPED $op - not logged in")
        return Result.failure(NotLoggedInException())
    }

    private fun notesRef(uid: String) = db.collection("users").document(uid).collection("notes")
    private fun highlightsRef(uid: String) = db.collection("users").document(uid).collection("highlights")
    private fun progressRef(uid: String) = db.collection("users").document(uid).collection("progress")
    private fun chatsRef(uid: String) = db.collection("users").document(uid).collection("aiChats")
    private fun messagesRef(uid: String, chatId: String) =
        chatsRef(uid).document(chatId).collection("messages")
    private fun readingPlanRef(uid: String) = db.collection("users").document(uid).collection("settings").document("readingPlan")
    private fun dailyVerseRef(uid: String, date: String) = db.collection("users").document(uid).collection("dailyVerses").document(date)
    private fun reminderRef(uid: String) = db.collection("users").document(uid).collection("settings").document("reminder")
    private fun settingsRef(uid: String) = db.collection("users").document(uid).collection("settings").document("general")

    private fun docId(bookId: Int, chapter: Int, verse: Int) = "${bookId}_${chapter}_${verse}"

    // --- NOTES ---
    suspend fun uploadNote(bookId: Int, chapter: Int, verse: Int, text: String): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadNote")
        return runCatching {
            val note = CloudNote(bookId, chapter, verse, text, System.currentTimeMillis())
            notesRef(uid).document(docId(bookId, chapter, verse)).set(note, SetOptions.merge()).await()
            Unit
        }.onFailure { logFail("uploadNote", it) }
    }

    suspend fun getNotes(): Result<List<CloudNote>> {
        val uid = userId() ?: return notLoggedIn("getNotes")
        return runCatching {
            notesRef(uid).get().await().toObjects(CloudNote::class.java)
        }.onFailure { logFail("getNotes", it) }
    }

    suspend fun deleteNote(bookId: Int, chapter: Int, verse: Int): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("deleteNote")
        return runCatching {
            notesRef(uid).document(docId(bookId, chapter, verse)).delete().await()
            Unit
        }.onFailure { logFail("deleteNote", it) }
    }

    // --- HIGHLIGHTS ---
    suspend fun uploadHighlight(bookId: Int, chapter: Int, verse: Int, color: String): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadHighlight")
        return runCatching {
            val highlight = CloudHighlight(bookId, chapter, verse, color)
            highlightsRef(uid).document(docId(bookId, chapter, verse)).set(highlight, SetOptions.merge()).await()
            Unit
        }.onFailure { logFail("uploadHighlight", it) }
    }

    suspend fun getHighlights(): Result<List<CloudHighlight>> {
        val uid = userId() ?: return notLoggedIn("getHighlights")
        return runCatching {
            highlightsRef(uid).get().await().toObjects(CloudHighlight::class.java)
        }.onFailure { logFail("getHighlights", it) }
    }

    suspend fun deleteHighlight(bookId: Int, chapter: Int, verse: Int): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("deleteHighlight")
        return runCatching {
            highlightsRef(uid).document(docId(bookId, chapter, verse)).delete().await()
            Unit
        }.onFailure { logFail("deleteHighlight", it) }
    }

    // --- READING PROGRESS ---
    suspend fun uploadProgress(mode: String, book: String, chapter: Int, verse: Int, scrollIndex: Int, scrollOffset: Int): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadProgress")
        return runCatching {
            val progress = CloudProgress(mode, book, chapter, verse, scrollIndex, scrollOffset, System.currentTimeMillis())
            progressRef(uid).document("lastReading").set(progress, SetOptions.merge()).await()
            Unit
        }.onFailure { logFail("uploadProgress", it) }
    }

    suspend fun getProgress(): Result<CloudProgress?> {
        val uid = userId() ?: return notLoggedIn("getProgress")
        return runCatching {
            progressRef(uid).document("lastReading").get().await().toObject(CloudProgress::class.java)
        }.onFailure { logFail("getProgress", it) }
    }

    // --- READING PLAN ---
    suspend fun uploadReadingPlan(planId: String, currentDay: Int, doneDays: Set<Int>): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadReadingPlan")
        return runCatching {
            val data = CloudReadingPlan(planId, currentDay, doneDays.sorted(), System.currentTimeMillis())
            readingPlanRef(uid).set(data, SetOptions.merge()).await()
            Unit
        }.onFailure { logFail("uploadReadingPlan", it) }
    }

    suspend fun getReadingPlan(): Result<CloudReadingPlan?> {
        val uid = userId() ?: return notLoggedIn("getReadingPlan")
        return runCatching {
            readingPlanRef(uid).get().await().toObject(CloudReadingPlan::class.java)
        }.onFailure { logFail("getReadingPlan", it) }
    }

    // --- DAILY VERSE ---
    suspend fun uploadDailyVerse(date: String, bookId: Int, chapter: Int, verse: Int, text: String, ref: String, isRead: Boolean = false, isFavorite: Boolean = false): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadDailyVerse")
        return runCatching {
            val data = CloudDailyVerse(date, bookId, chapter, verse, text, ref, isRead, isFavorite, System.currentTimeMillis())
            dailyVerseRef(uid, date).set(data, SetOptions.merge()).await()
            Unit
        }.onFailure { logFail("uploadDailyVerse", it) }
    }

    suspend fun getDailyVerse(date: String): Result<CloudDailyVerse?> {
        val uid = userId() ?: return notLoggedIn("getDailyVerse")
        return runCatching {
            dailyVerseRef(uid, date).get().await().toObject(CloudDailyVerse::class.java)
        }.onFailure { logFail("getDailyVerse", it) }
    }

    suspend fun markDailyVerseRead(date: String, isRead: Boolean): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("markDailyVerseRead")
        return runCatching {
            dailyVerseRef(uid, date).set(mapOf("isRead" to isRead, "updatedAt" to System.currentTimeMillis()), SetOptions.merge()).await()
            Unit
        }.onFailure { logFail("markDailyVerseRead", it) }
    }

    // --- REMINDER ---
    suspend fun uploadReminder(enabled: Boolean, hour: Int, minute: Int): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadReminder")
        return runCatching {
            val data = CloudReminder(enabled, hour, minute, System.currentTimeMillis())
            reminderRef(uid).set(data, SetOptions.merge()).await()
            Unit
        }.onFailure { logFail("uploadReminder", it) }
    }

    suspend fun getReminder(): Result<CloudReminder?> {
        val uid = userId() ?: return notLoggedIn("getReminder")
        return runCatching {
            reminderRef(uid).get().await().toObject(CloudReminder::class.java)
        }.onFailure { logFail("getReminder", it) }
    }

    // --- SETTINGS ---
    suspend fun uploadSettings(fontSize: Float, theme: String, keepScreenOn: Boolean): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadSettings")
        return runCatching {
            val data = CloudSettings(fontSize, theme, keepScreenOn, System.currentTimeMillis())
            settingsRef(uid).set(data, SetOptions.merge()).await()
            Unit
        }.onFailure { logFail("uploadSettings", it) }
    }

    suspend fun getSettings(): Result<CloudSettings?> {
        val uid = userId() ?: return notLoggedIn("getSettings")
        return runCatching {
            settingsRef(uid).get().await().toObject(CloudSettings::class.java)
        }.onFailure { logFail("getSettings", it) }
    }

    suspend fun getSettingsMap(): Result<Map<String, Any>> {
        return getSettings().map { s ->
            mapOf<String, Any>(
                "fontSize" to (s?.fontSize ?: 18f),
                "theme" to (s?.theme ?: "Light"),
                "keepScreenOn" to (s?.keepScreenOn ?: false)
            )
        }
    }

    // --- AI CHAT ---
    suspend fun createChat(chatId: String, title: String, type: String = "general", context: String = "", bibleRef: String = "", translation: String = ""): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("createChat")
        return runCatching {
            val now = System.currentTimeMillis()
            val chat = CloudChat(chatId, title, type, context, bibleRef, translation, now, now)
            chatsRef(uid).document(chatId).set(chat, SetOptions.merge()).await()
            Unit
        }.onFailure { logFail("createChat", it) }
    }

    suspend fun uploadMessage(chatId: String, message: CloudMessage): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadMessage")
        return runCatching {
            val msgId = message.messageId.ifBlank { messagesRef(uid, chatId).document().id }
            val toSave = message.copy(messageId = msgId, chatId = chatId, timestamp = if (message.timestamp == 0L) System.currentTimeMillis() else message.timestamp)
            messagesRef(uid, chatId).document(msgId).set(toSave, SetOptions.merge()).await()
            chatsRef(uid).document(chatId).update("updatedAt", toSave.timestamp).await()
            Unit
        }.onFailure { logFail("uploadMessage", it) }
    }

    suspend fun getChatList(): Result<List<CloudChat>> {
        val uid = userId() ?: return notLoggedIn("getChatList")
        return runCatching {
            chatsRef(uid).orderBy("updatedAt", com.google.firebase.firestore.Query.Direction.DESCENDING).get().await().toObjects(CloudChat::class.java)
        }.onFailure { logFail("getChatList", it) }
    }

    suspend fun getMessages(chatId: String): Result<List<CloudMessage>> {
        val uid = userId() ?: return notLoggedIn("getMessages")
        return runCatching {
            messagesRef(uid, chatId).orderBy("timestamp").get().await().toObjects(CloudMessage::class.java)
        }.onFailure { logFail("getMessages", it) }
    }

    suspend fun deleteChat(chatId: String): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("deleteChat")
        return runCatching {
            // FIX: chunked delete - old code failed if chat had >500 messages (1 batch limit)
            var last: com.google.firebase.firestore.DocumentSnapshot? = null
            while (true) {
                var q = messagesRef(uid, chatId).orderBy("timestamp").limit(400)
                if (last != null) q = q.startAfter(last)
                val docs = q.get().await().documents
                if (docs.isEmpty()) break
                val batch = db.batch()
                docs.forEach { batch.delete(it.reference) }
                batch.commit().await()
                last = docs.last()
                if (docs.size < 400) break
            }
            chatsRef(uid).document(chatId).delete().await()
            Unit
        }.onFailure { logFail("deleteChat", it) }
    }

    suspend fun syncMessages(chatId: String, messages: List<CloudMessage>): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("syncMessages")
        return runCatching {
            messages.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { msg ->
                    val msgId = msg.messageId.ifBlank { messagesRef(uid, chatId).document().id }
                    batch.set(messagesRef(uid, chatId).document(msgId), msg.copy(messageId = msgId, chatId = chatId), SetOptions.merge())
                }
                batch.commit().await()
            }
            Unit
        }.onFailure { logFail("syncMessages", it) }
    }

    // --- FULL SYNC: UPLOAD local + DOWNLOAD cloud ---
    // Old syncAll() only uploaded Notes + Highlights and never downloaded. This fixes it.
    suspend fun syncAll(local: LocalSyncData = LocalSyncData()): Result<SyncDownloadResult> {
        val uid = userId() ?: return notLoggedIn("syncAll")
        return runCatching {
            // 1. UPLOAD everything we have locally (skip nulls / empties)
            if (local.notes.isNotEmpty()) {
                local.notes.chunked(400).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { n -> batch.set(notesRef(uid).document(docId(n.bookId, n.chapter, n.verse)), n, SetOptions.merge()) }
                    batch.commit().await()
                }
            }
            if (local.highlights.isNotEmpty()) {
                local.highlights.chunked(400).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { h -> batch.set(highlightsRef(uid).document(docId(h.bookId, h.chapter, h.verse)), h, SetOptions.merge()) }
                    batch.commit().await()
                }
            }
            local.progress?.let { progressRef(uid).document("lastReading").set(it, SetOptions.merge()).await() }
            local.readingPlan?.let { readingPlanRef(uid).set(it, SetOptions.merge()).await() }
            local.dailyVerse?.let { dailyVerseRef(uid, it.date).set(it, SetOptions.merge()).await() }
            local.reminder?.let { reminderRef(uid).set(it, SetOptions.merge()).await() }
            local.settings?.let { settingsRef(uid).set(it, SetOptions.merge()).await() }
            local.chats.forEach { chat -> chatsRef(uid).document(chat.chatId).set(chat, SetOptions.merge()).await() }
            local.messagesByChat.forEach { (chatId, msgs) -> syncMessages(chatId, msgs).getOrThrow() }

            // 2. DOWNLOAD everything from cloud
            SyncDownloadResult(
                settings = settingsRef(uid).get().await().toObject(CloudSettings::class.java),
                progress = progressRef(uid).document("lastReading").get().await().toObject(CloudProgress::class.java),
                readingPlan = readingPlanRef(uid).get().await().toObject(CloudReadingPlan::class.java),
                reminder = reminderRef(uid).get().await().toObject(CloudReminder::class.java),
                notes = notesRef(uid).get().await().toObjects(CloudNote::class.java),
                highlights = highlightsRef(uid).get().await().toObjects(CloudHighlight::class.java)
            )
        }.onFailure { logFail("syncAll", it) }
    }

    // Backwards compat: old callers used syncAll(notes, highlights)
    suspend fun syncAll(localNotes: List<CloudNote>, localHighlights: List<CloudHighlight>): Result<Unit> {
        return syncAll(LocalSyncData(notes = localNotes, highlights = localHighlights)).map { }
    }

    class NotLoggedInException : Exception("Not logged in - sync skipped")

    companion object {
        suspend fun loadSettings(googleAuth: GoogleAuth): Result<Map<String, Any>> {
            return SyncManager().getSettingsMap()
        }

        // FIXED: old syncNow only uploaded settings. Now it uploads + downloads settings,
        // so tapping Sync actually pulls cloud settings on a new phone.
        suspend fun syncNow(googleAuth: GoogleAuth, fontSize: Float, theme: String, keepScreenOn: Boolean): Result<Map<String, Any>> {
            val mgr = SyncManager()
            val up = mgr.uploadSettings(fontSize, theme, keepScreenOn)
            if (up.isFailure) return Result.failure(up.exceptionOrNull() ?: Exception("Upload failed"))
            return mgr.getSettingsMap()
        }

        // Full sync from Settings - uploads local settings + downloads cloud settings/plan/reminder/progress
        suspend fun syncAllFromSettings(googleAuth: GoogleAuth, fontSize: Float, theme: String, keepScreenOn: Boolean): Result<SyncDownloadResult> {
            val mgr = SyncManager()
            return mgr.syncAll(LocalSyncData(settings = CloudSettings(fontSize, theme, keepScreenOn, System.currentTimeMillis())))
        }
    }
}