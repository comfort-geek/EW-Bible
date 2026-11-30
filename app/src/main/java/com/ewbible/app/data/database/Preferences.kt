package com.ewbible.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ewbible.app.data.database.BookCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "ewbible_settings")

class AppPreferences(context: Context) {
    private val appContext = context.applicationContext

    companion object {
        // FIX 1: Mutex in companion = shared across ALL instances.
        // Old: private val in class = one Mutex per instance.
        // HomeScreen creates one AppPreferences, ViewModel gets another,
        // so they never actually locked each other out.
        private val writeMutex = Mutex()

        val LAST_MODE = stringPreferencesKey("last_mode")
        val LAST_BOOK_ID = intPreferencesKey("last_book_id")
        val LAST_BOOK = stringPreferencesKey("last_book")
        val LAST_CHAPTER = intPreferencesKey("last_chapter")
        val LAST_VERSE = intPreferencesKey("last_verse")
        val IS_DARK_MODE = booleanPreferencesKey("is_dark_mode")
        val FONT_SIZE = floatPreferencesKey("font_size")
        val USER_NAME = stringPreferencesKey("user_name")
        val USER_EMAIL = stringPreferencesKey("user_email")
        val LAST_SCROLL_INDEX = intPreferencesKey("last_scroll_index")
        val LAST_SCROLL_OFFSET = intPreferencesKey("last_scroll_offset")
        val DAILY_VERSE_DATE = stringPreferencesKey("daily_verse_date")
        val DAILY_VERSE_BOOK_ID = intPreferencesKey("daily_verse_book_id")
        val DAILY_VERSE_CHAPTER = intPreferencesKey("daily_verse_chapter")
        val DAILY_VERSE_NUMBER = intPreferencesKey("daily_verse_number")

        // FIX: One font range everywhere. Old: prefs used 12..28, UI used 12..20,
        // so 24 stored -> UI clamped to 20 -> next launch still 24.
        const val MIN_FONT_SIZE = 12f
        const val MAX_FONT_SIZE = 20f
        const val DEFAULT_FONT_SIZE = 16f
    }

    private val data: Flow<Preferences> = appContext.dataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    val lastMode: Flow<String> = data.map { it[LAST_MODE] ?: "New King James Version" }
    val lastBook: Flow<String> = data.map { it[LAST_BOOK] ?: "Genesis" }
    val lastChapter: Flow<Int> = data.map { it[LAST_CHAPTER] ?: 1 }
    val lastVerse: Flow<Int> = data.map { it[LAST_VERSE] ?: 1 }
    val isDarkMode: Flow<Boolean?> = data.map { it[IS_DARK_MODE] }
    // FIX: Coerce on READ, not just on write. Old installs already have
    // 24 / 28 stored, so the Flow must clamp them or consumers that
    // don't re-coerce get 24.
    val fontSize: Flow<Float> = data.map {
        (it[FONT_SIZE] ?: DEFAULT_FONT_SIZE).coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
    }
    val userName: Flow<String> = data.map { it[USER_NAME] ?: "Guest" }
    val userEmail: Flow<String> = data.map { it[USER_EMAIL] ?: "" }
    val lastScrollIndex: Flow<Int> = data.map { it[LAST_SCROLL_INDEX] ?: 0 }
    val lastScrollOffset: Flow<Int> = data.map { it[LAST_SCROLL_OFFSET] ?: 0 }
    val dailyVerseDate: Flow<String> = data.map { it[DAILY_VERSE_DATE] ?: "" }

    val dailyVerseReference: Flow<DailyVerseReference?> = data.map { preferences ->
        val bookId = preferences[DAILY_VERSE_BOOK_ID]
        val chapter = preferences[DAILY_VERSE_CHAPTER]
        val verse = preferences[DAILY_VERSE_NUMBER]
        if (bookId != null && chapter != null && verse != null) DailyVerseReference(bookId, chapter, verse) else null
    }

