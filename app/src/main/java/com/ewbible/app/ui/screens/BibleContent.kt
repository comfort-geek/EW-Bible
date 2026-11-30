package com.ewbible.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.database.BookCatalog
import com.ewbible.app.data.database.SummaryEntity
import com.ewbible.app.data.database.VerseEntity
import kotlin.math.abs

@Composable
private fun Modifier.swipeChapter(
    onNextChapter: () -> Unit,
    onPreviousChapter: () -> Unit
): Modifier {
    val nextState by rememberUpdatedState(onNextChapter)
    val prevState by rememberUpdatedState(onPreviousChapter)
    return pointerInput(Unit) {
        var totalDx = 0f
        var totalDy = 0f
        var fired = false
        detectHorizontalDragGestures(
            onHorizontalDrag = { change, delta ->
                if (fired) return@detectHorizontalDragGestures
                totalDx += delta
                totalDy += abs(change.position.y - change.previousPosition.y)
                if (abs(totalDx) > 90 * density && abs(totalDx) > abs(totalDy) * 1.5f) {
                    fired = true
                    if (totalDx < 0) nextState() else prevState()
                }
            },
            onDragEnd = { totalDx = 0f; totalDy = 0f; fired = false },
            onDragCancel = { totalDx = 0f; totalDy = 0f; fired = false }
        )
    }
}

