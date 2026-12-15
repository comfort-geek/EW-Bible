package com.ewbible.app.data.sync

import com.ewbible.app.data.auth.GoogleAuth
import com.ewbible.app.logcat.CrashReporter
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

data class SyncDownloadResult(
    val settings: CloudSettings? = null,
    val progress: CloudProgress? = null,
    val readingPlan: CloudReadingPlan? = null,
    val reminder: CloudReminder? = null,
    val notes: List<CloudNote> = emptyList(),
    val highlights: List<CloudHighlight> = emptyList()
)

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

    companion object {
        private const val BATCH_SIZE = 400
        private const val TAG = "SyncManager"

        suspend fun loadSettings(googleAuth: GoogleAuth): Result<Map<String, Any>> {
            return SyncManager().getSettingsMap()
        }

        suspend fun syncNow(
            googleAuth: GoogleAuth,
            fontSize: Float,
            theme: String,
            keepScreenOn: Boolean
        ): Result<Map<String, Any>> {
            val manager = SyncManager()

            val upload = manager.uploadSettings(fontSize, theme, keepScreenOn)
            if (upload.isFailure) {
                return Result.failure(
                    upload.exceptionOrNull() ?: Exception("Settings upload failed")
                )
            }

            return manager.getSettingsMap()
        }

        suspend fun syncAllFromSettings(
            googleAuth: GoogleAuth,
            fontSize: Float,
            theme: String,
            keepScreenOn: Boolean,
            progress: CloudProgress? = null,
            readingPlan: CloudReadingPlan? = null
        ): Result<SyncDownloadResult> {
            val manager = SyncManager()

            return manager.syncAll(
                LocalSyncData(
                    settings = CloudSettings(
                        fontSize,
                        theme,
                        keepScreenOn,
                        System.currentTimeMillis()
                    ),
                    progress = progress,
                    readingPlan = readingPlan
                )
            )
        }
    }

    private fun logFail(op: String, error: Throwable) {
        CrashReporter.bibleLog("SYNC FAILED $op: ${error.message}")
        CrashReporter.recordNonFatal("Sync-$op", error)
    }

    private fun notLoggedIn(op: String): Result<Nothing> {
        CrashReporter.breadcrumb("SYNC SKIPPED $op - not logged in")
        return Result.failure(NotLoggedInException())
    }

    // Preserve coroutine cancellation instead of treating it as a sync failure.
    private suspend fun <T> executeSync(
        operation: String,
        block: suspend () -> T
    ): Result<T> {
        return try {
            Result.success(block())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logFail(operation, error)
            Result.failure(error)
        }
    }

    private fun notesRef(uid: String) =
        db.collection("users").document(uid).collection("notes")

    private fun highlightsRef(uid: String) =
        db.collection("users").document(uid).collection("highlights")

    private fun progressRef(uid: String) =
        db.collection("users").document(uid).collection("progress")

    private fun chatsRef(uid: String) =
        db.collection("users").document(uid).collection("aiChats")

    private fun messagesRef(uid: String, chatId: String) =
        chatsRef(uid).document(chatId).collection("messages")

    private fun readingPlanRef(uid: String) =
        db.collection("users").document(uid)
            .collection("settings").document("readingPlan")

    private fun dailyVerseRef(uid: String, date: String) =
        db.collection("users").document(uid)
            .collection("dailyVerses").document(date)

    private fun reminderRef(uid: String) =
        db.collection("users").document(uid)
            .collection("settings").document("reminder")

    private fun settingsRef(uid: String) =
        db.collection("users").document(uid)
            .collection("settings").document("general")

    private fun docId(bookId: Int, chapter: Int, verse: Int) =
        "${bookId}_${chapter}_${verse}"

    // ---------------------------------------------------------
    // NOTES
    // ---------------------------------------------------------

    suspend fun uploadNote(
        bookId: Int,
        chapter: Int,
        verse: Int,
        text: String
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadNote")

        return executeSync("uploadNote") {
            val note = CloudNote(
                bookId,
                chapter,
                verse,
                text,
                System.currentTimeMillis()
            )

            notesRef(uid)
                .document(docId(bookId, chapter, verse))
                .set(note, SetOptions.merge())
                .await()

            Unit
        }
    }

    suspend fun getNotes(): Result<List<CloudNote>> {
        val uid = userId() ?: return notLoggedIn("getNotes")

        return executeSync("getNotes") {
            notesRef(uid).get().await().toObjects(CloudNote::class.java)
        }
    }

    suspend fun deleteNote(
        bookId: Int,
        chapter: Int,
        verse: Int
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("deleteNote")

        return executeSync("deleteNote") {
            notesRef(uid)
                .document(docId(bookId, chapter, verse))
                .delete()
                .await()

            Unit
        }
    }

    // ---------------------------------------------------------
    // HIGHLIGHTS
    // ---------------------------------------------------------

    suspend fun uploadHighlight(
        bookId: Int,
        chapter: Int,
        verse: Int,
        color: String
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadHighlight")

        return executeSync("uploadHighlight") {
            val highlight = CloudHighlight(bookId, chapter, verse, color)

            highlightsRef(uid)
                .document(docId(bookId, chapter, verse))
                .set(highlight, SetOptions.merge())
                .await()

            Unit
        }
    }

    suspend fun getHighlights(): Result<List<CloudHighlight>> {
        val uid = userId() ?: return notLoggedIn("getHighlights")

        return executeSync("getHighlights") {
            highlightsRef(uid).get().await()
                .toObjects(CloudHighlight::class.java)
        }
    }

    suspend fun deleteHighlight(
        bookId: Int,
        chapter: Int,
        verse: Int
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("deleteHighlight")

        return executeSync("deleteHighlight") {
            highlightsRef(uid)
                .document(docId(bookId, chapter, verse))
                .delete()
                .await()

            Unit
        }
    }

    // ---------------------------------------------------------
    // READING PROGRESS
    // ---------------------------------------------------------

    suspend fun uploadProgress(
        mode: String,
        book: String,
        chapter: Int,
        verse: Int,
        scrollIndex: Int,
        scrollOffset: Int
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadProgress")

        return executeSync("uploadProgress") {
            val progress = CloudProgress(
                mode,
                book,
                chapter,
                verse,
                scrollIndex,
                scrollOffset,
                System.currentTimeMillis()
            )

            progressRef(uid)
                .document("lastReading")
                .set(progress, SetOptions.merge())
                .await()

            Unit
        }
    }

    suspend fun getProgress(): Result<CloudProgress?> {
        val uid = userId() ?: return notLoggedIn("getProgress")

        return executeSync("getProgress") {
            progressRef(uid)
                .document("lastReading")
                .get()
                .await()
                .toObject(CloudProgress::class.java)
        }
    }

    // ---------------------------------------------------------
    // READING PLAN
    // ---------------------------------------------------------

    suspend fun uploadReadingPlan(
        planId: String,
        currentDay: Int,
        doneDays: Set<Int>
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadReadingPlan")

        return executeSync("uploadReadingPlan") {
            val data = CloudReadingPlan(
                planId,
                currentDay,
                doneDays.sorted(),
                System.currentTimeMillis()
            )

            readingPlanRef(uid).set(data, SetOptions.merge()).await()
            Unit
        }
    }

    suspend fun getReadingPlan(): Result<CloudReadingPlan?> {
        val uid = userId() ?: return notLoggedIn("getReadingPlan")

        return executeSync("getReadingPlan") {
            readingPlanRef(uid).get().await()
                .toObject(CloudReadingPlan::class.java)
        }
    }

    // ---------------------------------------------------------
    // DAILY VERSE
    // ---------------------------------------------------------

    suspend fun uploadDailyVerse(
        date: String,
        bookId: Int,
        chapter: Int,
        verse: Int,
        text: String,
        ref: String,
        isRead: Boolean = false,
        isFavorite: Boolean = false
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadDailyVerse")

        return executeSync("uploadDailyVerse") {
            val data = CloudDailyVerse(
                date,
                bookId,
                chapter,
                verse,
                text,
                ref,
                isRead,
                isFavorite,
                System.currentTimeMillis()
            )

            dailyVerseRef(uid, date)
                .set(data, SetOptions.merge())
                .await()

            Unit
        }
    }

    suspend fun getDailyVerse(date: String): Result<CloudDailyVerse?> {
        val uid = userId() ?: return notLoggedIn("getDailyVerse")

        return executeSync("getDailyVerse") {
            dailyVerseRef(uid, date)
                .get()
                .await()
                .toObject(CloudDailyVerse::class.java)
        }
    }

    suspend fun markDailyVerseRead(
        date: String,
        isRead: Boolean
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("markDailyVerseRead")

        return executeSync("markDailyVerseRead") {
            dailyVerseRef(uid, date)
                .set(
                    mapOf(
                        "isRead" to isRead,
                        "updatedAt" to System.currentTimeMillis()
                    ),
                    SetOptions.merge()
                )
                .await()

            Unit
        }
    }

    // ---------------------------------------------------------
    // REMINDERS
    // ---------------------------------------------------------

    suspend fun uploadReminder(
        enabled: Boolean,
        hour: Int,
        minute: Int
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadReminder")

        return executeSync("uploadReminder") {
            val data = CloudReminder(
                enabled,
                hour,
                minute,
                System.currentTimeMillis()
            )

            reminderRef(uid).set(data, SetOptions.merge()).await()
            Unit
        }
    }

    suspend fun getReminder(): Result<CloudReminder?> {
        val uid = userId() ?: return notLoggedIn("getReminder")

        return executeSync("getReminder") {
            reminderRef(uid).get().await()
                .toObject(CloudReminder::class.java)
        }
    }

    // ---------------------------------------------------------
    // SETTINGS
    // ---------------------------------------------------------

    suspend fun uploadSettings(
        fontSize: Float,
        theme: String,
        keepScreenOn: Boolean
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadSettings")

        return executeSync("uploadSettings") {
            val data = CloudSettings(
                fontSize,
                theme,
                keepScreenOn,
                System.currentTimeMillis()
            )

            settingsRef(uid).set(data, SetOptions.merge()).await()
            Unit
        }
    }

    suspend fun getSettings(): Result<CloudSettings?> {
        val uid = userId() ?: return notLoggedIn("getSettings")

        return executeSync("getSettings") {
            settingsRef(uid).get().await()
                .toObject(CloudSettings::class.java)
        }
    }

    suspend fun getSettingsMap(): Result<Map<String, Any>> {
        return getSettings().map { settings ->
            mapOf(
                "fontSize" to (settings?.fontSize ?: 18f),
                "theme" to (settings?.theme ?: "Light"),
                "keepScreenOn" to (settings?.keepScreenOn ?: false)
            )
        }
    }

    // ---------------------------------------------------------
    // AI CHATS
    // ---------------------------------------------------------

    suspend fun createChat(
        chatId: String,
        title: String,
        type: String = "general",
        context: String = "",
        bibleRef: String = "",
        translation: String = ""
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("createChat")

        return executeSync("createChat") {
            val now = System.currentTimeMillis()

            val chat = CloudChat(
                chatId,
                title,
                type,
                context,
                bibleRef,
                translation,
                now,
                now
            )

            chatsRef(uid)
                .document(chatId)
                .set(chat, SetOptions.merge())
                .await()

            Unit
        }
    }

    suspend fun uploadMessage(
        chatId: String,
        message: CloudMessage
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("uploadMessage")

        return executeSync("uploadMessage") {
            val chatRef = chatsRef(uid).document(chatId)
            val messageCollection = messagesRef(uid, chatId)

            val messageId = message.messageId.ifBlank {
                messageCollection.document().id
            }

            val timestamp = if (message.timestamp == 0L) {
                System.currentTimeMillis()
            } else {
                message.timestamp
            }

            val savedMessage = message.copy(
                messageId = messageId,
                chatId = chatId,
                timestamp = timestamp
            )

            // Save the message and update the chat atomically.
            val batch = db.batch()

            batch.set(
                messageCollection.document(messageId),
                savedMessage,
                SetOptions.merge()
            )

            batch.update(chatRef, "updatedAt", timestamp)

            batch.commit().await()

            Unit
        }
    }

    suspend fun getChatList(): Result<List<CloudChat>> {
        val uid = userId() ?: return notLoggedIn("getChatList")

        return executeSync("getChatList") {
            chatsRef(uid)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .get()
                .await()
                .toObjects(CloudChat::class.java)
        }
    }

    suspend fun getMessages(chatId: String): Result<List<CloudMessage>> {
        val uid = userId() ?: return notLoggedIn("getMessages")

        return executeSync("getMessages") {
            messagesRef(uid, chatId)
                .orderBy("timestamp")
                .get()
                .await()
                .toObjects(CloudMessage::class.java)
        }
    }

    private suspend fun syncMessagesInternal(
        uid: String,
        chatId: String,
        messages: List<CloudMessage>
    ) {
        val collection = messagesRef(uid, chatId)

        messages.chunked(BATCH_SIZE).forEach { chunk ->
            val batch = db.batch()

            chunk.forEach { message ->
                val messageId = message.messageId.ifBlank {
                    collection.document().id
                }

                val saved = message.copy(
                    messageId = messageId,
                    chatId = chatId
                )

                batch.set(
                    collection.document(messageId),
                    saved,
                    SetOptions.merge()
                )
            }

            batch.commit().await()
        }
    }

    suspend fun syncMessages(
        chatId: String,
        messages: List<CloudMessage>
    ): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("syncMessages")

        return executeSync("syncMessages") {
            syncMessagesInternal(uid, chatId, messages)
            Unit
        }
    }

    suspend fun deleteChat(chatId: String): Result<Unit> {
        val uid = userId() ?: return notLoggedIn("deleteChat")

        return executeSync("deleteChat") {
            val collection = messagesRef(uid, chatId)

            // Delete in bounded batches to avoid Firestore write limits.
            while (true) {
                val documents = collection
                    .orderBy("timestamp")
                    .limit(BATCH_SIZE.toLong())
                    .get()
                    .await()
                    .documents

                if (documents.isEmpty()) break

                val batch = db.batch()

                documents.forEach { document ->
                    batch.delete(document.reference)
                }

                batch.commit().await()

                if (documents.size < BATCH_SIZE) break
            }

            chatsRef(uid)
                .document(chatId)
                .delete()
                .await()

            Unit
        }
    }

    // ---------------------------------------------------------
    // COMPLETE SYNC
    // ---------------------------------------------------------

    suspend fun syncAll(
        local: LocalSyncData = LocalSyncData()
    ): Result<SyncDownloadResult> {
        val uid = userId() ?: return notLoggedIn("syncAll")

        return executeSync("syncAll") {

            // FIX - SYNC OVERWRITES CLOUD WITH OLD LOCAL DATA.
            // Old: upload local first -> download own upload back -> Device B
            // with old data wiped Device A's newer data.
            // New: download FIRST, compare updatedAt, only upload if local is
            // newer (or cloud empty). Return the WINNER, so caller can apply it.
            // Caller (Settings) must apply result.settings / progress / readingPlan
            // to AppPreferences, or download is still discarded.

            val remoteSettings = settingsRef(uid).get().await()
                .toObject(CloudSettings::class.java)
            val remoteProgress = progressRef(uid).document("lastReading")
                .get().await()
                .toObject(CloudProgress::class.java)
            val remotePlan = readingPlanRef(uid).get().await()
                .toObject(CloudReadingPlan::class.java)
            val remoteReminder = reminderRef(uid).get().await()
                .toObject(CloudReminder::class.java)

            // Winner = whichever updatedAt is newer. Local wins ties.
            val localSettingsIsNewer =
                local.settings == null ||
                    (remoteSettings == null ||
                        local.settings.updatedAt >= remoteSettings.updatedAt)
            val localProgressIsNewer =
                local.progress == null ||
                    (remoteProgress == null ||
                        local.progress.updatedAt >= remoteProgress.updatedAt)
            val localPlanIsNewer =
                local.readingPlan == null ||
                    (remotePlan == null ||
                        local.readingPlan.updatedAt >= remotePlan.updatedAt)
            val localReminderIsNewer =
                local.reminder == null ||
                    (remoteReminder == null ||
                        local.reminder.updatedAt >= remoteReminder.updatedAt)

            val winningSettings = if (localSettingsIsNewer) {
                local.settings ?: remoteSettings
            } else {
                remoteSettings
            }
            val winningProgress = if (localProgressIsNewer) {
                local.progress ?: remoteProgress
            } else {
                remoteProgress
            }
            val winningPlan = if (localPlanIsNewer) {
                local.readingPlan ?: remotePlan
            } else {
                remotePlan
            }
            val winningReminder = if (localReminderIsNewer) {
                local.reminder ?: remoteReminder
            } else {
                remoteReminder
            }

            // Upload notes in bounded batches.
            local.notes.chunked(BATCH_SIZE).forEach { chunk ->
                val batch = db.batch()

                chunk.forEach { note ->
                    batch.set(
                        notesRef(uid).document(
                            docId(note.bookId, note.chapter, note.verse)
                        ),
                        note,
                        SetOptions.merge()
                    )
                }

                batch.commit().await()
            }

            // Upload highlights in bounded batches.
            local.highlights.chunked(BATCH_SIZE).forEach { chunk ->
                val batch = db.batch()

                chunk.forEach { highlight ->
                    batch.set(
                        highlightsRef(uid).document(
                            docId(
                                highlight.bookId,
                                highlight.chapter,
                                highlight.verse
                            )
                        ),
                        highlight,
                        SetOptions.merge()
                    )
                }

                batch.commit().await()
            }

            // Upload ONLY if local is newer. Otherwise keep cloud as-is.
            if (localProgressIsNewer) {
                local.progress?.let {
                    progressRef(uid)
                        .document("lastReading")
                        .set(it, SetOptions.merge())
                        .await()
                }
            }

            if (localPlanIsNewer) {
                local.readingPlan?.let {
                    readingPlanRef(uid)
                        .set(it, SetOptions.merge())
                        .await()
                }
            }

            if (localReminderIsNewer) {
                local.reminder?.let {
                    reminderRef(uid)
                        .set(it, SetOptions.merge())
                        .await()
                }
            }

            // DailyVerse has no winner check - local is passed only when
            // caller explicitly has one, keep old behaviour here.
            local.dailyVerse?.let {
                dailyVerseRef(uid, it.date)
                    .set(it, SetOptions.merge())
                    .await()
            }

            if (localSettingsIsNewer) {
                local.settings?.let {
                    settingsRef(uid)
                        .set(it, SetOptions.merge())
                        .await()
                }
            }

            // Upload chat metadata.
            local.chats.chunked(BATCH_SIZE).forEach { chunk ->
                val batch = db.batch()

                chunk.forEach { chat ->
                    batch.set(
                        chatsRef(uid).document(chat.chatId),
                        chat,
                        SetOptions.merge()
                    )
                }

                batch.commit().await()
            }

            // Upload message histories.
            local.messagesByChat.forEach { (chatId, messages) ->
                syncMessagesInternal(uid, chatId, messages)
            }

            // Download notes / highlights (no updatedAt on highlights,
            // so they are merged by docId above).
            coroutineScope {
                val notesTask = async {
                    notesRef(uid).get().await()
                        .toObjects(CloudNote::class.java)
                }

                val highlightsTask = async {
                    highlightsRef(uid).get().await()
                        .toObjects(CloudHighlight::class.java)
                }

                SyncDownloadResult(
                    settings = winningSettings,
                    progress = winningProgress,
                    readingPlan = winningPlan,
                    reminder = winningReminder,
                    notes = notesTask.await(),
                    highlights = highlightsTask.await()
                )
            }
        }
    }

    suspend fun syncAll(
        localNotes: List<CloudNote>,
        localHighlights: List<CloudHighlight>
    ): Result<Unit> {
        return syncAll(
            LocalSyncData(
                notes = localNotes,
                highlights = localHighlights
            )
        ).map { Unit }
    }

    class NotLoggedInException :
        Exception("Not logged in - sync skipped")
}
