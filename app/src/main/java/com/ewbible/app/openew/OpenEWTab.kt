package com.ewbible.app.openew

import android.graphics.Typeface
import android.text.Html
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    // FIX: Cache - tap same verse again = instant, no DB
    val verseCache = remember { mutableStateMapOf<String, String?>() }
    val scope = rememberCoroutineScope()

    var totalDrag by remember { mutableStateOf(0f) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val onVerseClick: (String) -> Unit = { ref ->
        // FIX: Open sheet IMMEDIATELY, don't wait for DB
        // If cached, show text instantly. If not, show Loading and fetch in background.
        selectedVerse = ref
        if (verseCache.containsKey(ref)) {
            popupText = verseCache[ref]
            popupLoading = false
        } else {
            popupText = null
            popupLoading = true
        }
    }

    val cachedSpanned: Spanned? = remember(state.html) {
        if (state.html.isBlank()) null else buildSpanned(state.html, onVerseClick)
    }

    LaunchedEffect(state.bookId, state.chapter) {
        listState.scrollToItem(0)
    }

    // FIX: Preload ALL verse links in this chapter in background
    // By the time user taps, it's already in verseCache = no lag
    LaunchedEffect(state.html) {
        if (state.html.isBlank()) return@LaunchedEffect
        withContext(Dispatchers.Default) {
            val refs = VERSE_REGEX.findAll(state.html).map { it.value }.distinct().toList()
            for (ref in refs) {
                if (verseCache.containsKey(ref)) continue
                try {
                    val text = viewModel.getVerseText(ref)
                    verseCache[ref] = text
                    // If this is the currently open popup, update it live
                    if (selectedVerse == ref) {
                        popupText = text
                        popupLoading = false
                    }
                } catch (_: Exception) { }
            }
        }
    }

    // FIX: Only fetch on tap if NOT already preloaded / cached
    LaunchedEffect(selectedVerse) {
        val ref = selectedVerse ?: return@LaunchedEffect
        if (verseCache.containsKey(ref)) {
            popupText = verseCache[ref]
            popupLoading = false
            return@LaunchedEffect
        }
        popupLoading = true
        popupText = null
        val text = try {
            viewModel.getVerseText(ref)
        } catch (_: Exception) { null }
        verseCache[ref] = text
        // Only update if user hasn't tapped another verse meanwhile
        if (selectedVerse == ref) {
            popupText = text
            popupLoading = false
        }
    }

    if (selectedVerse != null) {
        val ref = selectedVerse!!
        val displayName = viewModel.parseVerseRef(ref)?.displayName ?: ref
        ModalBottomSheet(
            onDismissRequest = { selectedVerse = null },
            sheetState = sheetState,
            containerColor = Color.White,
            contentColor = Color.Black,
            scrimColor = Color.Transparent,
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
                    Text(text = displayName, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = VerseDarkBlueCompose, modifier = Modifier.weight(1f))
                    IconButton(onClick = { selectedVerse = null }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = VerseDarkBlueCompose)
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
                        !popupText.isNullOrBlank() -> Text(text = popupText!!, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp, color = Color.Black, fontWeight = FontWeight.Normal)
                        else -> Text(text = "Verse not found. Tap Read Bible below to read $displayName in full context.", fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp, color = Color.Gray)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { val toOpen = displayName; selectedVerse = null; onReadBible(toOpen) },
                    modifier = Modifier.fillMaxWidth(),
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
                        .background(Color.Transparent)
                        .clickable { showPicker = false }
                )
                var pickerDrag by remember { mutableStateOf(0f) }
                Box(
                    modifier = Modifier
                        .width(160.dp)
                        .fillMaxHeight(1f)
                        .align(Alignment.TopStart)
                        .background(Color.White)
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (pickerDrag < -80f) showPicker = false
                                    pickerDrag = 0f
                                },
                                onHorizontalDrag = { _, dragAmount -> pickerDrag += dragAmount }
                            )
                        }
                        .padding(horizontal = 8.dp, vertical = 8.dp)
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
                                        setLineSpacing(0f, 1.5f)
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                            justificationMode = android.text.Layout.JUSTIFICATION_MODE_INTER_WORD
                                        }
                                        movementMethod = LinkMovementMethod.getInstance()
                                        highlightColor = android.graphics.Color.TRANSPARENT
                                        setTextColor(android.graphics.Color.BLACK)
                                        setLinkTextColor(android.graphics.Color.BLACK)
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

private fun buildSpanned(html: String, onVerseClick: (String) -> Unit): Spanned {
    val spanned = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
    val builder = SpannableStringBuilder(spanned)
    if (builder.isEmpty()) return builder
    VERSE_REGEX.findAll(builder.toString()).forEach { match ->
        val ref = match.value
        val start = match.range.first
        val end = match.range.last + 1
        builder.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        builder.setSpan(
            object : ClickableSpan() {
                override fun onClick(widget: View) {
                    onVerseClick(ref)
                }
                override fun updateDrawState(ds: TextPaint) {
                    ds.bgColor = android.graphics.Color.TRANSPARENT
                    ds.isUnderlineText = true
                    ds.isFakeBoldText = false
                }
            },
            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }
    return builder
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        color = Color.Black,
        modifier = Modifier.padding(vertical = 10.dp)
    )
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
            modifier = Modifier.fillMaxWidth().clickable { onToggle() }.padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = book.name,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color.Black,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f)
            )
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = Color.Black
            )
        }
        if (expanded) {
            (1..book.chapters).forEach { chap ->
                Text(
                    text = "Chapter $chap",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color.Black,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.fillMaxWidth().clickable { onChapter(chap) }.padding(start = 12.dp, top = 7.dp, bottom = 7.dp)
                )
            }
        }
    }
}