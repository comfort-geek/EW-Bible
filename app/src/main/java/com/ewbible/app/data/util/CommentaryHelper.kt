package com.ewbible.app.data.util

import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.util.zip.DataFormatException
import java.util.zip.Inflater

object CommentaryHelper {

    private const val CACHE_ENTRIES = 60
    private const val INPUT_BUFFER_SIZE = 65_536
    private const val INITIAL_OUTPUT_SIZE = 262_144
    private const val MAX_DECOMPRESSED_SIZE = 16 * 1024 * 1024

    private val htmlCache = LruCache<Long, String>(CACHE_ENTRIES)
    private val textCache = LruCache<Long, String>(CACHE_ENTRIES)
    private val htmlCacheLock = Any()

    // Precompiled once, not rebuilt on every chapter clean.
    private val nobrRegex = Regex("(?i)</?nobr[^>]*>")
    private val whiteSpaceRegex = Regex("(?i)white-space\\s*:\\s*(nowrap|pre)[;]?")
    private val widthRegex = Regex("(?i)(min-)?width\\s*:\\s*[^;\"]+[;]?")

    // FIX 2: No ThreadLocal at all now.
    // chunk is local per-call -> fully re-entrant, no corruption.

    private fun key(bookId: Int, chapter: Int): Long =
        (bookId.toLong() shl 32) or (chapter.toLong() and 0xFFFFFFFFL)

    private fun getHtmlCached(k: Long): String? =
        synchronized(htmlCacheLock) { htmlCache.get(k) }

    private fun putHtmlCached(k: Long, html: String) {
        synchronized(htmlCacheLock) { htmlCache.put(k, html) }
    }

    private fun getTextCached(k: Long): String? =
        synchronized(htmlCacheLock) { textCache.get(k) }

    private fun putTextCached(k: Long, text: String) {
        synchronized(htmlCacheLock) { textCache.put(k, text) }
    }

    // ---------------------------------------------------------
    // CUT FIX ADDED - Make HTML wrappable.
    // Old: &nbsp; -> \u00A0 (non-breaking) + white-space:nowrap + <nobr>
    // stayed in HTML -> TextView could not break line -> cut at right edge.
    // New: normalise them to normal spaces / remove nowrap before TextView sees them.
    // ---------------------------------------------------------

    private fun normalizeWrapping(html: String): String {
        // Fast path - most chapters have no nowrap, skip the scan.
        if (!html.contains("&nbsp;") &&
            !html.contains('\u00A0') &&
            !html.contains("nowrap", ignoreCase = true) &&
            !html.contains("<nobr", ignoreCase = true) &&
            !html.contains("white-space", ignoreCase = true)
        ) return html

        var out = html
        // 1. NBSP -> normal space, so TextView CAN break here.
        out = out.replace("&nbsp;", " ")
        out = out.replace('\u00A0', ' ')
        // 2. Remove <nobr> wrappers, keep the text inside.
        out = out.replace(nobrRegex, "")
        // 3. Remove white-space:nowrap / pre from inline styles.
        out = out.replace(whiteSpaceRegex, "")
        // 4. Remove fixed width that forces overflow.
        out = out.replace(widthRegex, "")
        return out
    }

    private fun fixStyleForWrapping(style: String): String {
        // Used by cleanTagAttributes - strips nowrap / width from style="..."
        // so a single span can't force the whole line past the edge.
        return style.split(';')
            .map { it.trim() }
            .filter { part ->
                part.isNotEmpty() &&
                !part.startsWith("color", ignoreCase = true) &&
                !part.startsWith("white-space", ignoreCase = true) &&
                !part.startsWith("width", ignoreCase = true) &&
                !part.startsWith("min-width", ignoreCase = true)
            }
            .joinToString("; ")
    }

    // --- ZLIB decompression ---

