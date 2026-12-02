package com.ewbible.app.ui.components

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.openew.OpenEWViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

enum class HomeTab { BIBLE, OPEN_EW, SEARCH, SETTINGS }

data class HomeState(
    val selectedTab: HomeTab = HomeTab.BIBLE,
    val allVerses: List<BibleEntity> = emptyList()
)

class HomeViewModel(
    private val bibleViewModel: BibleViewModel,
    private val openEWViewModel: OpenEWViewModel,
    private val loadAllVerses: suspend () -> List<BibleEntity>
) : ViewModel() {

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state

    init {
        viewModelScope.launch {
            val verses = loadAllVerses()
            _state.value = _state.value.copy(allVerses = verses)
        }
    }

    fun selectTab(tab: HomeTab) {
        _state.value = _state.value.copy(selectedTab = tab)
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
}
