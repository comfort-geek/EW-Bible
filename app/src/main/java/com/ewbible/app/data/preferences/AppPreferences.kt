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
import com.ewbible.app.data.sync.CloudProgress
import com.ewbible.app.data.util.BookCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by
    preferencesDataStore(name = "ewbible_settings")

class AppPreferences(context: Context) {

    private val appContext = context.applicationContext

    companion object {
        private val writeMutex = Mutex()

        val LAST_MODE = stringPreferencesKey("last_mode")
        val LAST_BOOK_ID = intPreferencesKey("last_book_id")
        val LAST_BOOK = stringPreferencesKey("last_book")
        val LAST_CHAPTER = intPreferencesKey("last_chapter")
        val LAST_VERSE = intPreferencesKey("last_verse")

        val OPEN_EW_BOOK_ID = intPreferencesKey("open_ew_book_id")
        val OPEN_EW_CHAPTER = intPreferencesKey("open_ew_chapter")

        val IS_DARK_MODE = booleanPreferencesKey("is_dark_mode")
        val APP_THEME = stringPreferencesKey("app_theme")
        val FONT_SIZE = floatPreferencesKey("font_size")

        val USER_NAME = stringPreferencesKey("user_name")
        val USER_EMAIL = stringPreferencesKey("user_email")

        val LAST_SCROLL_INDEX = intPreferencesKey("last_scroll_index")
        val LAST_SCROLL_OFFSET = intPreferencesKey("last_scroll_offset")

        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")

        val READING_PLAN_ID = stringPreferencesKey("reading_plan_id")
        val READING_PLAN_DAY = intPreferencesKey("reading_plan_day")
        val READING_PLAN_STARTED = booleanPreferencesKey("reading_plan_started")

        const val MIN_FONT_SIZE = 12f
        const val MAX_FONT_SIZE = 20f
        const val DEFAULT_FONT_SIZE = 16f
    }

