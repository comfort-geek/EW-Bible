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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicInteger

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
    private val chapterCache = object : LinkedHashMap<Pair<Int, Int>, BibleChapterState>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, Int>, BibleChapterState>): Boolean {
            return size > 12
        }
    }
    private val chapterCacheLock = Any()
    private val preloadInFlight = HashSet<Pair<Int, Int>>()
    private val loadSeq = AtomicInteger(0)
    private var savedKey: Triple<Int, Int, Int?>? = null

    private val WORKER_BASE = "https://ewbible.comfortcha34.workers.dev"
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 17; Pixel 11 Pro Build/CP4A.261205.008.B2) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.58 Mobile Safari/537.36"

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
                } catch (e: Exception) { }
                loadChapter(bookId, chapter, verse)
            }
        }
    }

    fun preload() {
        val s = _state.value
        preloadAdjacent(s.bookId, s.chapter)
    }

    private fun preloadAdjacent(bookId: Int, chapter: Int) {
        viewModelScope.launch {
            try {
                val next = if (chapter < BookCatalog.chapters(bookId)) bookId to chapter + 1
                else if (bookId < BookCatalog.totalBooks()) bookId + 1 to 1 else null
                val prev = if (chapter > 1) bookId to chapter - 1
                else if (bookId > 1) bookId - 1 to BookCatalog.chapters(bookId - 1) else null
                for ((b, c) in listOfNotNull(next, prev)) {
                    val key = b to c
                    synchronized(chapterCacheLock) {
                        if (chapterCache.containsKey(key) || preloadInFlight.contains(key)) continue
                        preloadInFlight.add(key)
                    }
                    try {
                        val rows = dao.getVerses(b, c).first()
                        if (rows.isNotEmpty()) {
                            val first = rows.firstOrNull { it.verse == 1 } ?: rows.first()
                            val cached = BibleChapterState(
                                bookId = b, bookName = BookCatalog.name(b), chapter = c,
                                totalChapters = BookCatalog.chapters(b),
                                summary = first.summary ?: "", whatHappened = first.whatHappened ?: "",
                                application = first.application ?: "", verses = rows.distinctBy { it.verse }.sortedBy { it.verse },
                                targetVerse = null, isLoading = false, error = null
                            )
                            synchronized(chapterCacheLock) { chapterCache[key] = cached }
                        }
                    } catch (e: Exception) { } finally {
                        synchronized(chapterCacheLock) { preloadInFlight.remove(key) }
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
            _state.update { it.copy(isLoading = false, error = "Invalid book/chapter") }
            return
        }
        val current = _state.value
        if (current.bookId == bookId && current.chapter == chapter && current.targetVerse == target && current.verses.isNotEmpty() && !current.isLoading) return
        val cached: BibleChapterState? = synchronized(chapterCacheLock) { chapterCache[bookId to chapter] }
        if (cached != null && cached.verses.isNotEmpty()) {
            _state.value = cached.copy(targetVerse = target, isLoading = false, error = null)
            refreshHighlightsNotes(bookId, chapter)
            savePosition(bookId, chapter, target)
            preloadAdjacent(bookId, chapter)
            return
        }
        val seq = loadSeq.incrementAndGet()
        collectJob?.cancel()
        val bookName = BookCatalog.name(bookId)
        val totalChapters = BookCatalog.chapters(bookId)
        savePosition(bookId, chapter, target)
        CrashReporter.setState(bookName, chapter, "Bible", target ?: -1)
        CrashReporter.breadcrumb("BIBLE: loading book=$bookName ($bookId) chapter=$chapter")
        _state.update { it.copy(isLoading = true, error = null) }
        collectJob = viewModelScope.launch {
            try {
                var rows = dao.getVerses(bookId, chapter).first()
                if (rows.isEmpty()) {
                    CrashReporter.bibleLog("BIBLE EMPTY locally book=$bookName ($bookId) chapter=$chapter - trying Worker")
                    val fetched = fetchChapterFromWorker(bookId, chapter)
                    if (fetched.isNotEmpty()) {
                        runCatching { dao.insertVerses(fetched) }
                        rows = dao.getVerses(bookId, chapter).first()
                        CrashReporter.bibleLog("BIBLE SAVED from Worker book=$bookName chapter=$chapter verses=${rows.size}")
                    }
                }
                if (loadSeq.get() != seq) return@launch
                if (rows.isEmpty()) {
                    val e = IllegalStateException("No verses in DB for bookId=$bookId ($bookName) chapter=$chapter - DB empty / not seeded / Worker failed")
                    CrashReporter.bibleLog("BIBLE EMPTY book=$bookName ($bookId) chapter=$chapter - 0 rows from DB + Worker")
                    CrashReporter.recordNonFatal("BibleLoad-Empty", e)
                    _state.update { it.copy(isLoading = false, error = "No verses found for $bookName $chapter. Check internet and retry.") }
                    return@launch
                }
                val highlightRows = try { dao.getHighlightsForChapter(bookId, chapter).first() } catch (e: Exception) { emptyList() }
                val noteRows = try { dao.getNotesForChapter(bookId, chapter).first() } catch (e: Exception) { emptyList() }
                if (loadSeq.get() != seq) return@launch
                _highlights.value = highlightRows.associate { it.verse to Color(it.color) }
                _notes.value = noteRows.associate { it.verse to it.noteText }
                val first = rows.firstOrNull { it.verse == 1 } ?: rows.first()
                CrashReporter.bibleLog("BIBLE LOADED book=$bookName chapter=$chapter verses=${rows.size}")
                val newState = BibleChapterState(
                    bookId = bookId, bookName = bookName, chapter = chapter, totalChapters = totalChapters,
                    summary = first.summary ?: "", whatHappened = first.whatHappened ?: "",
                    application = first.application ?: "", verses = rows.distinctBy { it.verse }.sortedBy { it.verse },
                    targetVerse = target, isLoading = false, error = null
                )
                synchronized(chapterCacheLock) { chapterCache[bookId to chapter] = newState }
                _state.value = newState
                preloadAdjacent(bookId, chapter)
            } catch (e: Exception) {
                if (loadSeq.get() != seq) return@launch
                CrashReporter.bibleLog("BIBLE LOAD FAILED book=$bookName ($bookId) chapter=$chapter error=${e.message}")
                CrashReporter.recordNonFatal("BibleLoad", e)
                _state.update { it.copy(isLoading = false, error = "Failed to load: ${e.message}") }
            }
        }
    }

    private suspend fun fetchChapterFromWorker(bookId: Int, chapter: Int): List<BibleEntity> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val bookName = BookCatalog.name(bookId)
            val urlStr = "$WORKER_BASE/bible/chapter?book=" + URLEncoder.encode(bookName, "UTF-8") +
                "&bookId=$bookId&chapter=$chapter&translation=NKJV"
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json, */*")
                setRequestProperty("X-App-Id", "ew-bible-v1")
                connectTimeout = 10000
                readTimeout = 30000
                instanceFollowRedirects = true
                useCaches = false
            }
            val code = conn.responseCode
            val text = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() }
            else { runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }; return@withContext emptyList() }
            if (text.isBlank()) return@withContext emptyList()
            val json = JSONObject(text)
            if (json.has("ok") && !json.optBoolean("ok", false) && !json.optBoolean("success", false)) return@withContext emptyList()
            val result = if (json.has("result")) json.optJSONObject("result") else json
            val arr = when {
                result?.has("verses") == true -> result.optJSONArray("verses")
                json.has("verses") -> json.optJSONArray("verses")
                result?.has("chapter") == true -> result.optJSONArray("chapter")
                else -> null
            } ?: return@withContext emptyList()
            val out = mutableListOf<BibleEntity>()
            for (i in 0 until arr.length()) {
                val v = arr.optJSONObject(i) ?: continue
                val verseNum = v.optInt("verse", v.optInt("verseNumber", i + 1))
                val verseText = v.optString("text", v.optString("verseText", "")).trim()
                if (verseNum <= 0 || verseText.isBlank()) continue
                out.add(BibleEntity(bookId = bookId, chapter = chapter, verse = verseNum, text = verseText, summary = null, whatHappened = null, application = null))
            }
            val summary = result?.optString("summary", "") ?: ""
            if (summary.isNotBlank() && out.isNotEmpty()) {
                val first = out[0]
                out[0] = first.copy(summary = summary)
            }
            out.distinctBy { it.verse }.sortedBy { it.verse }
        } catch (e: Exception) {
            CrashReporter.bibleLog("WORKER FETCH FAILED bookId=$bookId chapter=$chapter error=${e.message}")
            emptyList()
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun refreshHighlightsNotes(bookId: Int, chapter: Int) {
        viewModelScope.launch {
            try { val h = dao.getHighlightsForChapter(bookId, chapter).first(); if (_state.value.bookId == bookId && _state.value.chapter == chapter) _highlights.value = h.associate { it.verse to Color(it.color) } } catch (e: Exception) { }
            try { val n = dao.getNotesForChapter(bookId, chapter).first(); if (_state.value.bookId == bookId && _state.value.chapter == chapter) _notes.value = n.associate { it.verse to it.noteText } } catch (e: Exception) { }
        }
    }

    private fun savePosition(bookId: Int, chapter: Int, targetVerse: Int?) {
        val key = Triple(bookId, chapter, targetVerse)
        if (savedKey == key) return
        savedKey = key
        preferences?.let { prefs ->
            viewModelScope.launch {
                runCatching { prefs.saveReadingPosition(bookId = bookId, chapter = chapter, verse = targetVerse ?: 1) }
            }
        }
    }

    fun saveHighlight(verse: Int, color: Color) {
        val s = _state.value
        _highlights.value = _highlights.value + (verse to color)
        viewModelScope.launch {
            try { dao.upsertHighlight(HighlightEntity(s.bookId, s.chapter, verse, color.toArgb())) }
            catch (e: Exception) { CrashReporter.bibleLog("SAVE HIGHLIGHT FAILED book=${s.bookName} chapter=${s.chapter} verse=$verse error=${e.message}"); CrashReporter.recordNonFatal("SaveHighlight", e) }
        }
    }

    fun removeHighlight(verse: Int) {
        val s = _state.value
        _highlights.value = _highlights.value - verse
        viewModelScope.launch {
            try { dao.deleteHighlight(s.bookId, s.chapter, verse) }
            catch (e: Exception) { CrashReporter.bibleLog("REMOVE HIGHLIGHT FAILED book=${s.bookName} chapter=${s.chapter} verse=$verse error=${e.message}"); CrashReporter.recordNonFatal("RemoveHighlight", e) }
        }
    }

    fun saveNote(verse: Int, text: String) {
        if (text.isBlank()) return
        val s = _state.value
        val bookId = s.bookId
        val chapter = s.chapter
        viewModelScope.launch {
            try {
                dao.upsertNote(NoteEntity(bookId = bookId, chapter = chapter, verse = verse, noteText = text, timestamp = System.currentTimeMillis()))
                if (_state.value.bookId == bookId && _state.value.chapter == chapter) _notes.value = _notes.value + (verse to text)
            } catch (e: Exception) { CrashReporter.bibleLog("SAVE NOTE FAILED book=${s.bookName} chapter=${s.chapter} verse=$verse error=${e.message}"); CrashReporter.recordNonFatal("SaveNote", e) }
        }
    }

    fun nextChapter() {
        val s = _state.value
        if (s.chapter < s.totalChapters) loadChapter(s.bookId, s.chapter + 1, null)
        else { val nextBookId = s.bookId + 1; if (nextBookId <= BookCatalog.totalBooks()) loadChapter(nextBookId, 1, null) }
    }

    fun previousChapter() {
        val s = _state.value
        if (s.chapter > 1) loadChapter(s.bookId, s.chapter - 1, null)
        else { val prevBookId = s.bookId - 1; if (prevBookId >= 1) loadChapter(prevBookId, BookCatalog.chapters(prevBookId), null) }
    }
}

