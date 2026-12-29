package com.ewbible.app.openew

import android.graphics.Typeface
import android.text.Html
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.BookInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val VerseLinkGold =
    android.graphics.Color.parseColor("#C9A227")

private val PopupCardWhite = Color.White
private val PopupTextDark = Color(0xFF202124)
private val PopupTextSecondary = Color(0xFF616161)
private val PopupButtonBlue = Color(0xFF1565C0)

private val VERSE_REGEX: Regex by lazy {
    val names = BookCatalog.allNamesForRegex()
        .sortedByDescending { it.length }
        .joinToString("|") {
            Regex.escape(it)
        }

    Regex(
        "\\b(?:$names)\\s+\\d+:\\d+(?:\\s*[-–—]\\s*\\d+(?::\\d+)?)?\\b"
    )
}

private object OpenEWVerseClick {
    @Volatile var handler: (String) -> Unit = {}
}

private val parsedChunksCache =
    object : LinkedHashMap<Pair<Int, Int>, List<Spanned>>(8, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<Pair<Int, Int>, List<Spanned>>
        ): Boolean = size > 4
    }

private val DASH_REGEX = Regex("[–—]")
private val SPACED_DASH_REGEX = Regex("\\s*-\\s*")
private fun normalizeRef(ref: String): String {
    return ref.replace(DASH_REGEX, "-").replace(SPACED_DASH_REGEX, "-").trim()
}

