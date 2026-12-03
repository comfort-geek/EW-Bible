package com.ewbible.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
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
    // REMOVED: allVerses - was 31k verses copied on every selectTab()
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
    private val syncManager: SyncManager?
) : ViewModel() {

    val bibleViewModel: BibleViewModel = BibleViewModel(dao = dao)
    val openEWViewModel: OpenEWViewModel = OpenEWViewModel(dao = dao)

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    // FIX: Search data in its own flow - NOT in HomeState
    // Only SearchTab collects this, Bible/OpenEW/Settings never see it
    private val _allVerses = MutableStateFlow<List<BibleEntity>>(emptyList())
    val allVerses: StateFlow<List<BibleEntity>> = _allVerses.asStateFlow()
    private var versesLoaded = false

    // NEW: Search results - separate from allVerses so we don't wipe the cache
    private val _searchResults = MutableStateFlow<List<BibleEntity>>(emptyList())
    val searchResults: StateFlow<List<BibleEntity>> = _searchResults.asStateFlow()

    // Call this ONLY when user opens Search tab
    fun ensureVersesLoaded() {
        if (versesLoaded) return
        versesLoaded = true
        viewModelScope.launch(Dispatchers.IO) {
            val verses = try { dao.getAllVersesSync() } catch (e: Exception) { emptyList() }
            withContext(Dispatchers.Main) { _allVerses.value = verses }
        }
    }

    // NEW: This was missing - this is what HomeScreen.kt calls
    fun searchVerses(query: String) {
        val q = query.trim()
        if (q.isEmpty()) {
            _searchResults.value = emptyList()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Make sure we have verses to search
            if (!versesLoaded) {
                val verses = try { dao.getAllVersesSync() } catch (e: Exception) { emptyList() }
                versesLoaded = true
                withContext(Dispatchers.Main) { _allVerses.value = verses }
            }
            val all = _allVerses.value
            val lower = q.lowercase()
            val filtered = all.filter {
                it.text.lowercase().contains(lower) ||
                BookCatalog.name(it.bookId).lowercase().contains(lower) ||
                ("${BookCatalog.name(it.bookId)} ${it.chapter}:${it.verse}").lowercase().contains(lower)
            }.take(200) // limit so UI doesn't freeze
            withContext(Dispatchers.Main) { _searchResults.value = filtered }
        }
    }

    fun selectTab(tab: HomeTab) {
        if (_state.value.selectedTab == tab) return
        _state.value = _state.value.copy(selectedTab = tab)
        // Lazy-load search data only when needed
        if (tab == HomeTab.SEARCH) ensureVersesLoaded()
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
            currentVerse = parsed.verseFrom ?: 1
        )
    }
}