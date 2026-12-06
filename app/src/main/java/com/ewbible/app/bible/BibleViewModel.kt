package com.ewbible.app.bible

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.entity.HighlightEntity
import com.ewbible.app.data.entity.NoteEntity
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.logcat.CrashReporter
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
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
    val isLoading: Boolean = true,
    val error: String? = null
)

class BibleViewModel(
    private val dao: BibleDao,
    private val preferences: AppPreferences? = null,
    loadInitialChapter: Boolean = true
) : ViewModel() {

    private val _state = MutableStateFlow(BibleChapterState())
    val state: StateFlow<BibleChapterState> = _state

    private val _highlights = MutableStateFlow<Map<Int, Color>>(emptyMap())
    val highlights: StateFlow<Map<Int, Color>> = _highlights

    private val _notes = MutableStateFlow<Map<Int, String>>(emptyMap())
    val notes: StateFlow<Map<Int, String>> = _notes

    private var collectJob: Job? = null
    private var highlightJob: Job? = null
    private var notesJob: Job? = null

    init {
        if (loadInitialChapter) loadChapter(1, 1)
    }

    fun loadChapter(bookId: Int, chapter: Int, targetVerse: Int? = null) {
        if (!BookCatalog.isValid(bookId, chapter)) {
            val e = IllegalArgumentException("Invalid bookId=$bookId chapter=$chapter")
            CrashReporter.bibleLog("BIBLE LOAD FAILED - INVALID bookId=$bookId chapter=$chapter")
            CrashReporter.recordNonFatal("BibleLoad", e)
            _state.value = _state.value.copy(isLoading = false, error = "Invalid book/chapter")
            return
        }
        collectJob?.cancel()
        highlightJob?.cancel()
        notesJob?.cancel()

        val bookName = BookCatalog.name(bookId)
        val totalChapters = BookCatalog.chapters(bookId)

        preferences?.let { prefs ->
            viewModelScope.launch {
                runCatching {
                    prefs.saveReadingPosition(
                        bookId = bookId,
                        chapter = chapter,
                        verse = targetVerse ?: 1
                    )
                }
            }
        }

        CrashReporter.setState(bookName, chapter, "Bible", targetVerse ?: -1)
        CrashReporter.breadcrumb("BIBLE: loading book=$bookName ($bookId) chapter=$chapter")
        _state.value = _state.value.copy(
            bookId = bookId, bookName = bookName, chapter = chapter,
            totalChapters = totalChapters, isLoading = true, error = null, targetVerse = targetVerse
        )

        highlightJob = viewModelScope.launch {
            dao.getHighlightsForChapter(bookId, chapter)
                .catch { e ->
                    CrashReporter.bibleLog("HIGHLIGHTS FAILED book=$bookName chapter=$chapter error=${e.message}")
                    CrashReporter.recordNonFatal("BibleHighlights", e)
                }
                .collectLatest { rows ->
                    _highlights.value = rows.associate { it.verse to Color(it.color) }
                }
        }

        notesJob = viewModelScope.launch {
            dao.getNotesForChapter(bookId, chapter)
                .catch { e ->
                    CrashReporter.bibleLog("NOTES FAILED book=$bookName chapter=$chapter error=${e.message}")
                    CrashReporter.recordNonFatal("BibleNotes", e)
                }
                .collectLatest { rows ->
                    _notes.value = rows.associate { it.verse to it.noteText }
                }
        }

        collectJob = viewModelScope.launch {
            dao.getVerses(bookId, chapter)
                .catch { e ->
                    CrashReporter.bibleLog("BIBLE LOAD FAILED book=$bookName ($bookId) chapter=$chapter error=${e.message}")
                    CrashReporter.recordNonFatal("BibleLoad", e)
                    _state.value = _state.value.copy(isLoading = false, error = "Failed to load: ${e.message}")
                }
                .collectLatest { rows ->
                    if (rows.isEmpty()) {
                        val e = IllegalStateException("No verses in DB for bookId=$bookId ($bookName) chapter=$chapter - DB empty / not seeded / wrong bookId")
                        CrashReporter.bibleLog("BIBLE EMPTY book=$bookName ($bookId) chapter=$chapter - 0 rows from DB")
                        CrashReporter.recordNonFatal("BibleLoad-Empty", e)
                        _state.value = _state.value.copy(isLoading = false, verses = emptyList(), error = "No verses found for $bookName $chapter")
                        return@collectLatest
                    }
                    val first = rows.firstOrNull { it.verse == 1 } ?: rows.first()
                    CrashReporter.bibleLog("BIBLE LOADED book=$bookName chapter=$chapter verses=${rows.size}")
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
                        isLoading = false,
                        error = null
                    )
                }
        }
    }

    fun saveHighlight(verse: Int, color: Color) {
        val s = _state.value
        viewModelScope.launch {
            try {
                dao.upsertHighlight(HighlightEntity(s.bookId, s.chapter, verse, color.toArgb()))
            } catch (e: Exception) {
                CrashReporter.bibleLog("SAVE HIGHLIGHT FAILED book=${s.bookName} chapter=${s.chapter} verse=$verse error=${e.message}")
                CrashReporter.recordNonFatal("SaveHighlight", e)
            }
        }
    }

    fun removeHighlight(verse: Int) {
        val s = _state.value
        viewModelScope.launch {
            try {
                dao.deleteHighlight(s.bookId, s.chapter, verse)
            } catch (e: Exception) {
                CrashReporter.bibleLog("REMOVE HIGHLIGHT FAILED book=${s.bookName} chapter=${s.chapter} verse=$verse error=${e.message}")
                CrashReporter.recordNonFatal("RemoveHighlight", e)
            }
        }
    }

    fun saveNote(verse: Int, text: String) {
        if (text.isBlank()) return
        val s = _state.value
        viewModelScope.launch {
            try {
                dao.upsertNote(
                    NoteEntity(
                        bookId = s.bookId,
                        chapter = s.chapter,
                        verse = verse,
                        noteText = text,
                        timestamp = System.currentTimeMillis()
                    )
                )
                _notes.value = _notes.value + (verse to text)
            } catch (e: Exception) {
                CrashReporter.bibleLog("SAVE NOTE FAILED book=${s.bookName} chapter=${s.chapter} verse=$verse error=${e.message}")
                CrashReporter.recordNonFatal("SaveNote", e)
            }
        }
    }

    fun nextChapter() {
        val s = _state.value
        if (s.chapter < s.totalChapters) {
            loadChapter(s.bookId, s.chapter + 1, null)
        } else {
            val nextBookId = s.bookId + 1
            if (nextBookId <= BookCatalog.totalBooks()) loadChapter(nextBookId, 1, null)
        }
    }

    fun previousChapter() {
        val s = _state.value
        if (s.chapter > 1) {
            loadChapter(s.bookId, s.chapter - 1, null)
        } else {
            val prevBookId = s.bookId - 1
            if (prevBookId >= 1) {
                loadChapter(prevBookId, BookCatalog.chapters(prevBookId), null)
            }
        }
    }
}
