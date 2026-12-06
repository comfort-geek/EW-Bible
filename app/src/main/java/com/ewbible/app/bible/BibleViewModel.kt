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
import kotlinx.coroutines.flow.first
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

    private val chapterCache = mutableMapOf<Pair<Int, Int>, BibleChapterState>()
    private var loadingKey: String? = null

    init {
        if (loadInitialChapter) {
            viewModelScope.launch {
                var bookId = 1
                var chapter = 1
                var verse: Int? = null
                try {
                    if (preferences != null) {
                        val savedBookName = preferences.lastBook.first()
                        val savedChapter = preferences.lastChapter.first()
                        val savedVerse = preferences.lastVerse.first()
                        val found = BookCatalog.books.firstOrNull { it.name == savedBookName }
                        if (found != null && BookCatalog.isValid(found.id, savedChapter)) {
                            bookId = found.id
                            chapter = savedChapter
                            verse = if (savedVerse > 1) savedVerse else null
                        }
                    }
                } catch (e: Exception) {
                }
                loadChapter(bookId, chapter, verse)
            }
        }
    }

    // PRELOAD: called from MainActivity BEFORE setContent.
    // init{} already started the current chapter.
    // This just warms next/prev so swipe is instant.
    // Safe to call twice - cache check prevents double load.
    fun preload() {
        val s = _state.value
        if (s.verses.isNotEmpty()) {
            preloadAdjacent(s.bookId, s.chapter)
            return
        }
        // If init hasn't finished yet, wait a tick then warm adjacent
        viewModelScope.launch {
            preloadAdjacent(s.bookId, s.chapter)
        }
    }

    private fun preloadAdjacent(bookId: Int, chapter: Int) {
        viewModelScope.launch {
            try {
                val next = if (chapter < BookCatalog.chapters(bookId)) {
                    bookId to chapter + 1
                } else if (bookId < BookCatalog.totalBooks()) {
                    bookId + 1 to 1
                } else null

                val prev = if (chapter > 1) {
                    bookId to chapter - 1
                } else if (bookId > 1) {
                    bookId - 1 to BookCatalog.chapters(bookId - 1)
                } else null

                listOfNotNull(next, prev).forEach { (b, c) ->
                    if (chapterCache[b to c] == null) {
                        val rows = dao.getVerses(b, c).first()
                        if (rows.isNotEmpty()) {
                            val first = rows.firstOrNull { it.verse == 1 } ?: rows.first()
                            chapterCache[b to c] = BibleChapterState(
                                bookId = b,
                                bookName = BookCatalog.name(b),
                                chapter = c,
                                totalChapters = BookCatalog.chapters(b),
                                summary = first.summary ?: "",
                                whatHappened = first.whatHappened ?: "",
                                application = first.application ?: "",
                                verses = rows.sortedBy { it.verse },
                                targetVerse = null,
                                isLoading = false,
                                error = null
                            )
                        }
                    }
                }
            } catch (e: Exception) { }
        }
    }

    fun loadChapter(bookId: Int, chapter: Int, targetVerse: Int? = null) {
        val target = if (targetVerse != null && targetVerse <= 1) null else targetVerse

        if (!BookCatalog.isValid(bookId, chapter)) {
            val e = IllegalArgumentException("Invalid bookId=$bookId chapter=$chapter")
            CrashReporter.bibleLog("BIBLE LOAD FAILED - INVALID bookId=$bookId chapter=$chapter")
            CrashReporter.recordNonFatal("BibleLoad", e)
            _state.value = _state.value.copy(isLoading = false, error = "Invalid book/chapter")
            return
        }

        val key = "$bookId-$chapter-$target"
        if (loadingKey == key) return
        val current = _state.value
        if (current.bookId == bookId && current.chapter == chapter && current.targetVerse == target && current.verses.isNotEmpty() && !current.isLoading) {
            return
        }

        val cached = chapterCache[bookId to chapter]
        if (cached != null && cached.verses.isNotEmpty()) {
            _state.value = cached.copy(targetVerse = target, isLoading = false, error = null)
            refreshHighlightsNotes(bookId, chapter)
            savePosition(bookId, chapter, target)
            // Warm neighbours even on cache hit
            preloadAdjacent(bookId, chapter)
            return
        }

        collectJob?.cancel()
        loadingKey = key

        val bookName = BookCatalog.name(bookId)
        val totalChapters = BookCatalog.chapters(bookId)

        savePosition(bookId, chapter, target)

        CrashReporter.setState(bookName, chapter, "Bible", target ?: -1)
        CrashReporter.breadcrumb("BIBLE: loading book=$bookName ($bookId) chapter=$chapter")

        _state.value = _state.value.copy(
            bookId = bookId, bookName = bookName, chapter = chapter,
            totalChapters = totalChapters, isLoading = true, error = null, targetVerse = target
        )

        collectJob = viewModelScope.launch {
            try {
                val rows = dao.getVerses(bookId, chapter).first()
                if (rows.isEmpty()) {
                    val e = IllegalStateException("No verses in DB for bookId=$bookId ($bookName) chapter=$chapter - DB empty / not seeded / wrong bookId")
                    CrashReporter.bibleLog("BIBLE EMPTY book=$bookName ($bookId) chapter=$chapter - 0 rows from DB")
                    CrashReporter.recordNonFatal("BibleLoad-Empty", e)
                    _state.value = _state.value.copy(isLoading = false, verses = emptyList(), error = "No verses found for $bookName $chapter")
                    loadingKey = null
                    return@launch
                }
                val highlightRows = try { dao.getHighlightsForChapter(bookId, chapter).first() } catch (e: Exception) { emptyList() }
                val noteRows = try { dao.getNotesForChapter(bookId, chapter).first() } catch (e: Exception) { emptyList() }

                _highlights.value = highlightRows.associate { it.verse to Color(it.color) }
                _notes.value = noteRows.associate { it.verse to it.noteText }

                val first = rows.firstOrNull { it.verse == 1 } ?: rows.first()
                CrashReporter.bibleLog("BIBLE LOADED book=$bookName chapter=$chapter verses=${rows.size}")
                val newState = BibleChapterState(
                    bookId = bookId,
                    bookName = bookName,
                    chapter = chapter,
                    totalChapters = totalChapters,
                    summary = first.summary ?: "",
                    whatHappened = first.whatHappened ?: "",
                    application = first.application ?: "",
                    verses = rows.sortedBy { it.verse },
                    targetVerse = target,
                    isLoading = false,
                    error = null
                )
                chapterCache[bookId to chapter] = newState
                _state.value = newState
                // PRELOAD neighbours for instant swipe
                preloadAdjacent(bookId, chapter)
            } catch (e: Exception) {
                CrashReporter.bibleLog("BIBLE LOAD FAILED book=$bookName ($bookId) chapter=$chapter error=${e.message}")
                CrashReporter.recordNonFatal("BibleLoad", e)
                _state.value = _state.value.copy(isLoading = false, error = "Failed to load: ${e.message}")
            } finally {
                if (loadingKey == key) loadingKey = null
            }
        }
    }

    private fun refreshHighlightsNotes(bookId: Int, chapter: Int) {
        viewModelScope.launch {
            try {
                val h = dao.getHighlightsForChapter(bookId, chapter).first()
                _highlights.value = h.associate { it.verse to Color(it.color) }
            } catch (e: Exception) { }
            try {
                val n = dao.getNotesForChapter(bookId, chapter).first()
                _notes.value = n.associate { it.verse to it.noteText }
            } catch (e: Exception) { }
        }
    }

    private fun savePosition(bookId: Int, chapter: Int, targetVerse: Int?) {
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
    }

    fun saveHighlight(verse: Int, color: Color) {
        val s = _state.value
        _highlights.value = _highlights.value + (verse to color)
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
        _highlights.value = _highlights.value - verse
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