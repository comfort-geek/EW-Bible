package com.ewbible.app.ui.viewmodel

import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.database.*
import com.ewbible.app.data.preferences.AppPreferences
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

data class HomeUiState(
    val books: List<BookEntity> = emptyList(),
    val verses: List<VerseEntity> = emptyList(),
    val highlights: Map<Int, Color> = emptyMap(),
    val notes: List<NoteEntity> = emptyList(),
    val summary: SummaryEntity? = null,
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
    val dailyVerse: String = "",
    val currentBookId: Int = 1,
    val currentBook: String = "Genesis",
    val selectedBook: String = "Genesis",
    val selectedChapter: Int = 1,
    val selectedVerse: Int? = null,
    val selectedTab: String = "Bible",
    val darkMode: Boolean? = null,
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
    val pendingScrollNonce: Int = 0
)

private data class CommentaryState(val html: String = "", val bookId: Int = 1, val chapter: Int = 1, val error: Boolean = false)
private data class SummaryState(val summary: SummaryEntity? = null, val loading: Boolean = false)
private data class PrefsState(val darkMode: Boolean? = null, val fontSize: Float = 18f, val userName: String = "Guest", val userEmail: String = "")
private data class SearchState(val results: List<VerseSearchResult> = emptyList(), val filter: String = "All")
private data class LinkedState(val text: String = "", val ref: String = "")
private data class DialogState(val showNote: Boolean = false, val showChat: Boolean = false, val noteText: String = "")
private data class SyncState(val lastSync: Long? = null, val isOnline: Boolean = true, val hasUnsynced: Boolean = false)

