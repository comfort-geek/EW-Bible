package com.ewbible.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.sync.SyncManager
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.openew.OpenEWViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class HomeTab {
    BIBLE,
    OPEN_EW,
    SEARCH,
    SETTINGS
}

data class HomeState(
    val selectedTab: HomeTab = HomeTab.BIBLE,
    val isOnline: Boolean = false,
    val currentBookId: Int = 1,
    val currentBook: String = "Genesis",
    val currentChapter: Int = 1,
    val currentVerse: Int = 1
) {
    val currentRef: String
        get() = "$currentBook $currentChapter"

    val currentVerseRef: String
        get() = "$currentBook $currentChapter:$currentVerse"
}

class HomeViewModel(
    private val dao: BibleDao,
    private val aiRepository: AiRepository,
    private val syncManager: SyncManager?,
    private val preferences: AppPreferences? = null
) : ViewModel() {

    // ---------------------------------------------------------
    // CHILD VIEWMODELS
    // ---------------------------------------------------------

    val bibleViewModel = BibleViewModel(
        dao = dao,
        preferences = preferences,
        loadInitialChapter = false
    )

    val openEWViewModel = OpenEWViewModel(
        dao = dao,
        preferences = preferences
    )

    // ---------------------------------------------------------
    // HOME STATE
    // ---------------------------------------------------------

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    private var initialLoadDone = false
    private var pendingDeepLink: Pair<Int, Int>? = null

    // Prevents programmatic Bible navigation from being
    // processed again as user-originated navigation.
    private var lastPushedToBible: Pair<Int, Int>? = null

    // PERF - Prevents double OpenEW load.
    // Old: selectTab(OPEN_EW) + openChapter() could both call
    // loadOpenEwFor(same book, same chapter) -> 2 loads, 2 recompositions.
    // New: remember last loaded pair, skip if identical.
    private var lastLoadedOpenEW: Pair<Int, Int>? = null

    init {
        observeBiblePosition()
        restoreReadingPosition()
    }

    // ---------------------------------------------------------
    // BIBLE POSITION OBSERVATION
    // ---------------------------------------------------------

    private fun observeBiblePosition() {
        viewModelScope.launch {
            bibleViewModel.state
                .map { it.bookId to it.chapter }
                .distinctUntilChanged()
                .collect { key ->

                    val (bookId, chapter) = key

                    if (!BookCatalog.isValid(bookId, chapter)) {
                        return@collect
                    }

                    // This position was already initiated by HomeViewModel.
                    if (lastPushedToBible == key) {
                        lastPushedToBible = null
                        return@collect
                    }

                    val targetVerse =
                        bibleViewModel.state.value.targetVerse

                    _state.update { current ->

                        if (current.currentBookId == bookId &&
                            current.currentChapter == chapter
                        ) {
                            current
                        } else {
                            current.copy(
                                currentBookId = bookId,
                                currentBook = BookCatalog.name(bookId),
                                currentChapter = chapter,
                                currentVerse = targetVerse ?: 1
                            )
                        }
                    }
                }
        }
    }

    // ---------------------------------------------------------
    // RESTORE LAST READING POSITION
    // ---------------------------------------------------------

    private fun restoreReadingPosition() {
        viewModelScope.launch {

            val lastReading = try {
                withContext(Dispatchers.IO) {
                    preferences?.getLastReading()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

            // A deep link received while preferences were loading
            // takes priority over the saved reading position.
            val deepLink = pendingDeepLink
            pendingDeepLink = null

            val requestedBookId =
                deepLink?.first ?: lastReading?.bookId ?: 1

            val requestedChapter =
                deepLink?.second ?: lastReading?.chapter ?: 1

            val validPosition = BookCatalog.isValid(
                requestedBookId,
                requestedChapter
            )

            val bookId = if (validPosition) {
                requestedBookId
            } else {
                1
            }

            val chapter = if (validPosition) {
                requestedChapter
            } else {
                1
            }

            val verse = if (deepLink != null) {
                1
            } else {
                (lastReading?.verse ?: 1).coerceAtLeast(1)
            }

            _state.update {
                it.copy(
                    currentBookId = bookId,
                    currentBook = BookCatalog.name(bookId),
                    currentChapter = chapter,
                    currentVerse = verse
                )
            }

            initialLoadDone = true

            pushToBible(
                bookId = bookId,
                chapter = chapter,
                targetVerse = if (verse > 1) verse else null
            )
        }
    }

    // ---------------------------------------------------------
    // BIBLE NAVIGATION
    // ---------------------------------------------------------

    private fun pushToBible(
        bookId: Int,
        chapter: Int,
        targetVerse: Int?
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        lastPushedToBible = bookId to chapter

        bibleViewModel.loadChapter(
            bookId = bookId,
            chapter = chapter,
            targetVerse = targetVerse
        )
    }

    // ---------------------------------------------------------
    // DEEP LINKS
    // ---------------------------------------------------------

    fun handleDeepLink(
        bookId: Int,
        chapter: Int
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        if (!initialLoadDone) {
            pendingDeepLink = bookId to chapter
            return
        }

        val current = _state.value

        if (current.currentBookId == bookId &&
            current.currentChapter == chapter
        ) {
            return
        }

        openChapter(bookId, chapter)
    }

    // ---------------------------------------------------------
    // BIBLE SEARCH
    // ---------------------------------------------------------

    suspend fun searchVerses(
        query: String
    ): List<BibleEntity> {

        val cleanedQuery = query.trim()

        if (cleanedQuery.length < 2) {
            return emptyList()
        }

        return try {
            withContext(Dispatchers.IO) {
                dao.searchVerses(cleanedQuery)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    // ---------------------------------------------------------
    // TAB NAVIGATION
    // ---------------------------------------------------------

    fun selectTab(tab: HomeTab) {

        var shouldLoadOpenEW = false

        _state.update { current ->

            if (current.selectedTab == tab) {
                current
            } else {
                shouldLoadOpenEW = tab == HomeTab.OPEN_EW

                current.copy(
                    selectedTab = tab
                )
            }
        }

        if (shouldLoadOpenEW) {
            loadOpenEwForCurrentPosition()
        }
    }

    // ---------------------------------------------------------
    // ONLINE STATUS
    // ---------------------------------------------------------

    fun setOnline(online: Boolean) {
        _state.update { current ->
            if (current.isOnline == online) {
                current
            } else {
                current.copy(isOnline = online)
            }
        }
    }

    // ---------------------------------------------------------
    // CURRENT READING POSITION
    // ---------------------------------------------------------

    fun updateCurrentPosition(
        bookId: Int,
        chapter: Int,
        verse: Int = 1
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        val safeVerse = verse.coerceAtLeast(1)

        var shouldLoadOpenEW = false

        _state.update { current ->

            if (current.currentBookId == bookId &&
                current.currentChapter == chapter &&
                current.currentVerse == safeVerse
            ) {
                current
            } else {
                shouldLoadOpenEW =
                    current.selectedTab == HomeTab.OPEN_EW &&
                    (current.currentBookId != bookId ||
                     current.currentChapter != chapter)

                current.copy(
                    currentBookId = bookId,
                    currentBook = BookCatalog.name(bookId),
                    currentChapter = chapter,
                    currentVerse = safeVerse
                )
            }
        }

        if (shouldLoadOpenEW) {
            loadOpenEwFor(bookId, chapter)
        }
    }

    // ---------------------------------------------------------
    // OPEN BIBLE AND COMMENTARY
    // ---------------------------------------------------------

    private fun openBibleAndOpenEw(
        bookId: Int,
        chapter: Int,
        targetVerse: Int?
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        val safeVerse = targetVerse?.coerceAtLeast(1) ?: 1

        pushToBible(
            bookId = bookId,
            chapter = chapter,
            targetVerse = targetVerse
        )

        _state.update {
            it.copy(
                selectedTab = HomeTab.BIBLE,
                currentBookId = bookId,
                currentBook = BookCatalog.name(bookId),
                currentChapter = chapter,
                currentVerse = safeVerse
            )
        }

        loadOpenEwFor(bookId, chapter)
    }

    fun openChapter(
        bookId: Int,
        chapter: Int
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        openBibleAndOpenEw(
            bookId = bookId,
            chapter = chapter,
            targetVerse = null
        )
    }

    fun openVerse(verse: BibleEntity) {
        if (!BookCatalog.isValid(
                verse.bookId,
                verse.chapter
            )
        ) {
            return
        }

        openBibleAndOpenEw(
            bookId = verse.bookId,
            chapter = verse.chapter,
            targetVerse = verse.verse
        )
    }

    fun openVerseRef(ref: String) {
        val parsed = openEWViewModel.parseVerseRef(ref)
            ?: return

        if (!BookCatalog.isValid(
                parsed.bookId,
                parsed.chapter
            )
        ) {
            return
        }

        openBibleAndOpenEw(
            bookId = parsed.bookId,
            chapter = parsed.chapter,
            targetVerse = parsed.verseFrom
        )
    }

    // ---------------------------------------------------------
    // OPEN EW COMMENTARY NAVIGATION
    // ---------------------------------------------------------

    private fun loadOpenEwForCurrentPosition() {
        val current = _state.value

        loadOpenEwFor(
            current.currentBookId,
            current.currentChapter
        )
    }

    private fun loadOpenEwFor(
        bookId: Int,
        chapter: Int
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        // PERF - Skip duplicate OpenEW load for same chapter.
        val key = bookId to chapter
        if (lastLoadedOpenEW == key) return
        lastLoadedOpenEW = key

        // OpenEWViewModel manages its own loading, caching,
        // duplicate-request prevention and cancellation.
        // No additional coroutine is needed here.
        openEWViewModel.loadChapter(
            bookId = bookId,
            chapter = chapter
        )
    }
}
