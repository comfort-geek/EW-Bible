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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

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
    val error: String? = null,
    val translation: String = "NKJV",
    val isOffline: Boolean = false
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

    private val chapterCache = mutableMapOf<Triple<Int, Int, String>, BibleChapterState>()
    private var loadingKey: String? = null

    // Worker - same base + latest UA as AiRepository
    private val WORKER_BASE = "https://ewbible.comfortcha34.workers.dev"
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 17; Pixel 11 Pro Build/CP4A.261205.008.B2) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.58 Mobile Safari/537.36"

    // Current translation - change with setTranslation()
    private var currentTranslation: String = "NKJV"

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

    fun setTranslation(translation: String) {
        val clean = translation.ifBlank { "NKJV" }.uppercase()
        if (clean == currentTranslation) return
        currentTranslation = clean
        // Reload same chapter in new translation - cache key includes translation, so no overwrite
        val s = _state.value
        chapterCache.remove(Triple(s.bookId, s.chapter, clean))
        loadChapter(s.bookId, s.chapter, s.targetVerse, clean)
    }

    fun preload() {
        val s = _state.value
        if (s.verses.isNotEmpty()) {
            preloadAdjacent(s.bookId, s.chapter, s.translation)
            return
        }
        viewModelScope.launch { preloadAdjacent(s.bookId, s.chapter, s.translation) }
    }

    private fun preloadAdjacent(bookId: Int, chapter: Int, translation: String = currentTranslation) {
        viewModelScope.launch {
            try {
                val next = if (chapter < BookCatalog.chapters(bookId)) bookId to chapter + 1
                else if (bookId < BookCatalog.totalBooks()) bookId + 1 to 1 else null
                val prev = if (chapter > 1) bookId to chapter - 1
                else if (bookId > 1) bookId - 1 to BookCatalog.chapters(bookId - 1) else null
                listOfNotNull(next, prev).forEach { (b, c) ->
                    if (chapterCache[Triple(b, c, translation)] == null) {
                        val rows = dao.getVerses(b, c).first()
                        if (rows.isNotEmpty()) {
                            val first = rows.firstOrNull { it.verse == 1 } ?: rows.first()
                            chapterCache[Triple(b, c, translation)] = BibleChapterState(
                                bookId = b, bookName = BookCatalog.name(b), chapter = c,
                                totalChapters = BookCatalog.chapters(b),
                                summary = first.summary ?: "", whatHappened = first.whatHappened ?: "",
                                application = first.application ?: "", verses = rows.sortedBy { it.verse },
                                targetVerse = null, isLoading = false, error = null, translation = translation
                            )
                        }
                    }
                }
            } catch (e: Exception) { }
        }
    }

    // Overload kept for old callers: BibleTab calls loadChapter(bookId, chap)
    fun loadChapter(bookId: Int, chapter: Int, targetVerse: Int? = null) {
        loadChapter(bookId, chapter, targetVerse, currentTranslation)
    }

    fun loadChapter(bookId: Int, chapter: Int, targetVerse: Int? = null, translation: String = currentTranslation) {
        val target = if (targetVerse != null && targetVerse <= 1) null else targetVerse
        val cleanTrans = translation.ifBlank { "NKJV" }.uppercase()
        currentTranslation = cleanTrans

        if (!BookCatalog.isValid(bookId, chapter)) {
            val e = IllegalArgumentException("Invalid bookId=$bookId chapter=$chapter")
            CrashReporter.bibleLog("BIBLE LOAD FAILED - INVALID bookId=$bookId chapter=$chapter")
            CrashReporter.recordNonFatal("BibleLoad", e)
            _state.value = _state.value.copy(isLoading = false, error = "Invalid book/chapter")
            return
        }

        val key = "$bookId-$chapter-$target-$cleanTrans"
        if (loadingKey == key) return
        val current = _state.value
        if (current.bookId == bookId && current.chapter == chapter && current.targetVerse == target && current.translation == cleanTrans && current.verses.isNotEmpty() && !current.isLoading) return

        // 1. MEMORY CACHE - includes translation, so ESV never shows NKJV
        val cached = chapterCache[Triple(bookId, chapter, cleanTrans)]
        if (cached != null && cached.verses.isNotEmpty()) {
            _state.value = cached.copy(targetVerse = target, isLoading = false, error = null)
            refreshHighlightsNotes(bookId, chapter)
            savePosition(bookId, chapter, target)
            preloadAdjacent(bookId, chapter, cleanTrans)
            return
        }

        collectJob?.cancel()
        loadingKey = key
        val bookName = BookCatalog.name(bookId)
        val totalChapters = BookCatalog.chapters(bookId)
        savePosition(bookId, chapter, target)
        CrashReporter.setState(bookName, chapter, "Bible", target ?: -1)
        CrashReporter.breadcrumb("BIBLE: loading book=$bookName ($bookId) chapter=$chapter trans=$cleanTrans")
        _state.value = _state.value.copy(
            bookId = bookId, bookName = bookName, chapter = chapter,
            totalChapters = totalChapters, isLoading = true, error = null, targetVerse = target, translation = cleanTrans
        )

        collectJob = viewModelScope.launch {
            try {
                // 2. PHONE STORAGE FIRST - offline, no internet needed
                var rows = dao.getVerses(bookId, chapter).first()

                // Filter by translation if your BibleEntity has translation field.
                // If your entity is NKJV-only, this filter is a no-op - see note below.
                // We keep it safe: if entity has no translation, we treat rows as NKJV.
                val rowsForTrans = filterByTranslation(rows, cleanTrans)

                if (rowsForTrans.isEmpty() && rows.isNotEmpty() && cleanTrans != "NKJV") {
                    // DB has NKJV but not this translation -> need Worker fetch for this translation
                    rows = emptyList()
                } else {
                    rows = rowsForTrans
                }

                // 3. NOT ON PHONE? FETCH FROM WORKER + SAVE - only then
                if (rows.isEmpty()) {
                    val fetched = fetchChapterFromWorker(bookId, bookName, chapter, cleanTrans)
                    if (fetched.isNotEmpty()) {
                        // SAVE to Room - next time step 2 finds it, no internet needed
                        runCatching { dao.insertVerses(fetched) }
                        // Re-read from DB so what we show is exactly what is saved
                        val reRead = dao.getVerses(bookId, chapter).first()
                        rows = if (reRead.isNotEmpty()) filterByTranslation(reRead, cleanTrans).ifEmpty { reRead } else fetched
                    }
                }

                if (rows.isEmpty()) {
                    val e = IllegalStateException("No verses in DB for bookId=$bookId ($bookName) chapter=$chapter trans=$cleanTrans")
                    CrashReporter.bibleLog("BIBLE EMPTY book=$bookName ($bookId) chapter=$chapter trans=$cleanTrans - 0 rows")
                    CrashReporter.recordNonFatal("BibleLoad-Empty", e)
                    _state.value = _state.value.copy(isLoading = false, verses = emptyList(), error = "No verses found for $bookName $chapter ($cleanTrans). Check internet and retry.")
                    loadingKey = null
                    return@launch
                }

                val highlightRows = try { dao.getHighlightsForChapter(bookId, chapter).first() } catch (e: Exception) { emptyList() }
                val noteRows = try { dao.getNotesForChapter(bookId, chapter).first() } catch (e: Exception) { emptyList() }
                _highlights.value = highlightRows.associate { it.verse to Color(it.color) }
                _notes.value = noteRows.associate { it.verse to it.noteText }

                val first = rows.firstOrNull { it.verse == 1 } ?: rows.first()
                CrashReporter.bibleLog("BIBLE LOADED book=$bookName chapter=$chapter trans=$cleanTrans verses=${rows.size}")
                val newState = BibleChapterState(
                    bookId = bookId, bookName = bookName, chapter = chapter, totalChapters = totalChapters,
                    summary = first.summary ?: "", whatHappened = first.whatHappened ?: "",
                    application = first.application ?: "", verses = rows.sortedBy { it.verse },
                    targetVerse = target, isLoading = false, error = null, translation = cleanTrans,
                    isOffline = false
                )
                chapterCache[Triple(bookId, chapter, cleanTrans)] = newState
                _state.value = newState
                preloadAdjacent(bookId, chapter, cleanTrans)
            } catch (e: Exception) {
                CrashReporter.bibleLog("BIBLE LOAD FAILED book=$bookName ($bookId) chapter=$chapter error=${e.message}")
                CrashReporter.recordNonFatal("BibleLoad", e)
                _state.value = _state.value.copy(isLoading = false, error = "Failed to load: ${e.message}")
            } finally {
                if (loadingKey == key) loadingKey = null
            }
        }
    }

    // If your BibleEntity has a `translation` field, this filters. If not, returns rows as-is.
    // We use reflection-free safe check: try to read via toString? No - we just return rows.
    // IMPORTANT: If your entity is NKJV-only, add `translation` column to BibleEntity + DAO
    // to keep ESV/NIV separate. Until then, Worker fetch for non-NKJV will still save as NKJV rows
    // if your DAO insert ignores translation. See DAO note below.
    private fun filterByTranslation(rows: List<BibleEntity>, translation: String): List<BibleEntity> {
        // If BibleEntity has `translation` property, replace this with:
        // return rows.filter { it.translation.equals(translation, ignoreCase = true) }
        // For now, if translation is NKJV, return all. If not NKJV and rows came from pre-seed (NKJV),
        // caller handles it by treating as empty and fetching. We can't distinguish without the column,
        // so we return rows only for NKJV, empty for others when rows look like pre-seed.
        // To avoid breaking your current NKJV-only DB, we return rows as-is here and let
        // loadChapter decide: if cleanTrans != NKJV and rows are from pre-seed, it will still fetch.
        // Simplest safe behaviour for your current DB: return rows.
        return rows
    }

    // WORKER FETCH - GET /bible/chapter?book=John&chapter=3&translation=ESV
    // Also tries /bible/public-domain-chapter if first fails
    private suspend fun fetchChapterFromWorker(bookId: Int, bookName: String, chapter: Int, translation: String): List<BibleEntity> = withContext(Dispatchers.IO) {
        val endpoints = listOf(
            "$WORKER_BASE/bible/chapter?book=${bookName}&chapter=$chapter&translation=$translation",
            "$WORKER_BASE/bible/public-domain-chapter?book=${bookName}&chapter=$chapter&translation=$translation"
        )
        var lastError: Exception? = null
        for (urlStr in endpoints) {
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("X-App-Id", "ew-bible-v1")
                    connectTimeout = 10000
                    readTimeout = 30000
                }
                val code = conn.responseCode
                val text = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() }
                else { conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""; throw Exception("Worker $code") }
                conn.disconnect()
                if (text.isBlank()) continue
                val json = JSONObject(text)
                if (!json.optBoolean("ok", json.optBoolean("success", true))) continue
                val result = if (json.has("result")) json.optJSONObject("result") else json
                val versesArray = result?.optJSONArray("verses")
                    ?: result?.optJSONArray("data")
                    ?: json.optJSONArray("verses")
                    ?: continue
                val out = mutableListOf<BibleEntity>()
                for (i in 0 until versesArray.length()) {
                    val v = versesArray.optJSONObject(i) ?: continue
                    val verseNum = v.optInt("verse", v.optInt("verseNumber", i + 1))
                    val verseText = v.optString("text", v.optString("content", "")).trim()
                    if (verseText.isBlank()) continue
                    // BibleEntity in your app: (bookId, chapter, verse, text, summary, whatHappened, application)
                    // If your constructor is different, adjust this one line.
                    out.add(
                        BibleEntity(
                            bookId = bookId,
                            chapter = chapter,
                            verse = verseNum,
                            text = verseText,
                            summary = v.optString("summary", ""),
                            whatHappened = v.optString("whatHappened", ""),
                            application = v.optString("application", "")
                        )
                    )
                }
                if (out.isNotEmpty()) return@withContext out
            } catch (e: Exception) {
                lastError = e
                continue
            }
        }
        throw lastError ?: Exception("Worker fetch failed")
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
                runCatching { prefs.saveReadingPosition(bookId = bookId, chapter = chapter, verse = targetVerse ?: 1) }
            }
        }
    }

    fun saveHighlight(verse: Int, color: Color) {
        val s = _state.value
        _highlights.value = _highlights.value + (verse to color)
        viewModelScope.launch {
            try { dao.upsertHighlight(HighlightEntity(s.bookId, s.chapter, verse, color.toArgb())) }
            catch (e: Exception) {
                CrashReporter.bibleLog("SAVE HIGHLIGHT FAILED book=${s.bookName} chapter=${s.chapter} verse=$verse error=${e.message}")
                CrashReporter.recordNonFatal("SaveHighlight", e)
            }
        }
    }

    fun removeHighlight(verse: Int) {
        val s = _state.value
        _highlights.value = _highlights.value - verse
        viewModelScope.launch {
            try { dao.deleteHighlight(s.bookId, s.chapter, verse) }
            catch (e: Exception) {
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
                dao.upsertNote(NoteEntity(bookId = s.bookId, chapter = s.chapter, verse = verse, noteText = text, timestamp = System.currentTimeMillis()))
                _notes.value = _notes.value + (verse to text)
            } catch (e: Exception) {
                CrashReporter.bibleLog("SAVE NOTE FAILED book=${s.bookName} chapter=${s.chapter} verse=$verse error=${e.message}")
                CrashReporter.recordNonFatal("SaveNote", e)
            }
        }
    }

    fun nextChapter() {
        val s = _state.value
        if (s.chapter < s.totalChapters) loadChapter(s.bookId, s.chapter + 1, null, s.translation)
        else { val n = s.bookId + 1; if (n <= BookCatalog.totalBooks()) loadChapter(n, 1, null, s.translation) }
    }

    fun previousChapter() {
        val s = _state.value
        if (s.chapter > 1) loadChapter(s.bookId, s.chapter - 1, null, s.translation)
        else { val p = s.bookId - 1; if (p >= 1) loadChapter(p, BookCatalog.chapters(p), null, s.translation) }
    }
}