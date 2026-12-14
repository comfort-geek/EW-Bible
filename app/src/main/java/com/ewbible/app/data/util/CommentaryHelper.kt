package com.ewbible.app.data.util

import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.zip.DataFormatException
import java.util.zip.Inflater

object CommentaryHelper {

    private const val CACHE_ENTRIES = 60

    private const val INPUT_BUFFER_SIZE = 65_536
    private const val INITIAL_OUTPUT_SIZE = 262_144

    // Avoid unbounded memory use from malformed or unexpectedly large data.
    private const val MAX_DECOMPRESSED_SIZE = 16 * 1024 * 1024

    // Do not retain unusually large buffers permanently in thread-local storage.
    private const val MAX_RETAINED_OUTPUT_SIZE = 1024 * 1024

    private val htmlCache = LruCache<Long, String>(CACHE_ENTRIES)
    private val textCache = LruCache<Long, String>(CACHE_ENTRIES)

    private val htmlCacheLock = Any()

    private val bufferPool = ThreadLocal.withInitial {
        ByteArray(INPUT_BUFFER_SIZE)
    }

    private val outPool = ThreadLocal.withInitial {
        ByteArray(INITIAL_OUTPUT_SIZE)
    }

    // Reusable patterns.
    private val brPattern =
        Regex("""(?i)<br[^>]*>""")

    private val blockEndPattern =
        Regex("""(?i)</(p|div|h[1-6]|li|tr)[^>]*>""")

    private val htmlTagPattern =
        Regex("""<[^>]+>""")

    private val spacesPattern =
        Regex("""[ \t]+""")

    private val repeatedNewlinesPattern =
        Regex("""\n\s*\n+""")

