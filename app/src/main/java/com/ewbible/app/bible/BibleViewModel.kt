package com.ewbible.app.bible

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// Matches your real DB: books table via BookCatalog.kt
// bible table: book_id, chapter, verse, text, summary, what_happened, application
// summary / what_happened / application only filled on verse 1

data class BibleVerse(
    val verse: Int,
    val text: String
)

data class BibleChapterState(
    val bookId: Int = 1, // Genesis
    val bookName: String = "Genesis",
    val chapter: Int = 1,
    val summary: String = "",
    val whatHappened: String = "",
    val application: String = "",
    val verses: List<BibleVerse> = emptyList()
)

class BibleViewModel(
    private val dao: BibleDao
) : ViewModel() {

    private val _state = MutableStateFlow(BibleChapterState())
    val state: StateFlow<BibleChapterState> = _state

    init {
        loadChapter(1, 1)
    }

    fun loadChapter(bookId: Int, chapter: Int) {
        viewModelScope.launch {
            val rows = dao.getChapter(bookId, chapter)
            if (rows.isEmpty()) return@launch

            val first = rows.first()
            val bookName = BookCatalog.getBookName(bookId) // from BookCatalog.kt, no changes

            _state.value = BibleChapterState(
                bookId = bookId,
                bookName = bookName,
                chapter = chapter,
                summary = first.summary ?: "",
                whatHappened = first.whatHappened ?: "",
                application = first.application ?: "",
                verses = rows.map { BibleVerse(it.verse, it.text) }
            )
        }
    }

    fun nextChapter() {
        val s = _state.value
        val totalChapters = BookCatalog.getChapterCount(s.bookId)
        if (s.chapter < totalChapters) {
            loadChapter(s.bookId, s.chapter + 1)
        } else {
            // Next book, chapter 1 — if exists
            val nextBookId = s.bookId + 1
            if (nextBookId <= 66) loadChapter(nextBookId, 1)
        }
    }

    fun previousChapter() {
        val s = _state.value
        if (s.chapter > 1) {
            loadChapter(s.bookId, s.chapter - 1)
        } else {
            // Previous book, last chapter — if exists
            val prevBookId = s.bookId - 1
            if (prevBookId >= 1) {
                val last = BookCatalog.getChapterCount(prevBookId)
                loadChapter(prevBookId, last)
            }
        }
    }
}
