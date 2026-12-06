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

enum class HomeTab { BIBLE, OPEN_EW, SEARCH, SETTINGS }

data class HomeState(
    val selectedTab: HomeTab = HomeTab.BIBLE,
    val isOnline: Boolean = false,
    val currentBookId: Int = 1,
    val currentBook: String = "Genesis",
    val currentChapter: Int = 1,
    val currentVerse: Int = 1
) {
    val currentRef: String get() = "$currentBook $currentChapter"
    val currentVerseRef: String get() = "$currentBook $currentChapter:$currentVerse"
}

class HomeViewModel(
    private val dao: BibleDao,
    private val aiRepository: AiRepository,
    private val syncManager: SyncManager?,
    private val preferences: AppPreferences? = null
) : ViewModel() {

    // Wait for saved reading preferences before starting Bible loading. This
    // avoids briefly loading Genesis 1 on every launch for returning users.
    val bibleViewModel = BibleViewModel(
        dao = dao,
        preferences = preferences,
        loadInitialChapter = false
    )
    val openEWViewModel = OpenEWViewModel(dao)

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    init {
        _state.value = _state.value.copy(selectedTab = HomeTab.BIBLE)
        viewModelScope.launch {
            val lastReading = preferences
                ?.let { runCatching { it.getLastReading() }.getOrNull() }
            val bookId = lastReading?.bookId ?: 1
            val chapter = lastReading?.chapter ?: 1

            _state.value = _state.value.copy(
                currentBookId = bookId,
                currentBook = BookCatalog.name(bookId),
                currentChapter = chapter,
                currentVerse = lastReading?.verse ?: 1
            )
            bibleViewModel.loadChapter(bookId, chapter)
            openEWViewModel.loadChapter(bookId, chapter)
        }
    }

    suspend fun searchVerses(query: String): List<BibleEntity> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        runCatching { dao.searchVerses(q) }.getOrDefault(emptyList())
    }

    fun selectTab(tab: HomeTab) {
        if (_state.value.selectedTab == tab) return
        _state.value = _state.value.copy(selectedTab = tab)
    }

    fun setOnline(online: Boolean) {
        if (_state.value.isOnline == online) return
        _state.value = _state.value.copy(isOnline = online)
    }

    fun updateCurrentPosition(bookId: Int, chapter: Int, verse: Int = 1) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        val cur = _state.value
        if (cur.currentBookId == bookId && cur.currentChapter == chapter && cur.currentVerse == verse) return
        _state.value = cur.copy(
            currentBookId = bookId,
            currentBook = BookCatalog.name(bookId),
            currentChapter = chapter,
            currentVerse = verse.coerceAtLeast(1)
        )
    }

    fun openChapter(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        bibleViewModel.loadChapter(bookId, chapter)
        openEWViewModel.loadChapter(bookId, chapter)
        _state.value = _state.value.copy(
            selectedTab = HomeTab.BIBLE,
            currentBookId = bookId,
            currentBook = BookCatalog.name(bookId),
            currentChapter = chapter,
            currentVerse = 1
        )
    }

    fun openVerse(verse: BibleEntity) {
        if (!BookCatalog.isValid(verse.bookId, verse.chapter)) return
        bibleViewModel.loadChapter(verse.bookId, verse.chapter, targetVerse = verse.verse)
        openEWViewModel.loadChapter(verse.bookId, verse.chapter)
        _state.value = _state.value.copy(
            selectedTab = HomeTab.BIBLE,
            currentBookId = verse.bookId,
            currentBook = BookCatalog.name(verse.bookId),
            currentChapter = verse.chapter,
            currentVerse = verse.verse
        )
    }

    fun openVerseRef(ref: String) {
        val parsed = openEWViewModel.parseVerseRef(ref) ?: return
        if (!BookCatalog.isValid(parsed.bookId, parsed.chapter)) return
        bibleViewModel.loadChapter(parsed.bookId, parsed.chapter, targetVerse = parsed.verseFrom)
        openEWViewModel.loadChapter(parsed.bookId, parsed.chapter)
        _state.value = _state.value.copy(
            selectedTab = HomeTab.BIBLE,
            currentBookId = parsed.bookId,
            currentBook = BookCatalog.name(parsed.bookId),
            currentChapter = parsed.chapter,
            currentVerse = parsed.verseFrom
        )
    }
}
