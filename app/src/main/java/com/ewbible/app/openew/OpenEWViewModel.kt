package com.ewbible.app.openew

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.CommentaryHelper
import com.ewbible.app.logcat.CrashReporter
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
    val isLoading: Boolean = true,
    val error: String? = null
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
        if (!BookCatalog.isValid(bookId, chapter)) {
            val e = IllegalArgumentException("Invalid bookId=$bookId chapter=$chapter")
            CrashReporter.bibleLog("COMMENTARY LOAD FAILED - INVALID bookId=$bookId chapter=$chapter")
            CrashReporter.recordNonFatal("CommentaryLoad", e)
            _state.value = _state.value.copy(isLoading = false, error = "Invalid book/chapter")
            return
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val bookName = BookCatalog.name(bookId)
            val totalChapters = BookCatalog.chapters(bookId)

            CrashReporter.setState(bookName, chapter, "Commentary", -1)
            CrashReporter.breadcrumb("COMMENTARY: loading book=$bookName ($bookId) chapter=$chapter")

            _state.value = _state.value.copy(
                bookId = bookId,
                bookName = bookName,
                chapter = chapter,
                totalChapters = totalChapters,
                isLoading = true,
                error = null
            )

            try {
                // YOUR DAO — only method that exists
                val compressed = dao.getCommentaryCompressed(bookId, chapter)

                if (compressed == null || compressed.isEmpty()) {
                    // FIX: Empty commentary was silent blank before
                    val e = IllegalStateException("No commentary in DB for bookId=$bookId ($bookName) chapter=$chapter - 0 bytes")
                    CrashReporter.bibleLog("COMMENTARY EMPTY book=$bookName ($bookId) chapter=$chapter - null/empty from DB")
                    CrashReporter.recordNonFatal("CommentaryLoad-Empty", e)
                    _state.value = _state.value.copy(isLoading = false, html = "", error = "No commentary found for $bookName $chapter")
                    return@launch
                }

                // YOUR HELPER — cached, ZLIB, cleanHtml, start from A.
                val html = CommentaryHelper.getHtmlCommentary(bookId, chapter, compressed)

                if (html.isBlank()) {
                    val e = IllegalStateException("Commentary decompressed to empty for bookId=$bookId ($bookName) chapter=$chapter - compressedBytes=${compressed.size}")
                    CrashReporter.bibleLog("COMMENTARY DECODE EMPTY book=$bookName chapter=$chapter compressedBytes=${compressed.size}")
                    CrashReporter.recordNonFatal("CommentaryLoad-DecodeEmpty", e)
                    _state.value = _state.value.copy(isLoading = false, html = "", error = "Commentary is empty for $bookName $chapter")
                    return@launch
                }

                CrashReporter.bibleLog("COMMENTARY LOADED book=$bookName chapter=$chapter htmlChars=${html.length}")
                _state.value = OpenEWState(
                    bookId = bookId,
                    bookName = bookName,
                    chapter = chapter,
                    totalChapters = totalChapters,
                    html = html,
                    isLoading = false,
                    error = null
                )

                // YOUR PRELOAD — uses same DAO method
                try {
                    CommentaryHelper.preloadNext(
                        scope = viewModelScope,
                        currentBookId = bookId,
                        currentChapter = chapter,
                        totalChapters = totalChapters,
                        loader = { b, c -> dao.getCommentaryCompressed(b, c) }
                    )
                } catch (e: Exception) {
                    // Preload failing should NOT break current chapter
                    CrashReporter.bibleLog("COMMENTARY PRELOAD FAILED book=$bookName chapter=$chapter error=${e.message}")
                    CrashReporter.recordNonFatal("CommentaryPreload", e)
                }
            } catch (e: Exception) {
                // FIX: DB / decode crash was silent before - now logged + shown
                CrashReporter.bibleLog("COMMENTARY LOAD FAILED book=$bookName ($bookId) chapter=$chapter error=${e.message}")
                CrashReporter.recordNonFatal("CommentaryLoad", e)
                _state.value = _state.value.copy(isLoading = false, html = "", error = "Failed to load commentary: ${e.message}")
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
