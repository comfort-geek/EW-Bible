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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BibleTab(
    viewModel: BibleViewModel,
    fontSizeSp: Float = 16f,
    listState: LazyListState = rememberLazyListState()
) {
    // FIX: lifecycle-aware, and split below so highlights/notes don't recompose header/list
    val state by viewModel.state.collectAsStateWithLifecycle()

    var showPicker by remember { mutableStateOf(false) }
    var chapterPickerBook by remember { mutableStateOf<BookInfo?>(null) }
    var selectedVerse by remember { mutableStateOf<Int?>(null) }
    var showHighlightNotes by remember { mutableStateOf(false) }
    var showNotesEditor by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }
    // FIX: totalDrag is NOT State anymore. It was recomposing on every drag pixel.
    // It lives only inside pointerInput below as a plain var.

    val highlightSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val notesSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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

    // FIX: Stable callbacks - ONE lambda for all verses, not one per verse per scroll
    val onVerseTap = remember { { vNum: Int, saved: String? ->
        selectedVerse = vNum; noteText = saved ?: ""; showHighlightNotes = false; showNotesEditor = true
    } }
    val onVerseLong = remember { { vNum: Int, saved: String? ->
        selectedVerse = vNum; noteText = saved ?: ""; showHighlightNotes = true; showNotesEditor = false
    } }
    val onLoadChapter = remember(viewModel) { { bookId: Int, chap: Int -> viewModel.loadChapter(bookId, chap) } }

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
            val index = state.targetVerse!!.coerceIn(1, state.verses.size)
            listState.scrollToItem(index, scrollOffset = 0)
        } else {
            listState.scrollToItem(0, scrollOffset = 0)
        }
    }

    if (chapterPickerBook != null) {
        ChapterPickerDialog(
            book = chapterPickerBook!!,
            surface = surface, onBg = onBg, surfaceVariant = surfaceVariant,
            onDismiss = { chapterPickerBook = null },
            onPick = { chap -> val b = chapterPickerBook!!; chapterPickerBook = null; onLoadChapter(b.id, chap) }
        )
    }
    if (showPicker) {
        BookPickerDialog(
            oldTestament = oldTestament, newTestament = newTestament,
            surface = surface, onBg = onBg,
            onDismiss = { showPicker = false },
            onPickBook = { book -> showPicker = false; chapterPickerBook = book }
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(bg)) {
        // Header is isolated - verse scroll does NOT recompose it
        BibleHeader(
            bookName = state.bookName,
            chapter = state.chapter,
            onBg = onBg,
            onPick = { showPicker = true }
        )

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
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = primary)
            }
        } else {
            BibleVerseList(
                viewModel = viewModel,
                verses = state.verses,
                summary = state.summary,
                whatHappened = state.whatHappened,
                application = state.application,
                bookId = state.bookId,
                chapter = state.chapter,
                listState = listState,
                fontSize = fontSize,
                lineHeight = lineHeight,
                surfaceVariant = surfaceVariant,
                onBg = onBg,
                onVerseTap = onVerseTap,
                onVerseLong = onVerseLong
            )
        }
    }

    // Sheets - need notes for selected verse only, not whole map
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val selectedNote = if (selectedVerse != null) notes[selectedVerse] else null

    if (showHighlightNotes && selectedVerse != null && !showNotesEditor) {
        ModalBottomSheet(
            onDismissRequest = { showHighlightNotes = false },
            sheetState = highlightSheetState,
            containerColor = surface,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${state.bookName} ${state.chapter}:${selectedVerse}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onSurfaceVariant)
                if (!selectedNote.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text("🗒️ $selectedNote", fontSize = 14.sp, color = onBg)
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
            sheetState = notesSheetState,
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
private fun BibleHeader(bookName: String, chapter: Int, onBg: Color, onPick: () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            "$bookName $chapter ▼",
            fontSize = 20.sp, fontWeight = FontWeight.Bold, color = onBg,
            modifier = Modifier.clickable { onPick() }
        )
    }
}

