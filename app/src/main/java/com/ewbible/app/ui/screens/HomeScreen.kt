package com.ewbible.app.ui.screens

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ewbible.app.data.auth.GoogleAuth
import com.ewbible.app.data.database.BookCatalog
import com.ewbible.app.data.database.NoteEntity
import com.ewbible.app.ui.viewmodel.ChatViewModel
import com.ewbible.app.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

// Requires in HomeViewModel / HomeUiState:
//   val pendingScroll: Pair<Int, Int>? = null   // (verseIndex, offset), verseIndex WITHOUT summary offset
//   val pendingScrollNonce: Int = 0             // ++ every time pendingScroll is set
//   fun consumePendingScroll()                  // sets pendingScroll = null
//   openBook() / selectBook() / next/previousChapter() set pendingScroll = 0 to 0 + nonce++
//   restoreSavedReading() sets pendingScroll = saved scroll + nonce++
//   syncFromCloud() cloud-progress sets pendingScroll = cloud scroll + nonce++
// HomeScreen never reads AppPreferences directly. ViewModel is the single owner of restore.

@Composable
private fun TopBar(
    selectedTab: String,
    tabs: List<String>,
    textColor: Color,
    gold: Color,
    onMenu: () -> Unit,
    onSelectTab: (String) -> Unit,
    onSettings: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onMenu) {
            Icon(Icons.Default.Menu, contentDescription = "Menu", tint = textColor)
        }
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
            tabs.forEach { tab ->
                val selected = selectedTab == tab
                Text(
                    text = tab,
                    color = if (selected) gold else textColor,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.clickable { onSelectTab(tab) }.padding(8.dp)
                )
            }
        }
        IconButton(onClick = onSettings) { Icon(Icons.Default.MoreVert, contentDescription = "Settings", tint = textColor) }
    }
}

