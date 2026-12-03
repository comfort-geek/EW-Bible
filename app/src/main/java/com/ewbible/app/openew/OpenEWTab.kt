package com.ewbible.app.openew

import android.graphics.Typeface
import android.text.Html
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo

// CHANGED: Gold -> Dark Blue for ALL links / popups
private val VerseDarkBlue = android.graphics.Color.parseColor("#1E3A8A")
private val VerseDarkBlueCompose = Color(0xFF1E3A8A)

private val VERSE_REGEX: Regex by lazy {
    val names = BookCatalog.allNamesForRegex()
        .sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }
    Regex("\\b(?:$names)\\s+\\d+:\\d+(?:-\\d+)?\\b")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenEWTab(
    viewModel: OpenEWViewModel,
    onReadBible: (String) -> Unit = {},
    fontSizeSp: Float = 18f
) {
    val state by viewModel.state.collectAsState()
    val listState = rememberLazyListState()

    var showPicker by remember { mutableStateOf(false) }
    var expandedBookId by remember { mutableStateOf<Int?>(null) }

    var selectedVerse by remember { mutableStateOf<String?>(null) }
    var popupText by remember { mutableStateOf<String?>(null) }
    var popupLoading by remember { mutableStateOf(false) }

    var totalDrag by remember { mutableStateOf(0f) }

    val onVerseClickState = rememberUpdatedState { ref: String -> selectedVerse = ref }

    val cachedSpanned: Spanned? = remember(state.html) {
        if (state.html.isBlank()) null else buildSpanned(state.html) { ref ->
            onVerseClickState.value(ref)
        }
    }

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
        ModalBottomSheet(
            onDismissRequest = { selectedVerse = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color.White,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.5f)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // CHANGED: Gold -> Dark Blue
                    Text(text = displayName, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = VerseDarkBlueCompose, modifier = Modifier.weight(1f))
                    IconButton(onClick = { selectedVerse = null }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    when {
                        popupLoading -> Text("Loading...", fontSize = fontSizeSp.sp, color = Color.Gray)
                        // CHANGED: Was FontWeight.Bold for everything - now Normal, like Bible
                        !popupText.isNullOrBlank() -> Text(text = popupText!!, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp, color = Color.Black, fontWeight = FontWeight.Normal)
                        else -> Text(text = "Verse not found. Tap Read Bible below to read $displayName in full context.", fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp, color = Color.Gray)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { val toOpen = displayName; selectedVerse = null; onReadBible(toOpen) },
                    modifier = Modifier.fillMaxWidth(),
                    // CHANGED: Gold -> Dark Blue
                    colors = ButtonDefaults.buttonColors(containerColor = VerseDarkBlueCompose)
                ) { Text("Read Bible", color = Color.White, fontWeight = FontWeight.Bold) }
            }
        }
    }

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
                // CHANGED: Menu smaller - 280dp wide, 88% height, not full screen
                // CHANGED: Left swipe to close ONLY - swipe left closes picker, does NOT change chapter
                var pickerDrag by remember { mutableStateOf(0f) }
                Box(
                    modifier = Modifier
                        .width(280.dp)
                        .fillMaxHeight(0.88f)
                        .align(Alignment.CenterStart)
                        .background(Color.White, RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp))
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (pickerDrag < -80f) showPicker = false
                                    pickerDrag = 0f
                                },
                                onHorizontalDrag = { _, dragAmount -> pickerDrag += dragAmount }
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    val allBooks = BookCatalog.books
                    val otBooks = allBooks.take(39)
                    val ntBooks = allBooks.drop(39)

                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item { SectionHeader("Old Testament") }
                        items(otBooks) { book -> BookRow(book, expandedBookId, { expandedBookId = if (expandedBookId == book.id) null else book.id }, { chap ->
                            showPicker = false; expandedBookId = null; viewModel.loadChapter(book.id, chap)
                        }) }
                        item { SectionHeader("New Testament") }
                        items(ntBooks) { book -> BookRow(book, expandedBookId, { expandedBookId = if (expandedBookId == book.id) null else book.id }, { chap ->
                            showPicker = false; expandedBookId = null; viewModel.loadChapter(book.id, chap)
                        }) }
                        item { Spacer(Modifier.height(24.dp)) }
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
                modifier = Modifier.clickable { showPicker = true }
            )
        }

        if (state.isLoading && state.html.isBlank()) {
            Box(modifier = Modifier.fillMaxSize()) {}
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
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.bookId, state.chapter) {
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
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)
                ) {
                    item(contentType = "commentary") {
                        if (cachedSpanned != null) {
                            AndroidView(
                                factory = { ctx ->
                                    TextView(ctx).apply {
                                        textSize = fontSizeSp
                                        // CHANGED: 1.35 -> 1.5 line spacing, like Bible, + justified
                                        setLineSpacing(0f, 1.5f)
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                            justificationMode = android.text.Layout.JUSTIFICATION_MODE_INTER_WORD
                                        }
                                        movementMethod = LinkMovementMethod.getInstance()
                                        highlightColor = android.graphics.Color.TRANSPARENT
                                        setTextColor(android.graphics.Color.BLACK)
                                        // CHANGED: Was BOLD_ITALIC for everything - now NORMAL
                                        // Bold / Italic now comes ONLY from HTML <b> / <i>
                                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                                    }
                                },
                                update = { tv ->
                                    if (tv.textSize / tv.resources.displayMetrics.scaledDensity != fontSizeSp) {
                                        tv.textSize = fontSizeSp
                                    }
                                    if (tv.text !== cachedSpanned) {
                                        tv.text = cachedSpanned
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else if (!state.isLoading) {
                            Text("No commentary for this chapter.", fontSize = fontSizeSp.sp)
                        }
                        Spacer(Modifier.height(32.dp))
                    }
                }
            }
        }
    }
}