// ---------------------------------------------------------
// OPEN EW TAB
// ---------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenEWTab(
    viewModel: OpenEWViewModel,
    onReadBible: (String) -> Unit = {},
    fontSizeSp: Float = 18f
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val latestState by rememberUpdatedState(state)

    val listState = rememberLazyListState()

    var showPicker by remember { mutableStateOf(false) }
    val latestShowPicker by rememberUpdatedState(showPicker)
    var selectedVerse by remember { mutableStateOf<String?>(null) }
    var popupText by remember { mutableStateOf<String?>(null) }
    var popupLoading by remember { mutableStateOf(false) }

    val verseCache = remember {
        HashMap<String, String?>()
    }

    val inFlight = remember {
        HashSet<String>()
    }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )

    val bg = MaterialTheme.colorScheme.background
    val surface = MaterialTheme.colorScheme.surface
    val onBg = MaterialTheme.colorScheme.onBackground
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val primary = MaterialTheme.colorScheme.primary

    val onVerseClick: (String) -> Unit = remember {
        // Cached spans call through this holder, so they always reach
        // the current composition instead of a stale callback.
        { ref ->
            selectedVerse = ref

            val cached = verseCache[ref]

            if (verseCache.containsKey(ref)) {
                popupText = cached
                popupLoading = false
            } else {
                popupText = null
                popupLoading = true
            }
        }
    }

    SideEffect { OpenEWVerseClick.handler = onVerseClick }

    // Parse HTML + verse links off the main thread, split into paragraphs.
    // Spinner stays visible while this is null and content is loading.
    val chapterKey = state.bookId to state.chapter
    val cachedChunks by produceState<List<Spanned>?>(
        synchronized(parsedChunksCache) { parsedChunksCache[chapterKey] },
        state.bookId, state.chapter, state.html
    ) {
        if (state.html.isBlank()) {
            value = null
            return@produceState
        }
        synchronized(parsedChunksCache) { parsedChunksCache[chapterKey] }?.let {
            value = it
            return@produceState
        }
        value = null
        // Progressive parse: first blocks show as soon as they are ready,
        // the rest append in batches. Spinner above stays until first
        // blocks exist, it is not removed.
        val blocks = withContext(Dispatchers.Default) { splitHtmlBlocks(state.html) }
        val chunks = mutableListOf<Spanned>()
        var index = 0
        while (index < blocks.size) {
            val batch = withContext(Dispatchers.Default) {
                val out = mutableListOf<Spanned>()
                var chars = 0
                var i = index
                while (i < blocks.size && (out.isEmpty() || chars < 24000)) {
                    val spanned = buildSpanned(blocks[i])
                    if (spanned.toString().isNotBlank()) {
                        out.add(spanned)
                        chars += spanned.length
                    }
                    i++
                }
                i to out
            }
            index = batch.first
            chunks.addAll(batch.second)
            if (chunks.isNotEmpty()) value = chunks.toList()
        }
        if (chunks.isEmpty()) {
            value = listOf(buildSpanned(state.html))
        }
        synchronized(parsedChunksCache) {
            parsedChunksCache[chapterKey] = value ?: chunks.toList()
        }
    }
    val isParsing = state.html.isNotBlank() && cachedChunks == null

    // Reset reading position when chapter changes.
    val lastJumpKey = remember {
        mutableStateOf<String?>(null)
    }

    LaunchedEffect(state.bookId, state.chapter) {
        val jumpKey = "${state.bookId}-${state.chapter}"

        if (jumpKey == lastJumpKey.value) {
            return@LaunchedEffect
        }

        lastJumpKey.value = jumpKey

        if (
            listState.firstVisibleItemIndex != 0 ||
            listState.firstVisibleItemScrollOffset != 0
        ) {
            listState.scrollToItem(0)
        }
    }

    // Load linked Bible verse.
    LaunchedEffect(selectedVerse) {
        val ref = selectedVerse ?: return@LaunchedEffect

        if (verseCache.containsKey(ref)) {
            popupText = verseCache[ref]
            popupLoading = false
            return@LaunchedEffect
        }

        if (inFlight.contains(ref)) {
            return@LaunchedEffect
        }

        inFlight.add(ref)
        popupLoading = true
        popupText = null

        val text = withContext(Dispatchers.IO) {
            try {
                viewModel.getVerseText(normalizeRef(ref))
                    ?: viewModel.getVerseText(ref)
            } catch (_: Exception) {
                null
            }
        }

        inFlight.remove(ref)
        verseCache[ref] = text

        if (selectedVerse == ref) {
            popupText = text
            popupLoading = false
        }
    }

    // -----------------------------------------------------
    // COMPACT VERSE POPUP
    // -----------------------------------------------------

    if (selectedVerse != null) {
        val ref = selectedVerse!!

        val displayName = remember(ref) {
            viewModel.parseVerseRef(
                normalizeRef(ref)
            )?.displayName ?: normalizeRef(ref)
        }

        ModalBottomSheet(
            onDismissRequest = {
                selectedVerse = null
            },
            sheetState = sheetState,
            containerColor = PopupCardWhite,
            contentColor = PopupTextDark,
            scrimColor = Color.Black.copy(alpha = 0.32f),
            dragHandle = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PopupCardWhite)
                        .padding(top = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(
                                width = 34.dp,
                                height = 4.dp
                            )
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFFBDBDBD))
                    )
                }
            },
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.48f)
                    .background(PopupCardWhite)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = displayName,
                        modifier = Modifier.weight(1f),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = PopupTextDark
                    )

                    IconButton(
                        onClick = {
                            selectedVerse = null
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = PopupTextDark
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF5F5F5))
                        .padding(12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        when {
                            popupLoading -> {
                                Text(
                                    text = "Loading verse...",
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.45f).sp,
                                    color = PopupTextSecondary
                                )
                            }

                            !popupText.isNullOrBlank() -> {
                                Text(
                                    text = popupText!!,
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.45f).sp,
                                    color = PopupTextDark,
                                    fontWeight = FontWeight.Normal
                                )
                            }

                            else -> {
                                Text(
                                    text = "Verse not found. Open the Bible to read $displayName in its full context.",
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.45f).sp,
                                    color = PopupTextSecondary
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Button(
                    onClick = {
                        val toOpen = displayName
                        selectedVerse = null
                        onReadBible(toOpen)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PopupButtonBlue,
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        text = "Open Bible",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    // -----------------------------------------------------
    // LEFT SLIDING BOOK DRAWER
    // -----------------------------------------------------

    if (showPicker) {
        BookPickerDialog(
            currentBookId = state.bookId,
            currentChapter = state.chapter,
            surface = surface,
            onBg = onBg,
            surfaceVariant = surfaceVariant,
            primary = primary,
            onDismiss = {
                showPicker = false
            },
            onPickChapter = { bookId, chap ->
                showPicker = false
                viewModel.loadChapter(bookId, chap)
            }
        )
    }

    // -----------------------------------------------------
    // MAIN READING SCREEN
    // -----------------------------------------------------

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            OpenEWHeader(
                bookName = state.bookName,
                chapter = state.chapter,
                onBg = onBg
            )

            if ((state.isLoading && state.html.isBlank()) || isParsing) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = primary
                    )
                }
            } else if (
                state.error != null &&
                state.html.isBlank()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Couldn't load commentary",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            color = onBg
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            state.error!!,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            color = onSurfaceVariant
                        )

                        Spacer(Modifier.height(16.dp))

                        Button(
                            onClick = {
                                viewModel.loadChapter(
                                    state.bookId,
                                    state.chapter
                                )
                            }
                        ) {
                            Text("Retry")
                        }
                    }
                }
            } else {
                // FIX 2 - SWIPE TO CHANGE CHAPTER, no shaking.
                // Only fires on drag END + threshold 100px, so vertical scroll is clean.
                // Swipe LEFT = next chapter, Swipe RIGHT = previous chapter.
                // Handles book ends: Genesis 50 -> Exodus 1, Exodus 1 -> Genesis 50.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            var totalDrag = 0f
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (latestState.isLoading) {
                                        totalDrag = 0f
                                        return@detectHorizontalDragGestures
                                    }
                                    val bookId = latestState.bookId
                                    val chapter = latestState.chapter
                                    val totalChapters = BookCatalog.books
                                        .firstOrNull { it.id == bookId }
                                        ?.chapters ?: 1
                                    if (totalDrag < -100f) {
                                        // Swipe LEFT -> next
                                        if (chapter < totalChapters) {
                                            viewModel.loadChapter(bookId, chapter + 1)
                                        } else if (bookId < 66) {
                                            viewModel.loadChapter(bookId + 1, 1)
                                        }
                                    } else if (totalDrag > 100f) {
                                        // Swipe RIGHT -> previous
                                        if (chapter > 1) {
                                            viewModel.loadChapter(bookId, chapter - 1)
                                        } else if (bookId > 1) {
                                            val prevTotal = BookCatalog.books
                                                .firstOrNull { it.id == bookId - 1 }
                                                ?.chapters ?: 1
                                            viewModel.loadChapter(bookId - 1, prevTotal)
                                        }
                                    }
                                    totalDrag = 0f
                                },
                                onHorizontalDrag = { _, dragAmount ->
                                    totalDrag += dragAmount
                                }
                            )
                        }
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = 32.dp
                        )
                    ) {
                        if (cachedChunks != null) {
                            itemsIndexed(
                                items = cachedChunks!!,
                                key = { index, _ -> "${state.bookId}-${state.chapter}-$index" },
                                contentType = { _, _ -> "commentary" }
                            ) { _, chunk ->
                                AndroidView(
                                    factory = { ctx ->
                                        TextView(ctx).apply {
                                            setPadding(0, 0, 0, 0)
                                            textSize = fontSizeSp
                                            // FIX - NO WRAP / CUT AT EDGES.
                                            // Force soft-wrap inside width, no horizontal scroll, no cut.
                                            isSingleLine = false
                                            ellipsize = null
                                            setHorizontallyScrolling(false)
                                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                                                breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
                                                hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                                            }

                                            setLineSpacing(
                                                0f,
                                                1.5f
                                            )

                                            if (
                                                android.os.Build.VERSION.SDK_INT >=
                                                android.os.Build.VERSION_CODES.O
                                            ) {
                                                justificationMode =
                                                    android.text.Layout.JUSTIFICATION_MODE_INTER_WORD
                                            }

                                            movementMethod =
                                                LinkMovementMethod.getInstance()

                                            highlightColor =
                                                android.graphics.Color.TRANSPARENT

                                            setTextColor(onBg.toArgb())

                                            setLinkTextColor(
                                                VerseLinkGold
                                            )

                                            typeface = Typeface.create(
                                                Typeface.DEFAULT,
                                                Typeface.NORMAL
                                            )
                                        }
                                    },
                                    update = { tv ->
                                        if (
                                            tv.textSize /
                                            tv.resources.displayMetrics.scaledDensity
                                            != fontSizeSp
                                        ) {
                                            tv.textSize = fontSizeSp
                                        }

                                        val colorTag = onBg.toArgb()
                                        if (tv.tag != colorTag) {
                                            tv.tag = colorTag
                                            tv.setTextColor(colorTag)
                                            tv.setLinkTextColor(VerseLinkGold)
                                        }

                                        if (tv.text !== chunk) {
                                            tv.text = chunk
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(14.dp))
                            }
                        } else if (!state.isLoading) {
                            item(contentType = "empty") {
                                Text(
                                    "No commentary for this chapter.",
                                    fontSize = fontSizeSp.sp,
                                    color = onBg
                                )
                            }
                        }
                    }
                }
            }
        }

        // Left-edge swipe to open book selector.
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .width(24.dp)
                .pointerInput(Unit) {
                    var totalDrag = 0f

                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (totalDrag > 80f && !latestShowPicker) {
                                showPicker = true
                            }

                            totalDrag = 0f
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            totalDrag += dragAmount
                        }
                    )
                }
        )
    }
}

