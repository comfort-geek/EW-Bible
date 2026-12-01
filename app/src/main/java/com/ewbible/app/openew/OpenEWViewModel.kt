package com.ewbible.app.openew

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.CommentaryHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class OpenEWState(
    val bookId: Int = 1,
    val bookName: String = "Genesis",
    val chapter: Int = 1,
    val totalChapters: Int = 50,
    val html: String = "",
    val isLoading: Boolean = true
)

class OpenEWViewModel(
    private val dao: BibleDao
) : ViewModel() {

    private val _state = MutableStateFlow(OpenEWState())
    val state: StateFlow<OpenEWState> = _state

    private var loadJob: Job? = null

    init {
        loadChapter(1, 1)
    }

    fun loadChapter(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val bookName = BookCatalog.name(bookId)
            val totalChapters = BookCatalog.chapters(bookId)

            _state.value = _state.value.copy(
                bookId = bookId,
                bookName = bookName,
                chapter = chapter,
                totalChapters = totalChapters,
                isLoading = true
            )

            // YOUR DAO — only method that exists
            val compressed = dao.getCommentaryCompressed(bookId, chapter)

            // YOUR HELPER — cached, ZLIB, cleanHtml, start from A.
            val html = CommentaryHelper.getHtmlCommentary(bookId, chapter, compressed)

            _state.value = OpenEWState(
                bookId = bookId,
                bookName = bookName,
                chapter = chapter,
                totalChapters = totalChapters,
                html = html,
                isLoading = false
            )

            // YOUR PRELOAD — uses same DAO method
            CommentaryHelper.preloadNext(
                scope = viewModelScope,
                currentBookId = bookId,
                currentChapter = chapter,
                totalChapters = totalChapters,
                loader = { b, c -> dao.getCommentaryCompressed(b, c) }
            )
        }
    }

    fun nextChapter() {
        val s = _state.value
        if (s.chapter < s.totalChapters) {
            loadChapter(s.bookId, s.chapter + 1)
        } else {
            val nextBookId = s.bookId + 1
            if (nextBookId <= BookCatalog.totalBooks()) {
                loadChapter(nextBookId, 1)
            }
        }
    }

    fun previousChapter() {
        val s = _state.value
        if (s.chapter > 1) {
            loadChapter(s.bookId, s.chapter - 1)
        } else {
            val prevBookId = s.bookId - 1
            if (prevBookId >= 1) {
                val lastChapter = BookCatalog.chapters(prevBookId)
                loadChapter(prevBookId, lastChapter)
            }
        }
    }
}
