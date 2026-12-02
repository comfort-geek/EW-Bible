package com.ewbible.app.openew

import android.text.Html
import android.widget.TextView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo

@Composable
fun OpenEWTab(viewModel: OpenEWViewModel) {
    val state by viewModel.state.collectAsState()
    val density = LocalDensity.current
    val listState = rememberLazyListState()

    // ONE DROPDOWN ONLY - same as BibleTab
    var showPicker by remember { mutableStateOf(false) }
    var pickingChapter by remember { mutableStateOf(false) } // false = pick book, true = pick chapter
    var tempBook by remember { mutableStateOf<BookInfo?>(null) }

    LaunchedEffect(state.bookId, state.chapter) {
        listState.scrollToItem(0)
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
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable {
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
                    // STEP 1: PICK BOOK - from BookCatalog
                    Text(
                        text = "  Select Book",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    BookCatalog.books.forEach { book ->
                        DropdownMenuItem(
                            text = { Text(book.name) },
                            onClick = {
                                tempBook = book
                                pickingChapter = true // stay open, now show chapters
                            }
                        )
                    }
                } else {
                    // STEP 2: PICK CHAPTER - same popup
                    val book = tempBook ?: BookCatalog.books.first()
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

        // FIX: SHOW LOADING / ERROR / RETRY - was blank / "No commentary" before
        if (state.isLoading && state.html.isBlank()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Loading ${state.bookName} ${state.chapter}...", fontSize = 15.sp)
                }
            }
        } else if (state.error != null && state.html.isBlank()) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't load commentary", fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(state.error!!, fontSize = 14.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { viewModel.loadChapter(state.bookId, state.chapter) }) {
                        Text("Retry")
                    }
                }
            }
        } else {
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
    }
}
