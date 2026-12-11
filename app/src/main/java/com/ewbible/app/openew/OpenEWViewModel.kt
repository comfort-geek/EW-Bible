package com.ewbible.app.openew

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.preferences.AppPreferences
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
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicInteger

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

private val VERSE_REF_REGEX = Regex("""^(.+?)\s+(\d+):(\d+)(?:-(\d+))?$""")
private val WHITESPACE_REGEX = Regex("\\s+")

class OpenEWViewModel(
    private val dao: BibleDao,
    private val preferences: AppPreferences? = null
) : ViewModel() {

    private val _state = MutableStateFlow(OpenEWState())
    val state: StateFlow<OpenEWState> = _state

    private var loadJob: Job? = null
    private val loadSeq = AtomicInteger(0)
    private var loadedKey: Pair<Int, Int>? = null
    private var savedKey: Pair<Int, Int>? = null
    private var preloadJob: Job? = null

    private val verseCache = object : LinkedHashMap<String, String?>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>): Boolean {
            return size > 500
        }
    }
    private val verseCacheLock = Any()
    private val verseInFlight = HashSet<String>()

    init {
        if (preferences == null) {
            loadChapter(1, 1)
        } else {
            viewModelScope.launch {
                val last = runCatching { preferences.getLastOpenEWReading() }.getOrNull()
                loadChapter(last?.bookId ?: 1, last?.chapter ?: 1)
            }
        }
    }

    fun parseVerseRef(ref: String): ParsedVerseRef? {
        val cleaned = ref.trim().replace(WHITESPACE_REGEX, " ")
        val match = VERSE_REF_REGEX.find(cleaned) ?: return null
        val bookPart = match.groupValues[1].trim()
        val chapter = match.groupValues[2].toIntOrNull() ?: return null
        val verseFrom = match.groupValues[3].toIntOrNull() ?: return null
        val verseTo = match.groupValues[4].toIntOrNull() ?: verseFrom
        if (verseTo < verseFrom) return null
        val bookId = resolveBookId(bookPart) ?: return null
        if (!BookCatalog.isValid(bookId, chapter)) return null
        val bookName = BookCatalog.name(bookId)
        return ParsedVerseRef(bookId, bookName, chapter, verseFrom, verseTo)
    }

    private fun resolveBookId(bookPart: String): Int? = BookCatalog.idOrNull(bookPart)

    fun getCachedVerseText(ref: String): String? {
        synchronized(verseCacheLock) {
            if (verseCache.containsKey(ref)) return verseCache[ref]
        }
        return null
    }

    fun hasCachedVerseText(ref: String): Boolean {
        synchronized(verseCacheLock) { return verseCache.containsKey(ref) }
    }

    suspend fun getVerseText(ref: String): String? {
        synchronized(verseCacheLock) {
            if (verseCache.containsKey(ref)) return verseCache[ref]
            if (verseInFlight.contains(ref)) return null
            verseInFlight.add(ref)
        }
        return try {
            val parsed = parseVerseRef(ref) ?: return null
            val verses = withContext(Dispatchers.IO) {
                dao.getVerseRange(parsed.bookId, parsed.chapter, parsed.verseFrom, parsed.verseTo)
            }
            val text = if (verses.isEmpty()) null else verses.joinToString(" ") { "${it.verse}. ${it.text}" }
            synchronized(verseCacheLock) {
                verseInFlight.remove(ref)
                verseCache[ref] = text
            }
            text
        } catch (e: Exception) {
            synchronized(verseCacheLock) { verseInFlight.remove(ref) }
            CrashReporter.recordNonFatal("Commentary-VersePopup", e)
            null
        }
    }

    fun preloadVerseRefs(refs: List<String>) {
        if (refs.isEmpty()) return
        preloadJob?.cancel()
        preloadJob = viewModelScope.launch(Dispatchers.IO) {
            for (ref in refs.distinct()) {
                synchronized(verseCacheLock) {
                    if (verseCache.containsKey(ref) || verseInFlight.contains(ref)) continue
                    verseInFlight.add(ref)
                }
                try {
                    val parsed = parseVerseRef(ref) ?: continue
                    val verses = dao.getVerseRange(parsed.bookId, parsed.chapter, parsed.verseFrom, parsed.verseTo)
                    val text = if (verses.isEmpty()) null else verses.joinToString(" ") { "${it.verse}. ${it.text}" }
                    synchronized(verseCacheLock) {
                        verseInFlight.remove(ref)
                        verseCache[ref] = text
                    }
                } catch (_: Exception) {
                    synchronized(verseCacheLock) { verseInFlight.remove(ref) }
                }
            }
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
        val key = bookId to chapter
        val current = _state.value
        if (loadedKey == key && current.bookId == bookId && current.chapter == chapter && current.html.isNotBlank() && !current.isLoading) return
        val seq = loadSeq.incrementAndGet()
        if (savedKey != key) {
            savedKey = key
            preferences?.let { prefs ->
                viewModelScope.launch {
                    runCatching { prefs.saveOpenEWPosition(bookId, chapter) }
                }
            }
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
                val html: String? = withContext(Dispatchers.IO) {
                    val compressed = dao.getCommentaryCompressed(bookId, chapter)
                    if (compressed == null || compressed.isEmpty()) return@withContext null
                    val decoded = CommentaryHelper.getHtmlCommentary(bookId, chapter, compressed)
                    if (decoded.isBlank()) null else decoded
                }
                if (loadSeq.get() != seq) return@launch
                if (html == null) {
                    loadedKey = null
                    _state.update { it.copy(isLoading = false, html = "", error = "No commentary found for $bookName $chapter") }
                    return@launch
                }
                CrashReporter.bibleLog("COMMENTARY LOADED book=$bookName chapter=$chapter htmlChars=${html.length}")
                loadedKey = key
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
                if (loadSeq.get() != seq) return@launch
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

