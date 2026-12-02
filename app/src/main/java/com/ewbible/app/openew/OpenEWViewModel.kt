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

// Parsed verse ref: John 3:16 -> bookId, chapter 3, verses 16..16
// Matthew 6:6-8 -> bookId, chapter 6, verses 6..8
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

class OpenEWViewModel(
    private val dao: BibleDao
) : ViewModel() {

    private val _state = MutableStateFlow(OpenEWState())
    val state: StateFlow<OpenEWState> = _state

    private var loadJob: Job? = null

    init {
        loadChapter(1, 1)
    }

    // --- Verse popup: parse + fetch ---

    fun parseVerseRef(ref: String): ParsedVerseRef? {
        val cleaned = ref.trim().replace(Regex("\\s+"), " ")
        // Book + chapter:verse[-verse]
        val match = Regex("""^(.+?)\s+(\d+):(\d+)(?:-(\d+))?$""").find(cleaned) ?: return null
        val bookPart = match.groupValues[1].trim()
        val chapter = match.groupValues[2].toIntOrNull() ?: return null
        val verseFrom = match.groupValues[3].toIntOrNull() ?: return null
        val verseTo = match.groupValues[4].toIntOrNull() ?: verseFrom
        val bookId = resolveBookId(bookPart) ?: return null
        val bookName = BookCatalog.name(bookId)
        return ParsedVerseRef(bookId, bookName, chapter, verseFrom, verseTo)
    }

    private fun resolveBookId(bookPart: String): Int? {
        val lower = bookPart.lowercase().trim()
        // 1. Exact full name from BookCatalog
        BookCatalog.books.firstOrNull { it.name.lowercase() == lower }?.let { return it.id }
        // 2. Abbreviations
        val abbrevMap = mapOf(
            "gen" to "Genesis", "exod" to "Exodus", "ex" to "Exodus", "lev" to "Leviticus",
            "num" to "Numbers", "deut" to "Deuteronomy", "josh" to "Joshua", "judg" to "Judges",
            "ruth" to "Ruth", "1 sam" to "1 Samuel", "2 sam" to "2 Samuel",
            "1 kings" to "1 Kings", "2 kings" to "2 Kings", "1 chr" to "1 Chronicles",
            "2 chr" to "2 Chronicles", "ezra" to "Ezra", "neh" to "Nehemiah",
            "esth" to "Esther", "job" to "Job", "ps" to "Psalms", "psalm" to "Psalms",
            "prov" to "Proverbs", "eccl" to "Ecclesiastes", "song" to "Song of Solomon",
            "isa" to "Isaiah", "jer" to "Jeremiah", "lam" to "Lamentations",
            "ezek" to "Ezekiel", "dan" to "Daniel", "hos" to "Hosea", "joel" to "Joel",
            "amos" to "Amos", "obad" to "Obadiah", "jonah" to "Jonah", "mic" to "Micah",
            "nah" to "Nahum", "hab" to "Habakkuk", "zeph" to "Zephaniah",
            "hag" to "Haggai", "zech" to "Zechariah", "mal" to "Malachi",
            "matt" to "Matthew", "mark" to "Mark", "luke" to "Luke", "john" to "John",
            "acts" to "Acts", "rom" to "Romans", "1 cor" to "1 Corinthians",
            "2 cor" to "2 Corinthians", "gal" to "Galatians", "eph" to "Ephesians",
            "phil" to "Philippians", "col" to "Colossians", "1 thess" to "1 Thessalonians",
            "2 thess" to "2 Thessalonians", "1 tim" to "1 Timothy", "2 tim" to "2 Timothy",
            "titus" to "Titus", "philem" to "Philemon", "heb" to "Hebrews",
            "james" to "James", "1 pet" to "1 Peter", "2 pet" to "2 Peter",
            "1 john" to "1 John", "2 john" to "2 John", "3 john" to "3 John",
            "jude" to "Jude", "rev" to "Revelation"
        )
        val fullName = abbrevMap[lower] ?: return null
        return BookCatalog.books.firstOrNull { it.name.lowercase() == fullName.lowercase() }?.id
    }

    suspend fun getVerseText(ref: String): String? {
        return try {
            val parsed = parseVerseRef(ref) ?: return null
            val verses = dao.getVerseRange(
                parsed.bookId, parsed.chapter, parsed.verseFrom, parsed.verseTo
            )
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
                val compressed = dao.getCommentaryCompressed(bookId, chapter)

                if (compressed == null || compressed.isEmpty()) {
                    val e = IllegalStateException("No commentary in DB for bookId=$bookId ($bookName) chapter=$chapter - 0 bytes")
                    CrashReporter.bibleLog("COMMENTARY EMPTY book=$bookName ($bookId) chapter=$chapter - null/empty from DB")
                    CrashReporter.recordNonFatal("CommentaryLoad-Empty", e)
                    _state.value = _state.value.copy(isLoading = false, html = "", error = "No commentary found for $bookName $chapter")
                    return@launch
                }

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

                try {
                    CommentaryHelper.preloadNext(
                        scope = viewModelScope,
                        currentBookId = bookId,
                        currentChapter = chapter,
                        totalChapters = totalChapters,
                        loader = { b, c -> dao.getCommentaryCompressed(b, c) }
                    )
                } catch (e: Exception) {
                    CrashReporter.bibleLog("COMMENTARY PRELOAD FAILED book=$bookName chapter=$chapter error=${e.message}")
                    CrashReporter.recordNonFatal("CommentaryPreload", e)
                }
            } catch (e: Exception) {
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