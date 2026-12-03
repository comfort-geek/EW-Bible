package com.ewbible.app.openew

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.CommentaryHelper
import com.ewbible.app.logcat.CrashReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OpenEWState(
    val bookId: Int = 1,
    val bookName: String = "Genesis",
    val chapter: Int = 1,
    val totalChapters: Int = 50,
    val html: String = "",
    val isLoading: Boolean = true,
    val error: String? = null
)

data class ParsedVerseRef(
    val bookId: Int,
    val bookName: String,
    val chapter: Int,
    val verseFrom: Int,
    val verseTo: Int
) {
    val displayName: String
        get() = if (verseFrom == verseTo) "$bookName $chapter:$verseFrom"
        else "$bookName $chapter:$verseFrom-$verseTo"
}

// FIX: Compile once, not on every verse tap
private val VERSE_REF_REGEX = Regex("""^(.+?)\s+(\d+):(\d+)(?:-(\d+))?$""")
private val WHITESPACE_REGEX = Regex("\\s+")

class OpenEWViewModel(
    private val dao: BibleDao
) : ViewModel() {

    private val _state = MutableStateFlow(OpenEWState())
    val state: StateFlow<OpenEWState> = _state

    private var loadJob: Job? = null

    init {
        loadChapter(1, 1)
    }

    fun parseVerseRef(ref: String): ParsedVerseRef? {
        val cleaned = ref.trim().replace(WHITESPACE_REGEX, " ")
        val match = VERSE_REF_REGEX.find(cleaned) ?: return null
        val bookPart = match.groupValues[1].trim()
        val chapter = match.groupValues[2].toIntOrNull() ?: return null
        val verseFrom = match.groupValues[3].toIntOrNull() ?: return null
        val verseTo = match.groupValues[4].toIntOrNull() ?: verseFrom
        val bookId = resolveBookId(bookPart) ?: return null
        val bookName = BookCatalog.name(bookId)
        return ParsedVerseRef(bookId, bookName, chapter, verseFrom, verseTo)
    }

    private fun resolveBookId(bookPart: String): Int? {
        return BookCatalog.idOrNull(bookPart)
    }

    suspend fun getVerseText(ref: String): String? {
        return try {
            val parsed = parseVerseRef(ref) ?: return null
            // FIX: DB read on IO, not Main
            val verses = withContext(Dispatchers.IO) {
                dao.getVerseRange(parsed.bookId, parsed.chapter, parsed.verseFrom, parsed.verseTo)
            }
            if (verses.isEmpty()) return null
            verses.joinToString(" ") { "${it.verse}. ${it.text}" }
        } catch (e: Exception) {
            CrashReporter.recordNonFatal("Commentary-VersePopup", e)
            null
        }
    }

    fun loadChapter(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) {
            val e = IllegalArgumentException("Invalid bookId=$bookId chapter=$chapter")
            CrashReporter.bibleLog("COMMENTARY LOAD FAILED - INVALID bookId=$bookId chapter=$chapter")
            CrashReporter.recordNonFatal("CommentaryLoad", e)
            _state.update { it.copy(isLoading = false, error = "Invalid book/chapter") }
            return
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val bookName = BookCatalog.name(bookId)
            val totalChapters = BookCatalog.chapters(bookId)

            CrashReporter.setState(bookName, chapter, "Commentary", -1)
            CrashReporter.breadcrumb("COMMENTARY: loading book=$bookName ($bookId) chapter=$chapter")

            _state.update {
                it.copy(
                    bookId = bookId,
                    bookName = bookName,
                    chapter = chapter,
                    totalChapters = totalChapters,
                    isLoading = true,
                    error = null
                )
            }

            try {
                // FIX: ALL heavy work on IO - DB + GZIP decompress + HTML build
                // Before: this ran on Main and froze swipe / scroll
                val html: String? = withContext(Dispatchers.IO) {
                    val compressed = dao.getCommentaryCompressed(bookId, chapter)
                    if (compressed == null || compressed.isEmpty()) return@withContext null
                    val decoded = CommentaryHelper.getHtmlCommentary(bookId, chapter, compressed)
                    if (decoded.isBlank()) null else decoded
                }

                if (html == null) {
                    _state.update { it.copy(isLoading = false, html = "", error = "No commentary found for $bookName $chapter") }
                    return@launch
                }

                CrashReporter.bibleLog("COMMENTARY LOADED book=$bookName chapter=$chapter htmlChars=${html.length}")
                _state.update {
                    it.copy(
                        bookId = bookId,
                        bookName = bookName,
                        chapter = chapter,
                        totalChapters = totalChapters,
                        html = html,
                        isLoading = false,
                        error = null
                    )
                }

                // Preload next chapter in background - also on IO, don't block UI
                try {
                    CommentaryHelper.preloadNext(
                        scope = viewModelScope,
                        currentBookId = bookId,
                        currentChapter = chapter,
                        totalChapters = totalChapters,
                        loader = { b, c ->
                            withContext(Dispatchers.IO) { dao.getCommentaryCompressed(b, c) }
                        }
                    )
                } catch (e: Exception) {
                    CrashReporter.bibleLog("COMMENTARY PRELOAD FAILED book=$bookName chapter=$chapter error=${e.message}")
                    CrashReporter.recordNonFatal("CommentaryPreload", e)
                }
            } catch (e: Exception) {
                CrashReporter.bibleLog("COMMENTARY LOAD FAILED book=$bookName ($bookId) chapter=$chapter error=${e.message}")
                CrashReporter.recordNonFatal("CommentaryLoad", e)
                _state.update { it.copy(isLoading = false, html = "", error = "Failed to load commentary: ${e.message}") }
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