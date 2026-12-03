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
    val isOnline: Boolean = false
)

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

    fun openChapter(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        bibleViewModel.loadChapter(bookId, chapter)
        openEWViewModel.loadChapter(bookId, chapter)
        _state.value = _state.value.copy(selectedTab = HomeTab.BIBLE)
    }

    fun openVerse(verse: BibleEntity) {
        if (!BookCatalog.isValid(verse.bookId, verse.chapter)) return
        bibleViewModel.loadChapter(verse.bookId, verse.chapter, targetVerse = verse.verse)
        openEWViewModel.loadChapter(verse.bookId, verse.chapter)
        _state.value = _state.value.copy(selectedTab = HomeTab.BIBLE)
    }

    // ✅ NEW: For Commentary gold verse -> "John 3:16" String
    // Parses via OpenEWViewModel, jumps Bible to that verse, switches tab
    fun openVerseRef(ref: String) {
        val parsed = openEWViewModel.parseVerseRef(ref) ?: return
        if (!BookCatalog.isValid(parsed.bookId, parsed.chapter)) return
        bibleViewModel.loadChapter(parsed.bookId, parsed.chapter, targetVerse = parsed.verseFrom)
        openEWViewModel.loadChapter(parsed.bookId, parsed.chapter)
        _state.value = _state.value.copy(selectedTab = HomeTab.BIBLE)
    }
}