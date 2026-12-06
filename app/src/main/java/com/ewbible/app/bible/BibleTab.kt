package com.ewbible.app.bible

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BibleTab(
    viewModel: BibleViewModel,
    fontSizeSp: Float = 16f,
    // PRELOAD-READY: Home creates this ONCE and passes it in.
    // If Home doesn't pass it yet, default still works.
    listState: LazyListState = rememberLazyListState()
) {
    val state by viewModel.state.collectAsState()
    val highlights by viewModel.highlights.collectAsState()
    val notes by viewModel.notes.collectAsState()

    var showPicker by remember { mutableStateOf(false) }
    var chapterPickerBook by remember { mutableStateOf<BookInfo?>(null) }

    var selectedVerse by remember { mutableStateOf<Int?>(null) }
    var showHighlightNotes by remember { mutableStateOf(false) }
    var showNotesEditor by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }
    var totalDrag by remember { mutableStateOf(0f) }

    val bg = MaterialTheme.colorScheme.background
    val surface = MaterialTheme.colorScheme.surface
    val onBg = MaterialTheme.colorScheme.onBackground
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val primary = MaterialTheme.colorScheme.primary

    val fontSize = remember(fontSizeSp) { fontSizeSp.sp }
    val lineHeight = remember(fontSizeSp) { (fontSizeSp * 1.5f).sp }
    val allBooks = remember { BookCatalog.books }
    val oldTestament = remember(allBooks) { allBooks.take(39) }
    val newTestament = remember(allBooks) { allBooks.drop(39) }
    val highlightColors = remember {
        listOf(Color(0xFFFFF176), Color(0xFFA5D6A7), Color(0xFF90CAF9), Color(0xFFF48FB1), Color(0xFFFFCC80))
    }

    // FIX 1 - JUMP: only book/chapter/target. NO verses.size, NO isLoading
    var lastJumpKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.bookId, state.chapter, state.targetVerse) {
        val jumpKey = "${state.bookId}-${state.chapter}-${state.targetVerse}"
        if (jumpKey == lastJumpKey) return@LaunchedEffect
        lastJumpKey = jumpKey
        if (state.verses.isEmpty()) return@LaunchedEffect

        selectedVerse = null
        showHighlightNotes = false
        showNotesEditor = false

        if (state.targetVerse != null) {
            // FIX: header=0, Verse N = index N, NOT N+1
            val index = state.targetVerse!!.coerceIn(1, state.verses.size)
            listState.scrollToItem(index, scrollOffset = 0)
        } else {
            listState.scrollToItem(0, scrollOffset = 0)
        }
    }

    if (chapterPickerBook != null) {
        val book = chapterPickerBook!!
        val chunkedChapters = remember(book) { (1..book.chapters).toList().chunked(5) }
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
                        .background(surface)
                        .clickable(enabled = false) { }
                        .padding(16.dp)
                ) {
                    Column {
                        Text(book.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = onBg)
                        Spacer(Modifier.height(12.dp))
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(chunkedChapters, key = { it.first() }) { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { chap ->
                                        Box(
                                            modifier = Modifier.weight(1f).height(48.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(surfaceVariant)
                                                .clickable {
                                                    chapterPickerBook = null
                                                    viewModel.loadChapter(book.id, chap)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(chap.toString(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = onBg, textAlign = TextAlign.Center)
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
                        .background(surface)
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
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item(contentType = "header") { Text("Old Testament", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onBg, modifier = Modifier.padding(vertical = 10.dp)) }
                        items(oldTestament, key = { it.id }, contentType = { "book" }) { book ->
                            Text(
                                book.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onBg,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    showPicker = false
                                    chapterPickerBook = book
                                }.padding(vertical = 9.dp)
                            )
                        }
                        item(contentType = "header") { Text("New Testament", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onBg, modifier = Modifier.padding(vertical = 10.dp)) }
                        items(newTestament, key = { it.id }, contentType = { "book" }) { book ->
                            Text(
                                book.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onBg,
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

    Column(modifier = Modifier.fillMaxSize().background(bg)) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                "${state.bookName} ${state.chapter} ▼",
                fontSize = 20.sp, fontWeight = FontWeight.Bold, color = onBg,
                modifier = Modifier.clickable { showPicker = true }
            )
        }

        if (state.verses.isEmpty() && state.error != null) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't load verses", fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = onBg)
                    Spacer(Modifier.height(8.dp))
                    Text(state.error!!, fontSize = 14.sp, textAlign = TextAlign.Center, color = onSurfaceVariant)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { viewModel.loadChapter(state.bookId, state.chapter, state.targetVerse) }) { Text("Retry") }
                }
            }
        } else if (state.verses.isEmpty()) {
            // Was: Box(){} blank. Now: spinner so preload state is visible, not blank.
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = primary)
            }
        } else {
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
                    // Summary stays as item 0 always - if blank it takes 0 height,
                    // but key stays same so list doesn't re-measure / jump when it loads
                    item(contentType = "header", key = "summary-${state.bookId}-${state.chapter}") {
                        if (state.summary.isNotBlank() || state.whatHappened.isNotBlank() || state.application.isNotBlank()) {
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                                colors = CardDefaults.cardColors(containerColor = surfaceVariant)
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    if (state.summary.isNotBlank()) {
                                        Text("SUMMARY", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = onBg)
                                        Spacer(Modifier.height(4.dp))
                                        Text(state.summary, fontSize = fontSize, lineHeight = lineHeight, color = onBg)
                                        Spacer(Modifier.height(12.dp))
                                    }
                                    if (state.whatHappened.isNotBlank()) {
                                        Text("WHAT HAPPENED", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = onBg)
                                        Spacer(Modifier.height(4.dp))
                                        Text(state.whatHappened, fontSize = fontSize, lineHeight = lineHeight, color = onBg)
                                        Spacer(Modifier.height(12.dp))
                                    }
                                    if (state.application.isNotBlank()) {
                                        Text("APPLICATION", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = onBg)
                                        Spacer(Modifier.height(4.dp))
                                        Text(state.application, fontSize = fontSize, lineHeight = lineHeight, color = onBg)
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
                            onBg = onBg,
                            surfaceVariant = surfaceVariant,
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
            containerColor = surface,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${state.bookName} ${state.chapter}:${selectedVerse}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onSurfaceVariant)
                val existingNote = notes[selectedVerse]
                if (!existingNote.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text("🗒️ $existingNote", fontSize = 14.sp, color = onBg)
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    highlightColors.forEach { color ->
                        Box(modifier = Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(color).clickable {
                            viewModel.saveHighlight(selectedVerse!!, color)
                            showHighlightNotes = false
                        })
                    }
                    Box(modifier = Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(surfaceVariant).clickable {
                        showHighlightNotes = false
                        showNotesEditor = true
                    }, contentAlignment = Alignment.Center) {
                        Text("+", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = primary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Tap a color to highlight, + to add a note", fontSize = 12.sp, color = onSurfaceVariant)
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
                    gold = primary,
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
    fontSize: TextUnit,
    lineHeight: TextUnit,
    highlightColor: Color?,
    savedNote: String?,
    onBg: Color,
    surfaceVariant: Color,
    onTapNote: () -> Unit,
    onLongPress: () -> Unit
) {
    // FIX 2 - PERF: don't read MaterialTheme inside every row,
    // colors passed in from parent so row can be skipped when unchanged
    val hasNote = remember(savedNote) { !savedNote.isNullOrBlank() }
    // Combine number + text in one Text = 1 layout instead of 2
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
            color = onBg,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (hasNote) {
            Box(
                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(16.dp))
                    .background(surfaceVariant).clickable { onTapNote() },
                contentAlignment = Alignment.Center
            ) {
                Text("🗒️", fontSize = 16.sp)
            }
        }
    }
}