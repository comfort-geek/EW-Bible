package com.ewbible.app.bible

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    val state by viewModel.state.collectAsStateWithLifecycle()
    val highlights by viewModel.highlights.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()

    var showPicker by remember { mutableStateOf(false) }
    var selectedVerse by remember { mutableStateOf<Int?>(null) }
    var showHighlightNotes by remember { mutableStateOf(false) }
    var showNotesEditor by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }

    val highlightSheetState =
        rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val notesSheetState =
        rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
        listOf(
            Color(0xFFFFF176),
            Color(0xFFA5D6A7),
            Color(0xFF90CAF9),
            Color(0xFFF48FB1),
            Color(0xFFFFCC80)
        )
    }

    val onVerseTap = remember {
        { vNum: Int, saved: String? ->
            selectedVerse = vNum
            noteText = saved ?: ""
            showHighlightNotes = false
            showNotesEditor = true
        }
    }

    val onVerseLong = remember {
        { vNum: Int, saved: String? ->
            selectedVerse = vNum
            noteText = saved ?: ""
            showHighlightNotes = true
            showNotesEditor = false
        }
    }

    val onVerseReset = remember(viewModel) {
        { vNum: Int ->
            viewModel.saveHighlight(vNum, Color.Transparent)
            viewModel.saveNote(vNum, "")
            if (selectedVerse == vNum) noteText = ""
        }
    }

    val onLoadChapter = remember(viewModel) {
        { bookId: Int, chap: Int ->
            viewModel.loadChapter(bookId, chap)
        }
    }

    val lastJumpKey = remember { mutableStateOf<String?>(null) }

    LaunchedEffect(
        state.bookId,
        state.chapter,
        state.targetVerse
    ) {
        val jumpKey =
            "${state.bookId}-${state.chapter}-${state.targetVerse}"

        if (jumpKey == lastJumpKey.value) return@LaunchedEffect
        if (state.verses.isEmpty()) return@LaunchedEffect

        lastJumpKey.value = jumpKey

        selectedVerse = null
        showHighlightNotes = false
        showNotesEditor = false

        if (state.targetVerse != null) {
            val index = state.targetVerse!!.coerceIn(1, state.verses.size)

            if (
                listState.firstVisibleItemIndex != index ||
                listState.firstVisibleItemScrollOffset != 0
            ) {
                listState.scrollToItem(index, scrollOffset = 0)
            }
        } else {
            if (
                listState.firstVisibleItemIndex != 0 ||
                listState.firstVisibleItemScrollOffset != 0
            ) {
                listState.scrollToItem(0, scrollOffset = 0)
            }
        }
    }

    if (showPicker) {
        BookPickerDialog(
            oldTestament = oldTestament,
            newTestament = newTestament,
            currentBookId = state.bookId,
            currentChapter = state.chapter,
            surface = surface,
            onBg = onBg,
            surfaceVariant = surfaceVariant,
            primary = primary,
            onDismiss = { showPicker = false },
            onPickChapter = { bookId, chap ->
                showPicker = false
                onLoadChapter(bookId, chap)
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            val isFirstLoad = state.verses.isEmpty() && state.isLoading

            if (!isFirstLoad) {
                BibleHeader(
                    bookName = state.bookName,
                    chapter = state.chapter,
                    onBg = onBg
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(
                            horizontal = 18.dp,
                            vertical = 12.dp
                        )
                ) {
                    Text(
                        text = "",
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = onBg
                    )
                }
            }

            if (state.verses.isEmpty() && state.isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = primary)
                }
            } else if (state.verses.isEmpty() && state.error != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Couldn't load verses",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            color = onBg
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            state.error!!,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            color = onSurfaceVariant
                        )

                        Spacer(Modifier.height(16.dp))

                        Button(
                            onClick = {
                                viewModel.loadChapter(
                                    state.bookId,
                                    state.chapter,
                                    state.targetVerse
                                )
                            }
                        ) {
                            Text("Retry")
                        }
                    }
                }
            } else {
                // ALIGNED WITH OpenEW - Swipe to change chapter, no shaking.
                // Only fires on drag END + threshold 100px, so vertical scroll is clean.
                // Swipe LEFT = next chapter, Swipe RIGHT = previous chapter.
                // Handles book ends: Genesis 50 -> Exodus 1, Exodus 1 -> Genesis 50.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(state.bookId, state.chapter, state.isLoading) {
                            var totalDrag = 0f
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (state.isLoading) {
                                        totalDrag = 0f
                                        return@detectHorizontalDragGestures
                                    }
                                    val bookId = state.bookId
                                    val chapter = state.chapter
                                    val totalChapters = BookCatalog.books
                                        .firstOrNull { it.id == bookId }
                                        ?.chapters ?: 1
                                    if (totalDrag < -100f) {
                                        // Swipe LEFT -> next
                                        if (chapter < totalChapters) {
                                            viewModel.loadChapter(bookId, chapter + 1)
                                        } else if (bookId < 66) {
                                            viewModel.loadChapter(bookId + 1, 1)
                                        }
                                    } else if (totalDrag > 100f) {
                                        // Swipe RIGHT -> previous
                                        if (chapter > 1) {
                                            viewModel.loadChapter(bookId, chapter - 1)
                                        } else if (bookId > 1) {
                                            val prevTotal = BookCatalog.books
                                                .firstOrNull { it.id == bookId - 1 }
                                                ?.chapters ?: 1
                                            viewModel.loadChapter(bookId - 1, prevTotal)
                                        }
                                    }
                                    totalDrag = 0f
                                },
                                onHorizontalDrag = { _, dragAmount ->
                                    totalDrag += dragAmount
                                }
                            )
                        }
                ) {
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
                        highlights = highlights,
                        notes = notes,
                        onVerseTap = onVerseTap,
                        onVerseLong = onVerseLong,
                        onVerseReset = onVerseReset
                    )
                }

                if (state.isLoading) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = primary
                    )
                }
            }
        }

        // KEPT - Edge book picker, untouched. 24dp left edge drag opens book menu.
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .width(24.dp)
                .pointerInput(showPicker) {
                    var totalDrag = 0f

                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (totalDrag > 80f && !showPicker) {
                                showPicker = true
                            }
                            totalDrag = 0f
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            totalDrag += dragAmount
                        }
                    )
                }
        )
    }

    val selectedNote =
        if (selectedVerse != null) notes[selectedVerse] else null

    if (
        showHighlightNotes &&
        selectedVerse != null &&
        !showNotesEditor
    ) {
        ModalBottomSheet(
            onDismissRequest = {
                showHighlightNotes = false
            },
            sheetState = highlightSheetState,
            containerColor = surface,
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "${state.bookName} ${state.chapter}:${selectedVerse}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = onSurfaceVariant
                )

                if (!selectedNote.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        selectedNote,
                        fontSize = 14.sp,
                        color = onBg
                    )
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    highlightColors.forEach { color ->
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(color)
                                .clickable {
                                    if (highlights[selectedVerse] == color) {
                                        // Tap same colour again = unhighlight, reset note too
                                        viewModel.saveHighlight(selectedVerse!!, Color.Transparent)
                                        viewModel.saveNote(selectedVerse!!, "")
                                        noteText = ""
                                    } else {
                                        viewModel.saveHighlight(selectedVerse!!, color)
                                    }
                                    showHighlightNotes = false
                                }
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(surfaceVariant)
                            .clickable {
                                showHighlightNotes = false
                                showNotesEditor = true
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("📝", fontSize = 18.sp)
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(surfaceVariant)
                            .clickable {
                                // Clear: reset highlight colour AND note together
                                viewModel.saveHighlight(selectedVerse!!, Color.Transparent)
                                viewModel.saveNote(selectedVerse!!, "")
                                noteText = ""
                                showHighlightNotes = false
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = onBg)
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    "Tap colour again or ✕ to clear highlight and note",
                    fontSize = 12.sp,
                    color = onSurfaceVariant
                )
            }
        }
    }

    if (showNotesEditor && selectedVerse != null) {
        ModalBottomSheet(
            onDismissRequest = {
                showNotesEditor = false
            },
            sheetState = notesSheetState,
            containerColor = surface,
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp
            )
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .padding(bottom = 24.dp)
            ) {
                NotesCard(
                    selectedBook = state.bookName,
                    selectedChapter = state.chapter,
                    selectedVerse = selectedVerse,
                    noteText = noteText,
                    panel = surfaceVariant,
                    gold = primary,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    onNoteTextChange = {
                        noteText = it
                    },
                    onSaveNote = {
                        if (noteText.isBlank()) {
                            // Cleared note = reset highlight too
                            viewModel.saveNote(selectedVerse!!, "")
                            viewModel.saveHighlight(selectedVerse!!, Color.Transparent)
                        } else {
                            viewModel.saveNote(selectedVerse!!, noteText)
                        }
                        showNotesEditor = false
                    }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "✕ Clear note and highlight",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = onBg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(surfaceVariant)
                        .clickable {
                            viewModel.saveNote(selectedVerse!!, "")
                            viewModel.saveHighlight(selectedVerse!!, Color.Transparent)
                            noteText = ""
                            showNotesEditor = false
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun BibleHeader(
    bookName: String,
    chapter: Int,
    onBg: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(
                horizontal = 18.dp,
                vertical = 12.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$bookName $chapter",
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold,
            color = onBg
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
    highlights: Map<Int, Color>,
    notes: Map<Int, String>,
    onVerseTap: (Int, String?) -> Unit,
    onVerseLong: (Int, String?) -> Unit,
    onVerseReset: (Int) -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 32.dp)
        ) {
            item(
                contentType = "header",
                key = "summary-$bookId-$chapter"
            ) {
                if (
                    summary.isNotBlank() ||
                    whatHappened.isNotBlank() ||
                    application.isNotBlank()
                ) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = surfaceVariant
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            if (summary.isNotBlank()) {
                                Text(
                                    "SUMMARY",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = onBg
                                )

                                Spacer(Modifier.height(4.dp))

                                Text(
                                    summary,
                                    fontSize = fontSize,
                                    lineHeight = lineHeight,
                                    color = onBg
                                )

                                Spacer(Modifier.height(12.dp))
                            }

                            if (whatHappened.isNotBlank()) {
                                Text(
                                    "WHAT HAPPENED",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = onBg
                                )

                                Spacer(Modifier.height(4.dp))

                                Text(
                                    whatHappened,
                                    fontSize = fontSize,
                                    lineHeight = lineHeight,
                                    color = onBg
                                )

                                Spacer(Modifier.height(12.dp))
                            }

                            if (application.isNotBlank()) {
                                Text(
                                    "APPLICATION",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = onBg
                                )

                                Spacer(Modifier.height(4.dp))

                                Text(
                                    application,
                                    fontSize = fontSize,
                                    lineHeight = lineHeight,
                                    color = onBg
                                )
                            }
                        }
                    }
                }
            }

            items(
                verses,
                key = { it.verse },
                contentType = { "verse" }
            ) { verse ->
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
                    onLongPress = onVerseLong,
                    onReset = onVerseReset
                )
            }
        }
    }
}

