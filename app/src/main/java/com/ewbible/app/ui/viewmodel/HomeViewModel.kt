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

    // Pass preferences through so Open EW can restore and persist its own reading position.
    val openEWViewModel = OpenEWViewModel(dao, preferences)

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    private var openEwLoadedBookId: Int = -1
    private var openEwLoadedChapter: Int = -1
    private var initialLoadDone = false
    private var isSyncingFromBible = false

    init {
        _state.value = _state.value.copy(selectedTab = HomeTab.BIBLE)

        // FIX 2 - SYNC: Bible is source of truth for position.
        // When user swipes next/prev in BibleTab, BibleViewModel changes,
        // HomeState now follows it automatically. Before, HomeState stayed on Genesis 1.
        // isSyncingFromBible prevents loop: Home -> Bible -> Home -> Bible...
        viewModelScope.launch {
            bibleViewModel.state.collect { bible ->
                if (isSyncingFromBible) return@collect
                val cur = _state.value
                if (cur.currentBookId != bible.bookId || cur.currentChapter != bible.chapter) {
                    _state.value = cur.copy(
                        currentBookId = bible.bookId,
                        currentBook = bible.bookName,
                        currentChapter = bible.chapter,
                        // Keep verse if same chapter, reset to targetVerse if Bible jumped
                        currentVerse = bible.targetVerse ?: cur.currentVerse
                    )
                }
            }
        }

        // FIX 1 - SINGLE LOAD: only place that loads initial chapter.
        // MainActivity must NOT call loadChapter again on startup.
        // Deep link is handled via handleDeepLink() below, not via a second loadChapter.
        viewModelScope.launch {
            val lastReading = withContext(Dispatchers.IO) {
                preferences?.let {
                    runCatching { it.getLastReading() }.getOrNull()
                }
            }
            val bookId = lastReading?.bookId ?: 1
            val chapter = lastReading?.chapter ?: 1
            val verse = lastReading?.verse ?: 1

            _state.value = _state.value.copy(
                currentBookId = bookId,
                currentBook = BookCatalog.name(bookId),
                currentChapter = chapter,
                currentVerse = verse
            )
            initialLoadDone = true
            isSyncingFromBible = true
            try {
                bibleViewModel.loadChapter(bookId = bookId, chapter = chapter, targetVerse = verse)
            } finally {
                isSyncingFromBible = false
            }
        }
    }

    // FIX 1b - DEEP LINK: MainActivity calls this, NOT loadChapter directly.
    // If we're already on that chapter, do nothing = no shake.
    fun handleDeepLink(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        val cur = _state.value
        if (initialLoadDone && cur.currentBookId == bookId && cur.currentChapter == chapter) return
        // If init hasn't finished yet, wait - init will be overridden by this call below
        // by loading deep link instead of saved position is handled in MainActivity
        // by calling this AFTER init. For simplicity, just load it.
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
        if (_state.value.selectedTab == tab) return
        _state.value = _state.value.copy(selectedTab = tab)

        // FIX 4 - switching to OPEN_EW now actually loads current chapter.
        // Before, Open EW stayed stale until you scrolled.
        if (tab == HomeTab.OPEN_EW) {
            loadOpenEwForCurrentPosition()
        }
    }

    fun setOnline(online: Boolean) {
        if (_state.value.isOnline == online) return
        _state.value = _state.value.copy(isOnline = online)
    }

    fun updateCurrentPosition(bookId: Int, chapter: Int, verse: Int = 1) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        val currentState = _state.value
        if (
            currentState.currentBookId == bookId &&
            currentState.currentChapter == chapter &&
            currentState.currentVerse == verse
        ) return

        _state.value = currentState.copy(
            currentBookId = bookId,
            currentBook = BookCatalog.name(bookId),
            currentChapter = chapter,
            currentVerse = verse.coerceAtLeast(1)
        )
        if (currentState.selectedTab == HomeTab.OPEN_EW) {
            loadOpenEwForCurrentPosition()
        }
    }

    // FIX 3 - ONE helper for all open* calls. No more copy-paste drift.
    private fun openBibleAndOpenEw(bookId: Int, chapter: Int, targetVerse: Int?) {
        isSyncingFromBible = true
        try {
            bibleViewModel.loadChapter(bookId = bookId, chapter = chapter, targetVerse = targetVerse)
        } finally {
            isSyncingFromBible = false
        }
        _state.value = _state.value.copy(
            selectedTab = HomeTab.BIBLE,
            currentBookId = bookId,
            currentBook = BookCatalog.name(bookId),
            currentChapter = chapter,
            currentVerse = targetVerse ?: 1
        )
        // Preload Open EW in background so switching tab is instant, no shake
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