    fun decompress(compressed: ByteArray?): String {
        if (compressed == null || compressed.isEmpty()) return ""

        val inflater = Inflater()
        var output = ByteArray(INITIAL_OUTPUT_SIZE)
        var outputLength = 0
        // FIX 2: local chunk, not ThreadLocal
        val chunk = ByteArray(INPUT_BUFFER_SIZE)

        try {
            inflater.setInput(compressed)

            while (!inflater.finished()) {
                val count = inflater.inflate(chunk)

                if (count > 0) {
                    val requiredSize = outputLength + count
                    if (requiredSize > MAX_DECOMPRESSED_SIZE) return ""

                    if (requiredSize > output.size) {
                        var newSize = output.size
                        while (newSize < requiredSize) {
                            newSize = minOf(newSize * 2, MAX_DECOMPRESSED_SIZE)
                            if (newSize < requiredSize) return ""
                        }
                        val expanded = ByteArray(newSize)
                        System.arraycopy(output, 0, expanded, 0, outputLength)
                        output = expanded
                    }

                    System.arraycopy(chunk, 0, output, outputLength, count)
                    outputLength += count
                } else {
                    if (inflater.needsInput() || inflater.needsDictionary()) return ""
                    if (inflater.finished()) break
                    return ""
                }
            }

            return String(output, 0, outputLength, Charsets.UTF_8)
        } catch (_: DataFormatException) {
            return ""
        } catch (_: IllegalArgumentException) {
            return ""
        } finally {
            inflater.end()
        }
    }

    // --- Plain text for AI ---

    fun getPlainTextCommentary(
        bookId: Int,
        chapter: Int,
        compressed: ByteArray?
    ): String {
        if (compressed == null || compressed.isEmpty()) return ""
        val cacheKey = key(bookId, chapter)
        getTextCached(cacheKey)?.let { return it }

        val html = getHtmlCommentary(bookId, chapter, compressed)
        val plain = stripHtml(html).take(2500)
        if (plain.isNotBlank()) putTextCached(cacheKey, plain)
        return plain
    }

    fun getPlainTextCommentary(compressed: ByteArray?): String {
        if (compressed == null || compressed.isEmpty()) return ""
        return stripHtml(cleanHtml(decompress(compressed))).take(2500)
    }

    private fun tagNameOf(rawTag: String): String {
        var s = rawTag.trim()
        if (s.startsWith("/")) s = s.substring(1)
        val end = s.indexOfFirst { it == ' ' || it == '\t' || it == '/' || it == '\n' || it == '\r' }
        val name = if (end == -1) s else s.substring(0, end)
        return name.lowercase()
    }

    private fun stripHtml(html: String): String {
        if (html.isEmpty()) return ""
        val out = StringBuilder(html.length)
        var i = 0
        var lastWasNewline = true
        var lastWasSpace = true

        fun appendNewline() {
            if (!lastWasNewline) {
                out.append('\n')
                lastWasNewline = true
                lastWasSpace = true
            }
        }

        while (i < html.length) {
            val c = html[i]
            if (c == '<') {
                val end = html.indexOf('>', i)
                if (end == -1) break
                val raw = html.substring(i + 1, end)
                val closing = raw.trimStart().startsWith("/")
                val name = tagNameOf(raw)
                if (name == "br") {
                    appendNewline()
                } else if (closing && (name == "p" || name == "div" || name == "li" || name == "tr" || name == "ul" || name == "ol" || name == "blockquote" || (name.length == 2 && name[0] == 'h' && name[1] in '1'..'6'))) {
                    appendNewline()
                }
                i = end + 1
                continue
            }
            if (c == '&') {
                val semi = html.indexOf(';', i)
                if (semi != -1 && semi - i <= 10) {
                    val entity = html.substring(i, semi + 1)
                    val decoded = when (entity) {
                        "&nbsp;" -> " "
                        "&amp;" -> "&"
                        "&quot;" -> "\""
                        "&#39;" -> "'"
                        "&apos;" -> "'"
                        "&lt;" -> "<"
                        "&gt;" -> ">"
                        else -> null
                    }
                    if (decoded != null) {
                        if (decoded == " ") {
                            if (!lastWasSpace && !lastWasNewline) {
                                out.append(' ')
                                lastWasSpace = true
                            }
                        } else {
                            out.append(decoded)
                            lastWasSpace = false
                            lastWasNewline = false
                        }
                        i = semi + 1
                        continue
                    }
                    if (entity.startsWith("&#")) {
                        val num = entity.substring(2, entity.length - 1)
                        val code = try {
                            if (num.startsWith("x", ignoreCase = true)) num.substring(1).toInt(16)
                            else num.toInt()
                        } catch (_: Exception) { -1 }
                        if (code in 1..0x10FFFF) {
                            out.appendCodePoint(code)
                            lastWasSpace = false
                            lastWasNewline = false
                            i = semi + 1
                            continue
                        }
                    }
                }
            }
            if (c == '\n' || c == '\r') {
                appendNewline()
                i++
                continue
            }
            if (c == ' ' || c == '\t') {
                if (!lastWasSpace && !lastWasNewline) {
                    out.append(' ')
                    lastWasSpace = true
                }
                i++
                continue
            }
            out.append(c)
            lastWasSpace = false
            lastWasNewline = false
            i++
        }
        return out.toString().trim()
    }

