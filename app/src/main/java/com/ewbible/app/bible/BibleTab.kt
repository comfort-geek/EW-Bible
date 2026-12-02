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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BibleTab(viewModel: BibleViewModel) {
    val state by viewModel.state.collectAsState()
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    // ONE DROPDOWN ONLY
    var showPicker by remember { mutableStateOf(false) }
    var pickingChapter by remember { mutableStateOf(false) } // false = pick book, true = pick chapter
    var tempBook by remember { mutableStateOf<BibleBook?>(null) }

    // Long-press state
    var selectedVerse by remember { mutableStateOf<Int?>(null) }
    var showHighlightNotes by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }
    var highlights by remember { mutableStateOf<Map<Int, Color>>(emptyMap()) }

    LaunchedEffect(state.bookId, state.chapter) {
        listState.scrollToItem(0)
        selectedVerse = null
        showHighlightNotes = false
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
                    // STEP 1: PICK BOOK
                    Text(
                        text = "  Select Book",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    BibleBooks.list.forEach { book ->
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
                    val book = tempBook ?: BibleBooks.list.first()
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
            item {
                if (state.summary.isNotBlank()) {
                    Text("SUMMARY", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(state.summary, fontSize = 15.sp)
                    Spacer(Modifier.height(16.dp))
                }
                if (state.whatHappened.isNotBlank()) {
                    Text("WHAT HAPPENED", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(state.whatHappened, fontSize = 15.sp)
                    Spacer(Modifier.height(16.dp))
                }
                if (state.application.isNotBlank()) {
                    Text("APPLICATION", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(state.application, fontSize = 15.sp)
                    Spacer(Modifier.height(24.dp))
                }
            }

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

    if (showHighlightNotes && selectedVerse != null) {
        ModalBottomSheet(onDismissRequest = { showHighlightNotes = false }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                HighlightCard(
                    selectedVerse = selectedVerse,
                    panel = MaterialTheme.colorScheme.surfaceVariant,
                    gold = MaterialTheme.colorScheme.primary,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    onHighlightPicked = { color -> highlights = highlights + (selectedVerse!! to color) },
                    onRemoveHighlight = { highlights = highlights - selectedVerse!! },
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
                    onSaveNote = { showHighlightNotes = false }
                )
            }
        }
    }
}

data class BibleBook(val id: Int, val name: String, val chapters: Int)

object BibleBooks {
    val list = listOf(
        BibleBook(1, "Genesis", 50), BibleBook(2, "Exodus", 40),
        BibleBook(3, "Leviticus", 27), BibleBook(4, "Numbers", 36),
        BibleBook(5, "Deuteronomy", 34), BibleBook(6, "Joshua", 24),
        BibleBook(7, "Judges", 21), BibleBook(8, "Ruth", 4),
        BibleBook(9, "1 Samuel", 31), BibleBook(10, "2 Samuel", 24),
        BibleBook(11, "1 Kings", 22), BibleBook(12, "2 Kings", 25),
        BibleBook(13, "1 Chronicles", 29), BibleBook(14, "2 Chronicles", 36),
        BibleBook(15, "Ezra", 10), BibleBook(16, "Nehemiah", 13),
        BibleBook(17, "Esther", 10), BibleBook(18, "Job", 42),
        BibleBook(19, "Psalms", 150), BibleBook(20, "Proverbs", 31),
        BibleBook(21, "Ecclesiastes", 12), BibleBook(22, "Song of Solomon", 8),
        BibleBook(23, "Isaiah", 66), BibleBook(24, "Jeremiah", 52),
        BibleBook(25, "Lamentations", 5), BibleBook(26, "Ezekiel", 48),
        BibleBook(27, "Daniel", 12), BibleBook(28, "Hosea", 14),
        BibleBook(29, "Joel", 3), BibleBook(30, "Amos", 9),
        BibleBook(31, "Obadiah", 1), BibleBook(32, "Jonah", 4),
        BibleBook(33, "Micah", 7), BibleBook(34, "Nahum", 3),
        BibleBook(35, "Habakkuk", 3), BibleBook(36, "Zephaniah", 3),
        BibleBook(37, "Haggai", 2), BibleBook(38, "Zechariah", 14),
        BibleBook(39, "Malachi", 4), BibleBook(40, "Matthew", 28),
        BibleBook(41, "Mark", 16), BibleBook(42, "Luke", 24),
        BibleBook(43, "John", 21), BibleBook(44, "Acts", 28),
        BibleBook(45, "Romans", 16), BibleBook(46, "1 Corinthians", 16),
        BibleBook(47, "2 Corinthians", 13), BibleBook(48, "Galatians", 6),
        BibleBook(49, "Ephesians", 6), BibleBook(50, "Philippians", 4),
        BibleBook(51, "Colossians", 4), BibleBook(52, "1 Thessalonians", 5),
        BibleBook(53, "2 Thessalonians", 3), BibleBook(54, "1 Timothy", 6),
        BibleBook(55, "2 Timothy", 4), BibleBook(56, "Titus", 3),
        BibleBook(57, "Philemon", 1), BibleBook(58, "Hebrews", 13),
        BibleBook(59, "James", 5), BibleBook(60, "1 Peter", 5),
        BibleBook(61, "2 Peter", 3), BibleBook(62, "1 John", 5),
        BibleBook(63, "2 John", 1), BibleBook(64, "3 John", 1),
        BibleBook(65, "Jude", 1), BibleBook(66, "Revelation", 22)
    )
}
