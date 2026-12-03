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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

enum class HomeTab { BIBLE, OPEN_EW, SEARCH, SETTINGS }

data class HomeState(
    val selectedTab: HomeTab = HomeTab.BIBLE,
    val allVerses: List<BibleEntity> = emptyList(),
    val isOnline: Boolean = false,
    // ✅ NEW: Current passage for AI + Settings -> Reading Plan etc.
    val currentBookId: Int = 1,
    val currentBook: String = "Genesis",
    val currentChapter: Int = 1,
    val currentVerse: Int = 1
) {
    // ✅ NEW: "Genesis 1" / "John 3" — what HomeScreen passes to AiChatScreen
    val currentRef: String get() = "$currentBook $currentChapter"
    val currentVerseRef: String get() = "$currentBook $currentChapter:$currentVerse"
}

class HomeViewModel(
    private val dao: BibleDao,
    private val aiRepository: AiRepository,
    private val syncManager: SyncManager?
) : ViewModel() {

    val bibleViewModel: BibleViewModel = BibleViewModel(dao = dao)

    // ✅ FIXED: OpenEWViewModel only takes dao
    val openEWViewModel: OpenEWViewModel = OpenEWViewModel(
        dao = dao
    )

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state

    init {
        viewModelScope.launch {
            val verses = try {
                dao.getAllVersesSync()
            } catch (e: Exception) {
                emptyList()
            }
            _state.value = _state.value.copy(allVerses = verses)
        }
    }

    fun selectTab(tab: HomeTab) {
        _state.value = _state.value.copy(selectedTab = tab)
    }

    fun setOnline(online: Boolean) {
        _state.value = _state.value.copy(isOnline = online)
    }

    // ✅ NEW: Call this when user swipes / changes chapter inside BibleTab itself,
    // so HomeState.currentRef stays in sync and AI knows the new passage.
    // If BibleTab already calls bibleViewModel.loadChapter(), call this right after.
    fun updateCurrentPosition(bookId: Int, chapter: Int, verse: Int = 1) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        _state.value = _state.value.copy(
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

    // ✅ NEW: For Commentary gold verse -> "John 3:16" String
    // Parses via OpenEWViewModel, jumps Bible to that verse, switches tab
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