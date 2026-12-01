package com.ewbible.app.bible

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun BibleTab(viewModel: BibleViewModel) {
    val state by viewModel.state.collectAsState()
    val listState = rememberLazyListState()

    // Reset scroll to top when chapter changes
    LaunchedEffect(state.bookId, state.chapter) {
        listState.scrollToItem(0)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(state.bookId, state.chapter) {
                var totalDrag = 0f
                var startX = -1f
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
                        val isLeftEdge = startX < 48.dp.toPx()
                        val isRightEdge = startX > width - 48.dp.toPx()

                        // Swipe from LEFT edge to the right = previous chapter
                        // Swipe from RIGHT edge to the left = next chapter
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
        // --- Header: text only, NO buttons ---
        item {
            Spacer(Modifier.height(16.dp))
            Text(
                text = "${state.bookName} ${state.chapter}",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(16.dp))
        }

        // --- Summary: ALWAYS OPEN, NO buttons ---
        item {
            Text("SUMMARY", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(state.summary, fontSize = 15.sp)
            Spacer(Modifier.height(16.dp))

            Text("WHAT HAPPENED", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(state.whatHappened, fontSize = 15.sp)
            Spacer(Modifier.height(16.dp))

            Text("APPLICATION", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(state.application, fontSize = 15.sp)
            Spacer(Modifier.height(24.dp))
        }

        // --- Verses ---
        items(state.verses) { verse ->
            Row(Modifier.padding(bottom = 10.dp)) {
                Text(
                    text = "${verse.verse}  ",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(text = verse.text, fontSize = 15.sp)
            }
        }

        item { Spacer(Modifier.height(32.dp)) }
    }
}
