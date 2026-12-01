package com.ewbible.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.ewbible.app.AppLogger
import com.ewbible.app.CrashReporter
import com.ewbible.app.data.database.BibleEntity
import com.ewbible.app.data.database.BookCatalog
import kotlinx.coroutines.delay
import kotlin.math.abs

@Composable
private fun Modifier.swipeChapter(
    onNextChapter: () -> Unit,
    onPreviousChapter: () -> Unit
): Modifier {
    return pointerInput(onNextChapter, onPreviousChapter) {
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
                    if (totalDx < 0) onNextChapter() else onPreviousChapter()
                }
            },
            onDragEnd = { totalDx = 0f; totalDy = 0f; fired = false },
            onDragCancel = { totalDx = 0f; totalDy = 0f; fired = false }
        )
    }
}

@Composable
private fun VerseRow(
    verse: BibleEntity,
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .then(if (isHighlighted) Modifier.clip(RoundedCornerShape(8.dp)).background(highlight, RoundedCornerShape(8.dp)) else Modifier)
            .pointerInput(verse.bookId, verse.chapter, verse.verse, onVerseClick, onVerseLongClick) {
                detectTapGestures(
                    onTap = { onVerseClick(verse.verse) },
                    onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onVerseLongClick(verse.verse)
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
    summary: BibleEntity?,
    versesList: List<BibleEntity>,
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
    onRetry: () -> Unit = {},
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
        summaryLoading = summaryLoading,
        onRetry = onRetry
    )
}

@Composable
fun BibleContent(
    selectedBookId: Int,
    selectedChapter: Int,
    summary: BibleEntity?,
    versesList: List<BibleEntity>,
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
    onRetry: () -> Unit = {},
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
    val showSummary = summaryToShow != null && !summaryToShow.summary.isNullOrBlank()

    val pairReady = versesAreForThisChapter

    val displayBookName = remember(safeBookId) {
        runCatching { BookCatalog.allDisplayNames()[safeBookId - 1] }.getOrDefault("Book $safeBookId")
    }

    var showStuckError by remember(safeBookId, safeChapter) { mutableStateOf(false) }
    var stuckDetail by remember(safeBookId, safeChapter) { mutableStateOf("") }

    LaunchedEffect(safeBookId, safeChapter, pairReady, versesList.size) {
        if (pairReady) {
            showStuckError = false
            return@LaunchedEffect
        }
        showStuckError = false
        delay(8000)
        if (!pairReady) {
            val gotBook = firstVerse?.bookId
            val gotChapter = firstVerse?.chapter
            val detail = "Stuck: wanted book=$safeBookId chapter=$safeChapter " +
                "got size=${versesList.size} firstVerse book=$gotBook chapter=$gotChapter " +
                "summaryPresent=${summary != null} summaryMatches=${summaryToShow != null}"
            stuckDetail = detail
            showStuckError = true
            try { AppLogger.log("BIBLE", detail) } catch (_: Exception) {}
            try {
                CrashReporter.recordNonFatal(
                    "BibleContent.stuck",
                    RuntimeException(detail)
                )
            } catch (_: Exception) {}
            try { CrashReporter.breadcrumb(detail) } catch (_: Exception) {}
        }
    }

    LaunchedEffect(safeBookId, safeChapter, versesList) {
        if (versesList.isEmpty()) {
            try { AppLogger.log("BIBLE", "Verses empty for book=$safeBookId chapter=$safeChapter - ViewModel sent empty list") } catch (_: Exception) {}
        } else if (!versesAreForThisChapter) {
            try { AppLogger.log("BIBLE", "Verses mismatch: wanted book=$safeBookId chapter=$safeChapter got book=${firstVerse?.bookId} chapter=${firstVerse?.chapter} size=${versesList.size} - stale chapter data") } catch (_: Exception) {}
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        val horizontalPadding = 18.dp

        Column(modifier = Modifier.fillMaxSize()) {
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
                    // REMOVED: Loading... text. Shows blank until stuck, then error + retry.
                    if (showStuckError) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 24.dp)
                            ) {
                                Text("Failed to load $displayBookName $safeChapter", color = textColor, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(stuckDetail, color = textColor.copy(alpha = 0.6f), fontSize = 12.sp)
                                Spacer(modifier = Modifier.height(16.dp))
                                Button(onClick = {
                                    showStuckError = false
                                    try { AppLogger.log("BIBLE", "Retry tapped for book=$safeBookId chapter=$safeChapter") } catch (_: Exception) {}
                                    onRetry()
                                }) {
                                    Text("Retry")
                                }
                            }
                        }
                    } else {
                        // Blank while waiting - no Loading text
                        Box(modifier = Modifier.fillMaxSize())
                    }
                } else {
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
                                        Text(summaryToShow!!.summary ?: "", color = textColor, fontSize = fontSizeSp, lineHeight = lineHeight)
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