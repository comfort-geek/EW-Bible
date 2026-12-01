package com.ewbible.app.bible

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.ui.components.BookDrawer

@Composable
fun BibleTab(viewModel: BibleViewModel) {
    val state by viewModel.state.collectAsState()
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var showDrawer by remember { mutableStateOf(false) }

    LaunchedEffect(state.bookId, state.chapter) {
        listState.scrollToItem(0)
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
                    onHorizontalDrag = { _, dragAmount ->
                        totalDrag += dragAmount
                    },
                    onDragEnd = {
                        val width = size.width.toFloat()
                        val isLeftEdge = startX < edgeWidthPx
                        val isRightEdge = startX > width - edgeWidthPx

                        if (isLeftEdge && totalDrag > 150f) {
                            viewModel.previousChapter()
                        } else if (isRightEdge && totalDrag < -150f) {
                            viewModel.nextChapter()
                        }
                    }
                )
            }
            .padding(horizontal = 16.dp)
    ) {
        // Header: TEXT ONLY, NO BUTTONS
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

        // Summary: ALWAYS OPEN, NO BUTTONS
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

        // Verses
        items(state.verses, key = { it.verse }) { verse ->
            Row(Modifier.padding(bottom = 10.dp)) {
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
}