// ---------------------------------------------------------
// SIMPLE OPEN EW HEADER
// ---------------------------------------------------------

@Composable
private fun OpenEWHeader(
    bookName: String,
    chapter: Int,
    onBg: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(
                horizontal = 20.dp,
                vertical = 13.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$bookName $chapter",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = onBg
        )
    }
}

// ---------------------------------------------------------
// CLICKABLE BIBLE REFERENCES
// ---------------------------------------------------------

private fun splitHtmlBlocks(html: String): List<String> {
    val blocks = mutableListOf<String>()
    var start = 0
    val regex = Regex("(?i)</p\\s*>|</div\\s*>|</h[1-6]\\s*>|</li\\s*>|<br\\s*/?>\\s*<br\\s*/?>")
    for (match in regex.findAll(html)) {
        val end = match.range.last + 1
        if (end > start) blocks.add(html.substring(start, end))
        start = end
    }
    if (start < html.length) blocks.add(html.substring(start))
    return if (blocks.isEmpty()) listOf(html) else blocks
}

private fun buildSpanned(
    html: String
): Spanned {
    val spanned = Html.fromHtml(
        html,
        Html.FROM_HTML_MODE_COMPACT
    )

    val builder = SpannableStringBuilder(spanned)

    if (builder.isEmpty()) return builder

    VERSE_REGEX.findAll(builder.toString()).forEach { match ->
        val ref = match.value
        val start = match.range.first
        val end = match.range.last + 1

        builder.setSpan(
            object : ClickableSpan() {
                override fun onClick(widget: View) {
                    OpenEWVerseClick.handler(ref)
                }

                override fun updateDrawState(ds: TextPaint) {
                    ds.bgColor =
                        android.graphics.Color.TRANSPARENT

                    ds.isUnderlineText = false
                    ds.isFakeBoldText = false
                    ds.color = VerseLinkGold
                }
            },
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }

    return builder
}

// ---------------------------------------------------------
// COMPACT BOOK PICKER DRAWER
// ---------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookPickerDialog(
    currentBookId: Int,
    currentChapter: Int,
    surface: Color,
    onBg: Color,
    surfaceVariant: Color,
    primary: Color,
    onDismiss: () -> Unit,
    onPickChapter: (Int, Int) -> Unit
) {
    var expandedBookId by remember {
        mutableIntStateOf(currentBookId)
    }

    val allBooks = remember {
        BookCatalog.books
    }

    val oldTestament = remember(allBooks) {
        allBooks.take(39)
    }

    val newTestament = remember(allBooks) {
        allBooks.drop(39)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize()
        ) {
            // FIX 3 - DRAWER: don't waste empty space on right edge.
            // Was: (maxWidth * 0.76f).coerceAtMost(310.dp) - too wide, white space after 4.
            // Now: 0.58f / 215.dp - exactly 4 per row, 4 touches edge.
            val drawerWidth =
                (maxWidth * 0.58f).coerceAtMost(215.dp)

            // Backdrop.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Color.Black.copy(alpha = 0.38f)
                    )
                    .clickable {
                        onDismiss()
                    }
            )

            // Drawer - no animation, no offset.
            Box(
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .clip(
                        RoundedCornerShape(
                            topEnd = 20.dp,
                            bottomEnd = 20.dp
                        )
                    )
                    .background(surface)
                    .clickable(enabled = true) {}
                    .pointerInput(Unit) {
                        var totalDrag = 0f

                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (totalDrag < -80f) {
                                    onDismiss()
                                }

                                totalDrag = 0f
                            },
                            onHorizontalDrag = { _, dragAmount ->
                                totalDrag += dragAmount
                            }
                        )
                    }
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        // FIX 3b - CUT RIGHT EDGE SPACE in drawer.
                        // Was: .padding(horizontal = 12.dp) -> 12.dp waste after 4.
                        // Now: start 12.dp, end 0.dp -> 4 touches drawer edge.
                        .padding(start = 12.dp, end = 0.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        top = 10.dp,
                        bottom = 24.dp
                    )
                ) {
                    item(contentType = "header") {
                        Text(
                            text = "OLD TESTAMENT",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.1.sp,
                            color = primary,
                            modifier = Modifier.padding(
                                top = 2.dp,
                                bottom = 8.dp,
                                start = 4.dp
                            )
                        )
                    }

                    items(
                        oldTestament,
                        key = { it.id },
                        contentType = { "book" }
                    ) { book ->
                        BookRow(
                            book = book,
                            expanded = expandedBookId == book.id,
                            currentBookId = currentBookId,
                            currentChapter = currentChapter,
                            onBg = onBg,
                            surfaceVariant = surfaceVariant,
                            primary = primary,
                            onToggle = {
                                expandedBookId =
                                    if (expandedBookId == book.id) {
                                        -1
                                    } else {
                                        book.id
                                    }
                            },
                            onPickChapter = onPickChapter
                        )
                    }

                    item(contentType = "header") {
                        Text(
                            text = "NEW TESTAMENT",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.1.sp,
                            color = primary,
                            modifier = Modifier.padding(
                                top = 16.dp,
                                bottom = 8.dp,
                                start = 4.dp
                            )
                        )
                    }

                    items(
                        newTestament,
                        key = { it.id },
                        contentType = { "book" }
                    ) { book ->
                        BookRow(
                            book = book,
                            expanded = expandedBookId == book.id,
                            currentBookId = currentBookId,
                            currentChapter = currentChapter,
                            onBg = onBg,
                            surfaceVariant = surfaceVariant,
                            primary = primary,
                            onToggle = {
                                expandedBookId =
                                    if (expandedBookId == book.id) {
                                        -1
                                    } else {
                                        book.id
                                    }
                            },
                            onPickChapter = onPickChapter
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------
// SIMPLE BOOK ROW AND CHAPTER GRID
// ---------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookRow(
    book: BookInfo,
    expanded: Boolean,
    currentBookId: Int,
    currentChapter: Int,
    onBg: Color,
    surfaceVariant: Color,
    primary: Color,
    onToggle: () -> Unit,
    onPickChapter: (Int, Int) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                // FIX - REMOVE GOLD HIGHLIGHT ON BOOK e.g. Genesis.
                // Old: background = if (expanded) primary.copy(alpha = 0.09f) -> gold wash on Genesis.
                // New: always Transparent, no gold background.
                .background(Color.Transparent)
                .clickable {
                    onToggle()
                }
                .padding(
                    horizontal = 10.dp,
                    vertical = 11.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = book.name,
                fontSize = 15.sp,
                fontWeight = if (expanded) {
                    FontWeight.Bold
                } else {
                    FontWeight.Medium
                },
                // FIX - REMOVE GOLD HIGHLIGHT ON BOOK e.g. Genesis.
                // Old: color = if (expanded) primary else onBg -> gold text on Genesis.
                // New: always onBg, expanded only = Bold, no color change.
                color = onBg
            )
        }

        if (expanded) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 6.dp,
                        // FIX 3c - CUT RIGHT EDGE SPACE after 4.
                        // Was: end = 6.dp -> white space after 4.
                        // Now: end = 0.dp -> 4 touches edge.
                        end = 0.dp,
                        bottom = 10.dp
                    ),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (chap in 1..book.chapters) {
                    val isCurrent =
                        book.id == currentBookId &&
                        chap == currentChapter

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isCurrent) {
                                    primary
                                } else {
                                    surfaceVariant
                                }
                            )
                            .clickable {
                                onPickChapter(book.id, chap)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = chap.toString(),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isCurrent) {
                                Color.White
                            } else {
                                onBg
                            },
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}
