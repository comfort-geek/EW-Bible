package com.ewbible.app.bible

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo

private val DarkBlue = Color(0xFF1E3A8A)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BibleTab(
    viewModel: BibleViewModel,
    fontSizeSp: Float = 16f
) {
    val state by viewModel.state.collectAsState()
    val highlights by viewModel.highlights.collectAsState()
    val notes by viewModel.notes.collectAsState()
    val listState = rememberLazyListState()

    var showPicker by remember { mutableStateOf(false) }
    var chapterPickerBook by remember { mutableStateOf<BookInfo?>(null) }

    var selectedVerse by remember { mutableStateOf<Int?>(null) }
    var showHighlightNotes by remember { mutableStateOf(false) }
    var showNotesEditor by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }
    var totalDrag by remember { mutableStateOf(0f) }

    val allBooks = remember { BookCatalog.books }
    val highlightColors = remember {
        listOf(Color(0xFFFFF176), Color(0xFFA5D6A7), Color(0xFF90CAF9), Color(0xFFF48FB1), Color(0xFFFFCC80))
    }
    val lineHeight = remember(fontSizeSp) { (fontSizeSp * 1.5f).sp }
    val fontSize = remember(fontSizeSp) { fontSizeSp.sp }

    // FIX FIRST-OPEN SHAKE:
    // 1. Don't scroll at all on first open - list already starts at 0, scrolling to 0 = shake.
    // 2. Only scroll on REAL chapter changes AFTER first open.
    var lastJumpKey by remember { mutableStateOf<String?>(null) }
    var firstOpenDone by remember { mutableStateOf(false) }

    LaunchedEffect(state.bookId, state.chapter, state.targetVerse) {
        selectedVerse = null
        showHighlightNotes = false
        showNotesEditor = false

        val jumpKey = "${state.bookId}-${state.chapter}-${state.targetVerse}"
        if (jumpKey == lastJumpKey) return@LaunchedEffect
        lastJumpKey = jumpKey

        // FIRST OPEN: skip scroll completely. No withFrameNanos, no scrollToItem(0).
        // This was the shake - it laid out, then jumped, then laid out again.
        if (!firstOpenDone) {
            firstOpenDone = true
            return@LaunchedEffect
        }

        // Only for chapter changes AFTER first open
        withFrameNanos { }
        if (state.targetVerse != null) {
            val index = state.targetVerse!!
            if (index < state.verses.size + 1 && listState.firstVisibleItemIndex != index + 1) {
                listState.scrollToItem(index + 1)
            }
        } else {
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.scrollToItem(0)
            }
        }
    }

    // CHAPTER PANE - 320dp, centered, NO X, tap outside to close
    if (chapterPickerBook != null) {
        val book = chapterPickerBook!!
        val chunkedChapters = remember(book) {
            (1..book.chapters).toList().chunked(5)
        }
        Dialog(
            onDismissRequest = { chapterPickerBook = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier.fillMaxSize()
                    .background(Color.Transparent)
                    .clickable { chapterPickerBook = null },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier.width(320.dp).heightIn(max = 520.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        .clickable(enabled = false) { }
                        .padding(16.dp)
                ) {
                    Column {
                        Text(book.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                        Spacer(Modifier.height(12.dp))
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(chunkedChapters, key = { it.first() }) { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { chap ->
                                        Box(
                                            modifier = Modifier.weight(1f).height(48.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0xFFF3F4F6))
                                                .clickable {
                                                    chapterPickerBook = null
                                                    viewModel.loadChapter(book.id, chap)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(chap.toString(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.Black, textAlign = TextAlign.Center)
                                        }
                                    }
                                    repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // BOOK PANE - 160dp, touches top + bottom, NO arrows, swipe left to close
    if (showPicker) {
        Dialog(
            onDismissRequest = { showPicker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Transparent).clickable { showPicker = false }) {
                var pickerDrag by remember { mutableStateOf(0f) }
                Box(
                    modifier = Modifier.width(160.dp).fillMaxHeight()
                        .align(Alignment.TopStart)
                        .padding(start = 16.dp, top = 0.dp, bottom = 0.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        .clickable(enabled = false) { }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (pickerDrag < -80f) showPicker = false
                                    pickerDrag = 0f
                                },
                                onHorizontalDrag = { _, dragAmount -> pickerDrag += dragAmount }
                            )
                        }
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    val oldTestament = remember(allBooks) { allBooks.take(39) }
                    val newTestament = remember(allBooks) { allBooks.drop(39) }
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item(contentType = "header") { Text("Old Testament", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.Black, modifier = Modifier.padding(vertical = 10.dp)) }
                        items(oldTestament, key = { it.id }, contentType = { "book" }) { book ->
                            Text(
                                book.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.Black,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    showPicker = false
                                    chapterPickerBook = book
                                }.padding(vertical = 9.dp)
                            )
                        }
                        item(contentType = "header") { Text("New Testament", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.Black, modifier = Modifier.padding(vertical = 10.dp)) }
                        items(newTestament, key = { it.id }, contentType = { "book" }) { book ->
                            Text(
                                book.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.Black,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    showPicker = false
                                    chapterPickerBook = book
                                }.padding(vertical = 9.dp)
                            )
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                "${state.bookName} ${state.chapter} ▼",
                fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { showPicker = true }
            )
        }

        if (state.isLoading && state.verses.isEmpty()) {
            // FIX SHAKE: don't swap a centered spinner for a full list - that swap is a jump.
            // Keep same Column layout, spinner at top, so when verses appear nothing moves.
            Box(modifier = Modifier.fillMaxSize().padding(top = 24.dp), contentAlignment = Alignment.TopCenter) {
                CircularProgressIndicator(color = DarkBlue, modifier = Modifier.size(28.dp))
            }
        } else if (state.error != null && state.verses.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't load verses", fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(state.error!!, fontSize = 14.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { viewModel.loadChapter(state.bookId, state.chapter, state.targetVerse) }) { Text("Retry") }
                }
            }
        } else {
            // SWIPE KEPT: outer Box around LazyColumn
            Box(
                modifier = Modifier.fillMaxSize()
                    .pointerInput(state.bookId, state.chapter) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (totalDrag > 120f) viewModel.previousChapter()
                                else if (totalDrag < -120f) viewModel.nextChapter()
                                totalDrag = 0f
                            },
                            onHorizontalDrag = { _, dragAmount -> totalDrag += dragAmount }
                        )
                    }
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(bottom = 32.dp)
                ) {
                    item(contentType = "header", key = "summary-${state.bookId}-${state.chapter}") {
                        if (state.summary.isNotBlank() || state.whatHappened.isNotBlank() || state.application.isNotBlank()) {
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    if (state.summary.isNotBlank()) {
                                        Text("SUMMARY", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(4.dp))
                                        Text(state.summary, fontSize = fontSize, lineHeight = lineHeight)
                                        Spacer(Modifier.height(12.dp))
                                    }
                                    if (state.whatHappened.isNotBlank()) {
                                        Text("WHAT HAPPENED", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(4.dp))
                                        Text(state.whatHappened, fontSize = fontSize, lineHeight = lineHeight)
                                        Spacer(Modifier.height(12.dp))
                                    }
                                    if (state.application.isNotBlank()) {
                                        Text("APPLICATION", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(4.dp))
                                        Text(state.application, fontSize = fontSize, lineHeight = lineHeight)
                                    }
                                }
                            }
                        }
                    }
                    items(state.verses, key = { it.verse }, contentType = { "verse" }) { verse ->
                        VerseRow(
                            verseNum = verse.verse,
                            verseText = verse.text,
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                            highlightColor = highlights[verse.verse],
                            savedNote = notes[verse.verse],
                            onTapNote = {
                                selectedVerse = verse.verse
                                noteText = notes[verse.verse] ?: ""
                                showHighlightNotes = false
                                showNotesEditor = true
                            },
                            onLongPress = {
                                selectedVerse = verse.verse
                                noteText = notes[verse.verse] ?: ""
                                showHighlightNotes = true
                                showNotesEditor = false
                            }
                        )
                    }
                }
            }
        }
    }

    if (showHighlightNotes && selectedVerse != null && !showNotesEditor) {
        ModalBottomSheet(
            onDismissRequest = { showHighlightNotes = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color.White,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${state.bookName} ${state.chapter}:${selectedVerse}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                val existingNote = notes[selectedVerse]
                if (!existingNote.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text("🗒️ $existingNote", fontSize = 14.sp, color = Color(0xFF333333))
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    highlightColors.forEach { color ->
                        Box(modifier = Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(color).clickable {
                            viewModel.saveHighlight(selectedVerse!!, color)
                            showHighlightNotes = false
                        })
                    }
                    Box(modifier = Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFFF0F0F0)).clickable {
                        showHighlightNotes = false
                        showNotesEditor = true
                    }, contentAlignment = Alignment.Center) {
                        Text("+", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = DarkBlue)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Tap a color to highlight, + to add a note", fontSize = 12.sp, color = Color.Gray)
            }
        }
    }

    if (showNotesEditor && selectedVerse != null) {
        ModalBottomSheet(
            onDismissRequest = { showNotesEditor = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp).padding(bottom = 24.dp)) {
                NotesCard(
                    selectedBook = state.bookName,
                    selectedChapter = state.chapter,
                    selectedVerse = selectedVerse,
                    noteText = noteText,
                    panel = MaterialTheme.colorScheme.surfaceVariant,
                    gold = DarkBlue,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    onNoteTextChange = { noteText = it },
                    onSaveNote = {
                        viewModel.saveNote(selectedVerse!!, noteText)
                        showNotesEditor = false
                    }
                )
            }
        }
    }
}

@Composable
private fun VerseRow(
    verseNum: Int,
    verseText: String,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    highlightColor: Color?,
    savedNote: String?,
    onTapNote: () -> Unit,
    onLongPress: () -> Unit
) {
    val hasNote = remember(savedNote) { !savedNote.isNullOrBlank() }
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(highlightColor ?: Color.Transparent)
            .combinedClickable(onClick = { if (hasNote) onTapNote() }, onLongClick = { onLongPress() })
            .padding(bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            "$verseNum  $verseText",
            fontSize = fontSize,
            lineHeight = lineHeight,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (hasNote) {
            Box(
                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFFFF3CD)).clickable { onTapNote() },
                contentAlignment = Alignment.Center
            ) {
                Text("🗒️", fontSize = 16.sp)
            }
        }
    }
}