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

    init {
        _state.value = _state.value.copy(
            selectedTab = HomeTab.BIBLE
        )

        viewModelScope.launch {
            val lastReading = withContext(Dispatchers.IO) {
                preferences?.let {
                    runCatching {
                        it.getLastReading()
                    }.getOrNull()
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

            bibleViewModel.loadChapter(
                bookId = bookId,
                chapter = chapter,
                targetVerse = verse
            )
        }
    }

    suspend fun searchVerses(query: String): List<BibleEntity> {
        return withContext(Dispatchers.IO) {
            val cleanedQuery = query.trim()

            if (cleanedQuery.length < 2) {
                emptyList()
            } else {
                runCatching {
                    dao.searchVerses(cleanedQuery)
                }.getOrDefault(emptyList())
            }
        }
    }

    fun selectTab(tab: HomeTab) {
        if (_state.value.selectedTab == tab) return

        _state.value = _state.value.copy(
            selectedTab = tab
        )
    }

    fun setOnline(online: Boolean) {
        if (_state.value.isOnline == online) return

        _state.value = _state.value.copy(
            isOnline = online
        )
    }

    fun updateCurrentPosition(
        bookId: Int,
        chapter: Int,
        verse: Int = 1
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        val currentState = _state.value

        if (
            currentState.currentBookId == bookId &&
            currentState.currentChapter == chapter &&
            currentState.currentVerse == verse
        ) {
            return
        }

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

    fun openChapter(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        bibleViewModel.loadChapter(
            bookId = bookId,
            chapter = chapter
        )

        _state.value = _state.value.copy(
            selectedTab = HomeTab.BIBLE,
            currentBookId = bookId,
            currentBook = BookCatalog.name(bookId),
            currentChapter = chapter,
            currentVerse = 1
        )

        if (openEwLoadedBookId == bookId && openEwLoadedChapter == chapter) {
            return
        }

        openEwLoadedBookId = bookId
        openEwLoadedChapter = chapter

        viewModelScope.launch {
            openEWViewModel.loadChapter(
                bookId = bookId,
                chapter = chapter
            )
        }
    }

    fun openVerse(verse: BibleEntity) {
        if (!BookCatalog.isValid(verse.bookId, verse.chapter)) return

        bibleViewModel.loadChapter(
            bookId = verse.bookId,
            chapter = verse.chapter,
            targetVerse = verse.verse
        )

        _state.value = _state.value.copy(
            selectedTab = HomeTab.BIBLE,
            currentBookId = verse.bookId,
            currentBook = BookCatalog.name(verse.bookId),
            currentChapter = verse.chapter,
            currentVerse = verse.verse
        )

        if (
            openEwLoadedBookId == verse.bookId &&
            openEwLoadedChapter == verse.chapter
        ) {
            return
        }

        openEwLoadedBookId = verse.bookId
        openEwLoadedChapter = verse.chapter

        viewModelScope.launch {
            openEWViewModel.loadChapter(
                bookId = verse.bookId,
                chapter = verse.chapter
            )
        }
    }

    fun openVerseRef(ref: String) {
        val parsed = openEWViewModel.parseVerseRef(ref) ?: return

        if (!BookCatalog.isValid(parsed.bookId, parsed.chapter)) return

        bibleViewModel.loadChapter(
            bookId = parsed.bookId,
            chapter = parsed.chapter,
            targetVerse = parsed.verseFrom
        )

        _state.value = _state.value.copy(
            selectedTab = HomeTab.BIBLE,
            currentBookId = parsed.bookId,
            currentBook = BookCatalog.name(parsed.bookId),
            currentChapter = parsed.chapter,
            currentVerse = parsed.verseFrom
        )

        if (
            openEwLoadedBookId == parsed.bookId &&
            openEwLoadedChapter == parsed.chapter
        ) {
            return
        }

        openEwLoadedBookId = parsed.bookId
        openEwLoadedChapter = parsed.chapter

        viewModelScope.launch {
            openEWViewModel.loadChapter(
                bookId = parsed.bookId,
                chapter = parsed.chapter
            )
        }
    }

    private fun loadOpenEwForCurrentPosition() {
        val currentState = _state.value
        val bookId = currentState.currentBookId
        val chapter = currentState.currentChapter

        if (
            openEwLoadedBookId == bookId &&
            openEwLoadedChapter == chapter
        ) {
            return
        }

        openEwLoadedBookId = bookId
        openEwLoadedChapter = chapter

        viewModelScope.launch {
            openEWViewModel.loadChapter(
                bookId = bookId,
                chapter = chapter
            )
        }
    }
}