    private fun stripFaintColors(html: String): String {
        if (!html.contains("color", ignoreCase = true) &&
            !html.contains("font", ignoreCase = true) &&
            !html.contains("style", ignoreCase = true)
        ) return html

        val out = StringBuilder(html.length)
        var i = 0
        while (i < html.length) {
            val c = html[i]
            if (c != '<') {
                out.append(c)
                i++
                continue
            }
            val end = html.indexOf('>', i)
            if (end == -1) {
                out.append(html, i, html.length)
                break
            }
            val rawTag = html.substring(i + 1, end)
            val name = tagNameOf(rawTag)
            if (name == "font") {
                i = end + 1
                continue
            }
            // CUT FIX ADDED - drop <nobr> here too, keep its text.
            if (name == "nobr") {
                i = end + 1
                continue
            }
            val cleanedTag = cleanTagAttributes(rawTag)
            if (cleanedTag != null) {
                out.append('<').append(cleanedTag).append('>')
            } else {
                out.append(html, i, end + 1)
            }
            i = end + 1
        }
        return out.toString()
    }

    private fun cleanTagAttributes(rawTag: String): String? {
        if (!rawTag.contains("color", ignoreCase = true) &&
            !rawTag.contains("style", ignoreCase = true) &&
            !rawTag.contains("nowrap", ignoreCase = true)
        ) return null

        val out = StringBuilder(rawTag.length)
        var i = 0
        var changed = false
        while (i < rawTag.length && !rawTag[i].isWhitespace()) {
            out.append(rawTag[i])
            i++
        }
        while (i < rawTag.length) {
            val wsStart = i
            while (i < rawTag.length && rawTag[i].isWhitespace()) i++
            if (i >= rawTag.length) break
            val attrStart = i
            while (i < rawTag.length && !rawTag[i].isWhitespace() && rawTag[i] != '=' && rawTag[i] != '/' && rawTag[i] != '>') i++
            val attrName = rawTag.substring(attrStart, i).lowercase()
            while (i < rawTag.length && rawTag[i].isWhitespace()) i++
            var attrValue: String? = null
            var quote: Char? = null
            var valueStart = -1
            var valueEnd = -1
            if (i < rawTag.length && rawTag[i] == '=') {
                i++
                while (i < rawTag.length && rawTag[i].isWhitespace()) i++
                if (i < rawTag.length && (rawTag[i] == '"' || rawTag[i] == '\'')) {
                    quote = rawTag[i]
                    valueStart = i + 1
                    valueEnd = rawTag.indexOf(quote, valueStart)
                    if (valueEnd == -1) valueEnd = rawTag.length
                    attrValue = rawTag.substring(valueStart, valueEnd)
                    i = if (valueEnd < rawTag.length) valueEnd + 1 else valueEnd
                } else {
                    valueStart = i
                    while (i < rawTag.length && !rawTag[i].isWhitespace()) i++
                    valueEnd = i
                    attrValue = rawTag.substring(valueStart, valueEnd)
                }
            }

            if (attrName == "color") {
                changed = true
                continue
            }
            // CUT FIX ADDED - drop nowrap attribute entirely.
            if (attrName == "nowrap") {
                changed = true
                continue
            }
            if (attrName == "style" && attrValue != null) {
                // CUT FIX ADDED - use fixStyleForWrapping, not just color filter.
                // Old: only removed color. New: also removes white-space + width.
                val cleanedStyle = fixStyleForWrapping(attrValue)
                if (cleanedStyle.isEmpty()) {
                    changed = true
                    continue
                }
                if (cleanedStyle != attrValue.trim()) changed = true
                out.append(rawTag, wsStart, attrStart)
                out.append("style=")
                if (quote != null) out.append(quote).append(cleanedStyle).append(quote)
                else out.append(cleanedStyle)
                continue
            }
            out.append(rawTag, wsStart, i)
        }
        return if (changed) out.toString().trim() else null
    }

