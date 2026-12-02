package com.ewbible.app.openew

import android.graphics.Typeface
import android.text.Html
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.widget.TextView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo

private val VerseGold = android.graphics.Color.parseColor("#C9A227")

private val VERSE_REGEX: Regex by lazy {
    val names = BookCatalog.books.map { it.name }
        .distinct()
        .sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }
    val abbrev = "Gen|Exod|Ex|Lev|Num|Deut|Josh|Judg|Ruth|1 Sam|2 Sam|1 Kings|2 Kings|1 Chr|2 Chr|Ezra|Neh|Esth|Job|Ps|Prov|Eccl|Song|Isa|Jer|Lam|Ezek|Dan|Hos|Joel|Amos|Obad|Jonah|Mic|Nah|Hab|Zeph|Hag|Zech|Mal|Matt|Mark|Luke|John|Acts|Rom|1 Cor|2 Cor|Gal|Eph|Phil|Col|1 Thess|2 Thess|1 Tim|2 Tim|Titus|Philem|Heb|James|1 Pet|2 Pet|1 John|2 John|3 John|Jude|Rev"
    Regex("\\b(?:$names|$abbrev)\\s+\\d+:\\d+(?:-\\d+)?\\b")
}

@Composable
fun OpenEWTab(
    viewModel: OpenEWViewModel,
    onReadBible: (String) -> Unit = {}
) {
    val state by viewModel.state.collectAsState()
    val density = LocalDensity.current
    val listState = rememberLazyListState()

    var showPicker by remember { mutableStateOf(false) }
    var pickingChapter by remember { mutableStateOf(false) }
    var tempBook by remember { mutableStateOf<BookInfo?>(null) }

    var selectedVerse by remember { mutableStateOf<String?>(null) }
    var popupText by remember { mutableStateOf<String?>(null) }
    var popupLoading by remember { mutableStateOf(false) }

    LaunchedEffect(state.bookId, state.chapter) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(selectedVerse) {
        val ref = selectedVerse ?: return@LaunchedEffect
        popupText = null
        popupLoading = true
        popupText = viewModel.getVerseText(ref)
        popupLoading = false
    }

    if (selectedVerse != null) {
        val ref = selectedVerse!!
        val displayName = viewModel.parseVerseRef(ref)?.displayName ?: ref
        Dialog(onDismissRequest = { selectedVerse = null }) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(8.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = displayName,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFC9A227),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { selectedVerse = null }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    when {
                        popupLoading -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Loading...", fontSize = 15.sp, color = Color.Gray)
                            }
                        }
                        !popupText.isNullOrBlank() -> {
                            Text(text = popupText!!, fontSize = 15.sp, lineHeight = 22.sp)
                        }
                        else -> {
                            Text(
                                text = "Verse not found. Tap Read Bible below to read $displayName in full context.",
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                                color = Color.Gray
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            val toOpen = displayName
                            selectedVerse = null
                            onReadBible(toOpen)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC9A227))
                    ) {
                        Text("Read Bible", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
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
            DropdownMenu(expanded = showPicker, onDismissRequest = { showPicker = false }) {
                if (!pickingChapter) {
                    Text(text = "  Select Book", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    BookCatalog.books.forEach { book ->
                        DropdownMenuItem(text = { Text(book.name) }, onClick = { tempBook = book; pickingChapter = true })
                    }
                } else {
                    val book = tempBook ?: BookCatalog.books.first()
                    DropdownMenuItem(text = { Text("← Back to ${book.name}") }, onClick = { pickingChapter = false })
                    Text(text = "  ${book.name} - Select Chapter", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    (1..book.chapters).forEach { chap ->
                        DropdownMenuItem(text = { Text("Chapter $chap") }, onClick = {
                            showPicker = false; pickingChapter = false; viewModel.loadChapter(book.id, chap)
                        })
                    }
                }
            }
        }

        if (state.isLoading && state.html.isBlank()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Wait..", fontSize = 15.sp)
                }
            }
        } else if (state.error != null && state.html.isBlank()) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't load commentary", fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(state.error!!, fontSize = 14.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { viewModel.loadChapter(state.bookId, state.chapter) }) { Text("Retry") }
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
                            onDragStart = { offset -> startX = offset.x; totalDrag = 0f },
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
                    if (state.html.isNotBlank()) {
                        AndroidView(
                            factory = { ctx ->
                                TextView(ctx).apply {
                                    textSize = 15f
                                    setLineSpacing(0f, 1.35f)
                                    movementMethod = LinkMovementMethod.getInstance()
                                    highlightColor = android.graphics.Color.TRANSPARENT
                                }
                            },
                            update = { tv ->
                                val spanned = Html.fromHtml(state.html, Html.FROM_HTML_MODE_COMPACT)
                                val builder = SpannableStringBuilder(spanned)
                                VERSE_REGEX.findAll(builder.toString()).forEach { match ->
                                    val ref = match.value
                                    val start = match.range.first
                                    val end = match.range.last + 1
                                    builder.setSpan(ForegroundColorSpan(VerseGold), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                    builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                    builder.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                    builder.setSpan(
                                        object : ClickableSpan() {
                                            override fun onClick(widget: View) { selectedVerse = ref }
                                            override fun updateDrawState(ds: TextPaint) {
                                                ds.color = VerseGold
                                                ds.isUnderlineText = true
                                                ds.isFakeBoldText = true
                                            }
                                        },
                                        start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                                    )
                                }
                                tv.text = builder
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