    // One canonical writer. Everything else delegates to it.
    suspend fun saveReadingPosition(
        bookId: Int? = null,
        book: String? = null,
        chapter: Int? = null,
        verse: Int? = null,
        mode: String? = null,
        scrollIndex: Int? = null,
        scrollOffset: Int? = null,
    ) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                if (mode != null) prefs[LAST_MODE] = mode
                // FIX 2: Keep LAST_BOOK_ID and LAST_BOOK in sync.
                // Old: bookId-only writes left LAST_BOOK stale, book-only
                // writes left LAST_BOOK_ID stale -> restore opened wrong book.
                // Now: pass either one, both keys are updated.
                // FIX: If BOTH are passed and disagree, bookId wins as the
                // canonical key and the name is derived from it, so a
                // mismatched pair can never be written again.
                val resolvedId = bookId
                    ?: book?.let { runCatching { BookCatalog.id(it) }.getOrNull() }
                val resolvedBook = resolvedId?.let { runCatching { BookCatalog.name(it) }.getOrNull() }
                    ?: book
                if (resolvedId != null && resolvedId in 1..66) prefs[LAST_BOOK_ID] = resolvedId
                if (!resolvedBook.isNullOrBlank()) prefs[LAST_BOOK] = resolvedBook
                if (chapter != null) prefs[LAST_CHAPTER] = chapter
                if (verse != null) prefs[LAST_VERSE] = verse
                if (scrollIndex != null) prefs[LAST_SCROLL_INDEX] = scrollIndex.coerceAtLeast(0)
                if (scrollOffset != null) prefs[LAST_SCROLL_OFFSET] = scrollOffset.coerceAtLeast(0)
            }
        }
    }

    suspend fun saveReading(mode: String, book: String, chapter: Int, verse: Int) {
        saveReadingPosition(mode = mode, book = book, chapter = chapter, verse = verse)
    }

    suspend fun saveLastReading(bookId: Int, chapter: Int, verse: Int, scrollIndex: Int, scrollOffset: Int) {
        saveReadingPosition(bookId = bookId, chapter = chapter, verse = verse, scrollIndex = scrollIndex, scrollOffset = scrollOffset)
    }

    suspend fun getLastBookId(): Int {
        return getLastReading().bookId
    }

    suspend fun getLastChapter(): Int {
        return getLastReading().chapter
    }

    suspend fun getLastScroll(): Pair<Int, Int> {
        val reading = getLastReading()
        return reading.scrollIndex to reading.scrollOffset
    }

    // Single read for restore, so book/chapter/scroll can't straddle a write.
    suspend fun getLastReading(): LastReading {
        val prefs = data.first()
        val storedId = prefs[LAST_BOOK_ID]
        val storedBook = prefs[LAST_BOOK]
        val bookIdFromName = storedBook?.takeIf { it.isNotBlank() }
            ?.let { runCatching { BookCatalog.id(it) }.getOrNull() }
            ?.takeIf { it in 1..66 }

        // FIX: Legacy reconciliation. Old builds left LAST_BOOK and
        // LAST_BOOK_ID out of sync (e.g. LAST_BOOK = "Exodus" but
        // LAST_BOOK_ID = 1). Trust LAST_BOOK, it was what the UI
        // actually displayed, and rewrite LAST_BOOK_ID so the next
        // restore is already correct.
        var bookId = storedId?.takeIf { it in 1..66 } ?: bookIdFromName ?: 1
        if (storedId != null && bookIdFromName != null && storedId != bookIdFromName) {
            bookId = bookIdFromName
            val fixedId = bookId
            writeMutex.withLock {
                appContext.dataStore.edit { it[LAST_BOOK_ID] = fixedId }
            }
        } else if (storedId == null && bookIdFromName != null) {
            val fixedId = bookIdFromName
            writeMutex.withLock {
                appContext.dataStore.edit { it[LAST_BOOK_ID] = fixedId }
            }
        }

        // FIX: Validate chapter on read. If the stored book changed but the
        // stored chapter didn't (e.g. book = Jude, chapter = 50), clamp it
        // instead of restoring a chapter that doesn't exist.
        val maxChapter = runCatching { BookCatalog.chapters(bookId) }.getOrDefault(1).coerceAtLeast(1)
        val chapter = (prefs[LAST_CHAPTER] ?: 1).coerceIn(1, maxChapter)

        return LastReading(
            bookId = bookId,
            chapter = chapter,
            verse = (prefs[LAST_VERSE] ?: 1).coerceAtLeast(1),
            scrollIndex = (prefs[LAST_SCROLL_INDEX] ?: 0).coerceAtLeast(0),
            scrollOffset = (prefs[LAST_SCROLL_OFFSET] ?: 0).coerceAtLeast(0)
        )
    }

    suspend fun setDarkMode(enabled: Boolean) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs -> prefs[IS_DARK_MODE] = enabled }
        }
    }

    suspend fun setFontSize(size: Float) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs -> prefs[FONT_SIZE] = size.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE) }
        }
    }

    suspend fun saveSettings(darkMode: Boolean, fontSize: Float) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[IS_DARK_MODE] = darkMode
                prefs[FONT_SIZE] = fontSize.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
            }
        }
    }

    suspend fun saveUser(name: String, email: String) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[USER_NAME] = name
                prefs[USER_EMAIL] = email
            }
        }
    }

    suspend fun saveScroll(index: Int, offset: Int) {
        saveReadingPosition(scrollIndex = index, scrollOffset = offset)
    }

    // Alias for HomeScreen
    suspend fun saveScrollPosition(index: Int, offset: Int) = saveScroll(index, offset)

    suspend fun saveDailyVerse(date: String, reference: DailyVerseReference) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[DAILY_VERSE_DATE] = date
                prefs[DAILY_VERSE_BOOK_ID] = reference.bookId
                prefs[DAILY_VERSE_CHAPTER] = reference.chapter
                prefs[DAILY_VERSE_NUMBER] = reference.verse
            }
        }
    }

    suspend fun clearUser() {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[USER_NAME] = "Guest"
                prefs[USER_EMAIL] = ""
            }
        }
    }
}

data class DailyVerseReference(val bookId: Int, val chapter: Int, val verse: Int)

data class LastReading(
    val bookId: Int,
    val chapter: Int,
    val verse: Int,
    val scrollIndex: Int,
    val scrollOffset: Int
)