    // --- Clean HTML ---

    fun cleanHtml(html: String): String {
        if (html.isEmpty()) return ""

        val hasScript = html.indexOf("<script", ignoreCase = true) != -1
        val hasStyle = html.indexOf("<style", ignoreCase = true) != -1
        val hasHead = html.indexOf("<head", ignoreCase = true) != -1
        val hasBody = html.indexOf("<body", ignoreCase = true) != -1

        var text = html
        if (!hasScript && !hasStyle && !hasHead && !hasBody) {
            // CUT FIX ADDED - normalize wrapping on fast path too.
            return normalizeWrapping(startFromA(stripFaintColors(text.trim())))
        }

        if (hasScript) text = removeTag(text, "script")
        if (hasStyle) text = removeTag(text, "style")
        if (hasHead) text = removeTag(text, "head")

        if (hasBody) {
            val bodyStart = text.indexOf("<body", ignoreCase = true)
            val contentStart = if (bodyStart >= 0) text.indexOf('>', bodyStart) else -1
            if (contentStart != -1) text = text.substring(contentStart + 1)
            val bodyEnd = text.lastIndexOf("</body>", ignoreCase = true)
            if (bodyEnd != -1) text = text.substring(0, bodyEnd)
        }

        // CUT FIX ADDED - normalize wrapping on full path too.
        return normalizeWrapping(startFromA(stripFaintColors(text)).trim())
    }

    private fun removeTag(html: String, tag: String): String {
        val open = "<$tag"
        val close = "</$tag>"
        var start = html.indexOf(open, ignoreCase = true)
        if (start == -1) return html

        val result = StringBuilder(html.length)
        var position = 0

        while (start != -1) {
            val after = start + open.length
            val isRealTag = after >= html.length ||
                html[after] == ' ' || html[after] == '>' || html[after] == '\t' || html[after] == '\n' || html[after] == '\r' || html[after] == '/'
            if (!isRealTag) {
                start = html.indexOf(open, after, ignoreCase = true)
                continue
            }
            result.append(html, position, start)
            val contentStart = html.indexOf('>', start)
            if (contentStart == -1) {
                position = html.length
                break
            }
            val end = html.indexOf(close, contentStart, ignoreCase = true)
            if (end == -1) {
                position = html.length
                break
            }
            val endTag = html.indexOf('>', end)
            if (endTag == -1) {
                position = html.length
                break
            }
            position = endTag + 1
            start = html.indexOf(open, position, ignoreCase = true)
        }

        result.append(html, position, html.length)
        return result.toString()
    }

    // FIX 1: ignoreCase = true for both A. checks
    private fun startFromA(html: String): String {
        var searchFrom = 0
        while (true) {
            val lt = html.indexOf('<', searchFrom)
            if (lt == -1) return html
            val gt = html.indexOf('>', lt)
            if (gt == -1) return html
            val raw = html.substring(lt + 1, gt)
            if (!raw.trimStart().startsWith("/")) {
                val name = tagNameOf(raw)
                val isHeading = name == "p" || name == "div" ||
                    (name.length == 2 && name[0] == 'h' && name[1] in '1'..'6')
                if (isHeading) {
                    var p = gt + 1
                    while (p < html.length) {
                        if (html[p].isWhitespace()) { p++; continue }
                        if (html[p] == '<') {
                            val e = html.indexOf('>', p)
                            if (e == -1) break
                            p = e + 1
                            continue
                        }
                        break
                    }
                    // FIX 1: was ignoreCase = false, now true -> catches "a." and "A."
                    if (html.regionMatches(p, "A.", 0, 2, ignoreCase = true) ||
                        html.regionMatches(p, "A.&nbsp;", 0, 8, ignoreCase = true)
                    ) {
                        return html.substring(lt)
                    }
                }
            }
            searchFrom = gt + 1
        }
    }

