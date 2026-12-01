package com.ewbible.app.ui.viewmodel

import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.AppLogger
import com.ewbible.app.CrashReporter
import com.ewbible.app.data.database.*
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.readingplan.getAllPlans
import com.ewbible.app.data.sync.SyncManager
import com.ewbible.app.ui.screens.prewarmOpenEWCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun todayDateString(): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

// NEW: one generic logger for all silent failures in this file
private fun logSilent(tag: String, detail: String, e: Throwable? = null) {
    try { AppLogger.log(tag, detail) } catch (_: Exception) {}
    try { CrashReporter.recordNonFatal("$tag.${detail.take(60)}", e ?: RuntimeException(detail)) } catch (_: Exception) {}
    try { CrashReporter.breadcrumb("$tag: $detail") } catch (_: Exception) {}
}

data class HomeUiState(
    val books: List<BookEntity> = emptyList(),
    val verses: List<BibleEntity> = emptyList(),
    val highlights: Map<Int, Color> = emptyMap(),
    val notes: List<NoteEntity> = emptyList(),
    val summary: BibleEntity? = null,
    val summaryLoading: Boolean = false,
    val summaryText: String = "",
    val summaryWhatHappened: String = "",
    val summaryApplication: String = "",
    val commentaryHtml: String = "",
    val commentaryBookId: Int = 1,
    val commentaryChapter: Int = 1,
    val commentaryError: Boolean = false,
    val linkedVerseText: String = "",
    val linkedVerseRef: String = "",
    val chapterCounts: Map<Int, Int> = BookCatalog.all.associate { it.id to it.chapters },
    val searchResults: List<VerseSearchResult> = emptyList(),
    val searchFilter: String = "All",
    val currentBookId: Int = 1,
    val currentBook: String = "Genesis",
    val selectedBook: String = "Genesis",
    val selectedChapter: Int = 1,
    val selectedVerse: Int? = null,
    val selectedTab: String = "Bible",
    val darkMode: Boolean? = null,
    val appTheme: String = "light",
    val fontSize: Float = 18f,
    val isLoggedIn: Boolean = false,
    val userName: String = "Guest",
    val userEmail: String = "",
    val scrollRestoreKey: Int = 0,
    val showNoteDialog: Boolean = false,
    val showAiChat: Boolean = false,
    val currentNoteText: String = "",
    val isReadingRestored: Boolean = false,
    val lastSyncMillis: Long? = null,
    val isOnline: Boolean = true,
    val hasUnsyncedChanges: Boolean = false,
    val pendingScroll: Pair<Int, Int>? = null,
    val pendingScrollNonce: Int = 0,
    val readingPlanId: String = "bible_1yr",
    val readingPlanDay: Int = 1,
    val readingPlanDone: Set<Int> = emptySet(),
    val readingPlanStarted: Boolean = false,
    val dailyVerseDate: String = "",
    val dailyVerseBookId: Int = 1,
    val dailyVerseChapter: Int = 1,
    val dailyVerseVerse: Int = 1,
    val dailyVerseText: String = "",
    val dailyVerseRef: String = "",
    val dailyVerseRead: Boolean = false,
    val dailyVerseFavorite: Boolean = false,
    val reminderEnabled: Boolean = false,
    val reminderHour: Int = 7,
    val reminderMinute: Int = 0
)

private data class CommentaryState(val html: String = "", val bookId: Int = 1, val chapter: Int = 1, val error: Boolean = false)
private data class SummaryState(val summary: BibleEntity? = null, val loading: Boolean = false)
private data class PrefsState(val darkMode: Boolean? = null, val appTheme: String = "light", val fontSize: Float = 18f, val userName: String = "Guest", val userEmail: String = "", val readingPlanId: String = "bible_1yr", val readingPlanDay: Int = 1, val readingPlanDone: Set<Int> = emptySet(), val readingPlanStarted: Boolean = false)
private data class SearchState(val results: List<VerseSearchResult> = emptyList(), val filter: String = "All")
private data class LinkedState(val text: String = "", val ref: String = "")
private data class DialogState(val showNote: Boolean = false, val showChat: Boolean = false, val noteText: String = "")
private data class SyncState(val lastSync: Long? = null, val isOnline: Boolean = true, val hasUnsynced: Boolean = false)
private data class DailyVerseState(val date: String = "", val bookId: Int = 1, val chapter: Int = 1, val verse: Int = 1, val text: String = "", val ref: String = "", val isRead: Boolean = false, val isFavorite: Boolean = false)
private data class ReminderState(val enabled: Boolean = false, val hour: Int = 7, val minute: Int = 0)

private data class UiAcc(
    val verses: List<BibleEntity> = emptyList(),
    val highlights: Map<Int, Color> = emptyMap(),
    val notes: List<NoteEntity> = emptyList(),
    val bc: Pair<Int, Int> = 1 to 1,
    val verse: Int? = null,
    val tab: String = "Bible",
    val summary: SummaryState = SummaryState(),
    val counts: Map<Int, Int> = emptyMap(),
    val search: SearchState = SearchState(),
    val scrollKey: Int = 0,
    val linked: LinkedState = LinkedState(),
    val dialog: DialogState = DialogState(),
    val restored: Boolean = false,
    val prefsS: PrefsState = PrefsState(),
    val comm: CommentaryState = CommentaryState(),
    val sync: SyncState = SyncState(),
    val pendScroll: Pair<Int, Int>? = null,
    val pendNonce: Int = 0,
    val dailyVerse: DailyVerseState = DailyVerseState(),
    val reminder: ReminderState = ReminderState()
)