// FIX: Split the 19-way combine. The 19-way combine() doesn't resolve in
// this coroutines version — compiler falls back to combine(vararg) which
// takes a single Array<Any?> lambda, so every lambda param becomes
// "Cannot infer type" and the whole block cascades. Two 10-way combines
// resolve cleanly.
private data class UiPart1(
    val verses: List<VerseEntity>,
    val highlights: Map<Int, Color>,
    val notes: List<NoteEntity>,
    val bc: Pair<Int, Int>,
    val verse: Int?,
    val tab: String,
    val summary: SummaryState,
    val counts: Map<Int, Int>,
    val search: SearchState,
    val daily: String,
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
    private val summaryStateInternal = MutableStateFlow(SummaryState())
    private val isReadingRestored = MutableStateFlow(false)
    private val chapterCounts = MutableStateFlow(BookCatalog.all.associate { it.id to it.chapters })
    private val dailyVerse = MutableStateFlow("")
    private val scrollRestoreKey = MutableStateFlow(0)
    private val linkedState = MutableStateFlow(LinkedState())
    private val syncState = MutableStateFlow(SyncState())
    private val pendingScroll = MutableStateFlow<Pair<Int, Int>?>(null)
    private val pendingScrollNonce = MutableStateFlow(0)

    private var commentaryJob: Job? = null
    private var summaryJob: Job? = null
    private var restoreDone = false
    private var cloudSyncDone = false
    private var lastCommentaryKey = ""
    private var restoreCompletedAt = 0L

    // One sync at a time. Mutex serialises, Job dedupes launches.
    private val syncMutex = Mutex()
    private var syncJob: Job? = null
    // FIX: launchSync() used to return early if a sync was active, so a
    // sign-in / reconnect during the init sync was silently dropped.
    // Now it sets a flag, and the running job loops once more after finishing.
    private var syncPending = false
    private val syncPendingLock = Any()

    private var pendingUploads = 0
    private val pendingLock = Any()

    private val summaryCache = LruCache<String, SummaryEntity>(30)
    private val versesCache = LruCache<String, List<VerseEntity>>(30)
    private val commentaryHtmlCache = LruCache<String, String>(40)

    private val prophecyBooks = setOf(23, 24, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 66)

    private val allBooks: List<BookEntity> = BookCatalog.all.map { BookCatalog.toEntity(it) }

    private val versesFlow: Flow<List<VerseEntity>> = bookChapter
        .distinctUntilChanged()
        .flatMapLatest { (bookId, chapter) ->
            val key = "$bookId-$chapter"
            val cached = synchronized(versesCache) { versesCache.get(key) }
            dao.getVerses(bookId, chapter)
                .distinctUntilChanged()
                .map { list ->
                    if (list.isNotEmpty()) synchronized(versesCache) { versesCache.put(key, list) }
                    if (list.isEmpty() && cached != null) cached else list
                }
                .onStart { if (cached != null) emit(cached) }
                .catch { emit(cached ?: emptyList()) }
                .flowOn(Dispatchers.IO)
        }
        .distinctUntilChanged()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    private val highlightsFlow: Flow<Map<Int, Color>> = bookChapter
        .distinctUntilChanged()
        .flatMapLatest { (bookId, chapter) ->
            dao.getHighlights(bookId, chapter)
                .map { list -> list.associate { it.verse to Color(it.color) } }
                .catch { emit(emptyMap()) }
                .flowOn(Dispatchers.IO)
        }
        .distinctUntilChanged()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    private val notesFlow: Flow<List<NoteEntity>> = dao.getAllNotes()
        .catch { emit(emptyList()) }
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    private val prefsFlow: Flow<PrefsState> = combine(prefs.isDarkMode, prefs.fontSize, prefs.userName, prefs.userEmail) { dark, font, name, email ->
        PrefsState(dark, font.coerceIn(12f, 20f), name, email)
    }.distinctUntilChanged()

    private val searchFlow: Flow<SearchState> = combine(searchResultsFlowInternal, searchFilterFlowInternal) { r, f -> SearchState(r, f) }.distinctUntilChanged()

    private val uiPart1Flow: Flow<UiPart1> = combine(
        versesFlow, highlightsFlow, notesFlow, bookChapter, selectedVerse, selectedTab,
        summaryStateInternal, chapterCounts, searchFlow, dailyVerse
    ) { verses, highlights, notes, bc, verse, tab, summary, counts, search, daily ->
        UiPart1(verses, highlights, notes, bc, verse, tab, summary, counts, search, daily)
    }

    val uiState: StateFlow<HomeUiState> = combine(
        uiPart1Flow, scrollRestoreKey, linkedState, dialogState, isReadingRestored,
        prefsFlow, commentaryState, syncState, pendingScroll, pendingScrollNonce
    ) { part1, scrollKey, linked, dialog, restored, prefsS, comm, sync, pendScroll, pendNonce ->
        val (bookId, chapter) = part1.bc
        HomeUiState(
            books = allBooks,
            verses = part1.verses, highlights = part1.highlights, notes = part1.notes,
            summary = part1.summary.summary, summaryLoading = part1.summary.loading,
            summaryText = part1.summary.summary?.summary ?: "", summaryWhatHappened = part1.summary.summary?.whatHappened ?: "",
            summaryApplication = part1.summary.summary?.application ?: "",
            commentaryHtml = comm.html, commentaryBookId = comm.bookId, commentaryChapter = comm.chapter, commentaryError = comm.error,
            linkedVerseText = linked.text, linkedVerseRef = linked.ref, chapterCounts = part1.counts,
            searchResults = part1.search.results, searchFilter = part1.search.filter, dailyVerse = part1.daily,
            currentBookId = bookId, currentBook = BookCatalog.name(bookId), selectedBook = BookCatalog.name(bookId),
            selectedChapter = chapter, selectedVerse = part1.verse, selectedTab = part1.tab,
            darkMode = prefsS.darkMode, fontSize = prefsS.fontSize,
            isLoggedIn = prefsS.userName != "Guest" && prefsS.userEmail.isNotBlank(),
            userName = prefsS.userName, userEmail = prefsS.userEmail, scrollRestoreKey = scrollKey,
            showNoteDialog = dialog.showNote, showAiChat = dialog.showChat, currentNoteText = dialog.noteText,
            isReadingRestored = restored, lastSyncMillis = sync.lastSync, isOnline = sync.isOnline, hasUnsyncedChanges = sync.hasUnsynced,
            pendingScroll = pendScroll, pendingScrollNonce = pendNonce
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())

    val books: Flow<List<BookEntity>> = flowOf(allBooks)
    val currentBookId: StateFlow<Int> = bookChapter.map { it.first }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1)
    val verses: Flow<List<VerseEntity>> = versesFlow
    val highlights: Flow<Map<Int, Color>> = highlightsFlow
    val notes: Flow<List<NoteEntity>> = notesFlow
    val summaryLoading: StateFlow<Boolean> = summaryStateInternal.map { it.loading }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val searchResultsFlow: StateFlow<List<VerseSearchResult>> = searchResultsFlowInternal.asStateFlow()
    val searchFilterFlow: StateFlow<String> = searchFilterFlowInternal.asStateFlow()

    private val currentBookIdValue: Int get() = bookChapter.value.first
    private val currentChapterValue: Int get() = bookChapter.value.second

    // Single entry point for ALL scroll targets. HomeScreen only scrolls
    // when pendingScrollNonce changes, so local restore, cloud progress, and
    // navigation must ALL go through here. Nothing sets pendingScroll directly.
    private fun requestScroll(index: Int, offset: Int) {
        pendingScroll.value = index to offset
        pendingScrollNonce.value += 1
    }

    fun consumePendingScroll() { pendingScroll.value = null }

    fun saveScrollPosition(index: Int, offset: Int) {
        viewModelScope.launch { runCatching { prefs.saveScrollPosition(index, offset) } }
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
                // Loop only if a second sync was requested while this one ran.
                // syncFromCloud() itself is still Mutex-guarded, so two callers
                // can never run concurrently — the second just waits its turn.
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

    init {
        viewModelScope.launch { restoreSavedReading() }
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
            }
        }

        viewModelScope.launch {
            combine(searchQuery.debounce(250L).distinctUntilChanged(), searchFilterFlowInternal) { q, f -> q to f }
                .distinctUntilChanged()
                .collectLatest { (query, filter) ->
                    if (query.isBlank()) { searchResultsFlowInternal.value = emptyList(); return@collectLatest }
                    val escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                    val raw = runCatching { withContext(Dispatchers.IO) { dao.searchVerses(escaped) } }.getOrDefault(emptyList())
                    searchResultsFlowInternal.value = when (filter) {
                        "Old Testament", "OT" -> raw.filter { it.bookId <= 39 }
                        "New Testament", "NT" -> raw.filter { it.bookId >= 40 }
                        "Gospel" -> raw.filter { it.bookId in 40..43 }
                        "Prophecy" -> raw.filter { it.bookId in prophecyBooks }
                        else -> raw
                    }
                }
        }
        loadDailyVerse()
    }

    private suspend fun syncFromCloud() {
        val sm = syncManager ?: return
        syncMutex.withLock {
            if (cloudSyncDone) return
            // Measure freshness at SYNC START, not after network returns.
            // Old: checked after getNotes/getProgress returned, so a 6s network
            // made isFreshLaunch false and dropped cloud progress on a real
            // fresh launch. Now: if sync started before restore finished,
            // or within 5s of restore, it's a fresh launch.
            val syncStartedAt = System.currentTimeMillis()
            val startedBeforeRestore = !restoreDone
            val bookAtSyncStart = bookChapter.value
            cloudSyncDone = true
            try {
                val notesResult = sm.getNotes()
                val highlightsResult = sm.getHighlights()
                val progressResult = sm.getProgress()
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
                            bookChapter.value = bookId to safeChapter
                            selectedVerse.value = cloudProgress.verse
                            requestScroll(cloudProgress.scrollIndex, cloudProgress.scrollOffset)
                            prefs.saveReadingPosition(bookId = bookId, chapter = safeChapter, verse = cloudProgress.verse, scrollIndex = cloudProgress.scrollIndex, scrollOffset = cloudProgress.scrollOffset)
                        }
                    }
                }
                if (notesResult.isSuccess && highlightsResult.isSuccess && progressResult.isSuccess) markSynced()
                else { cloudSyncDone = false; markUnsynced() }
            } catch (e: Exception) { cloudSyncDone = false; markUnsynced() }
        }
    }

    private fun setBookChapter(bookId: Int, chapter: Int) {
        val safeId = bookId.coerceIn(1, 66)
        val safeChapter = chapter.coerceIn(1, BookCatalog.chapters(safeId))
        val next = safeId to safeChapter
        if (bookChapter.value != next) {
            bookChapter.value = next
            scrollRestoreKey.value += 1
            // Navigation scrolls to top via pendingScroll. HomeScreen
            // deleted its scrollToItem(0) race, so this is the ONLY path.
            // Must be inside the changed-check, or same-chapter taps
            // would yank the user back to top for no reason.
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
        // No note load here. Old: selectVerse() and showNoteDialog()
        // both wrote dialogState.noteText async, last-writer-wins race.
        // showNoteDialog() is now the sole owner of noteText.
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

    fun saveReadingProgress(verse: VerseEntity? = null, scrollIndex: Int? = null, scrollOffset: Int? = null, resetScroll: Boolean = false) {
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
                bookChapter.value = last.bookId to last.chapter.coerceIn(1, BookCatalog.chapters(last.bookId))
                // Local restore MUST publish pendingScroll. HomeScreen
                // no longer reads prefs itself, so without this the user
                // always lands at top on every launch. Must be BEFORE
                // isReadingRestored = true, or the HomeScreen effect can
                // fire with pendingScroll == null and consume nothing.
                requestScroll(last.scrollIndex, last.scrollOffset)
            }
        } catch (e: Exception) {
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
                val s = runCatching { withContext(Dispatchers.IO) { dao.getSummary(bookId, chapter) } }.getOrNull()
                val isCurrentNow = bookId == currentBookIdValue && chapter == currentChapterValue
                if (s != null) {
                    synchronized(summaryCache) { summaryCache.put(key, s) }
                    if (isCurrentNow) summaryStateInternal.value = SummaryState(s, false)
                } else if (isCurrentNow) summaryStateInternal.value = SummaryState(null, false)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { }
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
                val s = dao.getSummary(bookId, chapter) ?: return@launch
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
                text = "Loading..."
            )
            val range = runCatching { withContext(Dispatchers.IO) { dao.getVerseRange(bookId, chapter, verse, end) } }.getOrDefault(emptyList())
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
                    val compressed = runCatching { dao.getCommentaryCompressed(bookId, chapter) }.getOrNull()
                    if (compressed == null || compressed.isEmpty()) null
                    else CommentaryHelper.getHtmlCommentary(bookId, chapter, compressed)
                }
                val finalHtml = if (html.isNullOrBlank()) "<html><body><p><i>Commentary for ${BookCatalog.name(bookId)} $chapter is not available yet.</i></p></body></html>" else html
                synchronized(commentaryHtmlCache) { commentaryHtmlCache.put(key, finalHtml) }
                if (bookId == currentBookIdValue && chapter == currentChapterValue) {
                    lastCommentaryKey = key
                    setCommentary(bookId, chapter, finalHtml, false)
                    withContext(Dispatchers.Default) { runCatching { prewarmOpenEWCache(BookCatalog.name(bookId), chapter, finalHtml) } }
                }
                preloadNextCommentary(bookId, chapter)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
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
                }
                CommentaryHelper.preload(bookId, chapter, compressed)
            }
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

    fun loadDailyVerse() {
        viewModelScope.launch {
            val verse = runCatching { withContext(Dispatchers.IO) { dao.getRandomVerse() } }.getOrNull()
            dailyVerse.value = verse?.let { "${it.text}\n— ${BookCatalog.name(it.bookId)} ${it.chapter}:${it.verse}" }
                ?: "Thy word is a lamp unto my feet, and a light unto my path.\n— Psalm 119:105"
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
            }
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
            runCatching { withContext(Dispatchers.IO) { dao.saveHighlight(HighlightEntity(bookId = bookId, chapter = chapter, verse = verseNum, color = colorInt)) } }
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
            runCatching { withContext(Dispatchers.IO) { dao.deleteHighlight(bookId, chapter, verseNum) } }
            if (!isLoggedInNow()) return@launch
            markUnsynced()
            runCatching { val result = syncManager?.deleteHighlight(bookId, chapter, verseNum); markOneUploadDone(result?.isSuccess == true) }
        }
    }
}