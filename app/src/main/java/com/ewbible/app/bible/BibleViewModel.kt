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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    val isLoading: Boolean = false,
    val error: String? = null
)

class BibleViewModel(
    private val dao: BibleDao,
    private val preferences: AppPreferences? = null,
    loadInitialChapter: Boolean = true
) : ViewModel() {

    private val _state = MutableStateFlow(BibleChapterState(isLoading = true))
    val state: StateFlow<BibleChapterState> = _state

    private val _highlights = MutableStateFlow<Map<Int, Color>>(emptyMap())
    val highlights: StateFlow<Map<Int, Color>> = _highlights

    private val _notes = MutableStateFlow<Map<Int, String>>(emptyMap())
    val notes: StateFlow<Map<Int, String>> = _notes

    private var collectJob: Job? = null
    private var preloadJob: Job? = null

    private val chapterCache =
        object : LinkedHashMap<Pair<Int, Int>, BibleChapterState>(16, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Pair<Int, Int>, BibleChapterState>
            ): Boolean = size > 12
        }

    private val chapterCacheLock = Any()
    private val preloadInFlight = HashSet<Pair<Int, Int>>()
    private val loadSeq = AtomicInteger(0)

    private var savedKey: Triple<Int, Int, Int?>? = null

    private val workerBase = "https://ewbible.comfortcha34.workers.dev"

    private val userAgent =
        "Mozilla/5.0 (Linux; Android 17; Pixel 11 Pro Build/CP4A.261205.008.B2) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.58 Mobile Safari/537.36"

    init {
        if (loadInitialChapter) {
            viewModelScope.launch {
                var bookId = 1
                var chapter = 1
                var verse: Int? = null

                try {
                    preferences?.let { prefs ->
                        val savedBookName = prefs.lastBook.first()
                        val savedChapter = prefs.lastChapter.first()
                        val savedVerse = prefs.lastVerse.first()

                        val found = BookCatalog.books.firstOrNull {
                            it.name == savedBookName
                        }

                        if (found != null &&
                            BookCatalog.isValid(found.id, savedChapter)
                        ) {
                            bookId = found.id
                            chapter = savedChapter
                            verse = if (savedVerse > 1) savedVerse else null
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Use Genesis 1 when saved position cannot be read.
                }

                loadChapter(bookId, chapter, verse)
            }
        }
    }

    // ---------------------------------------------------------
    // CHAPTER CACHE
    // ---------------------------------------------------------

    private fun getCachedChapter(
        bookId: Int,
        chapter: Int
    ): BibleChapterState? {
        return synchronized(chapterCacheLock) {
            chapterCache[bookId to chapter]
        }
    }

    private fun cacheChapter(chapter: BibleChapterState) {
        synchronized(chapterCacheLock) {
            chapterCache[chapter.bookId to chapter.chapter] = chapter
        }
    }

    private fun buildChapterState(
        bookId: Int,
        chapter: Int,
        rows: List<BibleEntity>,
        targetVerse: Int? = null
    ): BibleChapterState {
        val sortedRows = rows
            .distinctBy { it.verse }
            .sortedBy { it.verse }

        val first = sortedRows.firstOrNull { it.verse == 1 }
            ?: sortedRows.first()

        return BibleChapterState(
            bookId = bookId,
            bookName = BookCatalog.name(bookId),
            chapter = chapter,
            totalChapters = BookCatalog.chapters(bookId),
            summary = first.summary.orEmpty(),
            whatHappened = first.whatHappened.orEmpty(),
            application = first.application.orEmpty(),
            verses = sortedRows,
            targetVerse = targetVerse,
            isLoading = false,
            error = null
        )
    }

    // ---------------------------------------------------------
    // INITIAL PRELOAD
    // ---------------------------------------------------------

    fun preload() {
        val current = _state.value
        preloadAdjacent(current.bookId, current.chapter)
    }

    private fun preloadAdjacent(bookId: Int, chapter: Int) {
        preloadJob?.cancel()

        preloadJob = viewModelScope.launch {
            val next = if (chapter < BookCatalog.chapters(bookId)) {
                bookId to chapter + 1
            } else if (bookId < BookCatalog.totalBooks()) {
                bookId + 1 to 1
            } else {
                null
            }

            val previous = if (chapter > 1) {
                bookId to chapter - 1
            } else if (bookId > 1) {
                bookId - 1 to BookCatalog.chapters(bookId - 1)
            } else {
                null
            }

            val keys = listOfNotNull(next, previous).distinct()

            coroutineScope {
                keys.map { key ->
                    async {
                        preloadOne(key.first, key.second)
                    }
                }.forEach { it.await() }
            }
        }
    }

    private suspend fun preloadOne(bookId: Int, chapter: Int) {
        val key = bookId to chapter

        val shouldLoad = synchronized(chapterCacheLock) {
            if (chapterCache.containsKey(key) ||
                !preloadInFlight.add(key)
            ) {
                false
            } else {
                true
            }
        }

        if (!shouldLoad) return

        try {
            val rows = dao.getVerses(bookId, chapter).first()

            if (rows.isNotEmpty()) {
                cacheChapter(
                    buildChapterState(bookId, chapter, rows)
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CrashReporter.bibleLog(
                "BIBLE PRELOAD FAILED bookId=$bookId chapter=$chapter error=${e.message}"
            )
        } finally {
            synchronized(chapterCacheLock) {
                preloadInFlight.remove(key)
            }
        }
    }

    // ---------------------------------------------------------
    // LOAD CHAPTER
    // ---------------------------------------------------------

    fun loadChapter(
        bookId: Int,
        chapter: Int,
        targetVerse: Int? = null
    ) {
        val target = if (targetVerse != null && targetVerse <= 1) {
            null
        } else {
            targetVerse
        }

        if (!BookCatalog.isValid(bookId, chapter)) {
            loadSeq.incrementAndGet()
            collectJob?.cancel()

            val error = IllegalArgumentException(
                "Invalid bookId=$bookId chapter=$chapter"
            )

            CrashReporter.bibleLog(
                "BIBLE LOAD FAILED - INVALID bookId=$bookId chapter=$chapter"
            )
            CrashReporter.recordNonFatal("BibleLoad", error)

            _state.update {
                it.copy(
                    isLoading = false,
                    error = "Invalid book/chapter"
                )
            }
            return
        }

        val current = _state.value

        if (current.bookId == bookId &&
            current.chapter == chapter &&
            current.targetVerse == target &&
            current.verses.isNotEmpty() &&
            !current.isLoading
        ) {
            return
        }

        // FIX: Removed the second guard that checked `current.isLoading` alone.
        // That guard blocked the very first load, because the initial state
        // is Genesis 1 with isLoading=true, so loadChapter() returned early
        // and never actually loaded anything.

        // Every navigation request invalidates older requests.
        val seq = loadSeq.incrementAndGet()

        collectJob?.cancel()

        val bookName = BookCatalog.name(bookId)
        val totalChapters = BookCatalog.chapters(bookId)

        savePosition(bookId, chapter, target)

        // Prevent previous chapter annotations from flashing.
        _highlights.value = emptyMap()
        _notes.value = emptyMap()

        val cached = getCachedChapter(bookId, chapter)

        if (cached != null && cached.verses.isNotEmpty()) {
            _state.value = cached.copy(
                targetVerse = target,
                isLoading = false,
                error = null
            )

            refreshHighlightsNotes(bookId, chapter)
            preloadAdjacent(bookId, chapter)
            return
        }

        CrashReporter.setState(
            bookName,
            chapter,
            "Bible",
            target ?: -1
        )

        CrashReporter.breadcrumb(
            "BIBLE: loading book=$bookName ($bookId) chapter=$chapter"
        )

        _state.value = BibleChapterState(
            bookId = bookId,
            bookName = bookName,
            chapter = chapter,
            totalChapters = totalChapters,
            targetVerse = target,
            isLoading = true
        )

        collectJob = viewModelScope.launch {
            try {
                var rows = dao.getVerses(bookId, chapter).first()

                // Fetch from Worker only when local database is empty.
                if (rows.isEmpty()) {
                    CrashReporter.bibleLog(
                        "BIBLE EMPTY locally book=$bookName ($bookId) chapter=$chapter - trying Worker"
                    )

                    val fetched = fetchChapterFromWorker(bookId, chapter)

                    if (loadSeq.get() != seq) return@launch

                    if (fetched.isNotEmpty()) {
                        dao.insertVerses(fetched)
                        rows = dao.getVerses(bookId, chapter).first()

                        if (rows.isEmpty()) {
                            rows = fetched
                        }

                        CrashReporter.bibleLog(
                            "BIBLE SAVED from Worker book=$bookName chapter=$chapter verses=${rows.size}"
                        )
                    }
                }

                if (loadSeq.get() != seq) return@launch

                if (rows.isEmpty()) {
                    val error = IllegalStateException(
                        "No verses in DB for bookId=$bookId ($bookName) chapter=$chapter"
                    )

                    CrashReporter.bibleLog(
                        "BIBLE EMPTY book=$bookName ($bookId) chapter=$chapter - 0 rows from DB + Worker"
                    )
                    CrashReporter.recordNonFatal(
                        "BibleLoad-Empty",
                        error
                    )

                    _state.update {
                        if (loadSeq.get() == seq) {
                            it.copy(
                                isLoading = false,
                                error = "No verses found for $bookName $chapter. Check internet and retry."
                            )
                        } else {
                            it
                        }
                    }
                    return@launch
                }

                // Load annotations concurrently.
                val (highlightRows, noteRows) = coroutineScope {
                    val highlightsDeferred = async {
                        loadHighlights(bookId, chapter)
                    }

                    val notesDeferred = async {
                        loadNotes(bookId, chapter)
                    }

                    highlightsDeferred.await() to notesDeferred.await()
                }

                if (loadSeq.get() != seq) return@launch

                _highlights.value = highlightRows.associate {
                    it.verse to Color(it.color)
                }

                _notes.value = noteRows.associate {
                    it.verse to it.noteText
                }

                val newState = buildChapterState(
                    bookId,
                    chapter,
                    rows,
                    target
                )

                cacheChapter(newState)

                CrashReporter.bibleLog(
                    "BIBLE LOADED book=$bookName chapter=$chapter verses=${newState.verses.size}"
                )

                if (loadSeq.get() == seq) {
                    _state.value = newState
                    preloadAdjacent(bookId, chapter)
                }

            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (loadSeq.get() != seq) return@launch

                CrashReporter.bibleLog(
                    "BIBLE LOAD FAILED book=$bookName ($bookId) chapter=$chapter error=${e.message}"
                )
                CrashReporter.recordNonFatal("BibleLoad", e)

                _state.update {
                    if (loadSeq.get() == seq) {
                        it.copy(
                            isLoading = false,
                            error = "Failed to load: ${e.message ?: "Unknown error"}"
                        )
                    } else {
                        it
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------
    // HIGHLIGHTS AND NOTES LOADING
    // ---------------------------------------------------------

    private suspend fun loadHighlights(
        bookId: Int,
        chapter: Int
    ): List<HighlightEntity> {
        return try {
            dao.getHighlightsForChapter(bookId, chapter).first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun loadNotes(
        bookId: Int,
        chapter: Int
    ): List<NoteEntity> {
        return try {
            dao.getNotesForChapter(bookId, chapter).first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun refreshHighlightsNotes(
        bookId: Int,
        chapter: Int
    ) {
        viewModelScope.launch {
            try {
                val (highlightRows, noteRows) = coroutineScope {
                    val h = async {
                        loadHighlights(bookId, chapter)
                    }

                    val n = async {
                        loadNotes(bookId, chapter)
                    }

                    h.await() to n.await()
                }

                val current = _state.value

                if (current.bookId == bookId &&
                    current.chapter == chapter
                ) {
                    _highlights.value = highlightRows.associate {
                        it.verse to Color(it.color)
                    }

                    _notes.value = noteRows.associate {
                        it.verse to it.noteText
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Annotation refresh must not interrupt Bible reading.
            }
        }
    }

    // ---------------------------------------------------------
    // CLOUDFLARE WORKER
    // ---------------------------------------------------------

    private suspend fun fetchChapterFromWorker(
        bookId: Int,
        chapter: Int
    ): List<BibleEntity> = withContext(Dispatchers.IO) {

        var connection: HttpURLConnection? = null

        try {
            val bookName = BookCatalog.name(bookId)

            val encodedBook = URLEncoder.encode(
                bookName,
                "UTF-8"
            )

            val url = URL(
                "$workerBase/bible/chapter" +
                    "?book=$encodedBook" +
                    "&bookId=$bookId" +
                    "&chapter=$chapter" +
                    "&translation=NKJV"
            )

            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"

                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-App-Id", "ew-bible-v1")

                connectTimeout = 8000
                readTimeout = 15000

                instanceFollowRedirects = true
                useCaches = false
            }

            val responseCode = connection.responseCode

            val responseText = if (responseCode in 200..299) {
                connection.inputStream.bufferedReader().use {
                    it.readText()
                }
            } else {
                connection.errorStream?.bufferedReader()?.use {
                    it.readText()
                }

                CrashReporter.bibleLog(
                    "WORKER HTTP ERROR code=$responseCode bookId=$bookId chapter=$chapter"
                )

                return@withContext emptyList()
            }

            if (responseText.isBlank()) {
                return@withContext emptyList()
            }

            val json = JSONObject(responseText)

            if (json.has("ok") &&
                !json.optBoolean("ok", false) &&
                !json.optBoolean("success", false)
            ) {
                return@withContext emptyList()
            }

            val result = json.optJSONObject("result") ?: json

            val versesArray = when {
                result.has("verses") ->
                    result.optJSONArray("verses")

                json.has("verses") ->
                    json.optJSONArray("verses")

                result.has("chapter") ->
                    result.optJSONArray("chapter")

                else -> null
            } ?: return@withContext emptyList()

            val output = ArrayList<BibleEntity>(
                versesArray.length()
            )

            for (index in 0 until versesArray.length()) {
                val verseObject = versesArray.optJSONObject(index)
                    ?: continue

                val verseNumber = verseObject.optInt(
                    "verse",
                    verseObject.optInt("verseNumber", index + 1)
                )

                val verseText = verseObject.optString(
                    "text",
                    verseObject.optString("verseText", "")
                ).trim()

                if (verseNumber <= 0 || verseText.isBlank()) {
                    continue
                }

                output.add(
                    BibleEntity(
                        bookId = bookId,
                        chapter = chapter,
                        verse = verseNumber,
                        text = verseText,
                        summary = null,
                        whatHappened = null,
                        application = null
                    )
                )
            }

            val summary = result.optString("summary", "")

            if (summary.isNotBlank() && output.isNotEmpty()) {
                output[0] = output[0].copy(
                    summary = summary
                )
            }

            output
                .distinctBy { it.verse }
                .sortedBy { it.verse }

        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CrashReporter.bibleLog(
                "WORKER FETCH FAILED bookId=$bookId chapter=$chapter error=${e.message}"
            )

            emptyList()
        } finally {
            connection?.disconnect()
        }
    }

    // ---------------------------------------------------------
    // READING POSITION
    // ---------------------------------------------------------

    private fun savePosition(
        bookId: Int,
        chapter: Int,
        targetVerse: Int?
    ) {
        val key = Triple(bookId, chapter, targetVerse)

        if (savedKey == key) return

        savedKey = key

        preferences?.let { prefs ->
            viewModelScope.launch {
                try {
                    prefs.saveReadingPosition(
                        bookId = bookId,
                        chapter = chapter,
                        verse = targetVerse ?: 1
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Reading position saving must not block navigation.
                }
            }
        }
    }

    // ---------------------------------------------------------
    // HIGHLIGHTS
    // ---------------------------------------------------------

    fun saveHighlight(
        verse: Int,
        color: Color
    ) {
        val current = _state.value
        val bookId = current.bookId
        val chapter = current.chapter

        _highlights.update {
            it + (verse to color)
        }

        viewModelScope.launch {
            try {
                dao.upsertHighlight(
                    HighlightEntity(
                        bookId,
                        chapter,
                        verse,
                        color.toArgb()
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashReporter.bibleLog(
                    "SAVE HIGHLIGHT FAILED book=${current.bookName} chapter=$chapter verse=$verse error=${e.message}"
                )
                CrashReporter.recordNonFatal(
                    "SaveHighlight",
                    e
                )
            }
        }
    }

    fun removeHighlight(verse: Int) {
        val current = _state.value
        val bookId = current.bookId
        val chapter = current.chapter

        _highlights.update {
            it - verse
        }

        viewModelScope.launch {
            try {
                dao.deleteHighlight(
                    bookId,
                    chapter,
                    verse
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashReporter.bibleLog(
                    "REMOVE HIGHLIGHT FAILED book=${current.bookName} chapter=$chapter verse=$verse error=${e.message}"
                )
                CrashReporter.recordNonFatal(
                    "RemoveHighlight",
                    e
                )
            }
        }
    }

    // ---------------------------------------------------------
    // NOTES
    // ---------------------------------------------------------

    fun saveNote(
        verse: Int,
        text: String
    ) {

        val current = _state.value
        val bookId = current.bookId
        val chapter = current.chapter

        if (text.isBlank()) _notes.update { it - verse }

        viewModelScope.launch {
            try {
                dao.upsertNote(
                    NoteEntity(
                        bookId = bookId,
                        chapter = chapter,
                        verse = verse,
                        noteText = text,
                        timestamp = System.currentTimeMillis()
                    )
                )

                if (_state.value.bookId == bookId &&
                    _state.value.chapter == chapter
                ) {
                    _notes.update {
                        if (text.isBlank()) it - verse else it + (verse to text)
                    }
                }

            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashReporter.bibleLog(
                    "SAVE NOTE FAILED book=${current.bookName} chapter=$chapter verse=$verse error=${e.message}"
                )
                CrashReporter.recordNonFatal(
                    "SaveNote",
                    e
                )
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
                current.chapter + 1,
                null
            )
        } else {
            val nextBookId = current.bookId + 1

            if (nextBookId <= BookCatalog.totalBooks()) {
                loadChapter(nextBookId, 1, null)
            }
        }
    }

    fun previousChapter() {
        val current = _state.value

        if (current.chapter > 1) {
            loadChapter(
                current.bookId,
                current.chapter - 1,
                null
            )
        } else {
            val previousBookId = current.bookId - 1

            if (previousBookId >= 1) {
                loadChapter(
                    previousBookId,
                    BookCatalog.chapters(previousBookId),
                    null
                )
            }
        }
    }

    override fun onCleared() {
        collectJob?.cancel()
        preloadJob?.cancel()
        super.onCleared()
    }
}