@Composable
private fun NoteRow(
    note: NoteEntity,
    gold: Color,
    textColor: Color,
    onClick: (NoteEntity) -> Unit,
) {
    val bookName = remember(note.bookId) { BookCatalog.name(note.bookId) }
    Column(modifier = Modifier.fillMaxWidth().clickable { onClick(note) }.padding(vertical = 8.dp)) {
        Text(text = "$bookName ${note.chapter}:${note.verse}", color = gold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(text = note.text, color = textColor, fontSize = 14.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    chatViewModel: ChatViewModel
) {
    val context = LocalContext.current
    val activity = context as Activity
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isDark = state.darkMode ?: isSystemInDarkTheme()
    // FIX: No AppPreferences here. Old code created a 2nd prefs instance and
    // read getLastReading() directly, racing the ViewModel's own restore.
    val googleAuth = remember { GoogleAuth(context) }

    var settingsOpen by remember { mutableStateOf(false) }
    var showAllNotes by remember { mutableStateOf(false) }
    var dailyVerseDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var expandedBook by remember { mutableStateOf<Int?>(null) }
    var showHighlightPicker by remember { mutableStateOf(false) }
    var showLinkedVerseSheet by remember { mutableStateOf(false) }
    var linkedVerseBook by remember { mutableStateOf("") }
    var linkedVerseChapter by remember { mutableStateOf(1) }
    var linkedVerseNum by remember { mutableStateOf(1) }
    var linkedVerseEnd by remember { mutableStateOf(1) }
    // FIX 3: Verse-specific navigation target (Search / Notes / "Open in Bible").
    // Old: openBook() always scrolled to top, selectVerse() only highlighted.
    // This holds the verse until the new chapter's verses arrive AND the
    // ViewModel's pendingScroll (0 to 0) has been consumed, then scrolls to it.
    var pendingVerseScroll by remember { mutableStateOf<Int?>(null) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val listState = rememberLazyListState()

    val gold = remember { Color(0xFFC9A227) }
    val background = remember(isDark) { if (isDark) Color(0xFF1E1E22) else Color(0xFFFDF8EF) }
    val panel = remember(isDark) { if (isDark) Color(0xFF2A2A30) else Color(0xFFF0EAD9) }
    val textColor = remember(isDark) { if (isDark) Color(0xFFF5F0E6) else Color(0xFF1E1E22) }
    val secondaryText = remember(textColor) { textColor.copy(alpha = 0.6f) }

    val currentBookId = state.currentBookId
    val currentBookName = BookCatalog.name(currentBookId)
    val effectiveFontSize = state.fontSize.coerceIn(12f, 20f)

    val otBooks = remember(state.books) { state.books.filter { it.id <= 39 }.sortedBy { it.id } }
    val ntBooks = remember(state.books) { state.books.filter { it.id >= 40 }.sortedBy { it.id } }
    val tabs = remember { listOf("Bible", "Open EW", "Search") }

    val isCommentaryForCurrent = state.commentaryBookId == state.currentBookId &&
        state.commentaryChapter == state.selectedChapter
    val effectiveCommentaryHtml = if (isCommentaryForCurrent) state.commentaryHtml else ""
    val isCommentaryLoading = state.selectedTab == "Open EW" && !isCommentaryForCurrent && !state.commentaryError

    val hasSummaryState by rememberUpdatedState(state.summary != null)
    // FIX 2: Snapshot the summary flag as a plain value so it can be an effect key.
    // Old: effect keys missed summary arrival, so scroll landed off by one.
    val hasSummary = state.summary != null

    // FIX: One scroll effect for ALL scroll targets: local restore, cloud
    // progress, and explicit navigation (pendingScroll = 0 to 0).
    // Old: two separate paths, hasRestoredScroll gate blocked cloud scroll,
    // and openBook() called scrollToItem(0) immediately while the list still
    // showed the OLD chapter, so the scroll was lost when new verses arrived.
    // Now: ViewModel sets pendingScroll + nonce, this effect waits until
    // verses for THAT chapter have arrived, then scrolls once, then consumes.
    // Keys include verses.size so a nonce that fires before verses load
    // re-runs when verses arrive, instead of scrolling an empty/wrong list.
    // FIX 2: Keys also include hasSummary, so if the summary arrives after
    // the verses, the effect re-runs with the correct +1 offset instead of
    // scrolling off by one and consuming the scroll.
    LaunchedEffect(state.pendingScrollNonce, state.verses.size, state.isReadingRestored, hasSummary) {
        val target = state.pendingScroll ?: return@LaunchedEffect
        if (!state.isReadingRestored) return@LaunchedEffect
        if (state.verses.isEmpty()) return@LaunchedEffect
        val first = state.verses.first()
        if (first.bookId != currentBookId || first.chapter != state.selectedChapter) return@LaunchedEffect

        val (verseIndex, offset) = target
        val listIndex = (verseIndex + if (hasSummary) 1 else 0)
            .coerceIn(0, state.verses.size + if (hasSummary) 1 else 0)
        runCatching { listState.scrollToItem(listIndex, offset) }
        viewModel.consumePendingScroll()
    }

    // FIX 3: Verse-specific scroll. Waits for the ViewModel's top-scroll to
    // be consumed first, so the verse scroll wins instead of racing it.
    // The pendingVerseScroll value is the 1-based verse number.
    LaunchedEffect(pendingVerseScroll, state.verses.size, state.pendingScroll, state.isReadingRestored, hasSummary) {
        val verseNum = pendingVerseScroll ?: return@LaunchedEffect
        if (!state.isReadingRestored) return@LaunchedEffect
        if (state.pendingScroll != null) return@LaunchedEffect
        if (state.verses.isEmpty()) return@LaunchedEffect
        val first = state.verses.first()
        if (first.bookId != currentBookId || first.chapter != state.selectedChapter) return@LaunchedEffect
        val verseIndex = state.verses.indexOfFirst { it.verse == verseNum }.takeIf { it >= 0 } ?: return@LaunchedEffect
        val listIndex = (verseIndex + if (hasSummary) 1 else 0)
            .coerceIn(0, state.verses.size + if (hasSummary) 1 else 0)
        runCatching { listState.scrollToItem(listIndex, 0) }
        pendingVerseScroll = null
    }

    // Scroll persistence: track latest BEFORE debounce, flush on exit.
    // Saves via ViewModel so there is one writer. ViewModel forwards to prefs.
    // If your ViewModel doesn't have saveScrollPosition(), keep the prefs
    // call here but do NOT also read prefs here for restore.
    LaunchedEffect(listState, state.selectedTab, state.isReadingRestored) {
        if (state.selectedTab != "Bible") return@LaunchedEffect
        if (!state.isReadingRestored) return@LaunchedEffect
        var latestIndex = -1
        var latestOffset = 0
        try {
            snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                .onEach { (index, offset) -> latestIndex = index; latestOffset = offset }
                .debounce(500)
                .collect { (index, offset) ->
                    val hasSummary = hasSummaryState
                    val verseIndex = (index - if (hasSummary) 1 else 0).coerceAtLeast(0)
                    if (verseIndex == 0 && offset == 0) return@collect
                    viewModel.saveScrollPosition(verseIndex, offset)
                }
        } finally {
            if (latestIndex >= 0) {
                val hasSummary = hasSummaryState
                val verseIndex = (latestIndex - if (hasSummary) 1 else 0).coerceAtLeast(0)
                if (!(verseIndex == 0 && latestOffset == 0)) {
                    viewModel.saveScrollPosition(verseIndex, latestOffset)
                }
            }
        }
    }

    val viewModelState by rememberUpdatedState(viewModel)
    val drawerStateRef by rememberUpdatedState(drawerState)
    // FIX: No scrollToItem(0) here. ViewModel.openBook() sets
    // pendingScroll = 0 to 0 + nonce++, the effect above scrolls after
    // the new chapter's verses arrive. No race with old list.
    val openBookStable: (Int, Int) -> Unit = remember {
        { bookId: Int, chapter: Int ->
            expandedBook = null
            viewModelState.openBook(bookId, chapter)
            scope.launch { drawerStateRef.close() }
        }
    }
    // FIX 3: scrollToVerse = null means "top of chapter" (drawer / chapter nav).
    // scrollToVerse = N means "land on verse N" (Search / Notes / linked verse).
    fun openBook(bookId: Int, chapter: Int, scrollToVerse: Int? = null) {
        pendingVerseScroll = scrollToVerse
        openBookStable(bookId, chapter)
    }
    fun openBook(bookName: String, chapter: Int, scrollToVerse: Int? = null) {
        openBook(BookCatalog.id(bookName), chapter, scrollToVerse)
    }

    if (!state.isReadingRestored) {
        Box(modifier = Modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
            Text("Loading...", color = textColor, fontSize = 18.sp)
        }
        return
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = state.selectedTab == "Bible",
        drawerContent = {
            BookDrawer(
                otBookEntities = otBooks,
                ntBookEntities = ntBooks,
                chapterCounts = state.chapterCounts,
                selectedBookId = currentBookId,
                selectedChapter = state.selectedChapter,
                expandedBookId = expandedBook,
                background = background, textColor = textColor, panel = panel, gold = gold,
                secondaryText = secondaryText,
                onClose = { scope.launch { drawerState.close() } },
                onOpenBook = openBookStable,
                onSelectBook = { bookId -> viewModel.selectBook(bookId) },
                onToggleBook = { bookId -> expandedBook = if (expandedBook == bookId) null else bookId }
            )
        }
    ) {
        Column(modifier = Modifier.fillMaxSize().background(background).statusBarsPadding().navigationBarsPadding()) {
            TopBar(
                selectedTab = state.selectedTab,
                tabs = tabs,
                textColor = textColor,
                gold = gold,
                onMenu = { scope.launch { if (drawerState.isClosed) drawerState.open() else drawerState.close() } },
                onSelectTab = { viewModel.selectTab(it) },
                onSettings = { settingsOpen = true }
            )
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (state.selectedTab) {
                    "Bible" -> {
                        BibleContent(
                            selectedBookId = currentBookId, selectedChapter = state.selectedChapter, summary = state.summary,
                            versesList = state.verses, currentHighlightMap = state.highlights, fontSize = state.fontSize,
                            gold = gold, panel = panel, textColor = textColor, listState = listState,
                            onVerseClick = { viewModel.selectVerse(it) }, onVerseLongClick = { viewModel.selectVerse(it) },
                            onNextChapter = { viewModel.nextChapter() },
                            onPreviousChapter = { viewModel.previousChapter() },
                            summaryLoading = state.summaryLoading
                        )
                    }
                    "Open EW" -> {
                        OpenEWContent(
                            commentaryHtml = effectiveCommentaryHtml,
                            fontSize = state.fontSize,
                            textColor = textColor,
                            hasError = state.commentaryError,
                            isLoading = isCommentaryLoading,
                            bookName = currentBookName,
                            chapter = state.selectedChapter,
                            onVerseClick = { book, chapter, verse, endVerse ->
                                linkedVerseBook = book; linkedVerseChapter = chapter
                                linkedVerseNum = verse; linkedVerseEnd = endVerse
                                viewModel.loadLinkedVerse(book, chapter, verse, endVerse)
                                showLinkedVerseSheet = true
                            },
                            onNextChapter = { viewModel.nextChapter() },
                            onPreviousChapter = { viewModel.previousChapter() },
                            onRetry = { viewModel.loadCommentary() },
                            onPrefetchChapter = { book, chapter ->
                                viewModel.prefetchCommentary(BookCatalog.id(book), chapter)
                            }
                        )
                    }
                    "Search" -> {
                        SearchContent(
                            searchQuery = searchQuery, searchFilter = state.searchFilter, verseResults = state.searchResults,
                            textColor = textColor, gold = gold, fontSize = state.fontSize,
                            onQueryChange = { searchQuery = it; viewModel.searchVerses(it) },
                            onFilterChange = { viewModel.setSearchFilter(it) },
                            // FIX 3: Pass the verse so we land on it, not the top.
                            onOpenVerse = { book, chapter, verse -> openBook(book, chapter, scrollToVerse = verse); viewModel.selectTab("Bible"); viewModel.selectVerse(verse) }
                        )
                    }
                }
            }
            if (state.selectedVerse != null && state.selectedTab == "Bible") {
                Row(modifier = Modifier.fillMaxWidth().background(panel).padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = { showHighlightPicker = true }) { Text("Highlight", color = gold) }
                    TextButton(onClick = { viewModel.showNoteDialog() }) { Text("Note", color = textColor) }
                    TextButton(onClick = { viewModel.clearSelection() }) { Text("Done", color = textColor) }
                }
            }
        }
    }

    if (showLinkedVerseSheet) {
        ModalBottomSheet(onDismissRequest = { showLinkedVerseSheet = false }, containerColor = background, contentColor = textColor) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = state.linkedVerseRef.ifBlank {
                            if (linkedVerseEnd > linkedVerseNum) "$linkedVerseBook $linkedVerseChapter:$linkedVerseNum-$linkedVerseEnd"
                            else "$linkedVerseBook $linkedVerseChapter:$linkedVerseNum"
                        },
                        color = gold, fontWeight = FontWeight.Bold, fontSize = 16.sp
                    )
                    IconButton(onClick = { showLinkedVerseSheet = false }) { Icon(Icons.Default.Close, contentDescription = "Close", tint = textColor) }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp)
                ) {
                    Text(text = state.linkedVerseText.ifBlank { "Loading..." }, color = textColor, fontSize = effectiveFontSize.sp, lineHeight = (effectiveFontSize + 8).sp)
                }
                Button(
                    // FIX 3: Land on the linked verse, not the top.
                    onClick = { showLinkedVerseSheet = false; openBook(linkedVerseBook, linkedVerseChapter, scrollToVerse = linkedVerseNum); viewModel.selectTab("Bible"); viewModel.selectVerse(linkedVerseNum) },
                    colors = ButtonDefaults.buttonColors(containerColor = gold),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                ) {
                    Text("Open in Bible", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    SettingsPanel(
        visible = settingsOpen, isLoggedIn = state.isLoggedIn, userName = state.userName, userEmail = state.userEmail,
        lastSyncMillis = state.lastSyncMillis,
        isOnline = state.isOnline,
        hasUnsyncedChanges = state.hasUnsyncedChanges,
        fontSize = state.fontSize, darkMode = isDark, notesCount = state.notes.size,
        background = background, panel = panel, textColor = textColor, gold = gold,
        onClose = { settingsOpen = false }, onFontSizeChange = { viewModel.setFontSize(it) }, onDarkModeChange = { viewModel.setDarkMode(it) },
        onDailyVerse = { settingsOpen = false; viewModel.loadDailyVerse(); dailyVerseDialog = true },
        onShowNotes = { settingsOpen = false; showAllNotes = true },
        onOpenAiChat = { settingsOpen = false; viewModel.openAiChat() },
        onGoogleSignIn = {
            scope.launch {
                val result = googleAuth.signInWithGoogle(activity)
                result.onSuccess { nameAndEmail ->
                    val parts = nameAndEmail.split("|", limit = 2)
                    viewModel.onUserSignedIn(parts.getOrNull(0) ?: "User", parts.getOrNull(1) ?: "")
                }.onFailure { e ->
                    if (e !is GoogleAuth.UserCancelledException) {
                        Toast.makeText(context, e.message ?: "Sign-in failed", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        },
        onSignOut = { googleAuth.signOut(); viewModel.onUserSignedOut() },
    )

    if (dailyVerseDialog) {
        DailyVerseDialog(dailyVerseText = state.dailyVerse, gold = gold, textColor = textColor, background = background, fontSize = state.fontSize, onDismiss = { dailyVerseDialog = false })
    }

    if (showAllNotes) {
        AlertDialog(
            onDismissRequest = { showAllNotes = false }, containerColor = background,
            title = { Text("Notes (${state.notes.size})", color = textColor, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                if (state.notes.isEmpty()) {
                    Text("No notes yet.\nHold a verse in Bible tab to add a note.", color = textColor, fontSize = 14.sp)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().height(400.dp)) {
                        items(state.notes, key = { it.id }, contentType = { "note" }) { note ->
                            NoteRow(
                                note = note,
                                gold = gold,
                                textColor = textColor,
                                // FIX 3: Land on the noted verse, not the top.
                                onClick = { showAllNotes = false; openBook(it.bookId, it.chapter, scrollToVerse = it.verse); viewModel.selectVerse(it.verse) }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAllNotes = false }) { Text("Close", color = gold) } }
        )
    }

    if (state.showNoteDialog) {
        // FIX 1: Seed noteText ONCE per full ref. Key on book + chapter + verse.
        // Old: key on verse only, so Genesis 1:1's text seeded John 1:1.
        // Later DAO updates still don't wipe what the user typed.
        var noteText by remember(currentBookId to state.selectedChapter to state.selectedVerse) { mutableStateOf(state.currentNoteText) }
        AlertDialog(
            onDismissRequest = { viewModel.dismissNoteDialog() }, containerColor = background,
            title = { Text("Note", color = textColor) },
            text = {
                NotesCard(selectedBook = currentBookName, selectedChapter = state.selectedChapter, selectedVerse = state.selectedVerse, noteText = noteText, panel = panel, gold = gold, textColor = textColor, onNoteTextChange = { noteText = it }, onSaveNote = { viewModel.saveNote(noteText); viewModel.dismissNoteDialog() })
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = { viewModel.dismissNoteDialog() }) { Text("Cancel", color = textColor) } }
        )
    }

    if (showHighlightPicker && state.selectedVerse != null) {
        AlertDialog(
            onDismissRequest = { showHighlightPicker = false }, containerColor = background,
            title = { Text("Highlight", color = textColor) },
            text = {
                HighlightCard(selectedVerse = state.selectedVerse, panel = panel, gold = gold, textColor = textColor,
                    onHighlightPicked = { color ->
                        viewModel.saveHighlight(color)
                        showHighlightPicker = false
                    },
                    onRemoveHighlight = {
                        viewModel.removeHighlight()
                        showHighlightPicker = false
                    },
                    onDismiss = { showHighlightPicker = false })
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = { showHighlightPicker = false }) { Text("Cancel", color = textColor) } }
        )
    }

    if (state.showAiChat) {
        AiChatScreen(
            viewModel = chatViewModel,
            currentRef = "$currentBookName ${state.selectedChapter}",
            background = background,
            textColor = textColor,
            gold = gold,
            panel = panel,
            onClose = { viewModel.closeAiChat() }
        )
    }
}