package com.ewbible.app.openew

import android.text.Html
import android.widget.TextView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ewbible.app.ui.components.BookDrawer

@Composable
fun OpenEWTab(viewModel: OpenEWViewModel) {
    val state by viewModel.state.collectAsState()
    val density = LocalDensity.current
    val listState = rememberLazyListState()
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
            if (state.html.isNotBlank()) {
                AndroidView(
                    factory = { ctx ->
                        TextView(ctx).apply {
                            textSize = 15f
                            setLineSpacing(0f, 1.35f)
                        }
                    },
                    update = { tv ->
                        tv.text = Html.fromHtml(state.html, Html.FROM_HTML_MODE_COMPACT)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (!state.isLoading) {
                Text("No commentary for this chapter.", fontSize = 15.sp)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}
