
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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
private val PopupButtonBlueDark = Color(0xFF0D47A1)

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

private fun normalizeRef(ref: String): String {
    return ref
        .replace(Regex("[–—]"), "-")
        .replace(Regex("\\s*-\\s*"), "-")
        .trim()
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

    val listState = rememberLazyListState()

    var showPicker by remember { mutableStateOf(false) }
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

    val cachedSpanned: Spanned? = remember(
        state.html,
        onVerseClick
    ) {
        if (state.html.isBlank()) {
            null
        } else {
            buildSpanned(state.html, onVerseClick)
        }
    }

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
    // WHITE VERSE POPUP WITH BLUE ACTION BUTTON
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
                        .padding(top = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(
                                width = 36.dp,
                                height = 4.dp
                            )
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFFBDBDBD))
                    )
                }
            },
            shape = RoundedCornerShape(
                topStart = 22.dp,
                topEnd = 22.dp
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.60f)
                    .background(PopupCardWhite)
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                // Popup title
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "BIBLE REFERENCE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp,
                            color = PopupTextSecondary
                        )

                        Spacer(Modifier.height(4.dp))

                        Text(
                            text = displayName,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = PopupTextDark
                        )
                    }

                    IconButton(
                        onClick = {
                            selectedVerse = null
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close",
                            tint = PopupTextDark
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Verse content
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF5F5F5))
                        .padding(14.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        when {
                            popupLoading -> {
                                Text(
                                    "Loading verse...",
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.5f).sp,
                                    color = PopupTextSecondary
                                )
                            }

                            !popupText.isNullOrBlank() -> {
                                Text(
                                    text = popupText!!,
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.5f).sp,
                                    color = PopupTextDark,
                                    fontWeight = FontWeight.Normal
                                )
                            }

                            else -> {
                                Text(
                                    text = "Verse not found. Open the Bible to read $displayName in its full context.",
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.5f).sp,
                                    color = PopupTextSecondary
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Blue button on white popup
                Button(
                    onClick = {
                        val toOpen = displayName
                        selectedVerse = null
                        onReadBible(toOpen)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PopupButtonBlue,
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        "Open Bible",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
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
            // Refined permanent header
            OpenEWHeader(
                bookName = state.bookName,
                chapter = state.chapter,
                onBg = onBg
            )

            if (state.isLoading && state.html.isBlank()) {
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
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(
                            state.bookId,
                            state.chapter
                        ) {
                            var totalDrag = 0f

                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (totalDrag > 120f) {
                                        viewModel.previousChapter()
                                    } else if (totalDrag < -120f) {
                                        viewModel.nextChapter()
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
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                    ) {
                        item(
                            contentType = "commentary",
                            key = "commentary-${state.bookId}-${state.chapter}"
                        ) {
                            if (cachedSpanned != null) {
                                AndroidView(
                                    factory = { ctx ->
                                        TextView(ctx).apply {
                                            textSize = fontSizeSp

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

                                        tv.setTextColor(onBg.toArgb())

                                        tv.setLinkTextColor(
                                            VerseLinkGold
                                        )

                                        if (tv.text !== cachedSpanned) {
                                            tv.text = cachedSpanned
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else if (!state.isLoading) {
                                Text(
                                    "No commentary for this chapter.",
                                    fontSize = fontSizeSp.sp,
                                    color = onBg
                                )
                            }

                            Spacer(Modifier.height(32.dp))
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
                .pointerInput(showPicker) {
                    var totalDrag = 0f

                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (totalDrag > 80f && !showPicker) {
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
// REFINED OPEN EW HEADER
// ---------------------------------------------------------

@Composable
private fun OpenEWHeader(
    bookName: String,
    chapter: Int,
    onBg: Color
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(
                horizontal = 20.dp,
                vertical = 15.dp
            )
    ) {
        Text(
            "OPEN EW COMMENTARY",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.5.sp,
            color = MaterialTheme.colorScheme.primary
        )

        Spacer(Modifier.height(5.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                bookName,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                color = onBg
            )

            Spacer(Modifier.width(10.dp))

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        MaterialTheme.colorScheme.primaryContainer
                    )
                    .padding(
                        horizontal = 11.dp,
                        vertical = 5.dp
                    )
            ) {
                Text(
                    chapter.toString(),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

// ---------------------------------------------------------
// CLICKABLE BIBLE REFERENCES
// ---------------------------------------------------------

private fun buildSpanned(
    html: String,
    onVerseClick: (String) -> Unit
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
                    onVerseClick(ref)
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
// ANIMATED BOOK PICKER DRAWER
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

    var drawerVisible by remember {
        mutableStateOf(false)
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
            val drawerWidth =
                (maxWidth * 0.82f).coerceAtMost(340.dp)

            val drawerOffset by animateDpAsState(
                targetValue = if (drawerVisible) {
                    0.dp
                } else {
                    -drawerWidth
                },
                animationSpec = tween(260),
                label = "openEwDrawer"
            )

            LaunchedEffect(Unit) {
                drawerVisible = true
            }

            // Backdrop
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

            // Sliding drawer
            Box(
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .offset(x = drawerOffset)
                    .clip(
                        RoundedCornerShape(
                            topEnd = 22.dp,
                            bottomEnd = 22.dp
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
                Column(
                    modifier = Modifier.fillMaxSize()
                ) {
                    // Drawer heading
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(surfaceVariant)
                            .padding(
                                horizontal = 18.dp,
                                vertical = 20.dp
                            )
                    ) {
                        Text(
                            "HOLY BIBLE",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp,
                            color = primary
                        )

                        Spacer(Modifier.height(5.dp))

                        Text(
                            "Choose a chapter",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = onBg
                        )

                        Spacer(Modifier.height(4.dp))

                        Text(
                            "Select a book and chapter to read",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp)
                    ) {
                        item(contentType = "header") {
                            Text(
                                "OLD TESTAMENT",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.2.sp,
                                color = primary,
                                modifier = Modifier.padding(
                                    top = 18.dp,
                                    bottom = 8.dp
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
                                "NEW TESTAMENT",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.2.sp,
                                color = primary,
                                modifier = Modifier.padding(
                                    top = 18.dp,
                                    bottom = 8.dp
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

                        item {
                            Spacer(Modifier.height(32.dp))
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------
// BOOK ROW AND CHAPTER GRID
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
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    onToggle()
                }
                .padding(
                    horizontal = 10.dp,
                    vertical = 13.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                book.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (expanded) primary else onBg,
                modifier = Modifier.weight(1f)
            )

            Text(
                if (expanded) "−" else "+",
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = if (expanded) primary else onBg
            )
        }

        if (expanded) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 8.dp,
                        end = 8.dp,
                        bottom = 12.dp
                    ),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                for (chap in 1..book.chapters) {
                    val isCurrent =
                        book.id == currentBookId &&
                        chap == currentChapter

                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(
                                if (isCurrent) primary else surfaceVariant
                            )
                            .clickable {
                                onPickChapter(book.id, chap)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            chap.toString(),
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
