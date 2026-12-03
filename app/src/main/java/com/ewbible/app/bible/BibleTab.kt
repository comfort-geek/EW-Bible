package com.ewbible.app.bible

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo
import androidx.compose.foundation.text.InlineTextContent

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
    var expandedBookId by remember { mutableStateOf<Int?>(null) }

    var selectedVerse by remember { mutableStateOf<Int?>(null) }
    var showHighlightNotes by remember { mutableStateOf(false) }
    var showNotesEditor by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }

    var totalDrag by remember { mutableStateOf(0f) }
    val swipeState = rememberDraggableState { delta -> totalDrag += delta }

    LaunchedEffect(state.bookId, state.chapter, state.targetVerse) {
        selectedVerse = null
        showHighlightNotes = false
        showNotesEditor = false
        if (state.targetVerse != null) {
            val index = state.targetVerse!!
            if (index < state.verses.size + 1) {
                listState.scrollToItem(index)
            }
        } else {
            listState.scrollToItem(0)
        }
    }

    // FIX 4: Book picker - FIXED LEFT PANE
    if (showPicker) {
        Dialog(
            onDismissRequest = { showPicker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { showPicker = false }
                )
                Box(
                    modifier = Modifier
                        .width(320.dp)
                        .fillMaxHeight()
                        .align(Alignment.CenterStart)
                        .background(Color.White, RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    val allBooks = BookCatalog.books
                    val otBooks = allBooks.take(39)
                    val ntBooks = allBooks.drop(39)

                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item { Text("Old Testament", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF4A2E9E), modifier = Modifier.padding(vertical = 12.dp)) }
                        items(otBooks) { book ->
                            BookRow(book, expandedBookId, { expandedBookId = if (expandedBookId == book.id) null else book.id }, { chap ->
                                showPicker = false; expandedBookId = null; viewModel.loadChapter(book.id, chap)
                            })
                        }
                        item { Text("New Testament", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF4A2E9E), modifier = Modifier.padding(vertical = 12.dp)) }
                        items(ntBooks) { book ->
                            BookRow(book, expandedBookId, { expandedBookId = if (expandedBookId == book.id) null else book.id }, { chap ->
                                showPicker = false; expandedBookId = null; viewModel.loadChapter(book.id, chap)
                            })
                        }
                        item { Spacer(Modifier.height(32.dp)) }
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                text = "${state.bookName} ${state.chapter} ▼",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { showPicker = true }
            )
        }

        if (state.isLoading && state.verses.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize()) {}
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
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)
                    .draggable(
                        state = swipeState,
                        orientation = Orientation.Horizontal,
                        onDragStopped = {
                            if (totalDrag > 120f) viewModel.previousChapter()
                            else if (totalDrag < -120f) viewModel.nextChapter()
                            totalDrag = 0f
                        }
                    )
            ) {
                item {
                    if (state.summary.isNotBlank() || state.whatHappened.isNotBlank() || state.application.isNotBlank()) {
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                if (state.summary.isNotBlank()) {
                                    Text("SUMMARY", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(4.dp))
                                    Text(state.summary, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp)
                                    Spacer(Modifier.height(12.dp))
                                }
                                if (state.whatHappened.isNotBlank()) {
                                    Text("WHAT HAPPENED", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(4.dp))
                                    Text(state.whatHappened, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp)
                                    Spacer(Modifier.height(12.dp))
                                }
                                if (state.application.isNotBlank()) {
                                    Text("APPLICATION", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(4.dp))
                                    Text(state.application, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp)
                                }
                            }
                        }
                    }
                }

                items(state.verses, key = { it.verse }) { verse ->
                    val highlightColor = highlights[verse.verse]
                    val savedNote = notes[verse.verse]
                    val hasNote = !savedNote.isNullOrBlank()

                    // FIX: 🗒️ flows INSIDE the text, moves with last line
                    val verseText = remember(verse.text, hasNote, fontSizeSp) {
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = fontSizeSp.sp)) {
                                append("${verse.verse}  ")
                            }
                            append(verse.text)
                            if (hasNote) {
                                append(" ") // space so icon never sticks to last word
                                appendInlineContent("noteIcon", "🗒️")
                            }
                        }
                    }
                    val inlineContent = remember(hasNote) {
                        if (!hasNote) emptyMap<String, InlineTextContent>() else mapOf(
                            "noteIcon" to InlineTextContent(
                                placeholder = Placeholder(
                                    width = 32.sp,
                                    height = fontSizeSp.sp,
                                    placeholderVerticalAlign = PlaceholderVerticalAlign.Center
                                )
                            ) {
                                // Big tap target - 32dp, not 14sp text
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color(0xFFFFF3CD))
                                        .clickable {
                                            selectedVerse = verse.verse
                                            noteText = savedNote ?: ""
                                            showHighlightNotes = false
                                            showNotesEditor = true
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = "🗒️", fontSize = 16.sp)
                                }
                            }
                        )
                    }

                    Box(
                        modifier = Modifier.fillMaxWidth()
                            .background(highlightColor ?: Color.Transparent)
                            .combinedClickable(
                                onClick = {
                                    if (hasNote) {
                                        selectedVerse = verse.verse
                                        noteText = savedNote ?: ""
                                        showHighlightNotes = false
                                        showNotesEditor = true
                                    }
                                },
                                onLongClick = {
                                    selectedVerse = verse.verse
                                    noteText = savedNote ?: ""
                                    showHighlightNotes = true
                                    showNotesEditor = false
                                }
                            )
                            .padding(bottom = 10.dp, end = 4.dp)
                    ) {
                        Text(
                            text = verseText,
                            inlineContent = inlineContent,
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * 1.5f).sp
                        )
                    }
                }
                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }

    // SMALL CARD ONLY - colors + plus - UNCHANGED
    if (showHighlightNotes && selectedVerse != null && !showNotesEditor) {
        ModalBottomSheet(
            onDismissRequest = { showHighlightNotes = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color.White,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp).padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "${state.bookName} ${state.chapter}:${selectedVerse}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.Gray
                )
                val existingNote = notes[selectedVerse]
                if (!existingNote.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(text = "🗒️ $existingNote", fontSize = 14.sp, color = Color(0xFF333333))
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        Color(0xFFFFF176),
                        Color(0xFFA5D6A7),
                        Color(0xFF90CAF9),
                        Color(0xFFF48FB1),
                        Color(0xFFFFCC80)
                    ).forEach { color ->
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(color)
                                .clickable {
                                    viewModel.saveHighlight(selectedVerse!!, color)
                                    showHighlightNotes = false
                                }
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFFF0F0F0))
                            .clickable {
                                showHighlightNotes = false
                                showNotesEditor = true
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF4A2E9E))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Tap a color to highlight, + to add a note", fontSize = 12.sp, color = Color.Gray)
            }
        }
    }

    // NOTES BOX ONLY - UNCHANGED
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
                    gold = MaterialTheme.colorScheme.primary,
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
private fun BookRow(
    book: BookInfo,
    expandedBookId: Int?,
    onToggle: () -> Unit,
    onChapter: (Int) -> Unit
) {
    val expanded = expandedBookId == book.id
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onToggle() }.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = book.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null)
        }
        if (expanded) {
            (1..book.chapters).forEach { chap ->
                Text(
                    text = "Chapter $chap",
                    fontSize = 15.sp,
                    modifier = Modifier.fillMaxWidth().clickable { onChapter(chap) }.padding(start = 16.dp, top = 10.dp, bottom = 10.dp)
                )
            }
        }
    }
}