    private val doubleQuotedColorPattern =
        Regex("""(?i)\s+color\s*=\s*"[^"]*"""")

    private val singleQuotedColorPattern =
        Regex("""(?i)\s+color\s*=\s*'[^']*'""")

    private val hexColorPattern =
        Regex("""(?i)color\s*:\s*#[0-9a-fA-F]{3,8}""")

    private val rgbaColorPattern =
        Regex("""(?i)color\s*:\s*rgba?\([^)]*\)""")

    private val namedColorPattern =
        Regex("""(?i)color\s*:\s*[a-zA-Z]+""")

    private val fontTagPattern =
        Regex("""(?i)</?font[^>]*>""")

    private val emptyDoubleStylePattern =
        Regex("""(?i)\s+style\s*=\s*"\s*;?\s*"""")

    private val emptySingleStylePattern =
        Regex("""(?i)\s+style\s*=\s*'\s*;?\s*'""")

    private val aHeadingPattern = Regex(
        """(?i)<(h[1-6]|p|div)[^>]*>(?:\s*<[^>]+>)*\s*A\.(?:\s|&nbsp;|<)"""
    )

    private fun key(bookId: Int, chapter: Int): Long =
        (bookId.toLong() shl 32) or
            (chapter.toLong() and 0xFFFFFFFFL)

    private fun getHtmlCached(k: Long): String? =
        synchronized(htmlCacheLock) {
            htmlCache.get(k)
        }

    private fun putHtmlCached(k: Long, html: String) {
        synchronized(htmlCacheLock) {
            htmlCache.put(k, html)
        }
    }

    private fun getTextCached(k: Long): String? =
        synchronized(htmlCacheLock) {
            textCache.get(k)
        }

    private fun putTextCached(k: Long, text: String) {
        synchronized(htmlCacheLock) {
            textCache.put(k, text)
        }
    }

    // --- ZLIB decompression ---

    fun decompress(compressed: ByteArray?): String {
        if (compressed == null || compressed.isEmpty()) {
            return ""
        }

        val inflater = Inflater()

        var output = outPool.get()
        var outputLength = 0

        try {
            inflater.setInput(compressed)

            val inputBuffer = bufferPool.get()

            while (!inflater.finished()) {
                val count = inflater.inflate(inputBuffer)

                if (count > 0) {
                    val requiredSize = outputLength + count

                    if (requiredSize > MAX_DECOMPRESSED_SIZE) {
                        return ""
                    }

                    if (requiredSize > output.size) {
                        var newSize = output.size

                        while (newSize < requiredSize) {
                            val doubled = newSize.toLong() * 2L

                            newSize = minOf(
                                doubled,
                                MAX_DECOMPRESSED_SIZE.toLong()
                            ).toInt()

                            if (newSize < requiredSize &&
                                newSize >= MAX_DECOMPRESSED_SIZE
                            ) {
                                return ""
                            }
                        }

                        val expanded = ByteArray(newSize)

                        System.arraycopy(
                            output,
                            0,
                            expanded,
                            0,
                            outputLength
                        )

                        output = expanded
                    }

                    System.arraycopy(
                        inputBuffer,
                        0,
                        output,
                        outputLength,
                        count
                    )

                    outputLength += count
                } else {
                    // Stop malformed or incomplete streams instead of looping.
                    if (inflater.needsInput() ||
                        inflater.needsDictionary()
                    ) {
                        return ""
                    }

                    // No output and no state progress.
                    return ""
                }
            }

            return String(
                output,
                0,
                outputLength,
                Charsets.UTF_8
            )
        } catch (_: DataFormatException) {
            return ""
        } catch (_: Exception) {
            return ""
        } finally {
            inflater.end()

            outPool.set(
                if (output.size > MAX_RETAINED_OUTPUT_SIZE) {
                    ByteArray(INITIAL_OUTPUT_SIZE)
                } else {
                    output
                }
            )
        }
    }

    // --- Plain text for AI ---

    fun getPlainTextCommentary(
        bookId: Int,
        chapter: Int,
        compressed: ByteArray?
    ): String {
        if (compressed == null || compressed.isEmpty()) {
            return ""
        }

        val cacheKey = key(bookId, chapter)

        getTextCached(cacheKey)?.let {
            return it
        }

        val html = getHtmlCommentary(
            bookId,
            chapter,
            compressed
        )

        val plain = stripHtml(html).take(2500)

        if (plain.isNotBlank()) {
            putTextCached(cacheKey, plain)
        }

        return plain
    }

    fun getPlainTextCommentary(compressed: ByteArray?): String {
        if (compressed == null || compressed.isEmpty()) {
            return ""
        }

        return stripHtml(
            cleanHtml(decompress(compressed))
        ).take(2500)
    }

    private fun stripHtml(html: String): String {
        if (html.isEmpty()) return ""

        var text = html

        text = brPattern.replace(text, "\n")
        text = blockEndPattern.replace(text, "\n")
        text = htmlTagPattern.replace(text, "")

        text = text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")

        text = spacesPattern.replace(text, " ")
        text = repeatedNewlinesPattern.replace(text, "\n")

        return text.trim()
    }

    // --- Remove faint text colors ---

    private fun stripFaintColors(html: String): String {
        var text = html

        text = doubleQuotedColorPattern.replace(text, "")
        text = singleQuotedColorPattern.replace(text, "")

        text = hexColorPattern.replace(text, "")
        text = rgbaColorPattern.replace(text, "")
        text = namedColorPattern.replace(text, "")

        text = fontTagPattern.replace(text, "")

        text = emptyDoubleStylePattern.replace(text, "")
        text = emptySingleStylePattern.replace(text, "")

        return text
    }

    // --- Clean HTML ---

    fun cleanHtml(html: String): String {
        if (html.isEmpty()) return ""

        var text = html

        val hasScript = text.contains("<script", ignoreCase = true)
        val hasStyle = text.contains("<style", ignoreCase = true)
        val hasHead = text.contains("<head", ignoreCase = true)
        val hasBody = text.contains("<body", ignoreCase = true)

        if (!hasScript && !hasStyle && !hasHead && !hasBody) {
            val cleaned = if (
                text.isNotEmpty() &&
                (text.first().isWhitespace() ||
                    text.last().isWhitespace())
            ) {
                text.trim()
            } else {
                text
            }

            return startFromA(
                stripFaintColors(cleaned)
            )
        }

        if (hasScript) {
            text = removeTag(text, "script")
        }

        if (hasStyle) {
            text = removeTag(text, "style")
        }

        if (hasHead) {
            text = removeTag(text, "head")
        }

        if (hasBody) {
            val bodyStart = text.indexOf(
                "<body",
                ignoreCase = true
            )

            val contentStart = if (bodyStart >= 0) {
                text.indexOf('>', bodyStart)
            } else {
                -1
            }

            if (contentStart != -1) {
                text = text.substring(contentStart + 1)
            }

            val bodyEnd = text.lastIndexOf(
                "</body>",
                ignoreCase = true
            )

            if (bodyEnd != -1) {
                text = text.substring(0, bodyEnd)
            }
        }

        return startFromA(
            stripFaintColors(text)
        ).trim()
    }

    private fun removeTag(
        html: String,
        tag: String
    ): String {
        val open = "<$tag"
        val close = "</$tag>"

        var start = html.indexOf(
            open,
            ignoreCase = true
        )

        if (start == -1) return html

        val result = StringBuilder(html.length)
        var position = 0

        while (start != -1) {
            result.append(
                html,
                position,
                start
            )

            val contentStart = html.indexOf('>', start)

            if (contentStart == -1) {
                position = html.length
                break
            }

            val end = html.indexOf(
                close,
                contentStart,
                ignoreCase = true
            )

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

            start = html.indexOf(
                open,
                position,
                ignoreCase = true
            )
        }

        result.append(
            html,
            position,
            html.length
        )

        return result.toString()
    }

    private fun startFromA(html: String): String {
        val match = aHeadingPattern.find(html)

        return if (match != null) {
            html.substring(match.range.first)
        } else {
            html
        }
    }

    // --- Public HTML retrieval ---

    fun getHtmlCommentary(compressed: ByteArray?): String {
        if (compressed == null || compressed.isEmpty()) {
            return ""
        }

        return cleanHtml(
            decompress(compressed)
        )
    }

    fun getHtmlCommentary(
        bookId: Int,
        chapter: Int,
        compressed: ByteArray?
    ): String {
        if (compressed == null || compressed.isEmpty()) {
            return ""
        }

        val cacheKey = key(bookId, chapter)

        getHtmlCached(cacheKey)?.let {
            return it
        }

        val html = cleanHtml(
            decompress(compressed)
        )

        putHtmlCached(cacheKey, html)

        return html
    }

    fun getCached(
        bookId: Int,
        chapter: Int
    ): String? {
        return getHtmlCached(
            key(bookId, chapter)
        )
    }

    fun hasCached(
        bookId: Int,
        chapter: Int
    ): Boolean {
        return getHtmlCached(
            key(bookId, chapter)
        ) != null
    }

    fun preload(
        bookId: Int,
        chapter: Int,
        compressed: ByteArray?
    ) {
        if (compressed == null || compressed.isEmpty()) {
            return
        }

        val cacheKey = key(bookId, chapter)

        if (getHtmlCached(cacheKey) != null) {
            return
        }

        val html = cleanHtml(
            decompress(compressed)
        )

        putHtmlCached(cacheKey, html)
    }

    // --- Background next / previous chapter preload ---

    fun preloadNext(
        scope: CoroutineScope,
        currentBookId: Int,
        currentChapter: Int,
        totalChapters: Int,
        loader: suspend (
            bookId: Int,
            chapter: Int
        ) -> ByteArray?
    ) {
        scope.launch(Dispatchers.IO) {

            if (currentChapter < totalChapters) {
                preloadOne(
                    currentBookId,
                    currentChapter + 1,
                    totalChapters,
                    loader
                )
            } else {
                val nextBookId = currentBookId + 1

                if (nextBookId <= 66) {
                    val nextBookChapters = runCatching {
                        BookCatalog.chapters(nextBookId)
                    }.getOrDefault(0)

                    if (nextBookChapters > 0) {
                        preloadOne(
                            nextBookId,
                            1,
                            nextBookChapters,
                            loader
                        )
                    }
                }
            }

            if (currentChapter > 1) {
                preloadOne(
                    currentBookId,
                    currentChapter - 1,
                    totalChapters,
                    loader
                )
            }
        }
    }

    private suspend fun preloadOne(
        bookId: Int,
        chapter: Int,
        totalChapters: Int,
        loader: suspend (
            bookId: Int,
            chapter: Int
        ) -> ByteArray?
    ) {
        if (bookId !in 1..66) return
        if (chapter < 1) return
        if (chapter > totalChapters) return

        val cacheKey = key(bookId, chapter)

        if (getHtmlCached(cacheKey) != null) {
            return
        }

        runCatching {
            val compressed = loader(bookId, chapter)
                ?: return@runCatching

            val html = cleanHtml(
                decompress(compressed)
            )

            if (html.isNotBlank()) {
                putHtmlCached(cacheKey, html)
            }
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