    private val data: Flow<Preferences> =
        appContext.dataStore.data.catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }

    val lastMode: Flow<String> =
        data.map { it[LAST_MODE] ?: "New King James Version" }

    val lastBook: Flow<String> =
        data.map { it[LAST_BOOK] ?: "Genesis" }

    val lastChapter: Flow<Int> =
        data.map { it[LAST_CHAPTER] ?: 1 }

    val lastVerse: Flow<Int> =
        data.map { it[LAST_VERSE] ?: 1 }

    val isDarkMode: Flow<Boolean?> =
        data.map { it[IS_DARK_MODE] }

    val appTheme: Flow<String> = data.map { prefs ->
        when (val saved = prefs[APP_THEME]) {
            "light", "sepia", "dark" -> saved
            null, "" -> if (prefs[IS_DARK_MODE] == true) "dark" else "light"
            else -> "light"
        }
    }

    val fontSize: Flow<Float> =
        data.map {
            (it[FONT_SIZE] ?: DEFAULT_FONT_SIZE)
                .coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
        }

    val keepScreenOn: Flow<Boolean> =
        data.map { it[KEEP_SCREEN_ON] ?: false }

    val userName: Flow<String> =
        data.map { it[USER_NAME] ?: "Guest" }

    val userEmail: Flow<String> =
        data.map { it[USER_EMAIL] ?: "" }

    val lastScrollIndex: Flow<Int> =
        data.map { it[LAST_SCROLL_INDEX] ?: 0 }

    val lastScrollOffset: Flow<Int> =
        data.map { it[LAST_SCROLL_OFFSET] ?: 0 }

    val readingPlanId: Flow<String> =
        data.map { it[READING_PLAN_ID] ?: "bible_1yr" }

    val readingPlanDay: Flow<Int> =
        data.map { (it[READING_PLAN_DAY] ?: 1).coerceAtLeast(1) }

    val readingPlanStarted: Flow<Boolean> =
        data.map { it[READING_PLAN_STARTED] ?: false }

    suspend fun saveReadingPosition(
        bookId: Int? = null,
        book: String? = null,
        chapter: Int? = null,
        verse: Int? = null,
        mode: String? = null,
        scrollIndex: Int? = null,
        scrollOffset: Int? = null,
    ) {
        val resolvedId = bookId ?: book?.let {
            runCatching { BookCatalog.id(it) }.getOrNull()
        }

        val resolvedBook = resolvedId?.let {
            runCatching { BookCatalog.name(it) }.getOrNull()
        } ?: book

        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                if (mode != null) {
                    prefs[LAST_MODE] = mode
                }

                if (resolvedId != null && resolvedId in 1..66) {
                    prefs[LAST_BOOK_ID] = resolvedId
                }

                if (!resolvedBook.isNullOrBlank()) {
                    prefs[LAST_BOOK] = resolvedBook
                }

                if (chapter != null) {
                    prefs[LAST_CHAPTER] = chapter
                }

                if (verse != null) {
                    prefs[LAST_VERSE] = verse
                }

                if (scrollIndex != null) {
                    prefs[LAST_SCROLL_INDEX] =
                        scrollIndex.coerceAtLeast(0)
                }

                if (scrollOffset != null) {
                    prefs[LAST_SCROLL_OFFSET] =
                        scrollOffset.coerceAtLeast(0)
                }
            }
        }
    }

    // NEW - Apply downloaded CloudProgress from SyncManager in 1 call.
    // Used by Settings doSync() after sync returns the winner.
    // No other change - it just calls saveReadingPosition() above.
    suspend fun applyCloudProgress(progress: CloudProgress) {
        saveReadingPosition(
            mode = progress.mode,
            book = progress.book,
            chapter = progress.chapter,
            verse = progress.verse,
            scrollIndex = progress.scrollIndex,
            scrollOffset = progress.scrollOffset
        )
    }

    suspend fun saveOpenEWPosition(bookId: Int, chapter: Int) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[OPEN_EW_BOOK_ID] = bookId
                prefs[OPEN_EW_CHAPTER] = chapter
            }
        }
    }

    suspend fun getLastOpenEWReading(): LastReading {
        val prefs = data.first()

        val bookId = (prefs[OPEN_EW_BOOK_ID] ?: 1)
            .takeIf { it in 1..66 } ?: 1

        val maxChapter = runCatching {
            BookCatalog.chapters(bookId)
        }.getOrDefault(1).coerceAtLeast(1)

        val chapter = (prefs[OPEN_EW_CHAPTER] ?: 1)
            .coerceIn(1, maxChapter)

        return LastReading(
            bookId = bookId,
            chapter = chapter,
            verse = 1,
            scrollIndex = 0,
            scrollOffset = 0
        )
    }

    suspend fun saveReading(
        mode: String,
        book: String,
        chapter: Int,
        verse: Int
    ) {
        saveReadingPosition(
            mode = mode,
            book = book,
            chapter = chapter,
            verse = verse
        )
    }

    suspend fun saveLastReading(
        bookId: Int,
        chapter: Int,
        verse: Int,
        scrollIndex: Int,
        scrollOffset: Int
    ) {
        saveReadingPosition(
            bookId = bookId,
            chapter = chapter,
            verse = verse,
            scrollIndex = scrollIndex,
            scrollOffset = scrollOffset
        )
    }

    suspend fun getLastBookId(): Int =
        getLastReading().bookId

    suspend fun getLastChapter(): Int =
        getLastReading().chapter

    suspend fun getLastScroll(): Pair<Int, Int> {
        val reading = getLastReading()
        return reading.scrollIndex to reading.scrollOffset
    }

    suspend fun getLastReading(): LastReading {
        val prefs = data.first()

        val storedId = prefs[LAST_BOOK_ID]
        val storedBook = prefs[LAST_BOOK]

        val bookIdFromName = storedBook
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { BookCatalog.id(it) }.getOrNull() }
            ?.takeIf { it in 1..66 }

        val validStoredId = storedId?.takeIf { it in 1..66 }

        // Preserve original behavior: the recognized book name wins
        // when the saved name and saved ID disagree.
        val bookId = if (
            validStoredId != null &&
            bookIdFromName != null &&
            validStoredId != bookIdFromName
        ) {
            bookIdFromName
        } else {
            validStoredId ?: bookIdFromName ?: 1
        }

        val shouldRepairId =
            (storedId != null &&
                bookIdFromName != null &&
                storedId != bookIdFromName) ||
            (storedId == null && bookIdFromName != null)

        if (shouldRepairId) {
            writeMutex.withLock {
                appContext.dataStore.edit { current ->
                    // Do not overwrite a newer reading-position update.
                    if (
                        current[LAST_BOOK_ID] == storedId &&
                        current[LAST_BOOK] == storedBook
                    ) {
                        current[LAST_BOOK_ID] = bookId
                    }
                }
            }
        }

        val maxChapter = runCatching {
            BookCatalog.chapters(bookId)
        }.getOrDefault(1).coerceAtLeast(1)

        val chapter = (prefs[LAST_CHAPTER] ?: 1)
            .coerceIn(1, maxChapter)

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
            appContext.dataStore.edit { prefs ->
                prefs[IS_DARK_MODE] = enabled
            }
        }
    }

    suspend fun setAppTheme(theme: String) {
        val safe = when (theme) {
            "light", "sepia", "dark" -> theme
            else -> "light"
        }

        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[APP_THEME] = safe
                prefs[IS_DARK_MODE] = safe == "dark"
            }
        }
    }

    suspend fun setFontSize(size: Float) {
        val safeSize = size.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)

        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[FONT_SIZE] = safeSize
            }
        }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[KEEP_SCREEN_ON] = enabled
            }
        }
    }

    suspend fun saveSettings(
        darkMode: Boolean,
        fontSize: Float
    ) {
        val safeSize = fontSize.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)

        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[IS_DARK_MODE] = darkMode
                prefs[FONT_SIZE] = safeSize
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
        saveReadingPosition(
            scrollIndex = index,
            scrollOffset = offset
        )
    }

    suspend fun saveScrollPosition(index: Int, offset: Int) =
        saveScroll(index, offset)

    suspend fun saveReadingPlan(
        planId: String,
        day: Int = 1,
        done: Set<Int> = emptySet()
    ) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[READING_PLAN_ID] = planId
                prefs[READING_PLAN_DAY] = day.coerceAtLeast(1)
                prefs[READING_PLAN_STARTED] =
                    !(day <= 1 && done.isEmpty())
            }
        }
    }

    suspend fun saveReadingPlanDay(day: Int) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[READING_PLAN_DAY] = day.coerceAtLeast(1)
            }
        }
    }

    suspend fun saveReadingPlanStarted(started: Boolean = true) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[READING_PLAN_STARTED] = started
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

data class LastReading(
    val bookId: Int,
    val chapter: Int,
    val verse: Int,
    val scrollIndex: Int,
    val scrollOffset: Int
)
