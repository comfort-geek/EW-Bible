package com.ewbible.app.ui.screens

import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.URLSpan
import android.util.LruCache
import android.util.TypedValue
import android.view.MotionEvent
import android.widget.TextView
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.HtmlCompat
import com.ewbible.app.AppLogger
import com.ewbible.app.CrashReporter
import com.ewbible.app.data.database.BookCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.abs

private val DISPLAY_NAMES: List<String> = BookCatalog.allDisplayNames()
private val BOOK_PATTERN = DISPLAY_NAMES.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
private val VERSE_REGEX = Regex("(?<![A-Za-z])($BOOK_PATTERN)\\s+(\\d+):(\\d+)(?:\\s*-\\s*(\\d+))?(?!\\d)")
private val H1_REGEX = Regex("(?is)<h1[^>]*>.*?</h1>")
private val parsedCache = LruCache<String, List<CharSequence>>(24)
private val parsedCacheLock = Any()
private fun getParsedCached(key: String): List<CharSequence>? = synchronized(parsedCacheLock) { parsedCache.get(key) }
private fun putParsedCached(key: String, value: List<CharSequence>) = synchronized(parsedCacheLock) { parsedCache.put(key, value) }

fun clearOpenEWCacheFor(bookName: String, chapter: Int) {
    synchronized(parsedCacheLock) { parsedCache.remove("$bookName-$chapter") }
}

fun clearAllOpenEWCache() {
    synchronized(parsedCacheLock) { parsedCache.evictAll() }
}

