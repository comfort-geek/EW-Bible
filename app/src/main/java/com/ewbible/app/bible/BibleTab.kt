package com.ewbible.app.bible

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import com.ewbible.app.ui.components.BookDrawer

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BibleTab(viewModel: BibleViewModel) {
    val state by viewModel.state.collectAsState()
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var showDrawer by remember { mutableStateOf(false) }

    // Long-press state
    var selectedVerse by remember { mutableStateOf<Int?>(null) }
    var showHighlightNotes by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }
    // In-memory highlight: verse -> Color. Replace with your DAO later, UI stays same.
    var highlights by remember { mutableStateOf<Map<Int, Color>>(emptyMap()) }

    LaunchedEffect(state.bookId, state.chapter) {
        listState.scrollToItem(0)
        selectedVerse = null
        showHighlightNotes = false
    }

    if (showDrawer) {
        BookDrawer(
            currentBookId = state.bookId,
            currentChapter = state.chapter,
            onDismiss = { showDrawer = false },
            onBookChapterSelected = { bookId, chapter ->
                viewModel.loadChapter(bookId, chapter)
            }
        )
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
            Spacer(Modifier.height(16.dp))
            Text(
                text = "${state.bookName} ${state.chapter}",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { showDrawer = true }
            )
            Spacer(Modifier.height(16.dp))
        }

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

        // Verses - LONG PRESS added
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
                            noteText = "" // TODO: load saved note from your DAO here
                            showHighlightNotes = true
                        }
                    )
                    .padding(bottom = 10.dp)
            ) {
                Text(
                    text = "${verse.verse}  ",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = verse.text,
                    fontSize = 15.sp
                )
            }
        }

        item { Spacer(Modifier.height(32.dp)) }
    }

    // Bottom sheet for Highlight + Notes
    if (showHighlightNotes && selectedVerse != null) {
        ModalBottomSheet(onDismissRequest = { showHighlightNotes = false }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                HighlightCard(
                    selectedVerse = selectedVerse,
                    panel = MaterialTheme.colorScheme.surfaceVariant,
                    gold = MaterialTheme.colorScheme.primary,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    onHighlightPicked = { color ->
                        highlights = highlights + (selectedVerse!! to color)
                        // TODO: save to your Highlight DAO here
                    },
                    onRemoveHighlight = {
                        highlights = highlights - selectedVerse!!
                        // TODO: delete from your Highlight DAO here
                    },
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
                        // TODO: save noteText to your Notes DAO here
                        showHighlightNotes = false
                    }
                )
            }
        }
    }
}