@Composable
private fun VerseRow(
    verse: VerseEntity,
    highlight: Color,
    fontSizeSp: TextUnit,
    lineHeight: TextUnit,
    gold: Color,
    textColor: Color,
    onVerseClick: (Int) -> Unit,
    onVerseLongClick: (Int) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val isHighlighted = highlight != Color.Transparent
    val clickState by rememberUpdatedState(onVerseClick)
    val longClickState by rememberUpdatedState(onVerseLongClick)

    androidx.compose.foundation.layout.Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .then(if (isHighlighted) Modifier.clip(RoundedCornerShape(8.dp)).background(highlight, RoundedCornerShape(8.dp)) else Modifier)
            .pointerInput(verse.verse) {
                detectTapGestures(
                    onTap = { clickState(verse.verse) },
                    onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        longClickState(verse.verse)
                    },
                    onPress = {
                        tryAwaitRelease()
                    }
                )
            }
            .padding(vertical = 8.dp, horizontal = 8.dp),
    ) {
        Text(
            text = verse.verse.toString(),
            color = gold,
            fontWeight = FontWeight.Bold,
            fontSize = fontSizeSp,
            maxLines = 1,
            modifier = Modifier.width(32.dp),
        )
        Text(
            verse.text,
            color = textColor,
            fontSize = fontSizeSp,
            lineHeight = lineHeight,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun BibleContent(
    selectedBook: String,
    selectedChapter: Int,
    summary: SummaryEntity?,
    versesList: List<VerseEntity>,
    currentHighlightMap: Map<Int, Color>,
    fontSize: Float,
    gold: Color,
    panel: Color,
    textColor: Color,
    listState: LazyListState,
    onVerseClick: (Int) -> Unit,
    onVerseLongClick: (Int) -> Unit,
    onNextChapter: () -> Unit = {},
    onPreviousChapter: () -> Unit = {},
    summaryLoading: Boolean = false,
) {
    val bookId = remember(selectedBook) { BookCatalog.id(selectedBook) }
    BibleContent(
        selectedBookId = bookId,
        selectedChapter = selectedChapter,
        summary = summary,
        versesList = versesList,
        currentHighlightMap = currentHighlightMap,
        fontSize = fontSize,
        gold = gold,
        panel = panel,
        textColor = textColor,
        listState = listState,
        onVerseClick = onVerseClick,
        onVerseLongClick = onVerseLongClick,
        onNextChapter = onNextChapter,
        onPreviousChapter = onPreviousChapter,
        summaryLoading = summaryLoading
    )
}

@Composable
fun BibleContent(
    selectedBookId: Int,
    selectedChapter: Int,
    summary: SummaryEntity?,
    versesList: List<VerseEntity>,
    currentHighlightMap: Map<Int, Color>,
    fontSize: Float,
    gold: Color,
    panel: Color,
    textColor: Color,
    listState: LazyListState,
    onVerseClick: (Int) -> Unit,
    onVerseLongClick: (Int) -> Unit,
    onNextChapter: () -> Unit = {},
    onPreviousChapter: () -> Unit = {},
    summaryLoading: Boolean = false,
) {
    val effectiveFontSize = fontSize.coerceIn(12f, 20f)
    val fontSizeSp = effectiveFontSize.sp
    val lineHeight = (effectiveFontSize + 6).sp

    val safeBookId = selectedBookId.coerceIn(1, 66)
    val maxChapter = remember(safeBookId) { BookCatalog.chapters(safeBookId) }
    val safeChapter = selectedChapter.coerceIn(1, maxChapter)

    val firstVerse = versesList.firstOrNull()
    val versesAreForThisChapter = firstVerse != null &&
        firstVerse.bookId == safeBookId && firstVerse.chapter == safeChapter

    val summaryToShow = if (summary != null && summary.bookId == safeBookId && summary.chapter == safeChapter) summary else null
    val showSummary = summaryToShow != null

    // PAIRED: Summary + Verses walk together.
    // Verses wait for summary, summary waits for verses.
    // No one shows first. No push-down. No flash.
    val pairReady = versesAreForThisChapter && !summaryLoading

    val displayBookName = remember(safeBookId) {
        runCatching { BookCatalog.allDisplayNames()[safeBookId - 1] }.getOrDefault("Book $safeBookId")
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        val horizontalPadding = 18.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // Title stays always - it never flashes
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = horizontalPadding, end = horizontalPadding, top = 8.dp, bottom = 8.dp)
            ) {
                Text(
                    text = "$displayBookName $safeChapter",
                    color = textColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = 720.dp)
            ) {
                if (!pairReady) {
                    // ONE loading state for BOTH. Not two.
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Loading...", color = textColor.copy(alpha = 0.6f), fontSize = 16.sp)
                    }
                } else {
                    // Both ready - show together, in ONE LazyColumn
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(horizontal = horizontalPadding),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 120.dp)
                    ) {
                        if (showSummary) {
                            item(key = "summary-$safeBookId-$safeChapter", contentType = "summary") {
                                Card(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                    colors = CardDefaults.cardColors(containerColor = panel),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("Summary", color = gold, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(summaryToShow!!.summary, color = textColor, fontSize = fontSizeSp, lineHeight = lineHeight)
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text("What happened", color = gold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text(summaryToShow.whatHappened ?: "", color = textColor, fontSize = fontSizeSp, lineHeight = lineHeight)
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text("Application", color = gold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text(summaryToShow.application ?: "", color = textColor, fontSize = fontSizeSp, lineHeight = lineHeight)
                                    }
                                }
                            }
                        }

                        items(
                            items = versesList,
                            key = { "$safeBookId-$safeChapter-${it.verse}" },
                            contentType = { "verse" }
                        ) { verse ->
                            VerseRow(
                                verse = verse,
                                highlight = currentHighlightMap[verse.verse] ?: Color.Transparent,
                                fontSizeSp = fontSizeSp,
                                lineHeight = lineHeight,
                                gold = gold,
                                textColor = textColor,
                                onVerseClick = onVerseClick,
                                onVerseLongClick = onVerseLongClick
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(24.dp)
                        .fillMaxHeight()
                        .swipeChapter(onNextChapter = onNextChapter, onPreviousChapter = onPreviousChapter)
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(24.dp)
                        .fillMaxHeight()
                        .swipeChapter(onNextChapter = onNextChapter, onPreviousChapter = onPreviousChapter)
                )
            }
        }
    }
}