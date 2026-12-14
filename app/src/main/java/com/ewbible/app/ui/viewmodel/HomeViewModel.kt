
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
import kotlinx.coroutines.Job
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

    val bibleViewModel = BibleViewModel(
        dao = dao,
        preferences = preferences,
        loadInitialChapter = false
    )

    val openEWViewModel = OpenEWViewModel(
        dao,
        preferences
    )

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    // OpenEW loading control
    private var openEwLoadedPosition: Pair<Int, Int>? = null
    private var openEwRequestedPosition: Pair<Int, Int>? = null
    private var openEwLoadJob: Job? = null

    // Navigation and initial loading control
    private var initialLoadDone = false
    private var pendingDeepLink: Pair<Int, Int>? = null

    private var lastPushedToBible: Pair<Int, Int>? = null
    private var lastSeenFromBible: Pair<Int, Int>? = null

    init {
        observeBiblePosition()
        restoreLastReading()
    }

    /**
     * Keeps HomeState synchronised with BibleViewModel.
     */
    private fun observeBiblePosition() {
        viewModelScope.launch {
            bibleViewModel.state
                .map { it.bookId to it.chapter }
                .distinctUntilChanged()
                .collect { position ->

                    // Ignore updates that originated from HomeViewModel.
                    if (
                        lastPushedToBible == position &&
                        lastSeenFromBible == position
                    ) {
                        return@collect
                    }

                    lastSeenFromBible = position

                    val targetVerse =
                        bibleViewModel.state.value.targetVerse

                    _state.update { current ->

                        if (
                            current.currentBookId == position.first &&
                            current.currentChapter == position.second
                        ) {
                            current
                        } else {
                            current.copy(
                                currentBookId = position.first,
                                currentBook = BookCatalog.name(position.first),
                                currentChapter = position.second,
                                currentVerse = targetVerse ?: 1
                            )
                        }
                    }
                }
        }
    }

    /**
     * Restores the last reading position.
     * A pending deep link takes priority over saved progress.
     */
    private fun restoreLastReading() {
        viewModelScope.launch {

            val lastReading = withContext(Dispatchers.IO) {
                preferences?.let {
                    runCatching {
                        it.getLastReading()
                    }.getOrNull()
                }
            }

            val deepLink = pendingDeepLink

            val bookId = deepLink?.first
                ?: lastReading?.bookId
                ?: 1

            val chapter = deepLink?.second
                ?: lastReading?.chapter
                ?: 1

            val verse = if (deepLink != null) {
                1
            } else {
                lastReading?.verse ?: 1
            }

            pendingDeepLink = null

            val validPosition = if (
                BookCatalog.isValid(bookId, chapter)
            ) {
                bookId to chapter
            } else {
                1 to 1
            }

            _state.update {
                it.copy(
                    currentBookId = validPosition.first,
                    currentBook = BookCatalog.name(validPosition.first),
                    currentChapter = validPosition.second,
                    currentVerse = verse.coerceAtLeast(1)
                )
            }

            initialLoadDone = true

            pushToBible(
                bookId = validPosition.first,
                chapter = validPosition.second,
                targetVerse = verse.coerceAtLeast(1)
            )
        }
    }

    /**
     * Sends a chapter request to the Bible ViewModel.
     */
    private fun pushToBible(
        bookId: Int,
        chapter: Int,
        targetVerse: Int?
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        val position = bookId to chapter

        lastPushedToBible = position
        lastSeenFromBible = position

        bibleViewModel.loadChapter(
            bookId = bookId,
            chapter = chapter,
            targetVerse = targetVerse
        )
    }

    /**
     * Handles incoming chapter deep links.
     */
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

        if (
            current.currentBookId == bookId &&
            current.currentChapter == chapter
        ) {
            return
        }

        openChapter(bookId, chapter)
    }

    /**
     * Searches Bible verses on the IO dispatcher.
     */
    suspend fun searchVerses(
        query: String
    ): List<BibleEntity> {

        val cleanedQuery = query.trim()

        if (cleanedQuery.length < 2) {
            return emptyList()
        }

        return withContext(Dispatchers.IO) {
            runCatching {
                dao.searchVerses(cleanedQuery)
            }.getOrDefault(emptyList())
        }
    }

    /**
     * Changes the selected bottom navigation destination.
     */
    fun selectTab(tab: HomeTab) {

        val previousTab = _state.value.selectedTab

        if (previousTab == tab) return

        _state.update {
            it.copy(selectedTab = tab)
        }

        if (tab == HomeTab.OPEN_EW) {
            loadOpenEwForCurrentPosition()
        }
    }

    /**
     * Updates network status without unnecessary emissions.
     */
    fun setOnline(online: Boolean) {
        _state.update { current ->
            if (current.isOnline == online) {
                current
            } else {
                current.copy(isOnline = online)
            }
        }
    }

    /**
     * Updates the current Bible reading position.
     */
    fun updateCurrentPosition(
        bookId: Int,
        chapter: Int,
        verse: Int = 1
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        val safeVerse = verse.coerceAtLeast(1)

        var shouldRefreshOpenEw = false

        _state.update { current ->

            if (
                current.currentBookId == bookId &&
                current.currentChapter == chapter &&
                current.currentVerse == safeVerse
            ) {
                current
            } else {
                shouldRefreshOpenEw =
                    current.selectedTab == HomeTab.OPEN_EW &&
                    (
                        current.currentBookId != bookId ||
                        current.currentChapter != chapter
                    )

                current.copy(
                    currentBookId = bookId,
                    currentBook = BookCatalog.name(bookId),
                    currentChapter = chapter,
                    currentVerse = safeVerse
                )
            }
        }

        if (shouldRefreshOpenEw) {
            loadOpenEwFor(bookId, chapter)
        }
    }

    /**
     * Opens a chapter in the Bible tab.
     */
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

    /**
     * Opens a Bible search result at its verse.
     */
    fun openVerse(verse: BibleEntity) {
        if (!BookCatalog.isValid(verse.bookId, verse.chapter)) return

        openBibleAndOpenEw(
            bookId = verse.bookId,
            chapter = verse.chapter,
            targetVerse = verse.verse
        )
    }

    /**
     * Opens a Scripture reference from OpenEW.
     */
    fun openVerseRef(ref: String) {
        val parsed = openEWViewModel.parseVerseRef(ref)
            ?: return

        if (!BookCatalog.isValid(parsed.bookId, parsed.chapter)) {
            return
        }

        openBibleAndOpenEw(
            bookId = parsed.bookId,
            chapter = parsed.chapter,
            targetVerse = parsed.verseFrom
        )
    }

    /**
     * Updates the Bible destination and prepares OpenEW
     * for the same chapter.
     */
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
            targetVerse = safeVerse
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

        // Prepare OpenEW without forcing the user to open it first.
        loadOpenEwFor(bookId, chapter)
    }

    /**
     * Loads OpenEW for the current position.
     */
    private fun loadOpenEwForCurrentPosition() {
        val current = _state.value

        loadOpenEwFor(
            current.currentBookId,
            current.currentChapter
        )
    }

    /**
     * Prevents duplicate requests and cancels outdated requests.
     *
     * A position is marked as loaded only after loadChapter
     * returns successfully, allowing failed requests to retry.
     */
    private fun loadOpenEwFor(
        bookId: Int,
        chapter: Int
    ) {
        if (!BookCatalog.isValid(bookId, chapter)) return

        val requestedPosition = bookId to chapter

        if (openEwLoadedPosition == requestedPosition) {
            return
        }

        if (
            openEwRequestedPosition == requestedPosition &&
            openEwLoadJob?.isActive == true
        ) {
            return
        }

        // Cancel an older chapter request.
        openEwLoadJob?.cancel()

        openEwRequestedPosition = requestedPosition

        openEwLoadJob = viewModelScope.launch {
            try {
                openEWViewModel.loadChapter(
                    bookId = bookId,
                    chapter = chapter
                )

                openEwLoadedPosition = requestedPosition

            } catch (cancelled: CancellationException) {
                throw cancelled

            } catch (_: Exception) {
                // Do not cache failed requests.
                // A later navigation can retry the chapter.

            } finally {
                if (openEwRequestedPosition == requestedPosition) {
                    openEwRequestedPosition = null
                    openEwLoadJob = null
                }
            }
        }
    }
}
