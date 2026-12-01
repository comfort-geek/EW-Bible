package com.ewbible.app.openeW

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.CommentaryHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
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

    private var collectJob: Job? = null

    init {
        loadChapter(1, 1)
    }

    fun loadChapter(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) return
        collectJob?.cancel()
        collectJob = viewModelScope.launch {
            val bookName = BookCatalog.name(bookId)
            val totalChapters = BookCatalog.chapters(bookId)

            dao.getCommentary(bookId, chapter).collectLatest { entity ->
                // YOUR HELPER — cached, ZLIB decompress, cleanHtml
                val html = CommentaryHelper.getHtmlCommentary(
                    bookId,
                    chapter,
                    entity?.htmlCompressed
                )

                _state.value = OpenEWState(
                    bookId = bookId,
                    bookName = bookName,
                    chapter = chapter,
                    totalChapters = totalChapters,
                    html = html,
                    isLoading = false
                )

                // YOUR PRELOAD — next + prev chapter, no BookCatalog inside
                CommentaryHelper.preloadNext(
                    scope = viewModelScope,
                    currentBookId = bookId,
                    currentChapter = chapter,
                    totalChapters = totalChapters,
                    loader = { b, c -> dao.getCommentaryBytes(b, c) }
                )
            }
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