    // --- Public HTML retrieval ---

    fun getHtmlCommentary(compressed: ByteArray?): String {
        if (compressed == null || compressed.isEmpty()) return ""
        return cleanHtml(decompress(compressed))
    }

    fun getHtmlCommentary(
        bookId: Int,
        chapter: Int,
        compressed: ByteArray?
    ): String {
        if (compressed == null || compressed.isEmpty()) return ""
        val cacheKey = key(bookId, chapter)
        getHtmlCached(cacheKey)?.let { return it }
        val html = cleanHtml(decompress(compressed))
        synchronized(htmlCacheLock) {
            htmlCache.get(cacheKey)?.let { return it }
            htmlCache.put(cacheKey, html)
        }
        return html
    }

    fun getCached(bookId: Int, chapter: Int): String? {
        return getHtmlCached(key(bookId, chapter))
    }

    fun hasCached(bookId: Int, chapter: Int): Boolean {
        return getHtmlCached(key(bookId, chapter)) != null
    }

    fun preload(bookId: Int, chapter: Int, compressed: ByteArray?) {
        if (compressed == null || compressed.isEmpty()) return
        val cacheKey = key(bookId, chapter)
        if (getHtmlCached(cacheKey) != null) return
        val html = cleanHtml(decompress(compressed))
        putHtmlCached(cacheKey, html)
    }

    // --- Background next / previous chapter preload ---

    fun preloadNext(
        scope: CoroutineScope,
        currentBookId: Int,
        currentChapter: Int,
        totalChapters: Int,
        loader: suspend (bookId: Int, chapter: Int) -> ByteArray?
    ) {
        scope.launch(Dispatchers.IO) {
            // PERF ADDED - Parallel preload. Old: next waited for previous, sequential.
            // New: both preloads run together, next chapter ready faster on swipe.
            val nextJob = async {
                if (currentChapter < totalChapters) {
                    preloadOne(currentBookId, currentChapter + 1, totalChapters, loader)
                } else {
                    val nextBookId = currentBookId + 1
                    if (nextBookId <= 66) {
                        val nextBookChapters = runCatching {
                            BookCatalog.chapters(nextBookId)
                        }.getOrDefault(0)
                        if (nextBookChapters > 0) {
                            preloadOne(nextBookId, 1, nextBookChapters, loader)
                        }
                    }
                }
            }
            val prevJob = async {
                if (currentChapter > 1) {
                    preloadOne(currentBookId, currentChapter - 1, totalChapters, loader)
                }
            }
            nextJob.await()
            prevJob.await()
        }
    }

    private suspend fun preloadOne(
        bookId: Int,
        chapter: Int,
        totalChapters: Int,
        loader: suspend (bookId: Int, chapter: Int) -> ByteArray?
    ) {
        if (bookId !in 1..66) return
        if (chapter < 1) return
        if (chapter > totalChapters) return

        val cacheKey = key(bookId, chapter)
        if (getHtmlCached(cacheKey) != null) return

        runCatching {
            val compressed = loader(bookId, chapter) ?: return@runCatching
            if (getHtmlCached(cacheKey) != null) return@runCatching
            val html = cleanHtml(decompress(compressed))
            if (html.isNotBlank()) putHtmlCached(cacheKey, html)
        }
    }

    // --- Clear both caches ---

    fun clearCache() {
        synchronized(htmlCacheLock) {
            htmlCache.evictAll()
            textCache.evictAll()
        }
    }
}
