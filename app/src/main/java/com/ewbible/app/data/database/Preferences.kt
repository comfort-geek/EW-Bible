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

    // FIX: Serialize all writes. DataStore.edit is atomic per-call,
    // but 2 concurrent calls (ViewModel saveReading + HomeScreen saveScroll)
    // interleave and last-write-wins drops keys. Mutex = no lost scroll.
    private val writeMutex = Mutex()

    companion object {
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
    val fontSize: Flow<Float> = data.map { it[FONT_SIZE] ?: 16f }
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

    // FIX: One canonical writer for reading position. Everything else delegates to it,
    // so no two methods fight over LAST_CHAPTER / LAST_VERSE.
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
                if (bookId != null) prefs[LAST_BOOK_ID] = bookId
                if (book != null) prefs[LAST_BOOK] = book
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
        return data.map { it[LAST_BOOK_ID] ?: 1 }.first()
    }

    suspend fun getLastChapter(): Int {
        return data.map { it[LAST_CHAPTER] ?: 1 }.first()
    }

    suspend fun getLastScroll(): Pair<Int, Int> {
        return data.map { (it[LAST_SCROLL_INDEX] ?: 0) to (it[LAST_SCROLL_OFFSET] ?: 0) }.first()
    }

    suspend fun setDarkMode(enabled: Boolean) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs -> prefs[IS_DARK_MODE] = enabled }
        }
    }

    suspend fun setFontSize(size: Float) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs -> prefs[FONT_SIZE] = size.coerceIn(12f, 28f) }
        }
    }

    suspend fun saveSettings(darkMode: Boolean, fontSize: Float) {
        writeMutex.withLock {
            appContext.dataStore.edit { prefs ->
                prefs[IS_DARK_MODE] = darkMode
                prefs[FONT_SIZE] = fontSize.coerceIn(12f, 28f)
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

    // FIX: Alias for HomeScreen. Old HomeScreen called this, it didn't exist.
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