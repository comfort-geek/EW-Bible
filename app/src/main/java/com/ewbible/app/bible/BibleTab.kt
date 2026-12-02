package com.ewbible.app.bible

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BibleTab(viewModel: BibleViewModel) {
    val state by viewModel.state.collectAsState()
    val highlights by viewModel.highlights.collectAsState()
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    // ONE DROPDOWN ONLY
    var showPicker by remember { mutableStateOf(false) }
    var pickingChapter by remember { mutableStateOf(false) } // false = pick book, true = pick chapter
    var tempBook by remember { mutableStateOf<BookInfo?>(null) }

    // Long-press state
    var selectedVerse by remember { mutableStateOf<Int?>(null) }
    var showHighlightNotes by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }

    // Scroll: normal = top (Card), Search = jump to verse
    // Item 0 = Card, Item 1 = Verse 1, Item 2 = Verse 2...
    LaunchedEffect(state.bookId, state.chapter, state.targetVerse) {
        selectedVerse = null
        showHighlightNotes = false
        if (state.targetVerse != null) {
            val index = state.targetVerse!! // 0=Card, so verse N = index N
            if (index < state.verses.size + 1) {
                listState.scrollToItem(index)
            }
        } else {
            listState.scrollToItem(0)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // ONE HEADER - ONE TAP
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = "${state.bookName} ${state.chapter} ▼",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable {
                    // Reset to book step every time you open
                    pickingChapter = false
                    tempBook = null
                    showPicker = true
                }
            )

            DropdownMenu(
                expanded = showPicker,
                onDismissRequest = { showPicker = false }
            ) {
                if (!pickingChapter) {
                    // STEP 1: PICK BOOK - from BookCatalog
                    Text(
                        text = "  Select Book",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    BookCatalog.books.forEach { book ->
                        DropdownMenuItem(
                            text = { Text(book.name) },
                            onClick = {
                                tempBook = book
                                pickingChapter = true // stay open, now show chapters
                            }
                        )
                    }
                } else {
                    // STEP 2: PICK CHAPTER - same popup, no second tap on top
                    val book = tempBook ?: BookCatalog.books.first()
                    DropdownMenuItem(
                        text = { Text("← Back to ${book.name}") },
                        onClick = { pickingChapter = false }
                    )
                    Text(
                        text = "  ${book.name} - Select Chapter",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    (1..book.chapters).forEach { chap ->
                        DropdownMenuItem(
                            text = { Text("Chapter $chap") },
                            onClick = {
                                showPicker = false
                                pickingChapter = false
                                viewModel.loadChapter(book.id, chap)
                            }
                        )
                    }
                }
            }
        }

        // FIX: SHOW LOADING / ERROR / RETRY - was blank before
        if (state.isLoading && state.verses.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Loading ${state.bookName} ${state.chapter}...", fontSize = 15.sp)
                }
            }
        } else if (state.error != null && state.verses.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't load verses", fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(state.error!!, fontSize = 14.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { viewModel.loadChapter(state.bookId, state.chapter, state.targetVerse) }) {
                        Text("Retry")
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.bookId, state.chapter) {
                        var totalDrag = 0f
                        var startX = -1f
                        val edgeWidthPx = with(density) { 48.dp.toPx() }
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                startX = offset.x
                                totalDrag = 0f
                            },
                            onHorizontalDrag = { _, dragAmount -> totalDrag += dragAmount },
                            onDragEnd = {
                                val width = size.width.toFloat()
                                val isLeftEdge = startX < edgeWidthPx
                                val isRightEdge = startX > width - edgeWidthPx
                                if (isLeftEdge && totalDrag > 150f) viewModel.previousChapter()
                                else if (isRightEdge && totalDrag < -150f) viewModel.nextChapter()
                            }
                        )
                    }
                    .padding(horizontal = 16.dp)
            ) {
                // TOP CARD - SUMMARY / WHAT HAPPENED / APPLICATION - ONCE ONLY
                item {
                    if (state.summary.isNotBlank() || state.whatHappened.isNotBlank() || state.application.isNotBlank()) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 20.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                if (state.summary.isNotBlank()) {
                                    Text("SUMMARY", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(4.dp))
                                    Text(state.summary, fontSize = 15.sp)
                                    Spacer(Modifier.height(12.dp))
                                }
                                if (state.whatHappened.isNotBlank()) {
                                    Text("WHAT HAPPENED", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(4.dp))
                                    Text(state.whatHappened, fontSize = 15.sp)
                                    Spacer(Modifier.height(12.dp))
                                }
                                if (state.application.isNotBlank()) {
                                    Text("APPLICATION", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(4.dp))
                                    Text(state.application, fontSize = 15.sp)
                                }
                            }
                        }
                    }
                }

                // PURE NKJV VERSES - NOTHING ELSE
                items(state.verses, key = { it.verse }) { verse ->
                    val highlightColor = highlights[verse.verse]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(highlightColor ?: Color.Transparent)
                            .combinedClickable(
                                onClick = {},
                                onLongClick = {
                                    selectedVerse = verse.verse
                                    noteText = ""
                                    showHighlightNotes = true
                                }
                            )
                            .padding(bottom = 10.dp)
                    ) {
                        Text(text = "${verse.verse}  ", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text(text = verse.text, fontSize = 15.sp)
                    }
                }
                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }

    if (showHighlightNotes && selectedVerse != null) {
        ModalBottomSheet(onDismissRequest = { showHighlightNotes = false }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                HighlightCard(
                    selectedVerse = selectedVerse,
                    panel = MaterialTheme.colorScheme.surfaceVariant,
                    gold = MaterialTheme.colorScheme.primary,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    onHighlightPicked = { color -> viewModel.saveHighlight(selectedVerse!!, color) },
                    onRemoveHighlight = { viewModel.removeHighlight(selectedVerse!!) },
                    onDismiss = { showHighlightNotes = false }
                )
                NotesCard(
                    selectedBook = state.bookName,
                    selectedChapter = state.chapter,
                    selectedVerse = selectedVerse,
                    noteText = noteText,
                    panel = MaterialTheme.colorScheme.surfaceVariant,
                    gold = MaterialTheme.colorScheme.primary,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    onNoteTextChange = { noteText = it },
                    onSaveNote = {
                        viewModel.saveNote(selectedVerse!!, noteText)
                        showHighlightNotes = false
                    }
                )
            }
        }
    }
}
