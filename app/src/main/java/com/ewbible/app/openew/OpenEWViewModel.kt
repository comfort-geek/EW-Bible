package com.ewbible.app.openew

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.CommentaryHelper
import com.ewbible.app.logcat.CrashReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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
    val isLoading: Boolean = false,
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
        get() = if (verseFrom == verseTo) {
            "$bookName $chapter:$verseFrom"
        } else {
            "$bookName $chapter:$verseFrom-$verseTo"
        }
}

private val VERSE_REF_REGEX =
    Regex("""^(.+?)\s+(\d+):(\d+)(?:-(\d+))?$""")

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

    // ---------------------------------------------------------
    // COMMENTARY CACHE
    // ---------------------------------------------------------

    private val commentaryCache =
        object : LinkedHashMap<Pair<Int, Int>, String>(8, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Pair<Int, Int>, String>
            ): Boolean = size > 4
        }

    private val commentaryCacheLock = Any()

    private fun getCachedCommentary(
        bookId: Int,
        chapter: Int
    ): String? {
        return synchronized(commentaryCacheLock) {
            commentaryCache[bookId to chapter]
        }
    }

    private fun cacheCommentary(
        bookId: Int,
        chapter: Int,
        html: String
    ) {
        synchronized(commentaryCacheLock) {
            commentaryCache[bookId to chapter] = html
        }
    }

    // ---------------------------------------------------------
    // VERSE CACHE
    // ---------------------------------------------------------

    private val verseCache =
        object : LinkedHashMap<String, String?>(128, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, String?>
            ): Boolean = size > 500
        }

    private val verseCacheLock = Any()

    // Shared requests prevent duplicate database queries.
    private val verseInFlight =
        HashMap<String, Deferred<String?>>()

    init {
        if (preferences == null) {
            loadChapter(1, 1)
        } else {
            viewModelScope.launch {
                try {
                    val last = preferences.getLastOpenEWReading()
                    loadChapter(
                        last?.bookId ?: 1,
                        last?.chapter ?: 1
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CrashReporter.recordNonFatal(
                        "Commentary-InitialPosition",
                        e
                    )
                    loadChapter(1, 1)
                }
            }
        }
    }

    // ---------------------------------------------------------
    // VERSE REFERENCE PARSING
    // ---------------------------------------------------------

    fun parseVerseRef(ref: String): ParsedVerseRef? {
        val cleaned = ref.trim()
            .replace(WHITESPACE_REGEX, " ")

        val match = VERSE_REF_REGEX.matchEntire(cleaned)
            ?: return null

        val bookPart = match.groupValues[1].trim()
        val chapter = match.groupValues[2].toIntOrNull()
            ?: return null
        val verseFrom = match.groupValues[3].toIntOrNull()
            ?: return null
        val verseTo = match.groupValues[4]
            .takeIf { it.isNotBlank() }
            ?.toIntOrNull() ?: verseFrom

        if (chapter < 1 || verseFrom < 1 || verseTo < verseFrom) {
            return null
        }

        val bookId = resolveBookId(bookPart) ?: return null

        if (!BookCatalog.isValid(bookId, chapter)) {
            return null
        }

        return ParsedVerseRef(
            bookId = bookId,
            bookName = BookCatalog.name(bookId),
            chapter = chapter,
            verseFrom = verseFrom,
            verseTo = verseTo
        )
    }

    private fun resolveBookId(bookPart: String): Int? {
        return BookCatalog.idOrNull(bookPart)
    }

    // ---------------------------------------------------------
    // VERSE CACHE ACCESS
    // ---------------------------------------------------------

    fun getCachedVerseText(ref: String): String? {
        return synchronized(verseCacheLock) {
            verseCache[ref]
        }
    }

    fun hasCachedVerseText(ref: String): Boolean {
        return synchronized(verseCacheLock) {
            verseCache.containsKey(ref)
        }
    }

    /**
     * Multiple callers requesting the same reference share
     * one database operation instead of returning null.
     */
    suspend fun getVerseText(ref: String): String? {

        lateinit var request: Deferred<String?>

        synchronized(verseCacheLock) {

            if (verseCache.containsKey(ref)) {
                return verseCache[ref]
            }

            val existing = verseInFlight[ref]

            if (existing != null) {
                request = existing
            } else {
                request = viewModelScope.async(
                    context = Dispatchers.IO,
                    start = CoroutineStart.LAZY
                ) {
                    try {
                        val parsed = parseVerseRef(ref)
                            ?: return@async null

                        val verses = dao.getVerseRange(
                            parsed.bookId,
                            parsed.chapter,
                            parsed.verseFrom,
                            parsed.verseTo
                        )

                        val text = if (verses.isEmpty()) {
                            null
                        } else {
                            verses.joinToString(" ") {
                                "${it.verse}. ${it.text}"
                            }
                        }

                        synchronized(verseCacheLock) {
                            verseCache[ref] = text
                        }

                        text

                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        CrashReporter.recordNonFatal(
                            "Commentary-VersePopup",
                            e
                        )
                        null
                    } finally {
                        synchronized(verseCacheLock) {
                            if (verseInFlight[ref] === request) {
                                verseInFlight.remove(ref)
                            }
                        }
                    }
                }

                verseInFlight[ref] = request
            }
        }

        request.start()
        return request.await()
    }

    // ---------------------------------------------------------
    // VERSE PRELOADING
    // ---------------------------------------------------------

    fun preloadVerseRefs(refs: List<String>) {
        if (refs.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            // Small batches avoid overwhelming Room.
            refs.distinct().chunked(4).forEach { batch ->

                batch.forEach { ref ->
                    try {
                        getVerseText(ref)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A failed preload should not stop other references.
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------
    // COMMENTARY CHAPTER LOADING
    // ---------------------------------------------------------

    fun loadChapter(bookId: Int, chapter: Int) {

        if (!BookCatalog.isValid(bookId, chapter)) {
            // Invalidate an older request before displaying the error.
            loadSeq.incrementAndGet()
            loadJob?.cancel()

            val error = IllegalArgumentException(
                "Invalid bookId=$bookId chapter=$chapter"
            )

            CrashReporter.bibleLog(
                "COMMENTARY LOAD FAILED - INVALID bookId=$bookId chapter=$chapter"
            )

            CrashReporter.recordNonFatal(
                "CommentaryLoad",
                error
            )

            _state.update {
                it.copy(
                    isLoading = false,
                    error = "Invalid book/chapter"
                )
            }

            return
        }

        val key = bookId to chapter
        val current = _state.value

        if (loadedKey == key &&
            current.bookId == bookId &&
            current.chapter == chapter &&
            current.html.isNotBlank() &&
            !current.isLoading
        ) {
            return
        }

        // FIXED: removed the guard that returned early when isLoading=true
        // on the initial Genesis 1 state. That guard caused the infinite spinner.

        val seq = loadSeq.incrementAndGet()

        // Cancel the previous chapter request.
        loadJob?.cancel()

        savePosition(bookId, chapter)

        val bookName = BookCatalog.name(bookId)
        val totalChapters = BookCatalog.chapters(bookId)

        // Cached commentary can be displayed immediately.
        // Also check CommentaryHelper cache: preloadNext fills that one,
        // so a preloaded chapter must not wait for a database query.
        val cached = getCachedCommentary(bookId, chapter)
            ?: CommentaryHelper.getCached(bookId, chapter)?.also {
                cacheCommentary(bookId, chapter, it)
            }

        if (!cached.isNullOrBlank()) {
            loadedKey = key

            _state.value = OpenEWState(
                bookId = bookId,
                bookName = bookName,
                chapter = chapter,
                totalChapters = totalChapters,
                html = cached,
                isLoading = false,
                error = null
            )

            preloadNext(bookId, chapter, totalChapters)
            return
        }

        loadedKey = null

        CrashReporter.setState(
            bookName,
            chapter,
            "Commentary",
            -1
        )

        CrashReporter.breadcrumb(
            "COMMENTARY: loading book=$bookName ($bookId) chapter=$chapter"
        )

        _state.value = OpenEWState(
            bookId = bookId,
            bookName = bookName,
            chapter = chapter,
            totalChapters = totalChapters,
            html = "",
            isLoading = true,
            error = null
        )

        loadJob = viewModelScope.launch {

            try {
                // Database retrieval runs on IO.
                val compressed = withContext(Dispatchers.IO) {
                    dao.getCommentaryCompressed(bookId, chapter)
                }

                if (loadSeq.get() != seq) return@launch

                if (compressed == null || compressed.isEmpty()) {
                    showMissingCommentary(
                        seq,
                        bookName,
                        chapter
                    )
                    return@launch
                }

                // Decompression / HTML generation runs off the main thread.
                val html = withContext(Dispatchers.Default) {
                    CommentaryHelper.getHtmlCommentary(
                        bookId,
                        chapter,
                        compressed
                    )
                }

                if (loadSeq.get() != seq) return@launch

                if (html.isBlank()) {
                    showMissingCommentary(
                        seq,
                        bookName,
                        chapter
                    )
                    return@launch
                }

                cacheCommentary(
                    bookId,
                    chapter,
                    html
                )

                loadedKey = key

                CrashReporter.bibleLog(
                    "COMMENTARY LOADED book=$bookName chapter=$chapter htmlChars=${html.length}"
                )

                if (loadSeq.get() == seq) {
                    _state.value = OpenEWState(
                        bookId = bookId,
                        bookName = bookName,
                        chapter = chapter,
                        totalChapters = totalChapters,
                        html = html,
                        isLoading = false,
                        error = null
                    )

                    preloadNext(
                        bookId,
                        chapter,
                        totalChapters
                    )
                }

            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {

                if (loadSeq.get() != seq) {
                    return@launch
                }

                CrashReporter.bibleLog(
                    "COMMENTARY LOAD FAILED book=$bookName ($bookId) chapter=$chapter error=${e.message}"
                )

                CrashReporter.recordNonFatal(
                    "CommentaryLoad",
                    e
                )

                _state.update {
                    if (loadSeq.get() == seq) {
                        it.copy(
                            isLoading = false,
                            html = "",
                            error = "Failed to load commentary: ${e.message ?: "Unknown error"}"
                        )
                    } else {
                        it
                    }
                }
            }
        }
    }

    private fun showMissingCommentary(
        seq: Int,
        bookName: String,
        chapter: Int
    ) {
        if (loadSeq.get() != seq) return

        loadedKey = null

        _state.update {
            if (loadSeq.get() == seq) {
                it.copy(
                    isLoading = false,
                    html = "",
                    error = "No commentary found for $bookName $chapter"
                )
            } else {
                it
            }
        }
    }

    // ---------------------------------------------------------
    // NEXT CHAPTER PRELOADING
    // ---------------------------------------------------------

    private fun preloadNext(
        bookId: Int,
        chapter: Int,
        totalChapters: Int
    ) {
        try {
            CommentaryHelper.preloadNext(
                scope = viewModelScope,
                currentBookId = bookId,
                currentChapter = chapter,
                totalChapters = totalChapters,
                loader = { nextBookId, nextChapter ->
                    withContext(Dispatchers.IO) {
                        dao.getCommentaryCompressed(
                            nextBookId,
                            nextChapter
                        )
                    }
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CrashReporter.bibleLog(
                "COMMENTARY PRELOAD FAILED bookId=$bookId chapter=$chapter error=${e.message}"
            )

            CrashReporter.recordNonFatal(
                "CommentaryPreload",
                e
            )
        }
    }

    // ---------------------------------------------------------
    // READING POSITION
    // ---------------------------------------------------------

    private fun savePosition(
        bookId: Int,
        chapter: Int
    ) {
        val key = bookId to chapter

        if (savedKey == key) return

        savedKey = key

        preferences?.let { prefs ->
            viewModelScope.launch {
                try {
                    prefs.saveOpenEWPosition(
                        bookId,
                        chapter
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Position saving should not interrupt reading.
                }
            }
        }
    }

    // ---------------------------------------------------------
    // CHAPTER NAVIGATION
    // ---------------------------------------------------------

    fun nextChapter() {
        val current = _state.value

        if (current.chapter < current.totalChapters) {
            loadChapter(
                current.bookId,
                current.chapter + 1
            )
        } else {
            val nextBookId = current.bookId + 1

            if (nextBookId <= BookCatalog.totalBooks()) {
                loadChapter(nextBookId, 1)
            }
        }
    }

    fun previousChapter() {
        val current = _state.value

        if (current.chapter > 1) {
            loadChapter(
                current.bookId,
                current.chapter - 1
            )
        } else {
            val previousBookId = current.bookId - 1

            if (previousBookId >= 1) {
                loadChapter(
                    previousBookId,
                    BookCatalog.chapters(previousBookId)
                )
            }
        }
    }

    override fun onCleared() {
        loadSeq.incrementAndGet()
        loadJob?.cancel()

        synchronized(verseCacheLock) {
            verseInFlight.values.forEach { it.cancel() }
            verseInFlight.clear()
        }

        super.onCleared()
    }
}
