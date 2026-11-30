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
    val hasUnsyncedChanges: Boolean = false
)

@OptIn(FlowPreview::class)
class HomeViewModel(
    private val dao: BibleDao,
    private val prefs: AppPreferences,
    private val syncManager: SyncManager? = null
) : ViewModel() {

    private val selectedBookId = MutableStateFlow(1)
    private val selectedChapter = MutableStateFlow(1)
    private val selectedVerse = MutableStateFlow<Int?>(null)
    private val selectedTab = MutableStateFlow("Bible")
    private val searchQuery = MutableStateFlow("")
    private val searchFilter = MutableStateFlow("All")
    private val showNoteDialogState = MutableStateFlow(false)
    private val showAiChatState = MutableStateFlow(false)
    private val currentNoteText = MutableStateFlow("")
    private val commentary = MutableStateFlow("")
    private val commentaryBookIdFlow = MutableStateFlow(1)
    private val commentaryChapterFlow = MutableStateFlow(1)
    private val commentaryError = MutableStateFlow(false)
    private val summaryState = MutableStateFlow<SummaryEntity?>(null)
    private val summaryLoadingFlow = MutableStateFlow(false)
    private val isReadingRestored = MutableStateFlow(false)
    private val chapterCounts = MutableStateFlow(BookCatalog.all.associate { it.id to it.chapters })
    private val searchResults = MutableStateFlow<List<VerseSearchResult>>(emptyList())
    private val dailyVerse = MutableStateFlow("")
    private val scrollRestoreKey = MutableStateFlow(0)
    private val linkedVerseText = MutableStateFlow("")
    private val linkedVerseRef = MutableStateFlow("")
    private val syncState = MutableStateFlow<Triple<Long?, Boolean, Boolean>>(Triple(null, true, false))
    // lastSync, isOnline, hasUnsynced

    private var commentaryJob: Job? = null
    private var summaryJob: Job? = null
    private var restoreDone = false
    private var cloudSyncDone = false
    private var lastCommentaryKey = ""

    private var pendingUploads = 0
    private val pendingLock = Any()

    private val summaryCache = LruCache<String, SummaryEntity>(30)
    private val versesCache = LruCache<String, List<VerseEntity>>(30)
    private val commentaryHtmlCache = LruCache<String, String>(40)

    private val prophecyBooks = setOf(23,24,26,27,28,29,30,31,32,33,34,35,36,37,38,39,66)

    private val bookChapterKey = combine(selectedBookId, selectedChapter) { b, c -> b to c }
        .distinctUntilChanged()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    private val versesFlow: Flow<List<VerseEntity>> = bookChapterKey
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

    private val highlightsFlow: Flow<Map<Int, Color>> = bookChapterKey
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

    // FIX: ONE combine = ONE uiState emission per change, not 20.
    // Old code: 20 collectors each _uiState.update -> 20 recomposes per chapter change.
    val uiState: StateFlow<HomeUiState> = combine(
        versesFlow, highlightsFlow, notesFlow, selectedBookId, selectedChapter,
        selectedVerse, selectedTab, summaryState, summaryLoadingFlow,
        chapterCounts, searchResults, searchFilter, dailyVerse, scrollRestoreKey,
        linkedVerseText, linkedVerseRef, showNoteDialogState, showAiChatState,
        currentNoteText, isReadingRestored, prefs.isDarkMode, prefs.fontSize,
        prefs.userName, prefs.userEmail, commentary, commentaryBookIdFlow,
        commentaryChapterFlow, commentaryError, syncState
    ) { args ->
        @Suppress("UNCHECKED_CAST")
        val verses = args[0] as List<VerseEntity>
        val highlights = args[1] as Map<Int, Color>
        val notes = args[2] as List<NoteEntity>
        val bookId = args[3] as Int
        val chapter = args[4] as Int
        val verse = args[5] as Int?
        val tab = args[6] as String
        val summary = args[7] as SummaryEntity?
        val summaryLoading = args[8] as Boolean
        val counts = args[9] as Map<Int, Int>
        val results = args[10] as List<VerseSearchResult>
        val filter = args[11] as String
        val daily = args[12] as String
        val scrollKey = args[13] as Int
        val linkedText = args[14] as String
        val linkedRef = args[15] as String
        val showNote = args[16] as Boolean
        val showChat = args[17] as Boolean
        val noteText = args[18] as String
        val restored = args[19] as Boolean
        val dark = args[20] as Boolean?
        val font = (args[21] as Float).coerceIn(12f, 20f)
        val user = args[22] as String
        val email = args[23] as String
        val commHtml = args[24] as String
        val commBook = args[25] as Int
        val commChapter = args[26] as Int
        val commError = args[27] as Boolean
        val (lastSync, online, unsynced) = args[28] as Triple<Long?, Boolean, Boolean>
        HomeUiState(
            books = BookCatalog.all.map { BookCatalog.toEntity(it) },
            verses = verses, highlights = highlights, notes = notes,
            summary = summary, summaryLoading = summaryLoading,
            summaryText = summary?.summary ?: "", summaryWhatHappened = summary?.whatHappened ?: "",
            summaryApplication = summary?.application ?: "",
            commentaryHtml = commHtml, commentaryBookId = commBook, commentaryChapter = commChapter, commentaryError = commError,
            linkedVerseText = linkedText, linkedVerseRef = linkedRef, chapterCounts = counts,
            searchResults = results, searchFilter = filter, dailyVerse = daily,
            currentBookId = bookId, currentBook = BookCatalog.name(bookId), selectedBook = BookCatalog.name(bookId),
            selectedChapter = chapter, selectedVerse = verse, selectedTab = tab,
            darkMode = dark, fontSize = font, isLoggedIn = user != "Guest" && email.isNotBlank(),
            userName = user, userEmail = email, scrollRestoreKey = scrollKey,
            showNoteDialog = showNote, showAiChat = showChat, currentNoteText = noteText,
            isReadingRestored = restored, lastSyncMillis = lastSync, isOnline = online, hasUnsyncedChanges = unsynced
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())

    // Back-compat for code that used these flows
    val books: Flow<List<BookEntity>> = flowOf(BookCatalog.all.map { BookCatalog.toEntity(it) })
    val currentBookId: StateFlow<Int> = selectedBookId.asStateFlow()
    val verses: Flow<List<VerseEntity>> = versesFlow
    val highlights: Flow<Map<Int, Color>> = highlightsFlow
    val notes: Flow<List<NoteEntity>> = notesFlow
    val summaryLoading: StateFlow<Boolean> = summaryLoadingFlow.asStateFlow()

    private fun updateSync(lastSync: Long? = syncState.value.first, online: Boolean = syncState.value.second, unsynced: Boolean = syncState.value.third) {
        syncState.value = Triple(lastSync, online, unsynced)
    }
    private fun markSynced() {
        synchronized(pendingLock) { if (pendingUploads > 0) return }
        updateSync(lastSync = System.currentTimeMillis(), unsynced = false)
    }
    private fun markUnsynced() {
        synchronized(pendingLock) { pendingUploads++ }
        if (!syncState.value.third) updateSync(unsynced = true)
    }
    private fun markOneUploadDone(success: Boolean) {
        synchronized(pendingLock) {
            if (pendingUploads > 0) pendingUploads--
            if (pendingUploads > 0) return
        }
        if (success) updateSync(lastSync = System.currentTimeMillis(), unsynced = false)
        else if (!syncState.value.third) updateSync(unsynced = true)
    }

    fun setOnline(isOnline: Boolean) {
        val wasOnline = syncState.value.second
        if (wasOnline != isOnline) updateSync(online = isOnline)
        if (isOnline && !wasOnline) {
            cloudSyncDone = false
            viewModelScope.launch { syncFromCloud() }
        }
    }

    private fun setCommentary(bookId: Int, chapter: Int, html: String, error: Boolean = false) {
        // FIX: Set all 4 in one go, no separate uiState updates.
        // Old code set 3 flows + uiState = 4 emissions.
        if (commentary.value == html && commentaryBookIdFlow.value == bookId && commentaryChapterFlow.value == chapter && commentaryError.value == error) return
        commentary.value = html
        commentaryBookIdFlow.value = bookId
        commentaryChapterFlow.value = chapter
        commentaryError.value = error
    }

    init {
        viewModelScope.launch { restoreSavedReading() }

        viewModelScope.launch {
            combine(bookChapterKey, selectedTab) { bc, tab -> bc to tab }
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
            combine(searchQuery.debounce(250L).distinctUntilChanged(), searchFilter) { q, f -> q to f }
                .distinctUntilChanged()
                .collectLatest { (query, filter) ->
                    if (query.isBlank()) { searchResults.value = emptyList(); return@collectLatest }
                    val escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                    val raw = runCatching { withContext(Dispatchers.IO) { dao.searchVerses(escaped) } }.getOrDefault(emptyList())
                    searchResults.value = when (filter) {
                        "Old Testament", "OT" -> raw.filter { it.bookId <= 39 }
                        "New Testament", "NT" -> raw.filter { it.bookId >= 40 }
                        "Gospel" -> raw.filter { it.bookId in 40..43 }
                        "Prophecy" -> raw.filter { it.bookId in prophecyBooks }
                        else -> raw
                    }
                }
        }
        loadDailyVerse()
        viewModelScope.launch { syncFromCloud() }
    }

    private suspend fun syncFromCloud() {
        val sm = syncManager ?: return
        if (cloudSyncDone) return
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
                val localBook = runCatching { prefs.getLastBookId() }.getOrDefault(1)
                val localChapter = runCatching { prefs.getLastChapter() }.getOrDefault(1)
                val isLocalDefault = localBook == 1 && localChapter == 1
                // FIX: Don't overwrite restored reading. Only apply cloud if local is default AND restore already ran.
                if (isLocalDefault && restoreDone) {
                    val bookId = BookCatalog.id(cloudProgress.book)
                    if (bookId in 1..66) {
                        selectedBookId.value = bookId
                        selectedChapter.value = cloudProgress.chapter.coerceIn(1, BookCatalog.chapters(bookId))
                        selectedVerse.value = cloudProgress.verse
                        scrollRestoreKey.value += 1
                        prefs.saveReadingPosition(bookId = bookId, chapter = cloudProgress.chapter, verse = cloudProgress.verse, scrollIndex = cloudProgress.scrollIndex, scrollOffset = cloudProgress.scrollOffset)
                    }
                }
            }
            if (notesResult.isSuccess && highlightsResult.isSuccess && progressResult.isSuccess) markSynced()
            else { cloudSyncDone = false; markUnsynced() }
        } catch (e: Exception) { cloudSyncDone = false; markUnsynced() }
    }

    fun selectBook(bookId: Int) {
        selectedBookId.value = bookId.coerceIn(1, 66)
        selectedChapter.value = 1
        selectedVerse.value = null
        scrollRestoreKey.value += 1
        saveReadingProgress(resetScroll = true)
    }
    fun selectBook(bookName: String) = selectBook(BookCatalog.id(bookName))
    fun selectChapter(chapter: Int) {
        val max = BookCatalog.chapters(selectedBookId.value)
        selectedChapter.value = chapter.coerceIn(1, max)
        selectedVerse.value = null
        scrollRestoreKey.value += 1
        saveReadingProgress(resetScroll = true)
    }
    fun previousChapter() {
        if (selectedChapter.value > 1) { selectChapter(selectedChapter.value - 1); return }
        val prev = selectedBookId.value - 1
        if (prev < 1) return
        selectedBookId.value = prev
        selectedChapter.value = BookCatalog.chapters(prev)
        selectedVerse.value = null
        scrollRestoreKey.value += 1
        saveReadingProgress(resetScroll = true)
    }
    fun nextChapter() {
        val max = BookCatalog.chapters(selectedBookId.value)
        if (selectedChapter.value < max) { selectChapter(selectedChapter.value + 1); return }
        val next = selectedBookId.value + 1
        if (next > 66) return
        selectedBookId.value = next
        selectedChapter.value = 1
        selectedVerse.value = null
        scrollRestoreKey.value += 1
        saveReadingProgress(resetScroll = true)
    }
    fun selectVerse(verse: Int?) {
        selectedVerse.value = verse
        if (verse != null) {
            viewModelScope.launch {
                val note = runCatching { withContext(Dispatchers.IO) { dao.getNoteAtVerse(selectedBookId.value, selectedChapter.value, verse) } }.getOrNull()
                currentNoteText.value = note?.text ?: ""
            }
        }
    }
    fun clearSelection() { selectedVerse.value = null }
    fun openBook(bookId: Int, chapter: Int) {
        val safeId = bookId.coerceIn(1, 66)
        selectedBookId.value = safeId
        selectedChapter.value = chapter.coerceIn(1, BookCatalog.chapters(safeId))
        selectedVerse.value = null
        scrollRestoreKey.value += 1
        saveReadingProgress(resetScroll = true)
    }
    fun openBook(bookName: String, chapter: Int) = openBook(BookCatalog.id(bookName), chapter)
    fun selectTab(tab: String) { selectedTab.value = tab }
    fun searchVerses(query: String) { searchQuery.value = query }
    fun setSearchQuery(query: String) { searchQuery.value = query }
    fun setSearchFilter(filter: String) { searchFilter.value = filter }
    fun setDarkMode(enabled: Boolean) { viewModelScope.launch { runCatching { prefs.setDarkMode(enabled) } } }
    fun setFontSize(size: Float) { viewModelScope.launch { runCatching { prefs.setFontSize(size.coerceIn(12f, 20f)) } } }
    fun onUserSignedIn(name: String, email: String) {
        viewModelScope.launch {
            runCatching { prefs.saveUser(name, email) }
            cloudSyncDone = false
            syncFromCloud()
        }
    }
    fun onUserSignedOut() {
        viewModelScope.launch {
            runCatching { prefs.clearUser() }
            synchronized(pendingLock) { pendingUploads = 0 }
            updateSync(lastSync = null, unsynced = false)
        }
    }

    // FIX: Don't wipe scroll on every chapter change.
    // Old: saveReadingProgress() always wrote scrollIndex=0, offset=0,
    // racing HomeScreen's snapshotFlow save. New: only reset when explicitly asked.
    fun saveReadingProgress(verse: VerseEntity? = null, scrollIndex: Int? = null, scrollOffset: Int? = null, resetScroll: Boolean = false) {
        viewModelScope.launch {
            val bookId = selectedBookId.value
            val chapter = selectedChapter.value
            val verseNum = verse?.verse ?: (selectedVerse.value ?: 1)
            runCatching {
                prefs.saveReadingPosition(
                    bookId = bookId, chapter = chapter, verse = verseNum,
                    scrollIndex = if (resetScroll) 0 else scrollIndex,
                    scrollOffset = if (resetScroll) 0 else scrollOffset
                )
            }
            if (uiState.value.isLoggedIn) {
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
            val lastBookId = runCatching { prefs.getLastBookId() }.getOrDefault(1)
            val lastChapter = runCatching { prefs.getLastChapter() }.getOrDefault(1)
            if (lastBookId in 1..66) {
                selectedBookId.value = lastBookId
                selectedChapter.value = lastChapter.coerceIn(1, BookCatalog.chapters(lastBookId))
            }
        } catch (e: Exception) {
            selectedBookId.value = 1; selectedChapter.value = 1
        } finally {
            restoreDone = true; isReadingRestored.value = true
        }
    }

    fun loadSummary(bookId: Int = selectedBookId.value, chapter: Int = selectedChapter.value) {
        val key = "$bookId-$chapter"
        synchronized(summaryCache) { summaryCache.get(key) }?.let { cached ->
            if (bookId == selectedBookId.value && chapter == selectedChapter.value) {
                summaryState.value = cached
                summaryLoadingFlow.value = false
            }
            return
        }
        summaryJob?.cancel()
        if (bookId == selectedBookId.value && chapter == selectedChapter.value) summaryLoadingFlow.value = true
        summaryJob = viewModelScope.launch {
            try {
                val s = runCatching { withContext(Dispatchers.IO) { dao.getSummary(bookId, chapter) } }.getOrNull()
                val isCurrentNow = bookId == selectedBookId.value && chapter == selectedChapter.value
                if (s != null) {
                    synchronized(summaryCache) { summaryCache.put(key, s) }
                    if (isCurrentNow) summaryState.value = s
                } else if (isCurrentNow) summaryState.value = null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { }
            finally {
                if (bookId == selectedBookId.value && chapter == selectedChapter.value) summaryLoadingFlow.value = false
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
            linkedVerseRef.value = if (end > verse) "${BookCatalog.name(bookId)} $chapter:$verse-$end" else "${BookCatalog.name(bookId)} $chapter:$verse"
            linkedVerseText.value = "Loading..."
            val range = runCatching { withContext(Dispatchers.IO) { dao.getVerseRange(bookId, chapter, verse, end) } }.getOrDefault(emptyList())
            linkedVerseText.value = if (range.isEmpty()) "Verse not found." else range.joinToString("\n\n") { "${it.verse}. ${it.text}" }
        }
    }

    fun loadCommentary(bookId: Int = selectedBookId.value, chapter: Int = selectedChapter.value) {
        val key = "$bookId-$chapter"
        synchronized(commentaryHtmlCache) { commentaryHtmlCache.get(key) }?.let { cached ->
            if (commentary.value != cached || commentaryChapterFlow.value != chapter || commentaryBookIdFlow.value != bookId) {
                setCommentary(bookId, chapter, cached, false)
                lastCommentaryKey = key
            }
            viewModelScope.launch(Dispatchers.Default) { runCatching { prewarmOpenEWCache(BookCatalog.name(bookId), chapter, cached) } }
            preloadNextCommentary(bookId, chapter)
            return
        }
        if (key == lastCommentaryKey && commentary.value.isNotBlank() && commentaryChapterFlow.value == chapter && commentaryBookIdFlow.value == bookId) {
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
                if (bookId == selectedBookId.value && chapter == selectedChapter.value) {
                    lastCommentaryKey = key
                    setCommentary(bookId, chapter, finalHtml, false)
                    withContext(Dispatchers.Default) { runCatching { prewarmOpenEWCache(BookCatalog.name(bookId), chapter, finalHtml) } }
                }
                preloadNextCommentary(bookId, chapter)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                if (bookId == selectedBookId.value && chapter == selectedChapter.value) setCommentary(bookId, chapter, "<html><body><p>Commentary error: ${e.message}</p></body></html>", true)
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
            if (bookId != selectedBookId.value || chapter != selectedChapter.value) return@launch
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
    fun showNoteDialog() { if (selectedVerse.value == null) return; showNoteDialogState.value = true }
    fun dismissNoteDialog() { showNoteDialogState.value = false }
    fun openAiChat() { showAiChatState.value = true }
    fun closeAiChat() { showAiChatState.value = false }
    fun saveNote(noteText: String) {
        val verseNum = selectedVerse.value ?: return
        viewModelScope.launch {
            val bookId = selectedBookId.value
            val chapter = selectedChapter.value
            val timestamp = System.currentTimeMillis()
            runCatching {
                withContext(Dispatchers.IO) {
                    val existing = dao.getNoteAtVerse(bookId, chapter, verseNum)
                    if (existing != null) dao.updateNote(existing.copy(text = noteText, timestamp = timestamp))
                    else dao.saveNote(NoteEntity(bookId = bookId, chapter = chapter, verse = verseNum, text = noteText, timestamp = timestamp))
                }
                currentNoteText.value = noteText
            }
            if (!uiState.value.isLoggedIn) return@launch
            markUnsynced()
            runCatching { val result = syncManager?.uploadNote(bookId, chapter, verseNum, noteText); markOneUploadDone(result?.isSuccess == true) }
        }
    }
    fun saveHighlight(color: Color) {
        val verseNum = selectedVerse.value ?: return
        viewModelScope.launch {
            val bookId = selectedBookId.value
            val chapter = selectedChapter.value
            val colorInt = color.toArgb()
            runCatching { withContext(Dispatchers.IO) { dao.saveHighlight(HighlightEntity(bookId = bookId, chapter = chapter, verse = verseNum, color = colorInt)) } }
            if (!uiState.value.isLoggedIn) return@launch
            markUnsynced()
            val hex = "#%08X".format(colorInt)
            runCatching { val result = syncManager?.uploadHighlight(bookId, chapter, verseNum, hex); markOneUploadDone(result?.isSuccess == true) }
        }
    }
    fun removeHighlight() {
        val verseNum = selectedVerse.value ?: return
        viewModelScope.launch {
            val bookId = selectedBookId.value
            val chapter = selectedChapter.value
            runCatching { withContext(Dispatchers.IO) { dao.deleteHighlight(bookId, chapter, verseNum) } }
            if (!uiState.value.isLoggedIn) return@launch
            markUnsynced()
            runCatching { val result = syncManager?.deleteHighlight(bookId, chapter, verseNum); markOneUploadDone(result?.isSuccess == true) }
        }
    }
}