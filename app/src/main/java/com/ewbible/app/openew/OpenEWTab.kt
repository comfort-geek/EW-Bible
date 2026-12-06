package com.ewbible.app.openew

import android.graphics.Typeface
import android.text.Html
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.View
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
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

private val VerseLinkGold = android.graphics.Color.parseColor("#C9A227")

private val VERSE_REGEX: Regex by lazy {
    val names = BookCatalog.allNamesForRegex()
        .sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }
    Regex("\\b(?:$names)\\s+\\d+:\\d+(?:\\s*[-–—]\\s*\\d+(?::\\d+)?)?\\b")
}

private fun normalizeRef(ref: String): String {
    return ref.replace(Regex("[–—]"), "-").replace(Regex("\\s*-\\s*"), "-").trim()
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
    var chapterPickerBook by remember { mutableStateOf<BookInfo?>(null) }

    var selectedVerse by remember { mutableStateOf<String?>(null) }
    var popupText by remember { mutableStateOf<String?>(null) }
    var popupLoading by remember { mutableStateOf(false) }

    val verseCache = remember { mutableStateMapOf<String, String?>() }
    val scope = rememberCoroutineScope()
    var totalDrag by remember { mutableStateOf(0f) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val bg = MaterialTheme.colorScheme.background
    val surface = MaterialTheme.colorScheme.surface
    val onBg = MaterialTheme.colorScheme.onBackground
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    val onVerseClick: (String) -> Unit = { ref ->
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

    LaunchedEffect(state.html) {
        if (state.html.isBlank()) return@LaunchedEffect
        withContext(Dispatchers.Default) {
            val refs = VERSE_REGEX.findAll(state.html).map { it.value }.distinct().toList()
            for (ref in refs) {
                if (verseCache.containsKey(ref)) continue
                try {
                    val text = viewModel.getVerseText(normalizeRef(ref)) ?: viewModel.getVerseText(ref)
                    verseCache[ref] = text
                    if (selectedVerse == ref) {
                        popupText = text
                        popupLoading = false
                    }
                } catch (_: Exception) { }
            }
        }
    }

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
            viewModel.getVerseText(normalizeRef(ref)) ?: viewModel.getVerseText(ref)
        } catch (_: Exception) { null }
        verseCache[ref] = text
        if (selectedVerse == ref) {
            popupText = text
            popupLoading = false
        }
    }

    if (selectedVerse != null) {
        val ref = selectedVerse!!
        val displayName = viewModel.parseVerseRef(normalizeRef(ref))?.displayName ?: normalizeRef(ref)
        ModalBottomSheet(
            onDismissRequest = { selectedVerse = null },
            sheetState = sheetState,
            containerColor = surface,
            contentColor = onBg,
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
                    Text(text = displayName, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = primary, modifier = Modifier.weight(1f))
                    IconButton(onClick = { selectedVerse = null }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = primary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    when {
                        popupLoading -> Text("Loading...", fontSize = fontSizeSp.sp, color = onSurfaceVariant)
                        !popupText.isNullOrBlank() -> Text(text = popupText!!, fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp, color = onBg, fontWeight = FontWeight.Normal)
                        else -> Text(text = "Verse not found. Tap Read Bible below to read $displayName in full context.", fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.5f).sp, color = onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { val toOpen = displayName; selectedVerse = null; onReadBible(toOpen) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = primary)
                ) { Text("Read Bible", color = onPrimary, fontWeight = FontWeight.Bold) }
            }
        }
    }

    if (chapterPickerBook != null) {
        val book = chapterPickerBook!!
        Dialog(
            onDismissRequest = { chapterPickerBook = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Transparent)
                    .clickable { chapterPickerBook = null },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(320.dp)
                        .heightIn(max = 520.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(surface)
                        .clickable(enabled = false) { }
                        .padding(horizontal = 16.dp, vertical = 16.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(text = book.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = onBg)
                        Spacer(Modifier.height(12.dp))
                        val columns = 5
                        val chapters = (1..book.chapters).toList()
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(chapters.chunked(columns)) { rowChapters ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowChapters.forEach { chap ->
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(surfaceVariant)
                                                .border(0.5.dp, surfaceVariant, RoundedCornerShape(12.dp))
                                                .clickable {
                                                    chapterPickerBook = null
                                                    viewModel.loadChapter(book.id, chap)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = chap.toString(),
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = onBg,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                    repeat(columns - rowChapters.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPicker) {
        Dialog(
            onDismissRequest = { showPicker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Transparent).clickable { showPicker = false }) {
                var pickerDrag by remember { mutableStateOf(0f) }
                Box(
                    modifier = Modifier
                        .width(160.dp)
                        .fillMaxHeight()
                        .align(Alignment.TopStart)
                        .padding(start = 16.dp, top = 0.dp, bottom = 0.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(surface)
                        .clickable(enabled = false) { }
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
                        items(otBooks) { book ->
                            BookRow(book = book, onClick = {
                                showPicker = false
                                chapterPickerBook = book
                            })
                        }
                        item { SectionHeader("New Testament") }
                        items(ntBooks) { book ->
                            BookRow(book = book, onClick = {
                                showPicker = false
                                chapterPickerBook = book
                            })
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(bg)) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                text = "${state.bookName} ${state.chapter} ▼",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = onBg,
                modifier = Modifier.clickable { showPicker = true }
            )
        }
        if (state.isLoading && state.html.isBlank()) {
            Box(modifier = Modifier.fillMaxSize()) {}
        } else if (state.error != null && state.html.isBlank()) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't load commentary", fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = onBg)
                    Spacer(Modifier.height(8.dp))
                    Text(state.error!!, fontSize = 14.sp, textAlign = TextAlign.Center, color = onSurfaceVariant)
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
                                        setTextColor(onBg.toArgb())
                                        setLinkTextColor(VerseLinkGold)
                                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                                    }
                                },
                                update = { tv ->
                                    if (tv.textSize / tv.resources.displayMetrics.scaledDensity != fontSizeSp) {
                                        tv.textSize = fontSizeSp
                                    }
                                    tv.setTextColor(onBg.toArgb())
                                    if (tv.text !== cachedSpanned) {
                                        tv.text = cachedSpanned
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else if (!state.isLoading) {
                            Text("No commentary for this chapter.", fontSize = fontSizeSp.sp, color = onBg)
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
        builder.setSpan(
            object : ClickableSpan() {
                override fun onClick(widget: View) {
                    onVerseClick(ref)
                }
                override fun updateDrawState(ds: TextPaint) {
                    ds.bgColor = android.graphics.Color.TRANSPARENT
                    ds.isUnderlineText = false
                    ds.isFakeBoldText = false
                    ds.color = VerseLinkGold
                }
            },
            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }
    return builder
}

@Composable
private fun SectionHeader(title: String) {
    val onBg = MaterialTheme.colorScheme.onBackground
    Text(
        text = title,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        color = onBg,
        modifier = Modifier.padding(vertical = 10.dp)
    )
}

@Composable
private fun BookRow(
    book: BookInfo,
    onClick: () -> Unit
) {
    val onBg = MaterialTheme.colorScheme.onBackground
    Text(
        text = book.name,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        color = onBg,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 9.dp)
    )
}