@Composable
private fun BookPickerDialog(
    oldTestament: List<BookInfo>,
    newTestament: List<BookInfo>,
    currentBookId: Int,
    currentChapter: Int,
    surface: Color,
    onBg: Color,
    surfaceVariant: Color,
    primary: Color,
    onDismiss: () -> Unit,
    onPickChapter: (Int, Int) -> Unit
) {
    var expandedBookId by remember {
        mutableIntStateOf(currentBookId)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize()
        ) {
            val drawerWidth =
                (maxWidth * 0.55f).coerceAtMost(205.dp)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.38f))
                    .clickable {
                        onDismiss()
                    }
            )

            Column(
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .clip(
                        RoundedCornerShape(
                            topEnd = 16.dp,
                            bottomEnd = 16.dp
                        )
                    )
                    .background(surface)
                    .pointerInput(Unit) {
                        var totalDrag = 0f

                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (totalDrag < -80f) {
                                    onDismiss()
                                }
                                totalDrag = 0f
                            },
                            onHorizontalDrag = { _, dragAmount ->
                                totalDrag += dragAmount
                            }
                        )
                    }
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 12.dp, end = 0.dp)
                ) {
                    item(contentType = "header") {
                        Text(
                            text = "OLD TESTAMENT",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            color = primary,
                            modifier = Modifier.padding(
                                top = 16.dp,
                                bottom = 8.dp,
                                start = 8.dp
                            )
                        )
                    }

                    items(
                        oldTestament,
                        key = { it.id },
                        contentType = { "book" }
                    ) { book ->
                        BookRow(
                            book = book,
                            expanded = expandedBookId == book.id,
                            currentBookId = currentBookId,
                            currentChapter = currentChapter,
                            onBg = onBg,
                            surfaceVariant = surfaceVariant,
                            primary = primary,
                            onToggle = {
                                expandedBookId =
                                    if (expandedBookId == book.id) {
                                        -1
                                    } else {
                                        book.id
                                    }
                            },
                            onPickChapter = onPickChapter
                        )
                    }

                    item(contentType = "header") {
                        Text(
                            text = "NEW TESTAMENT",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            color = primary,
                            modifier = Modifier.padding(
                                top = 16.dp,
                                bottom = 8.dp,
                                start = 8.dp
                            )
                        )
                    }

                    items(
                        newTestament,
                        key = { it.id },
                        contentType = { "book" }
                    ) { book ->
                        BookRow(
                            book = book,
                            expanded = expandedBookId == book.id,
                            currentBookId = currentBookId,
                            currentChapter = currentChapter,
                            onBg = onBg,
                            surfaceVariant = surfaceVariant,
                            primary = primary,
                            onToggle = {
                                expandedBookId =
                                    if (expandedBookId == book.id) {
                                        -1
                                    } else {
                                        book.id
                                    }
                            },
                            onPickChapter = onPickChapter
                        )
                    }

                    item {
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookRow(
    book: BookInfo,
    expanded: Boolean,
    currentBookId: Int,
    currentChapter: Int,
    onBg: Color,
    surfaceVariant: Color,
    primary: Color,
    onToggle: () -> Unit,
    onPickChapter: (Int, Int) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(
                    if (expanded) {
                        surfaceVariant.copy(alpha = 0.55f)
                    } else {
                        Color.Transparent
                    }
                )
                .clickable {
                    onToggle()
                }
                .padding(
                    horizontal = 10.dp,
                    vertical = 11.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = book.name,
                fontSize = 14.sp,
                fontWeight = if (expanded) {
                    FontWeight.Bold
                } else {
                    FontWeight.Medium
                },
                // FIX - Genesis gold -> normal bold black like OpenEW.
                // Old: color = if (expanded) primary else onBg
                // New: always onBg (black in light, white in dark), Bold kept when expanded.
                color = onBg
            )
        }

        if (expanded) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 8.dp,
                        end = 0.dp,
                        bottom = 10.dp,
                        top = 4.dp
                    ),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (chap in 1..book.chapters) {
                    val isCurrent =
                        book.id == currentBookId &&
                            chap == currentChapter

                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (isCurrent) primary else surfaceVariant
                            )
                            .clickable {
                                onPickChapter(book.id, chap)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = chap.toString(),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isCurrent) {
                                Color.White
                            } else {
                                onBg
                            },
                            textAlign = TextAlign.Center
                        )
                    }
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
    onLongPress: (Int, String?) -> Unit,
    onReset: (Int) -> Unit
) {
    val hasNote = !savedNote.isNullOrBlank()
    val hasHighlight = highlightColor != null && highlightColor != Color.Transparent

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            // Soft wash only, so text stays readable in light and dark
            .background(if (hasHighlight) highlightColor!!.copy(alpha = 0.35f) else Color.Transparent)
            .combinedClickable(
                onClick = { if (hasNote) onTapNote(verseNum, savedNote) },
                onLongClick = { if (hasHighlight || hasNote) onReset(verseNum) else onLongPress(verseNum, savedNote) }
            )
            .padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 10.dp)
    ) {
        Text(
            "$verseNum  $verseText",
            fontSize = fontSize,
            lineHeight = lineHeight,
            color = onBg,
            modifier = Modifier.fillMaxWidth()
        )
        if (hasNote) {
            // Note icon at the bottom, under the last sentence of the verse
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.End
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(surfaceVariant)
                        .combinedClickable(onClick = { onTapNote(verseNum, savedNote) }, onLongClick = { onReset(verseNum) }),
                    contentAlignment = Alignment.Center
                ) {
                    Text("📝", fontSize = 15.sp)
                }
            }
        }
    }
}
