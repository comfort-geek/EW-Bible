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
import androidx.datastore.preferences.core.stringSetPreferencesKey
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
        private val writeMutex = Mutex()

        val LAST_MODE = stringPreferencesKey("last_mode")
        val LAST_BOOK_ID = intPreferencesKey("last_book_id")
        val LAST_BOOK = stringPreferencesKey("last_book")
        val LAST_CHAPTER = intPreferencesKey("last_chapter")
        val LAST_VERSE = intPreferencesKey("last_verse")
        val IS_DARK_MODE = booleanPreferencesKey("is_dark_mode")
        val APP_THEME = stringPreferencesKey("app_theme")
        val FONT_SIZE = floatPreferencesKey("font_size")
        val USER_NAME = stringPreferencesKey("user_name")
        val USER_EMAIL = stringPreferencesKey("user_email")
        val LAST_SCROLL_INDEX = intPreferencesKey("last_scroll_index")
        val LAST_SCROLL_OFFSET = intPreferencesKey("last_scroll_offset")

        // --- Reading Plan ---
        val READING_PLAN_ID = stringPreferencesKey("reading_plan_id")
        val READING_PLAN_DAY = intPreferencesKey("reading_plan_day")
        val READING_PLAN_DONE = stringSetPreferencesKey("reading_plan_done")
        // NEW: true after first tap on Start, for Start -> Continue
        val READING_PLAN_STARTED = booleanPreferencesKey("reading_plan_started")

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
    val appTheme: Flow<String> = data.map { prefs ->
        val saved = prefs[APP_THEME]
        if (!saved.isNullOrBlank()) {
            // FIX: Midnight removed - migrate old users to Dark
            when (saved) {
                "midnight" -> "dark"
                "light", "sepia", "dark" -> saved
                else -> "light"
            }
        } else {
            // Migrate old Dark Mode users: dark -> "dark", light/null -> "light"
            if (prefs[IS_DARK_MODE] == true) "dark" else "light"
        }
    }
    val fontSize: Flow<Float> = data.map {
        (it[FONT_SIZE] ?: DEFAULT_FONT_SIZE).coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
    }
    val userName: Flow<String> = data.map { it[USER_NAME] ?: "Guest" }
    val userEmail: Flow<String> = data.map { it[USER_EMAIL] ?: "" }
    val lastScrollIndex: Flow<Int> = data.map { it[LAST_SCROLL_INDEX] ?: 0 }
    val lastScrollOffset: Flow<Int> = data.map { it[LAST_SCROLL_OFFSET] ?: 0 }

    // --- Reading Plan Flows ---
    val readingPlanId: Flow<String> = data.map { it[READING_PLAN_ID] ?: "bible_1yr" }
    val readingPlanDay: Flow<Int> = data.map { (it[READING_PLAN_DAY] ?: 1).coerceAtLeast(1) }
    val readingPlanDone: Flow<Set<Int>> = data.map { prefs ->
        (prefs[READING_PLAN_DONE] ?: emptySet()).mapNotNull { it.toIntOrNull() }.toSet()
    }
    // NEW: false = never started this plan, true = Start was tapped once
    val readingPlanStarted: Flow<Boolean> = data.map { it[READING_PLAN_STARTED] ?: false }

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

    suspend fun getLastReading(): LastReading {
        val prefs = data.first()
        val storedId = prefs[LAST_BOOK_ID]
        val storedBook = prefs[LAST_BOOK]
        val bookIdFromName = storedBook?.takeIf { it.isNotBlank() }
            ?.let { runCatching { BookCatalog.id(it) }.getOrNull() }
            ?.takeIf { it in 1..66 }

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

    suspend fun setAppTheme(theme: String) {
        // FIX: Midnight removed - only light / sepia / dark
        // Old "midnight" calls are auto-converted to "dark"
        val safe = when (theme) {
            "midnight" -> "dark"
            "light", "sepia", "dark" -> theme
            else -> "light"
        }
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[APP_THEME] = safe
                // Keep old key in sync so nothing else breaks
                prefs[IS_DARK_MODE] = safe == "dark"
            }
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

    suspend fun saveScrollPosition(index: Int, offset: Int) = saveScroll(index, offset)

    // --- Reading Plan Save ---
    suspend fun saveReadingPlan(planId: String, day: Int = 1, done: Set<Int> = emptySet()) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[READING_PLAN_ID] = planId
                prefs[READING_PLAN_DAY] = day.coerceAtLeast(1)
                prefs[READING_PLAN_DONE] = done.map { it.toString() }.toSet()
                // NEW: Fresh plan (Day 1, nothing done) = not started yet -> button goes back to Start
                // If day > 1 or something done, keep started = true
                if (day <= 1 && done.isEmpty()) {
                    prefs[READING_PLAN_STARTED] = false
                } else {
                    prefs[READING_PLAN_STARTED] = true
                }
            }
        }
    }

    suspend fun saveReadingPlanDay(day: Int) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs -> prefs[READING_PLAN_DAY] = day.coerceAtLeast(1) }
        }
    }

    suspend fun saveReadingPlanDone(done: Set<Int>) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs -> prefs[READING_PLAN_DONE] = done.map { it.toString() }.toSet() }
        }
    }

    // NEW: Called when Start is tapped first time
    suspend fun saveReadingPlanStarted(started: Boolean = true) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs -> prefs[READING_PLAN_STARTED] = started }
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