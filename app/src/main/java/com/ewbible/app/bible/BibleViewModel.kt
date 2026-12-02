package com.ewbible.app.bible

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.entity.HighlightEntity
import com.ewbible.app.data.entity.NoteEntity
import com.ewbible.app.data.util.BookCatalog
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
    val targetVerse: Int? = null,
    val isLoading: Boolean = true
)

class BibleViewModel(
    private val dao: BibleDao
) : ViewModel() {

    private val _state = MutableStateFlow(BibleChapterState())
    val state: StateFlow<BibleChapterState> = _state

    private val _highlights = MutableStateFlow<Map<Int, Color>>(emptyMap())
    val highlights: StateFlow<Map<Int, Color>> = _highlights

    private var collectJob: Job? = null
    private var highlightJob: Job? = null

    init {
        loadChapter(1, 1)
    }

    fun loadChapter(bookId: Int, chapter: Int, targetVerse: Int? = null) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        collectJob?.cancel()
        highlightJob?.cancel()

        highlightJob = viewModelScope.launch {
            dao.getHighlightsForChapter(bookId, chapter).collectLatest { rows ->
                _highlights.value = rows.associate { it.verse to Color(it.color) }
            }
        }

        collectJob = viewModelScope.launch {
            val bookName = BookCatalog.name(bookId)
            val totalChapters = BookCatalog.chapters(bookId)
            dao.getVerses(bookId, chapter).collectLatest { rows ->
                if (rows.isEmpty()) return@collectLatest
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
                    targetVerse = targetVerse,
                    isLoading = false
                )
            }
        }
    }

    fun saveHighlight(verse: Int, color: Color) {
        val s = _state.value
        viewModelScope.launch {
            dao.upsertHighlight(HighlightEntity(s.bookId, s.chapter, verse, color.toArgb()))
        }
    }

    fun removeHighlight(verse: Int) {
        val s = _state.value
        viewModelScope.launch {
            dao.deleteHighlight(s.bookId, s.chapter, verse)
        }
    }

    fun saveNote(verse: Int, text: String) {
        if (text.isBlank()) return
        val s = _state.value
        viewModelScope.launch {
            dao.upsertNote(
                NoteEntity(
                    bookId = s.bookId,
                    chapter = s.chapter,
                    verse = verse,
                    noteText = text,
                    timestamp = System.currentTimeMillis()
                )
            )
        }
    }

    fun nextChapter() {
        val s = _state.value
        if (s.chapter < s.totalChapters) {
            loadChapter(s.bookId, s.chapter + 1, null)
        } else {
            val nextBookId = s.bookId + 1
            if (nextBookId <= BookCatalog.totalBooks()) {
                loadChapter(nextBookId, 1, null)
            }
        }
    }

    fun previousChapter() {
        val s = _state.value
        if (s.chapter > 1) {
            loadChapter(s.bookId, s.chapter - 1, null)
        } else {
            val prevBookId = s.bookId - 1
            if (prevBookId >= 1) {
                val lastChapter = BookCatalog.chapters(prevBookId)
                loadChapter(prevBookId, lastChapter, null)
            }
        }
    }
}