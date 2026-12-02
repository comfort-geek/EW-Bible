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
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val VerseGold = android.graphics.Color.parseColor("#C9A227")

private val VERSE_REGEX: Regex by lazy {
    val names = BookCatalog.books
        .flatMap { listOf(it.name, it.name.replace("Song of Solomon", "Song of Songs")) }
        .distinct()
        .sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }
    val abbrev = "Gen|Exod|Lev|Num|Deut|Josh|Judg|Ruth|1 Sam|2 Sam|1 Kings|2 Kings|1 Chr|2 Chr|Ezra|Neh|Esth|Job|Ps|Prov|Eccl|Song|Isa|Jer|Lam|Ezek|Dan|Hos|Joel|Amos|Obad|Jonah|Mic|Nah|Hab|Zeph|Hag|Zech|Mal|Matt|Mark|Luke|John|Acts|Rom|1 Cor|2 Cor|Gal|Eph|Phil|Col|1 Thess|2 Thess|1 Tim|2 Tim|Titus|Philem|Heb|James|1 Pet|2 Pet|1 John|2 John|3 John|Jude|Rev"
    Regex("\\b(?:$names|$abbrev)\\s+\\d+:\\d+(?:-\\d+)?\\b")
}

// "Matthew 6:6-8" -> Triple(bookName="Matthew", chapter=6, 6..8)
private data class ParsedRef(val bookName: String, val chapter: Int, val from: Int, val to: Int)

private fun parseVerseRef(raw: String): ParsedRef? {
    val m = Regex("^(.+?)\\s+(\\d+):(\\d+)(?:-(\\d+))?$").find(raw.trim()) ?: return null
    val book = m.groupValues[1].trim()
    val chapter = m.groupValues[2].toIntOrNull() ?: return null
    val from = m.groupValues[3].toIntOrNull() ?: return null
    val to = m.groupValues[4].toIntOrNull() ?: from
    return ParsedRef(book, chapter, from, to)
}

private fun findBookId(bookName: String): Int? {
    val q = bookName.lowercase().trim()
    // 1. Exact name
    BookCatalog.books.firstOrNull { it.name.lowercase() == q }?.let { return it.id }
    // 2. Abbreviations -> full name
    val abbrevMap = mapOf(
        "gen" to "Genesis", "exod" to "Exodus", "lev" to "Leviticus", "num" to "Numbers",
        "deut" to "Deuteronomy", "josh" to "Joshua", "judg" to "Judges", "ruth" to "Ruth",
        "1 sam" to "1 Samuel", "2 sam" to "2 Samuel", "1 kings" to "1 Kings", "2 kings" to "2 Kings",
        "1 chr" to "1 Chronicles", "2 chr" to "2 Chronicles", "ezra" to "Ezra", "neh" to "Nehemiah",
        "esth" to "Esther", "job" to "Job", "ps" to "Psalms", "prov" to "Proverbs",
        "eccl" to "Ecclesiastes", "song" to "Song of Solomon", "isa" to "Isaiah", "jer" to "Jeremiah",
        "lam" to "Lamentations", "ezek" to "Ezekiel", "dan" to "Daniel", "hos" to "Hosea",
        "joel" to "Joel", "amos" to "Amos", "obad" to "Obadiah", "jonah" to "Jonah",
        "mic" to "Micah", "nah" to "Nahum", "hab" to "Habakkuk", "zeph" to "Zephaniah",
        "hag" to "Haggai", "zech" to "Zechariah", "mal" to "Malachi",
        "matt" to "Matthew", "mark" to "Mark", "luke" to "Luke", "john" to "John",
        "acts" to "Acts", "rom" to "Romans", "1 cor" to "1 Corinthians", "2 cor" to "2 Corinthians",
        "gal" to "Galatians", "eph" to "Ephesians", "phil" to "Philippians", "col" to "Colossians",
        "1 thess" to "1 Thessalonians", "2 thess" to "2 Thessalonians", "1 tim" to "1 Timothy",
        "2 tim" to "2 Timothy", "titus" to "Titus", "philem" to "Philemon", "heb" to "Hebrews",
        "james" to "James", "1 pet" to "1 Peter", "2 pet" to "2 Peter", "1 john" to "1 John",
        "2 john" to "2 John", "3 john" to "3 John", "jude" to "Jude", "rev" to "Revelation"
    )
    val full = abbrevMap[q] ?: return null
    return BookCatalog.books.firstOrNull { it.name.lowercase() == full.lowercase() }?.id
}

@Composable
fun OpenEWTab(
    viewModel: OpenEWViewModel,
    bibleDao: BibleDao,
    onReadBible: (String) -> Unit = {}
) {
    val state by viewModel.state.collectAsState()
    val density = LocalDensity.current
    val listState = rememberLazyListState()

    var showPicker by remember { mutableStateOf(false) }
    var pickingChapter by remember { mutableStateOf(false) }
    var tempBook by remember { mutableStateOf<BookInfo?>(null) }

    // Verse popup
    var selectedVerse by remember { mutableStateOf<String?>(null) }
    var popupText by remember { mutableStateOf<String?>(null) }
    var popupLoading by remember { mutableStateOf(false) }

    // Load real verse text from Room when popup opens
    LaunchedEffect(selectedVerse) {
        val ref = selectedVerse ?: return@LaunchedEffect
        popupText = null
        popupLoading = true
        val parsed = parseVerseRef(ref)
        if (parsed == null) { popupLoading = false; return@LaunchedEffect }
        val bookId = findBookId(parsed.bookName)
        if (bookId == null) { popupLoading = false; return@LaunchedEffect }
        val verses = withContext(Dispatchers.IO) {
            runCatching { bibleDao.getVerseRange(bookId, parsed.chapter, parsed.from, parsed.to) }.getOrNull()
        }
        // BibleEntity field: change `.text` here if your field is named differently (e.g. verseText)
        popupText = verses?.joinToString("\n") { "${it.verse} ${it.text}" }?.takeIf { it.isNotBlank() }
        popupLoading = false
    }

    LaunchedEffect(state.bookId, state.chapter) {
        listState.scrollToItem(0)
    }

    // --- Verse popup card ---
    if (selectedVerse != null) {
        val ref = selectedVerse!!.trim()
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
                            text = ref,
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
                                CircularProgressIndicator(modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Loading...", fontSize = 15.sp, color = Color.Gray)
                            }
                        }
                        !popupText.isNullOrBlank() -> Text(text = popupText!!, fontSize = 15.sp, lineHeight = 22.sp)
                        else -> Text(text = "Verse not found. Tap Read Bible to open $ref.", fontSize = 15.sp, color = Color.Gray)
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { selectedVerse = null; onReadBible(ref) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC9A227))
                    ) { Text("Read Bible", color = Color.White, fontWeight = FontWeight.Bold) }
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
                modifier = Modifier.clickable { pickingChapter = false; tempBook = null; showPicker = true }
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
                        DropdownMenuItem(text = { Text("Chapter $chap") }, onClick = { showPicker = false; pickingChapter = false; viewModel.loadChapter(book.id, chap) })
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
                modifier = Modifier.fillMaxSize()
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
                                    builder.setSpan(object : ClickableSpan() {
                                        override fun onClick(widget: View) { selectedVerse = ref }
                                        override fun updateDrawState(ds: TextPaint) {
                                            ds.color = VerseGold
                                            ds.isUnderlineText = true
                                            ds.isFakeBoldText = true
                                        }
                                    }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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