private fun parseHtml(bookName: String, chapter: Int, html: String): List<CharSequence>? {
    if (html.isBlank()) return null
    return runCatching {
        val parsedHtml = HtmlCompat.fromHtml(linkifyForHtml(cleanForHtml(html, bookName, chapter)), HtmlCompat.FROM_HTML_MODE_LEGACY, null, null)
        val spannable = parsedHtml as? Spannable ?: SpannableString(parsedHtml)
        spannable.getSpans(0, spannable.length, URLSpan::class.java).forEach { span ->
            spannable.setSpan(ForegroundColorSpan(0xFFC9A227.toInt()), spannable.getSpanStart(span), spannable.getSpanEnd(span), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val split = splitIntoParagraphs(if (spannable is SpannableString) spannable else SpannableString(spannable))
        if (split.isEmpty()) null else split
    }.getOrNull()
}

fun prewarmOpenEWCache(bookName: String, chapter: Int, html: String) {
    if (html.isBlank()) return
    val key = "$bookName-$chapter"
    val existing = getParsedCached(key)
    if (!existing.isNullOrEmpty()) return
    val parsed = parseHtml(bookName, chapter, html)
    if (!parsed.isNullOrEmpty()) putParsedCached(key, parsed)
}

private fun cleanForHtml(html: String, bookName: String, chapter: Int): String {
    if (html.isBlank()) return ""
    var t = html.trim()
    if (t.contains("<body", ignoreCase = true)) {
        val bodyStart = t.indexOf('>', t.indexOf("<body", ignoreCase = true))
        if (bodyStart != -1) t = t.substring(bodyStart + 1)
        val bodyEnd = t.lastIndexOf("</body>")
        if (bodyEnd != -1) t = t.substring(0, bodyEnd)
    }
    t = H1_REGEX.replaceFirst(t, "")
    val pStart = t.indexOf("<p", ignoreCase = true)
    if (pStart != -1 && pStart < 200) {
        val pEnd = t.indexOf("</p>", pStart, ignoreCase = true)
        if (pEnd != -1) {
            val inside = t.substring(pStart, pEnd)
            val textOnly = inside.substringAfter('>').trim()
            if (textOnly.equals("$bookName $chapter", ignoreCase = true)) t = t.substring(pEnd + 4)
        }
    }
    return t
}

private fun linkifyForHtml(html: String): String {
    if (html.isBlank()) return html
    if (!html.contains('<')) return VERSE_REGEX.replace(html) { linkifyMatch(it) }
    val out = StringBuilder(html.length + 1024)
    var i = 0
    val len = html.length
    while (i < len) {
        val lt = html.indexOf('<', i)
        if (lt == -1) { out.append(VERSE_REGEX.replace(html.substring(i), ::linkifyMatch)); break }
        if (lt > i) out.append(VERSE_REGEX.replace(html.substring(i, lt), ::linkifyMatch))
        val gt = html.indexOf('>', lt)
        if (gt == -1) { out.append(html.substring(lt)); break }
        out.append(html, lt, gt + 1)
        i = gt + 1
    }
    return out.toString()
}

private fun linkifyMatch(m: MatchResult): String {
    val raw = m.groupValues[1].trim()
    val bookId = BookCatalog.id(raw)
    val canonical = BookCatalog.canonicalName(raw)
    val ch = m.groupValues[2].toIntOrNull() ?: return m.value
    val vs = m.groupValues[3].toIntOrNull() ?: return m.value
    val endRaw = m.groupValues[4]
    val end = if (endRaw.isBlank()) vs else endRaw.toIntOrNull() ?: vs
    if (ch !in 1..BookCatalog.chapters(bookId)) return m.value
    val encoded = URLEncoder.encode(canonical, "UTF-8")
    return """<a href="ew://verse?book=$encoded&chapter=$ch&verse=$vs&endVerse=$end">${m.value}</a>"""
}

private val HEADING_LINE = Regex("""^(?:[A-Z]\.|[0-9]+\.|[a-z]\.)\s+[A-Z].{0,90}$""")
private fun cloneSpan(span: Any): Any? = when (span) {
    is URLSpan -> URLSpan(span.url)
    is ForegroundColorSpan -> ForegroundColorSpan(span.foregroundColor)
    is StyleSpan -> StyleSpan(span.style)
    is RelativeSizeSpan -> RelativeSizeSpan(span.sizeChange)
    else -> null
}

private fun splitIntoParagraphs(full: SpannableString): List<CharSequence> {
    val text = full.toString()
    if (text.isBlank()) return emptyList()
    val allSpans = full.getSpans(0, full.length, Any::class.java).filter { it is URLSpan || it is ForegroundColorSpan || it is StyleSpan || it is RelativeSizeSpan }
    val spanRanges = allSpans.map { it to (full.getSpanStart(it) to full.getSpanEnd(it)) }
    val result = ArrayList<CharSequence>()
    var start = 0
    val len = text.length
    while (start < len) {
        while (start < len && text[start] == '\n') start++
        if (start >= len) break
        var end = text.indexOf("\n\n", start)
        if (end == -1) end = len
        if (end - start > 2000) {
            val cut = text.indexOf('\n', start + 1000)
            if (cut != -1 && cut < end) end = cut
        }
        var s = start
        var e = end
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        if (e > s) {
            val chunk = SpannableString(text.substring(s, e))
            for ((span, range) in spanRanges) {
                val spanS = maxOf(range.first, s)
                val spanE = minOf(range.second, e)
                if (spanE > spanS) cloneSpan(span)?.let { chunk.setSpan(it, spanS - s, spanE - s, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            }
            val chunkText = chunk.toString()
            if (chunkText.length in 5..110 && HEADING_LINE.matches(chunkText)) {
                chunk.setSpan(StyleSpan(Typeface.BOLD), 0, chunkText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                chunk.setSpan(RelativeSizeSpan(1.12f), 0, chunkText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            result.add(chunk)
        }
        start = end + 1
    }
    return result
}

@Composable
private fun Modifier.swipeChapter(onNextChapter: () -> Unit, onPreviousChapter: () -> Unit): Modifier {
    return pointerInput(onNextChapter, onPreviousChapter) {
        var totalDx = 0f
        var totalDy = 0f
        var fired = false
        detectHorizontalDragGestures(
            onHorizontalDrag = { change, delta ->
                if (fired) return@detectHorizontalDragGestures
                totalDx += delta
                totalDy += abs(change.position.y - change.previousPosition.y)
                if (abs(totalDx) > 110 * density && abs(totalDx) > abs(totalDy) * 2f) {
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
fun OpenEWContent(
    commentaryHtml: String,
    fontSize: Float,
    textColor: Color,
    hasError: Boolean = false,
    isLoading: Boolean = false,
    bookName: String = "",
    chapter: Int = 1,
    onVerseClick: (book: String, chapter: Int, verse: Int, endVerse: Int) -> Unit = { _, _, _, _ -> },
    onNextChapter: () -> Unit = {},
    onPreviousChapter: () -> Unit = {},
    onRetry: () -> Unit = {},
    onPrefetchChapter: (book: String, chapter: Int) -> Unit = { _, _ -> },
) {
    val effectiveFontSize = fontSize.coerceIn(12f, 20f)
    val cacheKey = "$bookName-$chapter"
    val textColorArgb = textColor.toArgb()

    val listStates = remember { LinkedHashMap<String, LazyListState>() }
    val listState = remember(cacheKey) {
        listStates.getOrPut(cacheKey) { LazyListState() }
    }
    LaunchedEffect(cacheKey) {
        if (listStates.size > 10) {
            val oldest = listStates.keys.firstOrNull { it != cacheKey }
            if (oldest != null) listStates.remove(oldest)
        }
    }

    // INSTANT: read cache synchronously on first frame. Empty list = miss, not cached.
    var paragraphs by remember(cacheKey) {
        mutableStateOf(getParsedCached(cacheKey)?.takeIf { it.isNotEmpty() })
    }

    val htmlLength = commentaryHtml.length
    val htmlHash = commentaryHtml.hashCode()
    LaunchedEffect(cacheKey, htmlLength, htmlHash) {
        val cached = getParsedCached(cacheKey)
        if (!cached.isNullOrEmpty()) {
            if (paragraphs != cached) paragraphs = cached
            return@LaunchedEffect
        }
        // No cache yet: keep previous paragraphs visible, parse in background.
        // Never set paragraphs = null here, that causes blank flash on swipe.
        if (commentaryHtml.isBlank()) return@LaunchedEffect
        val htmlForThisChapter = commentaryHtml
        val parsed = withContext(Dispatchers.Default) {
            getParsedCached(cacheKey)?.takeIf { it.isNotEmpty() }
                ?: parseHtml(bookName, chapter, htmlForThisChapter)
        }
        if (!parsed.isNullOrEmpty()) {
            putParsedCached(cacheKey, parsed)
            paragraphs = parsed
        }
        // If parsed is null/empty, keep paragraphs as-is. Do not cache empty.
    }

    LaunchedEffect(cacheKey) {
        val id = BookCatalog.id(bookName)
        if (chapter + 1 <= BookCatalog.chapters(id)) onPrefetchChapter(bookName, chapter + 1)
        if (chapter > 1) onPrefetchChapter(bookName, chapter - 1)
    }

    LaunchedEffect(cacheKey, hasError, isLoading, commentaryHtml.length, paragraphs?.size) {
        if (isLoading) return@LaunchedEffect
        if (hasError) {
            val msg = "Commentary failed for $bookName $chapter - hasError=true htmlLen=${commentaryHtml.length}"
            try { AppLogger.log("COMMENTARY", msg) } catch (_: Exception) {}
            try { CrashReporter.recordNonFatal("OpenEWContent.error", RuntimeException(msg)) } catch (_: Exception) {}
        } else if (commentaryHtml.isBlank() && paragraphs == null) {
            val msg = "Commentary empty for $bookName $chapter - html blank, no cached paragraphs"
            try { AppLogger.log("COMMENTARY", msg) } catch (_: Exception) {}
            try { CrashReporter.recordNonFatal("OpenEWContent.empty", RuntimeException(msg)) } catch (_: Exception) {}
        } else if (!commentaryHtml.isBlank() && paragraphs.isNullOrEmpty()) {
            val msg = "Commentary parse returned empty for $bookName $chapter - htmlLen=${commentaryHtml.length} but 0 paragraphs"
            try { AppLogger.log("COMMENTARY", msg) } catch (_: Exception) {}
            try { CrashReporter.recordNonFatal("OpenEWContent.parseEmpty", RuntimeException(msg)) } catch (_: Exception) {}
        }
    }

    val chunked: List<CharSequence> = remember(paragraphs, cacheKey) {
        val list = paragraphs ?: emptyList()
        if (list.isEmpty()) emptyList()
        else list.chunked(6).map { chunk ->
            val b = SpannableStringBuilder()
            for ((i, p) in chunk.withIndex()) { b.append(p); if (i < chunk.size - 1) b.append("\n\n") }
            SpannableString(b)
        }
    }

    val displayTitle = if (bookName.isNotBlank()) "$bookName $chapter" else ""

    Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Text(text = displayTitle, color = textColor, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp))

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (chunked.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    when {
                        // INSTANT OPEN: no loading text, blank while waiting
                        isLoading -> {
                            // Blank - no text
                        }
                        hasError -> {
                            Text("Commentary failed to load.", color = textColor, fontSize = 16.sp)
                            Button(onClick = {
                                clearOpenEWCacheFor(bookName, chapter)
                                onRetry()
                            }, modifier = Modifier.padding(top = 12.dp)) { Text("Retry") }
                        }
                        else -> {
                            Text("No commentary for $bookName $chapter yet.", color = textColor, fontSize = 16.sp)
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(onClick = {
                                clearOpenEWCacheFor(bookName, chapter)
                                onRetry()
                            }) { Text("Retry") }
                        }
                    }
                }
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
                    itemsIndexed(items = chunked, key = { index, _ -> "$cacheKey-chunk-$index" }, contentType = { _, _ -> "chunk" }) { _, chunkText ->
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            factory = { ctx ->
                                TextView(ctx).apply {
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, effectiveFontSize)
                                    setLineSpacing(0f, 1.45f)
                                    setTextColor(textColorArgb)
                                    breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
                                    hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                                    isVerticalScrollBarEnabled = false
                                    movementMethod = object : LinkMovementMethod() {
                                        override fun onTouchEvent(widget: TextView, buffer: Spannable, event: MotionEvent): Boolean {
                                            if (event.action == MotionEvent.ACTION_UP) {
                                                val layout = widget.layout ?: return super.onTouchEvent(widget, buffer, event)
                                                val x = event.x.toInt() - widget.totalPaddingLeft + widget.scrollX
                                                val y = event.y.toInt() - widget.totalPaddingTop + widget.scrollY
                                                if (y < 0 || y > layout.height) return super.onTouchEvent(widget, buffer, event)
                                                val line = layout.getLineForVertical(y)
                                                if (x.toFloat() > layout.getLineRight(line)) return super.onTouchEvent(widget, buffer, event)
                                                val offset = layout.getOffsetForHorizontal(line, x.toFloat())
                                                val link = buffer.getSpans(offset, offset, URLSpan::class.java).firstOrNull()
                                                if (link != null) {
                                                    val spanStart = buffer.getSpanStart(link)
                                                    val spanEnd = buffer.getSpanEnd(link)
                                                    if (offset !in spanStart until spanEnd) return super.onTouchEvent(widget, buffer, event)
                                                    if (!link.url.startsWith("ew://verse")) return super.onTouchEvent(widget, buffer, event)
                                                    runCatching {
                                                        val query = link.url.substringAfter("?", "")
                                                        val params = query.split("&").associate {
                                                            val parts = it.split("=", limit = 2)
                                                            if (parts.size == 2) parts[0] to URLDecoder.decode(parts[1], "UTF-8") else parts[0] to ""
                                                        }
                                                        val b = params["book"]?.takeIf { it.isNotBlank() } ?: bookName
                                                        val c = params["chapter"]?.toIntOrNull() ?: chapter
                                                        val v = params["verse"]?.toIntOrNull() ?: 1
                                                        val end = params["endVerse"]?.toIntOrNull() ?: v
                                                        onVerseClick(b, c, v, end)
                                                    }
                                                    return true
                                                }
                                            }
                                            return super.onTouchEvent(widget, buffer, event)
                                        }
                                    }
                                }
                            },
                            update = { textView ->
                                textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, effectiveFontSize)
                                textView.setTextColor(textColorArgb)
                                if (textView.tag !== chunkText) {
                                    textView.tag = chunkText
                                    textView.text = chunkText
                                }
                            }
                        )
                    }
                }
            }
            Box(modifier = Modifier.align(Alignment.CenterStart).width(12.dp).fillMaxHeight().swipeChapter(onNextChapter = onNextChapter, onPreviousChapter = onPreviousChapter))
            Box(modifier = Modifier.align(Alignment.CenterEnd).width(12.dp).fillMaxHeight().swipeChapter(onNextChapter = onNextChapter, onPreviousChapter = onPreviousChapter))
        }
    }
}