@OptIn(FlowPreview::class)
class HomeViewModel(
    private val dao: BibleDao,
    private val prefs: AppPreferences,
    private val syncManager: SyncManager? = null
) : ViewModel() {

    private val bookChapter = MutableStateFlow(1 to 1)
    private val selectedVerse = MutableStateFlow<Int?>(null)
    private val selectedTab = MutableStateFlow("Bible")
    private val searchQuery = MutableStateFlow("")
    private val searchResultsFlowInternal = MutableStateFlow<List<VerseSearchResult>>(emptyList())
    private val searchFilterFlowInternal = MutableStateFlow("All")
    private val dialogState = MutableStateFlow(DialogState())
    private val commentaryState = MutableStateFlow(CommentaryState())
    private val summaryStateInternal = MutableStateFlow(SummaryState(null, true))
    private val isReadingRestored = MutableStateFlow(false)
    private val chapterCounts = MutableStateFlow(BookCatalog.all.associate { it.id to it.chapters })
    private val scrollRestoreKey = MutableStateFlow(0)
    private val linkedState = MutableStateFlow(LinkedState())
    private val syncState = MutableStateFlow(SyncState())
    private val pendingScroll = MutableStateFlow<Pair<Int, Int>?>(null)
    private val pendingScrollNonce = MutableStateFlow(0)
    private val dailyVerseState = MutableStateFlow(DailyVerseState())
    private val reminderState = MutableStateFlow(ReminderState())

    private var commentaryJob: Job? = null
    private var summaryJob: Job? = null
    private var restoreDone = false
    private var cloudSyncDone = false
    private var lastCommentaryKey = ""
    private var restoreCompletedAt = 0L

    private val syncMutex = Mutex()
    private var syncJob: Job? = null
    private var syncPending = false
    private val syncPendingLock = Any()

    private var pendingUploads = 0
    private val pendingLock = Any()

    private val summaryCache = LruCache<String, BibleEntity>(30)
    private val versesCache = LruCache<String, List<BibleEntity>>(30)
    private val commentaryHtmlCache = LruCache<String, String>(40)

    private val prophecyBooks = setOf(23, 24, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 66)

    private val allBooks: List<BookEntity> = BookCatalog.all.map { BookCatalog.toEntity(it) }

    private val versesFlow: Flow<List<BibleEntity>> = bookChapter
        .flatMapLatest { (bookId, chapter) ->
            val key = "$bookId-$chapter"
            val cached = synchronized(versesCache) { versesCache.get(key) }
            dao.getVerses(bookId, chapter)
                .distinctUntilChanged()
                .map { list ->
                    if (list.isNotEmpty()) synchronized(versesCache) { versesCache.put(key, list) }
                    if (list.isEmpty()) {
                        // NEW: empty from DB is now logged, not silent
                        logSilent("BIBLE", "getVerses returned empty for book=$bookId chapter=$chapter cached=${cached != null}")
                    }
                    if (list.isEmpty() && cached != null) cached else list
                }
                .onStart { if (cached != null) emit(cached) }
                .catch { e ->
                    // FIX: was emit(cached ?: emptyList()) with no log
                    logSilent("BIBLE", "getVerses failed for book=$bookId chapter=$chapter: ${e.message} - using cache=${cached != null}", e)
                    emit(cached ?: emptyList())
                }
                .flowOn(Dispatchers.IO)
        }
        .distinctUntilChanged()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    private val highlightsFlow: Flow<Map<Int, Color>> = bookChapter
        .flatMapLatest { (bookId, chapter) ->
            dao.getHighlights(bookId, chapter)
                .map { list -> list.associate { it.verse to Color(it.color) } }
                .catch { e ->
                    logSilent("BIBLE", "getHighlights failed book=$bookId chapter=$chapter: ${e.message}", e)
                    emit(emptyMap())
                }
                .flowOn(Dispatchers.IO)
        }
        .distinctUntilChanged()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    private val notesFlow: Flow<List<NoteEntity>> = dao.getAllNotes()
        .catch { e ->
            logSilent("NOTES", "getAllNotes failed: ${e.message}", e)
            emit(emptyList())
        }
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    private val planDoneFlow: Flow<Set<Int>> = prefs.readingPlanId
        .flatMapLatest { planId ->
            dao.getPlanProgress(planId)
                .map { list -> list.map { it.day }.toSet() }
                .catch { e ->
                    logSilent("PLAN", "getPlanProgress failed plan=$planId: ${e.message}", e)
                    emit(emptySet())
                }
        }
        .distinctUntilChanged()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    private val prefsFlow: Flow<PrefsState> = prefs.isDarkMode
        .map { PrefsState(darkMode = it) }
        .combine(prefs.appTheme) { s, theme -> s.copy(appTheme = theme) }
        .combine(prefs.fontSize) { s, font -> s.copy(fontSize = font.coerceIn(12f, 20f)) }
        .combine(prefs.userName) { s, name -> s.copy(userName = name) }
        .combine(prefs.userEmail) { s, email -> s.copy(userEmail = email) }
        .combine(prefs.readingPlanId) { s, id -> s.copy(readingPlanId = id) }
        .combine(prefs.readingPlanDay) { s, day -> s.copy(readingPlanDay = day) }
        .combine(prefs.readingPlanStarted) { s, started -> s.copy(readingPlanStarted = started) }
        .combine(planDoneFlow) { s, done -> s.copy(readingPlanDone = done) }
        .distinctUntilChanged()

    private val searchFlow: Flow<SearchState> = combine(searchResultsFlowInternal, searchFilterFlowInternal) { r, f -> SearchState(r, f) }.distinctUntilChanged()

    private val uiAccFlow: Flow<UiAcc> = combine(
        versesFlow,
        highlightsFlow,
        notesFlow,
        bookChapter,
        selectedVerse,
        selectedTab,
        summaryStateInternal,
        chapterCounts,
        searchFlow,
        scrollRestoreKey,
        linkedState,
        dialogState,
        isReadingRestored,
        prefsFlow,
        commentaryState,
        syncState,
        pendingScroll,
        pendingScrollNonce,
        dailyVerseState,
        reminderState
    ) { args ->
        @Suppress("UNCHECKED_CAST")
        UiAcc(
            verses = args[0] as List<BibleEntity>,
            highlights = args[1] as Map<Int, Color>,
            notes = args[2] as List<NoteEntity>,
            bc = args[3] as Pair<Int, Int>,
            verse = args[4] as Int?,
            tab = args[5] as String,
            summary = args[6] as SummaryState,
            counts = args[7] as Map<Int, Int>,
            search = args[8] as SearchState,
            scrollKey = args[9] as Int,
            linked = args[10] as LinkedState,
            dialog = args[11] as DialogState,
            restored = args[12] as Boolean,
            prefsS = args[13] as PrefsState,
            comm = args[14] as CommentaryState,
            sync = args[15] as SyncState,
            pendScroll = args[16] as Pair<Int, Int>?,
            pendNonce = args[17] as Int,
            dailyVerse = args[18] as DailyVerseState,
            reminder = args[19] as ReminderState
        )
    }.distinctUntilChanged()

    val uiState: StateFlow<HomeUiState> = uiAccFlow.map { acc ->
        val (bookId, chapter) = acc.bc
        HomeUiState(
            books = allBooks,
            verses = acc.verses, highlights = acc.highlights, notes = acc.notes,
            summary = acc.summary.summary, summaryLoading = acc.summary.loading,
            summaryText = acc.summary.summary?.summary ?: "",
            summaryWhatHappened = acc.summary.summary?.whatHappened ?: "",
            summaryApplication = acc.summary.summary?.application ?: "",
            commentaryHtml = acc.comm.html, commentaryBookId = acc.comm.bookId,
            commentaryChapter = acc.comm.chapter, commentaryError = acc.comm.error,
            linkedVerseText = acc.linked.text, linkedVerseRef = acc.linked.ref,
            chapterCounts = acc.counts,
            searchResults = acc.search.results, searchFilter = acc.search.filter,
            currentBookId = bookId, currentBook = BookCatalog.name(bookId),
            selectedBook = BookCatalog.name(bookId),
            selectedChapter = chapter, selectedVerse = acc.verse, selectedTab = acc.tab,
            darkMode = acc.prefsS.darkMode, appTheme = acc.prefsS.appTheme, fontSize = acc.prefsS.fontSize,
            isLoggedIn = acc.prefsS.userName != "Guest" && acc.prefsS.userEmail.isNotBlank(),
            userName = acc.prefsS.userName, userEmail = acc.prefsS.userEmail,
            scrollRestoreKey = acc.scrollKey,
            showNoteDialog = acc.dialog.showNote, showAiChat = acc.dialog.showChat,
            currentNoteText = acc.dialog.noteText,
            isReadingRestored = acc.restored, lastSyncMillis = acc.sync.lastSync,
            isOnline = acc.sync.isOnline, hasUnsyncedChanges = acc.sync.hasUnsynced,
            pendingScroll = acc.pendScroll, pendingScrollNonce = acc.pendNonce,
            readingPlanId = acc.prefsS.readingPlanId, readingPlanDay = acc.prefsS.readingPlanDay, readingPlanDone = acc.prefsS.readingPlanDone,
            readingPlanStarted = acc.prefsS.readingPlanStarted,
            dailyVerseDate = acc.dailyVerse.date, dailyVerseBookId = acc.dailyVerse.bookId,
            dailyVerseChapter = acc.dailyVerse.chapter, dailyVerseVerse = acc.dailyVerse.verse,
            dailyVerseText = acc.dailyVerse.text, dailyVerseRef = acc.dailyVerse.ref,
            dailyVerseRead = acc.dailyVerse.isRead, dailyVerseFavorite = acc.dailyVerse.isFavorite,
            reminderEnabled = acc.reminder.enabled, reminderHour = acc.reminder.hour, reminderMinute = acc.reminder.minute
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())

    val books: Flow<List<BookEntity>> = flowOf(allBooks)
    val currentBookId: StateFlow<Int> = bookChapter.map { it.first }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1)
    val verses: Flow<List<BibleEntity>> = versesFlow
    val highlights: Flow<Map<Int, Color>> = highlightsFlow
    val notes: Flow<List<NoteEntity>> = notesFlow
    val summaryLoading: StateFlow<Boolean> = summaryStateInternal.map { it.loading }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val searchResultsFlow: StateFlow<List<VerseSearchResult>> = searchResultsFlowInternal.asStateFlow()
    val searchFilterFlow: StateFlow<String> = searchFilterFlowInternal.asStateFlow()

    private val currentBookIdValue: Int get() = bookChapter.value.first
    private val currentChapterValue: Int get() = bookChapter.value.second

    private fun requestScroll(index: Int, offset: Int) {
        pendingScroll.value = index to offset
        pendingScrollNonce.value += 1
    }

    fun consumePendingScroll() { pendingScroll.value = null }

    fun saveScrollPosition(index: Int, offset: Int) {
        viewModelScope.launch { runCatching { prefs.saveScrollPosition(index, offset) } }
    }

    // NEW: called by Retry buttons in BibleContent + OpenEWContent
    fun reloadChapter(bookId: Int = currentBookIdValue, chapter: Int = currentChapterValue) {
        val key = "$bookId-$chapter"
        try { AppLogger.log("BIBLE", "reloadChapter tapped book=$bookId chapter=$chapter - clearing caches") } catch (_: Exception) {}
        synchronized(versesCache) { versesCache.remove(key) }
        synchronized(summaryCache) { summaryCache.remove(key) }
        synchronized(commentaryHtmlCache) { commentaryHtmlCache.remove(key) }
        lastCommentaryKey = ""
        commentaryJob?.cancel()
        summaryJob?.cancel()
        // Force re-emit even if same chapter, so versesFlow re-queries DB
        if (bookChapter.value == bookId to chapter) {
            summaryStateInternal.value = SummaryState(null, true)
            commentaryState.value = CommentaryState("", bookId, chapter, false)
            bookChapter.value = bookId to chapter
            // Nudge via scroll key to force UI recompose
            scrollRestoreKey.value += 1
        } else {
            setBookChapter(bookId, chapter)
        }
        loadSummary(bookId, chapter)
        if (selectedTab.value == "Open EW") loadCommentary(bookId, chapter) else prefetchCommentary(bookId, chapter)
    }

    private suspend fun isLoggedInNow(): Boolean {
        val name = prefs.userName.first()
        val email = prefs.userEmail.first()
        return name != "Guest" && email.isNotBlank()
    }

    private fun updateSync(lastSync: Long? = syncState.value.lastSync, online: Boolean = syncState.value.isOnline, unsynced: Boolean = syncState.value.hasUnsynced) {
        syncState.value = SyncState(lastSync, online, unsynced)
    }
    private fun markSynced() {
        synchronized(pendingLock) { if (pendingUploads > 0) return }
        updateSync(lastSync = System.currentTimeMillis(), unsynced = false)
    }
    private fun markUnsynced() {
        synchronized(pendingLock) { pendingUploads++ }
        if (!syncState.value.hasUnsynced) updateSync(unsynced = true)
    }
    private fun markOneUploadDone(success: Boolean) {
        synchronized(pendingLock) {
            if (pendingUploads > 0) pendingUploads--
            if (pendingUploads > 0) return
        }
        if (success) updateSync(lastSync = System.currentTimeMillis(), unsynced = false)
        else if (!syncState.value.hasUnsynced) updateSync(unsynced = true)
    }

    private fun launchSync() {
        synchronized(syncPendingLock) {
            if (syncJob?.isActive == true) {
                syncPending = true
                return
            }
        }
        syncJob = viewModelScope.launch {
            do {
                synchronized(syncPendingLock) { syncPending = false }
                syncFromCloud()
            } while (synchronized(syncPendingLock) { syncPending })
        }
    }

    fun setOnline(isOnline: Boolean) {
        val wasOnline = syncState.value.isOnline
        if (wasOnline != isOnline) updateSync(online = isOnline)
        if (isOnline && !wasOnline) {
            cloudSyncDone = false
            launchSync()
        }
    }

    private fun setCommentary(bookId: Int, chapter: Int, html: String, error: Boolean = false) {
        val next = CommentaryState(html, bookId, chapter, error)
        if (commentaryState.value == next) return
        commentaryState.value = next
    }

    fun setReadingPlan(planId: String) {
        viewModelScope.launch {
            runCatching {
                val currentPlanId = prefs.readingPlanId.first()
                val oldDone = dao.getPlanProgress(currentPlanId).first()
                oldDone.forEach { dao.deletePlanProgress(currentPlanId, it.day) }
            }
            runCatching { prefs.saveReadingPlan(planId, 1, emptySet()) }
            if (isLoggedInNow()) {
                markUnsynced()
                runCatching {
                    val r = syncManager?.uploadReadingPlan(planId, 1, emptySet())
                    markOneUploadDone(r?.isSuccess == true)
                }
            }
        }
    }

    fun markReadingDayDone() {
        val cur = uiState.value
        if (cur.readingPlanDone.contains(cur.readingPlanDay)) return
        val nextDay = cur.readingPlanDay + 1
        viewModelScope.launch {
            runCatching {
                dao.savePlanProgress(
                    ReadingPlanProgressEntity(planId = cur.readingPlanId, day = cur.readingPlanDay)
                )
            }
            runCatching { prefs.saveReadingPlan(cur.readingPlanId, nextDay, emptySet()) }
            if (isLoggedInNow()) {
                markUnsynced()
                runCatching {
                    val newDone = cur.readingPlanDone + cur.readingPlanDay
                    val r = syncManager?.uploadReadingPlan(cur.readingPlanId, nextDay, newDone)
                    markOneUploadDone(r?.isSuccess == true)
                }
            }
        }
    }

    fun markReadingPlanStarted() {
        if (uiState.value.readingPlanStarted) return
        viewModelScope.launch {
            runCatching { prefs.saveReadingPlanStarted(true) }
        }
    }

    fun openReadingPlanDay() {
        val cur = uiState.value
        val plan = getAllPlans().firstOrNull { it.id == cur.readingPlanId } ?: getAllPlans().first()
        val dayObj = plan.days.firstOrNull { it.day == cur.readingPlanDay } ?: plan.days.firstOrNull() ?: return
        selectedTab.value = "Bible"
        openBook(dayObj.bookId, dayObj.chapter)
    }

    fun loadDailyVerse() {
        val today = todayDateString()
        if (dailyVerseState.value.date == today && dailyVerseState.value.text.isNotBlank()) return
        viewModelScope.launch {
            if (isLoggedInNow()) {
                val cloud = runCatching { syncManager?.getDailyVerse(today) }.getOrNull()?.getOrNull()
                if (cloud != null && cloud.text.isNotBlank()) {
                    dailyVerseState.value = DailyVerseState(cloud.date, cloud.bookId, cloud.chapter, cloud.verse, cloud.text, cloud.ref, cloud.isRead, cloud.isFavorite)
                    return@launch
                }
            }
            val item = runCatching {
                withContext(Dispatchers.IO) {
                    val total = dao.getVerseCount().coerceAtLeast(1)
                    val daysSinceEpoch = System.currentTimeMillis() / 86_400_000L
                    val offset = (daysSinceEpoch % total).toInt()
                    dao.getVerseByOffset(offset)
                }
            }.getOrNull()
            if (item != null) {
                val ref = "${item.bookName} ${item.chapter}:${item.verse}"
                dailyVerseState.value = DailyVerseState(today, item.bookId, item.chapter, item.verse, item.text, ref, false, false)
                if (isLoggedInNow() && item.text.isNotBlank()) {
                    markUnsynced()
                    runCatching {
                        val r = syncManager?.uploadDailyVerse(today, item.bookId, item.chapter, item.verse, item.text, ref, false, false)
                        markOneUploadDone(r?.isSuccess == true)
                    }
                }
                return@launch
            }
            val fallback = runCatching { withContext(Dispatchers.IO) { dao.getRandomVerse() } }.getOrNull()
            if (fallback != null) {
                val ref = "${fallback.bookName} ${fallback.chapter}:${fallback.verse}"
                dailyVerseState.value = DailyVerseState(today, fallback.bookId, fallback.chapter, fallback.verse, fallback.text, ref, false, false)
            } else {
                logSilent("DAILY", "loadDailyVerse failed - both getVerseByOffset and getRandomVerse returned null")
            }
        }
    }

    fun markDailyVerseRead(isRead: Boolean = true) {
        val cur = dailyVerseState.value
        if (cur.date.isBlank()) return
        dailyVerseState.value = cur.copy(isRead = isRead)
        viewModelScope.launch {
            if (!isLoggedInNow()) return@launch
            markUnsynced()
            runCatching {
                val r = syncManager?.markDailyVerseRead(cur.date, isRead)
                markOneUploadDone(r?.isSuccess == true)
            }
        }
    }

    fun toggleDailyVerseFavorite() {
        val cur = dailyVerseState.value
        if (cur.date.isBlank()) return
        val next = !cur.isFavorite
        dailyVerseState.value = cur.copy(isFavorite = next)
        viewModelScope.launch {
            if (!isLoggedInNow()) return@launch
            markUnsynced()
            runCatching {
                val r = syncManager?.uploadDailyVerse(cur.date, cur.bookId, cur.chapter, cur.verse, cur.text, cur.ref, cur.isRead, next)
                markOneUploadDone(r?.isSuccess == true)
            }
        }
    }

    fun openDailyVerse() {
        val cur = dailyVerseState.value
        if (cur.date.isBlank()) return
        selectedTab.value = "Bible"
        openBook(cur.bookId, cur.chapter)
        selectVerse(cur.verse)
        markDailyVerseRead(true)
    }

    fun setReminder(enabled: Boolean, hour: Int, minute: Int) {
        reminderState.value = ReminderState(enabled, hour, minute)
        viewModelScope.launch {
            if (!isLoggedInNow()) return@launch
            markUnsynced()
            runCatching {
                val r = syncManager?.uploadReminder(enabled, hour, minute)
                markOneUploadDone(r?.isSuccess == true)
            }
        }
    }

    fun applyReminderFromCloud(enabled: Boolean, hour: Int, minute: Int) {
        reminderState.value = ReminderState(enabled, hour, minute)
    }

    init {
        viewModelScope.launch { restoreSavedReading() }
        viewModelScope.launch { loadDailyVerse() }
        launchSync()

        viewModelScope.launch {
            combine(bookChapter, selectedTab) { bc, tab -> bc to tab }
                .distinctUntilChanged()
                .collectLatest { (bc, tab) ->
                    val (bookId, chapter) = bc
                    if (tab == "Bible") {
                        loadSummary(bookId, chapter)
                        prefetchSummaryForNeighbours(bookId, chapter)
                        prefetchCommentary(bookId, chapter)
                    } else if (tab == "Open EW") {
                        loadCommentary(bookId, chapter)
                    }
                }
        }

        viewModelScope.launch {
            runCatching {
                val fromDb = withContext(Dispatchers.IO) { dao.getChapterCounts().associate { it.bookId to it.chapterCount } }
                if (fromDb.isNotEmpty()) {
                    val catalog = BookCatalog.all.associate { it.id to it.chapters }
                    chapterCounts.value = catalog.mapValues { (id, c) -> maxOf(c, fromDb[id] ?: 0) }
                }
            }.onFailure { e -> logSilent("BIBLE", "getChapterCounts failed: ${e.message}", e) }
        }

        viewModelScope.launch {
            combine(searchQuery.debounce(250L).distinctUntilChanged(), searchFilterFlowInternal) { q, f -> q to f }
                .distinctUntilChanged()
                .collectLatest { (query, filter) ->
                    if (query.isBlank()) { searchResultsFlowInternal.value = emptyList(); return@collectLatest }
                    val escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                    val raw = runCatching { withContext(Dispatchers.IO) { dao.searchVerses(escaped) } }.onFailure { e -> logSilent("SEARCH", "searchVerses failed q=$query: ${e.message}", e) }.getOrDefault(emptyList())
                    searchResultsFlowInternal.value = when (filter) {
                        "Old Testament", "OT" -> raw.filter { it.bookId <= 39 }
                        "New Testament", "NT" -> raw.filter { it.bookId >= 40 }
                        "Gospel" -> raw.filter { it.bookId in 40..43 }
                        "Prophecy" -> raw.filter { it.bookId in prophecyBooks }
                        else -> raw
                    }
                }
        }
    }

    private suspend fun syncFromCloud() {
        val sm = syncManager ?: return
        syncMutex.withLock {
            if (cloudSyncDone) return
            val syncStartedAt = System.currentTimeMillis()
            val startedBeforeRestore = !restoreDone
            val bookAtSyncStart = bookChapter.value
            cloudSyncDone = true
            try {
                val notesResult = sm.getNotes()
                val highlightsResult = sm.getHighlights()
                val progressResult = sm.getProgress()
                val planResult = sm.getReadingPlan()
                val reminderResult = sm.getReminder()
                val dailyVerseResult = sm.getDailyVerse(todayDateString())

                notesResult.getOrNull()?.forEach { cloud ->
                    val local = runCatching { withContext(Dispatchers.IO) { dao.getNoteAtVerse(cloud.bookId, cloud.chapter, cloud.verse) } }.getOrNull()
                    if (local == null || cloud.timestamp > local.timestamp) {
                        withContext(Dispatchers.IO) {
                            if (local != null) dao.updateNote(local.copy(text = cloud.noteText, timestamp = cloud.timestamp))
                            else dao.saveNote(NoteEntity(bookId = cloud.bookId, chapter = cloud.chapter, verse = cloud.verse, text = cloud.noteText, timestamp = cloud.timestamp))
                        }
                    }
                }
                highlightsResult.getOrNull()?.forEach { cloud ->
                    val colorInt = runCatching { android.graphics.Color.parseColor(cloud.color) }.getOrDefault(0)
                    if (colorInt != 0) {
                        withContext(Dispatchers.IO) { dao.saveHighlight(HighlightEntity(bookId = cloud.bookId, chapter = cloud.chapter, verse = cloud.verse, color = colorInt)) }
                    }
                }
                val cloudProgress = progressResult.getOrNull()
                if (cloudProgress != null) {
                    val local = runCatching { prefs.getLastReading() }.getOrNull()
                    val isLocalDefault = local == null || (local.bookId == 1 && local.chapter == 1)
                    val isFreshLaunch = startedBeforeRestore || syncStartedAt - restoreCompletedAt < 5_000
                    val userHasNotNavigated = bookChapter.value == bookAtSyncStart
                    if (isLocalDefault && isFreshLaunch && userHasNotNavigated) {
                        val bookId = BookCatalog.id(cloudProgress.book)
                        if (bookId in 1..66) {
                            val safeChapter = cloudProgress.chapter.coerceIn(1, BookCatalog.chapters(bookId))
                            summaryStateInternal.value = SummaryState(null, true)
                            bookChapter.value = bookId to safeChapter
                            selectedVerse.value = cloudProgress.verse
                            requestScroll(cloudProgress.scrollIndex, cloudProgress.scrollOffset)
                            prefs.saveReadingPosition(bookId = bookId, chapter = safeChapter, verse = cloudProgress.verse, scrollIndex = cloudProgress.scrollIndex, scrollOffset = cloudProgress.scrollOffset)
                        }
                    }
                }

                val cloudPlan = planResult.getOrNull()
                if (cloudPlan != null) {
                    val localPlanId = prefs.readingPlanId.first()
                    val localDay = prefs.readingPlanDay.first()
                    val localDone = dao.getPlanProgress(localPlanId).first().map { it.day }.toSet()
                    val isLocalDefault = localPlanId == "bible_1yr" && localDay == 1 && localDone.isEmpty()
                    if (isLocalDefault && (cloudPlan.currentDay != 1 || cloudPlan.doneDays.isNotEmpty() || cloudPlan.planId != "bible_1yr")) {
                        runCatching {
                            prefs.saveReadingPlan(cloudPlan.planId, cloudPlan.currentDay, emptySet())
                            cloudPlan.doneDays.forEach { day ->
                                dao.savePlanProgress(ReadingPlanProgressEntity(planId = cloudPlan.planId, day = day))
                            }
                        }
                    }
                }

                val cloudReminder = reminderResult.getOrNull()
                if (cloudReminder != null) {
                    val localRem = reminderState.value
                    val isLocalDefault = !localRem.enabled && localRem.hour == 7 && localRem.minute == 0
                    if (isLocalDefault && (cloudReminder.enabled || cloudReminder.hour != 7 || cloudReminder.minute != 0)) {
                        reminderState.value = ReminderState(cloudReminder.enabled, cloudReminder.hour, cloudReminder.minute)
                    }
                }

                val cloudDaily = dailyVerseResult.getOrNull()
                if (cloudDaily != null && cloudDaily.text.isNotBlank()) {
                    if (dailyVerseState.value.date != todayDateString() || dailyVerseState.value.text.isBlank()) {
                        dailyVerseState.value = DailyVerseState(cloudDaily.date, cloudDaily.bookId, cloudDaily.chapter, cloudDaily.verse, cloudDaily.text, cloudDaily.ref, cloudDaily.isRead, cloudDaily.isFavorite)
                    }
                }

                val allOk = notesResult.isSuccess && highlightsResult.isSuccess && progressResult.isSuccess && planResult.isSuccess && reminderResult.isSuccess
                if (allOk) markSynced()
                else { cloudSyncDone = false; markUnsynced() }
            } catch (e: Exception) {
                logSilent("SYNC", "syncFromCloud failed: ${e.message}", e)
                cloudSyncDone = false; markUnsynced()
            }
        }
    }

    private fun setBookChapter(bookId: Int, chapter: Int) {
        val safeId = bookId.coerceIn(1, 66)
        val safeChapter = chapter.coerceIn(1, BookCatalog.chapters(safeId))
        val next = safeId to safeChapter
        if (bookChapter.value != next) {
            summaryStateInternal.value = SummaryState(null, true)
            bookChapter.value = next
            scrollRestoreKey.value += 1
            requestScroll(0, 0)
        }
        selectedVerse.value = null
    }

    fun selectBook(bookId: Int) {
        setBookChapter(bookId, 1)
        saveReadingProgress(resetScroll = true)
    }
    fun selectBook(bookName: String) = selectBook(BookCatalog.id(bookName))
    fun selectChapter(chapter: Int) {
        setBookChapter(currentBookIdValue, chapter)
        saveReadingProgress(resetScroll = true)
    }
    fun previousChapter() {
        if (currentChapterValue > 1) { selectChapter(currentChapterValue - 1); return }
        val prev = currentBookIdValue - 1
        if (prev < 1) return
        setBookChapter(prev, BookCatalog.chapters(prev))
        saveReadingProgress(resetScroll = true)
    }
    fun nextChapter() {
        val max = BookCatalog.chapters(currentBookIdValue)
        if (currentChapterValue < max) { selectChapter(currentChapterValue + 1); return }
        val next = currentBookIdValue + 1
        if (next > 66) return
        setBookChapter(next, 1)
        saveReadingProgress(resetScroll = true)
    }
    fun selectVerse(verse: Int?) {
        selectedVerse.value = verse
    }
    fun clearSelection() { selectedVerse.value = null }
    fun openBook(bookId: Int, chapter: Int) {
        setBookChapter(bookId, chapter)
        saveReadingProgress(resetScroll = true)
    }
    fun openBook(bookName: String, chapter: Int) = openBook(BookCatalog.id(bookName), chapter)
    fun selectTab(tab: String) { selectedTab.value = tab }
    fun searchVerses(query: String) { searchQuery.value = query }
    fun setSearchQuery(query: String) { searchQuery.value = query }
    fun setSearchFilter(filter: String) { searchFilterFlowInternal.value = filter }
    fun setDarkMode(enabled: Boolean) { viewModelScope.launch { runCatching { prefs.setDarkMode(enabled) } } }
    fun setAppTheme(theme: String) { viewModelScope.launch { runCatching { prefs.setAppTheme(theme) } } }
    fun setFontSize(size: Float) { viewModelScope.launch { runCatching { prefs.setFontSize(size.coerceIn(12f, 20f)) } } }
    fun onUserSignedIn(name: String, email: String) {
        viewModelScope.launch {
            runCatching { prefs.saveUser(name, email) }
            cloudSyncDone = false
            launchSync()
        }
    }
    fun onUserSignedOut() {
        viewModelScope.launch {
            runCatching { prefs.clearUser() }
            synchronized(pendingLock) { pendingUploads = 0 }
            updateSync(lastSync = null, unsynced = false)
        }
    }

    fun saveReadingProgress(verse: BibleEntity? = null, scrollIndex: Int? = null, scrollOffset: Int? = null, resetScroll: Boolean = false) {
        viewModelScope.launch {
            val bookId = currentBookIdValue
            val chapter = currentChapterValue
            val verseNum = verse?.verse ?: (selectedVerse.value ?: 1)
            runCatching {
                prefs.saveReadingPosition(
                    bookId = bookId, chapter = chapter, verse = verseNum,
                    scrollIndex = if (resetScroll) 0 else scrollIndex,
                    scrollOffset = if (resetScroll) 0 else scrollOffset
                )
            }
            if (isLoggedInNow()) {
                markUnsynced()
                runCatching {
                    val result = syncManager?.uploadProgress(mode = "New King James Version", book = BookCatalog.name(bookId), chapter = chapter, verse = verseNum, scrollIndex = scrollIndex ?: 0, scrollOffset = scrollOffset ?: 0)
                    markOneUploadDone(result?.isSuccess == true)
                }
            }
        }
    }

    private suspend fun restoreSavedReading() {
        if (restoreDone) return
        try {
            val last = runCatching { prefs.getLastReading() }.getOrNull()
            if (last != null && last.bookId in 1..66) {
                summaryStateInternal.value = SummaryState(null, true)
                bookChapter.value = last.bookId to last.chapter.coerceIn(1, BookCatalog.chapters(last.bookId))
                requestScroll(last.scrollIndex, last.scrollOffset)
            }
        } catch (e: Exception) {
            logSilent("RESTORE", "restoreSavedReading failed, falling back to Genesis 1: ${e.message}", e)
            bookChapter.value = 1 to 1
        } finally {
            restoreDone = true
            restoreCompletedAt = System.currentTimeMillis()
            isReadingRestored.value = true
        }
    }

    fun loadSummary(bookId: Int = currentBookIdValue, chapter: Int = currentChapterValue) {
        val key = "$bookId-$chapter"
        synchronized(summaryCache) { summaryCache.get(key) }?.let { cached ->
            if (bookId == currentBookIdValue && chapter == currentChapterValue) {
                summaryStateInternal.value = SummaryState(cached, false)
            }
            return
        }
        summaryJob?.cancel()
        if (bookId == currentBookIdValue && chapter == currentChapterValue) summaryStateInternal.update { it.copy(loading = true) }
        summaryJob = viewModelScope.launch {
            try {
                val s = runCatching { withContext(Dispatchers.IO) { dao.getVerse(bookId, chapter, 1) } }.onFailure { e -> logSilent("SUMMARY", "getVerse summary failed book=$bookId chapter=$chapter: ${e.message}", e) }.getOrNull()
                    ?.takeIf { !it.summary.isNullOrBlank() }
                val isCurrentNow = bookId == currentBookIdValue && chapter == currentChapterValue
                if (s != null) {
                    synchronized(summaryCache) { summaryCache.put(key, s) }
                    if (isCurrentNow) summaryStateInternal.value = SummaryState(s, false)
                } else {
                    if (isCurrentNow) summaryStateInternal.value = SummaryState(null, false)
                    logSilent("SUMMARY", "Summary empty for book=$bookId chapter=$chapter - verse 1 has no summary in DB")
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                logSilent("SUMMARY", "loadSummary failed book=$bookId chapter=$chapter: ${e.message}", e)
                if (bookId == currentBookIdValue && chapter == currentChapterValue) summaryStateInternal.value = SummaryState(null, false)
            }
            finally {
                if (bookId == currentBookIdValue && chapter == currentChapterValue) summaryStateInternal.update { it.copy(loading = false) }
            }
        }
    }

    fun prefetchSummary(bookId: Int, chapter: Int) {
        if (bookId !in 1..66) return
        if (chapter !in 1..BookCatalog.chapters(bookId)) return
        val key = "$bookId-$chapter"
        synchronized(summaryCache) { if (summaryCache.get(key) != null) return }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val s = dao.getVerse(bookId, chapter, 1)?.takeIf { !it.summary.isNullOrBlank() } ?: return@launch
                synchronized(summaryCache) { summaryCache.put(key, s) }
            }
        }
    }

    private fun prefetchSummaryForNeighbours(bookId: Int, chapter: Int) {
        val max = BookCatalog.chapters(bookId)
        if (chapter < max) prefetchSummary(bookId, chapter + 1)
        else if (bookId < 66) prefetchSummary(bookId + 1, 1)
        if (chapter > 1) prefetchSummary(bookId, chapter - 1)
        else if (bookId > 1) prefetchSummary(bookId - 1, BookCatalog.chapters(bookId - 1))
    }

    fun loadLinkedVerse(bookName: String, chapter: Int, verse: Int, endVerse: Int = verse) {
        viewModelScope.launch {
            val bookId = runCatching { BookCatalog.id(bookName) }.getOrDefault(1)
            val end = maxOf(verse, endVerse)
            linkedState.value = LinkedState(
                ref = if (end > verse) "${BookCatalog.name(bookId)} $chapter:$verse-$end" else "${BookCatalog.name(bookId)} $chapter:$verse",
                // REMOVED: Loading... - blank while waiting
                text = ""
            )
            val range = runCatching { withContext(Dispatchers.IO) { dao.getVerseRange(bookId, chapter, verse, end) } }.onFailure { e -> logSilent("LINKED", "getVerseRange failed $bookName $chapter:$verse-$end: ${e.message}", e) }.getOrDefault(emptyList())
            if (range.isEmpty()) logSilent("LINKED", "Linked verse empty $bookName $chapter:$verse-$end - not found in DB")
            linkedState.update { it.copy(text = if (range.isEmpty()) "Verse not found." else range.joinToString("\n\n") { "${it.verse}. ${it.text}" }) }
        }
    }

    fun loadCommentary(bookId: Int = currentBookIdValue, chapter: Int = currentChapterValue) {
        val key = "$bookId-$chapter"
        synchronized(commentaryHtmlCache) { commentaryHtmlCache.get(key) }?.let { cached ->
            if (commentaryState.value.html != cached || commentaryState.value.chapter != chapter || commentaryState.value.bookId != bookId) {
                setCommentary(bookId, chapter, cached, false)
                lastCommentaryKey = key
            }
            viewModelScope.launch(Dispatchers.Default) { runCatching { prewarmOpenEWCache(BookCatalog.name(bookId), chapter, cached) } }
            preloadNextCommentary(bookId, chapter)
            return
        }
        if (key == lastCommentaryKey && commentaryState.value.html.isNotBlank() && commentaryState.value.chapter == chapter && commentaryState.value.bookId == bookId) {
            preloadNextCommentary(bookId, chapter)
            return
        }
        commentaryJob?.cancel()
        commentaryJob = viewModelScope.launch {
            try {
                val html = withContext(Dispatchers.IO) {
                    val compressed = runCatching { dao.getCommentaryCompressed(bookId, chapter) }.onFailure { e -> logSilent("COMMENTARY", "getCommentaryCompressed failed book=$bookId chapter=$chapter: ${e.message}", e) }.getOrNull()
                    if (compressed == null || compressed.isEmpty()) null
                    else CommentaryHelper.getHtmlCommentary(bookId, chapter, compressed)
                }
                // FIX: was faking "not available yet" as success + caching it. Now real error.
                if (html.isNullOrBlank()) {
                    logSilent("COMMENTARY", "Commentary empty/missing for ${BookCatalog.name(bookId)} $chapter - DB returned null/empty, no fake text cached")
                    synchronized(commentaryHtmlCache) { commentaryHtmlCache.remove(key) }
                    lastCommentaryKey = ""
                    if (bookId == currentBookIdValue && chapter == currentChapterValue) {
                        setCommentary(bookId, chapter, "", true)
                    }
                    return@launch
                }
                synchronized(commentaryHtmlCache) { commentaryHtmlCache.put(key, html) }
                if (bookId == currentBookIdValue && chapter == currentChapterValue) {
                    lastCommentaryKey = key
                    setCommentary(bookId, chapter, html, false)
                    withContext(Dispatchers.Default) { runCatching { prewarmOpenEWCache(BookCatalog.name(bookId), chapter, html) } }
                }
                preloadNextCommentary(bookId, chapter)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                logSilent("COMMENTARY", "loadCommentary failed book=$bookId chapter=$chapter: ${e.message}", e)
                if (bookId == currentBookIdValue && chapter == currentChapterValue) setCommentary(bookId, chapter, "", true)
            }
        }
    }

    fun prefetchCommentary(bookId: Int, chapter: Int) {
        if (bookId !in 1..66) return
        if (chapter !in 1..BookCatalog.chapters(bookId)) return
        val key = "$bookId-$chapter"
        val cachedHtml = synchronized(commentaryHtmlCache) { commentaryHtmlCache.get(key) }
        if (cachedHtml != null) {
            viewModelScope.launch(Dispatchers.Default) { runCatching { prewarmOpenEWCache(BookCatalog.name(bookId), chapter, cachedHtml) } }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val compressed = dao.getCommentaryCompressed(bookId, chapter) ?: return@launch
                val html = CommentaryHelper.getHtmlCommentary(bookId, chapter, compressed)
                if (html.isNotBlank()) {
                    synchronized(commentaryHtmlCache) { commentaryHtmlCache.put(key, html) }
                    withContext(Dispatchers.Default) { runCatching { prewarmOpenEWCache(BookCatalog.name(bookId), chapter, html) } }
                } else {
                    logSilent("COMMENTARY", "prefetchCommentary empty for book=$bookId chapter=$chapter")
                }
                CommentaryHelper.preload(bookId, chapter, compressed)
            }.onFailure { e -> logSilent("COMMENTARY", "prefetchCommentary failed book=$bookId chapter=$chapter: ${e.message}", e) }
        }
    }

    fun prefetchCommentary(bookName: String, chapter: Int) { prefetchCommentary(BookCatalog.id(bookName), chapter) }

    private fun preloadNextCommentary(bookId: Int, chapter: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            delay(500)
            if (bookId != currentBookIdValue || chapter != currentChapterValue) return@launch
            if (selectedTab.value != "Open EW") return@launch
            runCatching {
                val max = BookCatalog.chapters(bookId)
                val targets = mutableListOf<Pair<Int, Int>>()
                if (chapter < max) targets.add(bookId to chapter + 1)
                else if (bookId < 66) targets.add((bookId + 1) to 1)
                if (chapter > 1) targets.add(bookId to chapter - 1)
                for ((nb, nc) in targets) {
                    val key = "$nb-$nc"
                    val cached = synchronized(commentaryHtmlCache) { commentaryHtmlCache.get(key) }
                    if (cached != null) {
                        withContext(Dispatchers.Default) { runCatching { prewarmOpenEWCache(BookCatalog.name(nb), nc, cached) } }
                        continue
                    }
                    val compressed = dao.getCommentaryCompressed(nb, nc) ?: continue
                    val html = CommentaryHelper.getHtmlCommentary(nb, nc, compressed)
                    if (html.isNotBlank()) {
                        synchronized(commentaryHtmlCache) { commentaryHtmlCache.put(key, html) }
                        withContext(Dispatchers.Default) { runCatching { prewarmOpenEWCache(BookCatalog.name(nb), nc, html) } }
                    }
                    CommentaryHelper.preload(nb, nc, compressed)
                }
            }
        }
    }

    fun showNoteDialog() {
        val verseNum = selectedVerse.value ?: return
        viewModelScope.launch {
            val note = runCatching { withContext(Dispatchers.IO) { dao.getNoteAtVerse(currentBookIdValue, currentChapterValue, verseNum) } }.getOrNull()
            dialogState.update { it.copy(noteText = note?.text ?: "", showNote = true) }
        }
    }
    fun dismissNoteDialog() { dialogState.update { it.copy(showNote = false) } }
    fun openAiChat() { dialogState.update { it.copy(showChat = true) } }
    fun closeAiChat() { dialogState.update { it.copy(showChat = false) } }
    fun saveNote(noteText: String) {
        val verseNum = selectedVerse.value ?: return
        viewModelScope.launch {
            val bookId = currentBookIdValue
            val chapter = currentChapterValue
            val timestamp = System.currentTimeMillis()
            runCatching {
                withContext(Dispatchers.IO) {
                    val existing = dao.getNoteAtVerse(bookId, chapter, verseNum)
                    if (existing != null) dao.updateNote(existing.copy(text = noteText, timestamp = timestamp))
                    else dao.saveNote(NoteEntity(bookId = bookId, chapter = chapter, verse = verseNum, text = noteText, timestamp = timestamp))
                }
                dialogState.update { it.copy(noteText = noteText) }
            }.onFailure { e -> logSilent("NOTES", "saveNote failed book=$bookId chapter=$chapter verse=$verseNum: ${e.message}", e) }
            if (!isLoggedInNow()) return@launch
            markUnsynced()
            runCatching { val result = syncManager?.uploadNote(bookId, chapter, verseNum, noteText); markOneUploadDone(result?.isSuccess == true) }
        }
    }
    fun saveHighlight(color: Color) {
        val verseNum = selectedVerse.value ?: return
        viewModelScope.launch {
            val bookId = currentBookIdValue
            val chapter = currentChapterValue
            val colorInt = color.toArgb()
            runCatching { withContext(Dispatchers.IO) { dao.saveHighlight(HighlightEntity(bookId = bookId, chapter = chapter, verse = verseNum, color = colorInt)) } }.onFailure { e -> logSilent("HIGHLIGHT", "saveHighlight failed: ${e.message}", e) }
            if (!isLoggedInNow()) return@launch
            markUnsynced()
            val hex = "#%08X".format(colorInt)
            runCatching { val result = syncManager?.uploadHighlight(bookId, chapter, verseNum, hex); markOneUploadDone(result?.isSuccess == true) }
        }
    }
    fun removeHighlight() {
        val verseNum = selectedVerse.value ?: return
        viewModelScope.launch {
            val bookId = currentBookIdValue
            val chapter = currentChapterValue
            runCatching { withContext(Dispatchers.IO) { dao.deleteHighlight(bookId, chapter, verseNum) } }.onFailure { e -> logSilent("HIGHLIGHT", "removeHighlight failed: ${e.message}", e) }
            if (!isLoggedInNow()) return@launch
            markUnsynced()
            runCatching { val result = syncManager?.deleteHighlight(bookId, chapter, verseNum); markOneUploadDone(result?.isSuccess == true) }
        }
    }
}