@Composable
private fun BibleVerseList(
    viewModel: BibleViewModel,
    verses: List<BibleEntity>,
    summary: String,
    whatHappened: String,
    application: String,
    bookId: Int,
    chapter: Int,
    listState: LazyListState,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    surfaceVariant: Color,
    onBg: Color,
    onVerseTap: (Int, String?) -> Unit,
    onVerseLong: (Int, String?) -> Unit
) {
    // Highlights / notes collected ONLY in list, not in whole BibleTab
    val highlights by viewModel.highlights.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()

    // FIX: Swipe - totalDrag is a plain local var inside pointerInput, NOT State.
    // No recomposition on drag. Only fires chapter change at drag end.
    Box(
        modifier = Modifier.fillMaxSize()
            .pointerInput(bookId, chapter) {
                var totalDrag = 0f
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
            item(contentType = "header", key = "summary-$bookId-$chapter") {
                if (summary.isNotBlank() || whatHappened.isNotBlank() || application.isNotBlank()) {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                        colors = CardDefaults.cardColors(containerColor = surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            if (summary.isNotBlank()) {
                                Text("SUMMARY", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = onBg)
                                Spacer(Modifier.height(4.dp))
                                Text(summary, fontSize = fontSize, lineHeight = lineHeight, color = onBg)
                                Spacer(Modifier.height(12.dp))
                            }
                            if (whatHappened.isNotBlank()) {
                                Text("WHAT HAPPENED", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = onBg)
                                Spacer(Modifier.height(4.dp))
                                Text(whatHappened, fontSize = fontSize, lineHeight = lineHeight, color = onBg)
                                Spacer(Modifier.height(12.dp))
                            }
                            if (application.isNotBlank()) {
                                Text("APPLICATION", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = onBg)
                                Spacer(Modifier.height(4.dp))
                                Text(application, fontSize = fontSize, lineHeight = lineHeight, color = onBg)
                            }
                        }
                    }
                }
            }
            items(verses, key = { it.verse }, contentType = { "verse" }) { verse ->
                // FIX: No remember() inside items. Pass stable lambdas + values.
                // VerseRow is skippable: if highlightColor / savedNote unchanged, it skips.
                VerseRow(
                    verseNum = verse.verse,
                    verseText = verse.text,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    highlightColor = highlights[verse.verse],
                    savedNote = notes[verse.verse],
                    onBg = onBg,
                    surfaceVariant = surfaceVariant,
                    onTapNote = onVerseTap,
                    onLongPress = onVerseLong
                )
            }
        }
    }
}

@Composable
private fun ChapterPickerDialog(book: BookInfo, surface: Color, onBg: Color, surfaceVariant: Color, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val chunkedChapters = remember(book) { (1..book.chapters).toList().chunked(5) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Transparent).clickable { onDismiss() }, contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.width(320.dp).heightIn(max = 520.dp).clip(RoundedCornerShape(20.dp)).background(surface).clickable(enabled = false) { }.padding(16.dp)) {
                Column {
                    Text(book.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = onBg)
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(chunkedChapters, key = { it.first() }) { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { chap ->
                                    Box(modifier = Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(12.dp)).background(surfaceVariant).clickable { onPick(chap) }, contentAlignment = Alignment.Center) {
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

@Composable
private fun BookPickerDialog(oldTestament: List<BookInfo>, newTestament: List<BookInfo>, surface: Color, onBg: Color, onDismiss: () -> Unit, onPickBook: (BookInfo) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Transparent).clickable { onDismiss() }) {
            // FIX: pickerDrag is NOT State either - was recomposing dialog on drag
            Box(modifier = Modifier.width(160.dp).fillMaxHeight().align(Alignment.TopStart).padding(start = 16.dp).clip(RoundedCornerShape(20.dp)).background(surface).clickable(enabled = false) { }
                .pointerInput(Unit) {
                    var pickerDrag = 0f
                    detectHorizontalDragGestures(
                        onDragEnd = { if (pickerDrag < -80f) onDismiss(); pickerDrag = 0f },
                        onHorizontalDrag = { _, dragAmount -> pickerDrag += dragAmount }
                    )
                }
                .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item(contentType = "header") { Text("Old Testament", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onBg, modifier = Modifier.padding(vertical = 10.dp)) }
                    items(oldTestament, key = { it.id }, contentType = { "book" }) { book ->
                        Text(book.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onBg, modifier = Modifier.fillMaxWidth().clickable { onPickBook(book) }.padding(vertical = 9.dp))
                    }
                    item(contentType = "header") { Text("New Testament", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onBg, modifier = Modifier.padding(vertical = 10.dp)) }
                    items(newTestament, key = { it.id }, contentType = { "book" }) { book ->
                        Text(book.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onBg, modifier = Modifier.fillMaxWidth().clickable { onPickBook(book) }.padding(vertical = 9.dp))
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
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
    onTapNote: (Int, String?) -> Unit,
    onLongPress: (Int, String?) -> Unit
) {
    val hasNote = !savedNote.isNullOrBlank()
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(highlightColor ?: Color.Transparent)
            .combinedClickable(onClick = { if (hasNote) onTapNote(verseNum, savedNote) }, onLongClick = { onLongPress(verseNum, savedNote) })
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
                    .background(surfaceVariant).clickable { onTapNote(verseNum, savedNote) },
                contentAlignment = Alignment.Center
            ) {
                Text("🗒️", fontSize = 16.sp)
            }
        }
    }
}