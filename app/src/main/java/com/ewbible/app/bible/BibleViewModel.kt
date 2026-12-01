package com.ewbible.app.bible

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

data class BibleChapterState(
    val bookId: Int = 1,
    val bookName: String = "Genesis",
    val chapter: Int = 1,
    val totalChapters: Int = 50,
    val summary: String = "",
    val whatHappened: String = "",
    val application: String = "",
    val verses: List<BibleEntity> = emptyList(),
    val isLoading: Boolean = true
)

class BibleViewModel(
    private val dao: BibleDao
) : ViewModel() {

    private val _state = MutableStateFlow(BibleChapterState())
    val state: StateFlow<BibleChapterState> = _state

    private var collectJob: Job? = null

    init {
        loadChapter(1, 1)
    }

    fun loadChapter(bookId: Int, chapter: Int) {
        collectJob?.cancel()
        collectJob = viewModelScope.launch {
            // Book name + total chapters from books table via DAO
            val book = dao.getBookById(bookId)
            val bookName = book?.name ?: _state.value.bookName
            // BookEntity has chapter count - adjust field name if yours is different:
            // if yours is `book.chapters`, `book.chapterCount`, or `book.totalChapters`
            val totalChapters = book?.chapters ?: _state.value.totalChapters

            dao.getVerses(bookId, chapter).collectLatest { rows ->
                if (rows.isEmpty()) return@collectLatest

                // Summary lives ONLY on verse 1
                val first = rows.firstOrNull { it.verse == 1 } ?: rows.first()

                _state.value = BibleChapterState(
                    bookId = bookId,
                    bookName = bookName,
                    chapter = chapter,
                    totalChapters = totalChapters,
                    summary = first.summary ?: "",
                    whatHappened = first.whatHappened ?: "",
                    application = first.application ?: "",
                    verses = rows.sortedBy { it.verse },
                    isLoading = false
                )
            }
        }
    }

    fun nextChapter() {
        val s = _state.value
        if (s.chapter < s.totalChapters) {
            loadChapter(s.bookId, s.chapter + 1)
        } else {
            // Next book, chapter 1
            val nextBookId = s.bookId + 1
            if (nextBookId <= 66) {
                loadChapter(nextBookId, 1)
            }
        }
    }

    fun previousChapter() {
        val s = _state.value
        if (s.chapter > 1) {
            loadChapter(s.bookId, s.chapter - 1)
        } else {
            // Previous book, last chapter
            val prevBookId = s.bookId - 1
            if (prevBookId >= 1) {
                viewModelScope.launch {
                    val prevBook = dao.getBookById(prevBookId)
                    val lastChapter = prevBook?.chapters ?: 1
                    loadChapter(prevBookId, lastChapter)
                }
            }
        }
    }
}
