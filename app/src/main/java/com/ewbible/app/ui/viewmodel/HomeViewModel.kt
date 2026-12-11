package com.ewbible.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.sync.SyncManager
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.openew.OpenEWViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class HomeTab {
    BIBLE,
    OPEN_EW,
    SEARCH,
    SETTINGS
}

data class HomeState(
    val selectedTab: HomeTab = HomeTab.BIBLE,
    val isOnline: Boolean = false,
    val currentBookId: Int = 1,
    val currentBook: String = "Genesis",
    val currentChapter: Int = 1,
    val currentVerse: Int = 1
) {
    val currentRef: String
        get() = "$currentBook $currentChapter"

    val currentVerseRef: String
        get() = "$currentBook $currentChapter:$currentVerse"
}

class HomeViewModel(
    private val dao: BibleDao,
    private val aiRepository: AiRepository,
    private val syncManager: SyncManager?,
    private val preferences: AppPreferences? = null
) : ViewModel() {

    val bibleViewModel = BibleViewModel(
        dao = dao,
        preferences = preferences,
        loadInitialChapter = false
    )

    val openEWViewModel = OpenEWViewModel(dao, preferences)

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    private var openEwLoadedBookId: Int = -1
    private var openEwLoadedChapter: Int = -1
    private var initialLoadDone = false
    private var pendingDeepLink: Pair<Int, Int>? = null
    private var lastPushedToBible: Pair<Int, Int>? = null
    private var lastSeenFromBible: Pair<Int, Int>? = null

    init {
        viewModelScope.launch {
            bibleViewModel.state
                .map { it.bookId to it.chapter }
                .distinctUntilChanged()
                .collect { (bookId, chapter) ->
                    if (lastPushedToBible == (bookId to chapter) && lastSeenFromBible == (bookId to chapter)) return@collect
                    lastSeenFromBible = bookId to chapter
                    val targetVerse = bibleViewModel.state.value.targetVerse
                    _state.update { cur ->
                        if (cur.currentBookId == bookId && cur.currentChapter == chapter) cur
                        else cur.copy(
                            currentBookId = bookId,
                            currentBook = BookCatalog.name(bookId),
                            currentChapter = chapter,
                            currentVerse = targetVerse ?: cur.currentVerse
                        )
                    }
                }
        }
        viewModelScope.launch {
            val lastReading = withContext(Dispatchers.IO) {
                preferences?.let {
                    runCatching { it.getLastReading() }.getOrNull()
                }
            }
            val deepLink = pendingDeepLink
            val bookId = deepLink?.first ?: lastReading?.bookId ?: 1
            val chapter = deepLink?.second ?: lastReading?.chapter ?: 1
            val verse = if (deepLink != null) 1 else lastReading?.verse ?: 1
            pendingDeepLink = null
            _state.update {
                it.copy(
                    currentBookId = bookId,
                    currentBook = BookCatalog.name(bookId),
                    currentChapter = chapter,
                    currentVerse = verse
                )
            }
            initialLoadDone = true
            pushToBible(bookId, chapter, verse)
        }
    }

    private fun pushToBible(bookId: Int, chapter: Int, targetVerse: Int?) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        lastPushedToBible = bookId to chapter
        lastSeenFromBible = bookId to chapter
        bibleViewModel.loadChapter(bookId = bookId, chapter = chapter, targetVerse = targetVerse)
    }

    fun handleDeepLink(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        val cur = _state.value
        if (initialLoadDone && cur.currentBookId == bookId && cur.currentChapter == chapter) return
        if (!initialLoadDone) {
            pendingDeepLink = bookId to chapter
            return
        }
        openChapter(bookId, chapter)
    }

    suspend fun searchVerses(query: String): List<BibleEntity> {
        return withContext(Dispatchers.IO) {
            val cleanedQuery = query.trim()
            if (cleanedQuery.length < 2) {
                emptyList()
            } else {
                runCatching { dao.searchVerses(cleanedQuery) }.getOrDefault(emptyList())
            }
        }
    }

    fun selectTab(tab: HomeTab) {
        var shouldLoadOpenEw = false
        _state.update { cur ->
            if (cur.selectedTab == tab) cur else cur.copy(selectedTab = tab).also { shouldLoadOpenEw = tab == HomeTab.OPEN_EW }
        }
        if (shouldLoadOpenEw) {
            loadOpenEwForCurrentPosition()
        }
    }

    fun setOnline(online: Boolean) {
        _state.update { cur -> if (cur.isOnline == online) cur else cur.copy(isOnline = online) }
    }

    fun updateCurrentPosition(bookId: Int, chapter: Int, verse: Int = 1) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        var wasOpenEw = false
        _state.update { cur ->
            if (cur.currentBookId == bookId && cur.currentChapter == chapter && cur.currentVerse == verse) cur
            else cur.copy(
                currentBookId = bookId,
                currentBook = BookCatalog.name(bookId),
                currentChapter = chapter,
                currentVerse = verse.coerceAtLeast(1)
            ).also { wasOpenEw = cur.selectedTab == HomeTab.OPEN_EW }
        }
        if (wasOpenEw) {
            loadOpenEwForCurrentPosition()
        }
    }

    private fun openBibleAndOpenEw(bookId: Int, chapter: Int, targetVerse: Int?) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        pushToBible(bookId, chapter, targetVerse)
        _state.update {
            it.copy(
                selectedTab = HomeTab.BIBLE,
                currentBookId = bookId,
                currentBook = BookCatalog.name(bookId),
                currentChapter = chapter,
                currentVerse = targetVerse ?: 1
            )
        }
        loadOpenEwFor(bookId, chapter)
    }

    fun openChapter(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        openBibleAndOpenEw(bookId, chapter, null)
    }

    fun openVerse(verse: BibleEntity) {
        if (!BookCatalog.isValid(verse.bookId, verse.chapter)) return
        openBibleAndOpenEw(verse.bookId, verse.chapter, verse.verse)
    }

    fun openVerseRef(ref: String) {
        val parsed = openEWViewModel.parseVerseRef(ref) ?: return
        if (!BookCatalog.isValid(parsed.bookId, parsed.chapter)) return
        openBibleAndOpenEw(parsed.bookId, parsed.chapter, parsed.verseFrom)
    }

    private fun loadOpenEwForCurrentPosition() {
        val s = _state.value
        loadOpenEwFor(s.currentBookId, s.currentChapter)
    }

    private fun loadOpenEwFor(bookId: Int, chapter: Int) {
        if (openEwLoadedBookId == bookId && openEwLoadedChapter == chapter) return
        openEwLoadedBookId = bookId
        openEwLoadedChapter = chapter
        viewModelScope.launch {
            openEWViewModel.loadChapter(bookId = bookId, chapter = chapter)
        }
    }
}