// FIX: Do NOT force Bold/Italic on whole text - respect HTML
private fun buildSpanned(html: String, onVerseClick: (String) -> Unit): Spanned {
    val spanned = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
    val builder = SpannableStringBuilder(spanned)
    if (builder.isEmpty()) return builder
    // REMOVED: StyleSpan(BOLD_ITALIC) over 0..length - this made EVERYTHING bold
    // REMOVED: ForegroundColorSpan(BLACK) over 0..length - Html already handles color
    VERSE_REGEX.findAll(builder.toString()).forEach { match ->
        val ref = match.value
        val start = match.range.first
        val end = match.range.last + 1
        // CHANGED: Gold background -> Dark Blue background
        builder.setSpan(BackgroundColorSpan(VerseDarkBlue), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        builder.setSpan(ForegroundColorSpan(android.graphics.Color.WHITE), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        builder.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        builder.setSpan(
            object : ClickableSpan() {
                override fun onClick(widget: View) { onClick(widget) }
                override fun updateDrawState(ds: TextPaint) {
                    ds.color = android.graphics.Color.WHITE
                    ds.bgColor = VerseDarkBlue
                    ds.isUnderlineText = true
                    ds.isFakeBoldText = true
                }
            },
            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }
    return builder
}

@Composable
private fun SectionHeader(title: String) {
    // CHANGED: Smaller header - 16sp -> 14sp, less padding
    Text(text = title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF4A2E9E), modifier = Modifier.padding(vertical = 8.dp))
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
            // CHANGED: 12dp -> 8dp padding, 16sp -> 15sp
            modifier = Modifier.fillMaxWidth().clickable { onToggle() }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = book.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null)
        }
        if (expanded) {
            (1..book.chapters).forEach { chap ->
                Text(
                    text = "Chapter $chap",
                    // CHANGED: 15sp -> 14sp, tighter padding
                    fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth().clickable { onChapter(chap) }.padding(start = 16.dp, top = 7.dp, bottom = 7.dp)
                )
            }
        }
    }
}