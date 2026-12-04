package com.ewbible.app.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.ewbible.app.logcat.CrashReporter
import com.ewbible.app.data.entity.MessageEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AiRepository {

    var lastProvider: String = ""
        private set

    // v14.1 worker - single POST. Worker does RAG + provider fallback.
    private val PROXY_BASE = "https://ewbible.comfortcha34.workers.dev/"
    private val PROXY_HEADER = "X-App-Id"
    private val PROXY_VALUE = "ew-bible-v1"
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro Build/UP1A.231005.007) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36"

    private val STREAM_TIMEOUT_MS = 90_000L

    private fun HttpURLConnection.applyWorkerHeaders() {
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty(PROXY_HEADER, PROXY_VALUE)
        setRequestProperty("User-Agent", USER_AGENT)
        setRequestProperty("Accept", "application/json, */*")
        setRequestProperty("Accept-Language", "en-US,en;q=0.9")
    }

    // Kept for old callers - worker now owns models.json
    suspend fun refreshModels(context: Context) { }
    fun persistModelsMemory(context: Context) { }

    private enum class ContextType { BIBLE, BREAKDOWN, NEWS, GENERAL, MIXED }
    private enum class ActionType { NONE, RECOMMEND, COMPARE, SUMMARIZE, TRANSLATE, LIST, EXPLAIN, TEACH }
    private data class Decision(val type: ContextType, val action: ActionType = ActionType.NONE)

    private companion object {
        val BIBLE_BOOKS = listOf(
            "genesis", "exodus", "leviticus", "numbers", "deuteronomy",
            "joshua", "judges", "ruth", "samuel", "kings", "chronicles",
            "ezra", "nehemiah", "esther", "job", "psalm", "proverb",
            "ecclesiastes", "song of solomon", "isaiah", "jeremiah",
            "lamentations", "ezekiel", "daniel", "hosea", "joel", "amos",
            "obadiah", "jonah", "micah", "nahum", "habakkuk", "zephaniah",
            "haggai", "zechariah", "malachi",
            "matthew", "mark", "luke", "john", "acts", "romans",
            "corinthians", "galatians", "ephesians", "philippians",
            "colossians", "thessalonians", "timothy", "titus", "philemon",
            "hebrews", "james", "peter", "jude", "revelation"
        )
        val BIBLE_REF_REGEX = Regex("\\b(${BIBLE_BOOKS.joinToString("|")})s?\\s+\\d+")
        val NUMBERED_BOOK_REGEX = Regex("\\b[12]\\s+(samuel|kings|chronicles|corinthians|thessalonians|timothy|peter|john)\\s+\\d+")
        val FACTUAL_INTENT = listOf(
            "who won", "who became", "what happened", "latest", "recent", "current",
            "today", "yesterday", "this week", "when did", "when will", "how many", "how much",
            "election", "results", "president", "minister", "government",
            "job", "jobs", "hiring", "vacancy", "salary",
            "news", "pope", "war", "football", "soccer", "score",
            "price of", "exchange rate", "weather", "hospital", "dead", "died"
        )
        val BREAKDOWN_PHRASES = listOf(
            "break down", "breakdown", "break it down", "verse by verse",
            "in portions", "in parts", "deep study", "deep dive", "go deep",
            "explain this passage", "explain this chapter"
        )
        val WORLD_REGIONS = listOf(
            "america", "africa", "asia", "europe", "usa", "united states", "uk", "england",
            "france", "germany", "china", "india", "japan", "korea", "russia", "ukraine",
            "israel", "palestine", "iran", "iraq", "syria", "turkey", "egypt", "nigeria",
            "kenya", "south africa", "ghana", "malawi", "zambia", "zimbabwe", "tanzania",
            "mozambique", "canada", "mexico", "brazil", "argentina", "italy", "spain",
            "pakistan", "bangladesh", "indonesia", "thailand", "vietnam", "philippines",
            "saudi", "uae", "dubai", "qatar", "ethiopia", "congo", "sudan", "somalia",
            "uganda", "rwanda", "botswana", "namibia", "angola", "madagascar",
            "mutharika", "chakwera", "chilima", "lazarus"
        )
        val PRONOUN_FOLLOWUP = listOf(
            "his ", "her ", "their ", "him", "he ", "she ",
            "what about", "tell me more", "more about",
            "how is he", "how is she", "is he", "is she"
        )
        val SPLIT_AND_REGEX = Regex("\\s+and\\s+|\\s+also\\s+|\\s+plus\\s+")
    }

    private fun detectAction(q: String): ActionType {
        val s = q.lowercase().trim()
        return when {
            s.contains("recommend") || s.contains("suggest") || s.contains("what should i do") ||
                s.contains("advice") || s.contains("best way to") || s.contains("best option") ||
                s.contains("help me decide") || s.contains("which one should") -> ActionType.RECOMMEND
            s.contains("compare") || s.contains("difference between") || s.contains("vs ") || s.contains("versus") -> ActionType.COMPARE
            s.contains("summar") || s.contains("shorten") || s.contains("in short") || s.contains("tl;dr") -> ActionType.SUMMARIZE
            s.startsWith("translate") || s.contains("translate this") || s.contains("translate to") ||
                s.contains("in chichewa") || s.contains("in english") -> ActionType.TRANSLATE
            s.contains("list") || s.contains("top 5") || s.contains("top 10") -> ActionType.LIST
            s.contains("break down") || s.contains("breakdown") || s.contains("verse by verse") -> ActionType.EXPLAIN
            s.contains("teach me") || s.contains("explain") -> ActionType.TEACH
            else -> ActionType.NONE
        }
    }

    private fun isWorldNewsQuery(q: String): Boolean {
        val s = q.lowercase()
        return WORLD_REGIONS.any { s.contains(it) } ||
            s.contains("news") || s.contains("headlines") || s.contains("happening") ||
            s.contains("latest") || s.contains("update")
    }

    private fun shouldUseCurrentRef(question: String, currentRef: String): Boolean {
        if (currentRef.isBlank()) return false
        val q = question.lowercase().trim()
        return q.contains("this verse") || q.contains("this chapter") || q.contains("this passage") ||
            q.contains("the passage") || q.contains("this psalm") || q.contains("this scripture") ||
            q.contains("explain this") || q.contains("what does this mean") || q.contains("what does it mean") ||
            q.contains("explain it") || q.contains("about this") || q.contains("help me") ||
            q == "explain" || q == "summarize" || q == "summarise" || q == "help"
    }

    private fun historyTopic(history: List<MessageEntity>): ContextType? {
        val lastUser = history.lastOrNull { it.isUser }?.text?.lowercase() ?: return null
        val lastAssistant = history.lastOrNull { !it.isUser }?.text?.lowercase() ?: ""
        val combined = "$lastUser $lastAssistant"
        return when {
            BIBLE_REF_REGEX.containsMatchIn(combined) || NUMBERED_BOOK_REGEX.containsMatchIn(combined) -> ContextType.BIBLE
            combined.contains("bible") || combined.contains("scripture") || combined.contains("verse") || combined.contains("psalm") -> ContextType.BIBLE
            isWorldNewsQuery(combined) || FACTUAL_INTENT.any { combined.contains(it) } -> ContextType.NEWS
            else -> null
        }
    }

    private fun decide(question: String, currentRef: String = "", history: List<MessageEntity> = emptyList()): Decision {
        val q = question.lowercase().trim()
        if (q in listOf("hi", "hello", "hey", "amen", "ok", "okay", "thanks", "thank you"))
            return Decision(ContextType.GENERAL)
        val action = detectAction(q)
        val isPronoun = PRONOUN_FOLLOWUP.any { q.contains(it) } || q in listOf("him", "her", "him?", "her?")
        if (isPronoun && history.isNotEmpty()) {
            historyTopic(history)?.let { return Decision(it, action) }
        }
        val hasBibleRef = BIBLE_REF_REGEX.containsMatchIn(q) || NUMBERED_BOOK_REGEX.containsMatchIn(q)
        val hasBreakdown = BREAKDOWN_PHRASES.any { q.contains(it) }
        val type = when {
            hasBibleRef && hasBreakdown -> ContextType.BREAKDOWN
            hasBibleRef -> ContextType.BIBLE
            shouldUseCurrentRef(question, currentRef) -> if (hasBreakdown) ContextType.BREAKDOWN else ContextType.BIBLE
            isWorldNewsQuery(q) -> ContextType.NEWS
            q.contains("bible") || q.contains("scripture") || q.contains("verse") || q.contains("psalm") -> ContextType.BIBLE
            FACTUAL_INTENT.any { q.contains(it) } -> ContextType.NEWS
            else -> {
                val parts = q.split(SPLIT_AND_REGEX).map { it.trim() }.filter { it.length > 3 }
                if (parts.size > 1) {
                    val types = parts.map { decide(it).type }.distinct()
                    if (types.size > 1) ContextType.MIXED else ContextType.GENERAL
                } else ContextType.GENERAL
            }
        }
        return Decision(type, action)
    }

    // --- ONE call to worker ---
    private suspend fun callWorker(message: String, history: List<MessageEntity>, imageBase64: String?): Pair<String, String> {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(PROXY_BASE).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                applyWorkerHeaders()
                connectTimeout = 5000
                readTimeout = 60000
                doOutput = true
                useCaches = false
            }
            val historyJson = JSONArray()
            history.takeLast(6).forEach {
                historyJson.put(JSONObject().put("role", if (it.isUser) "user" else "assistant").put("content", it.text.take(1500)))
            }
            val body = JSONObject()
                .put("appId", PROXY_VALUE)
                .put("message", message)
                .put("history", historyJson)
            if (!imageBase64.isNullOrBlank()) {
                body.put("image", imageBase64)
                body.put("imageMime", "image/jpeg")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                val err = try { conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "" } catch (_: Exception) { "" }
                Log.d("EW_AI", "Worker FAILED code=$code err=${err.take(500)}")
                throw Exception("Worker $code $err")
            }
            val json = JSONObject(text)
            if (!json.optBoolean("success", false)) throw Exception(json.optString("error", "Worker failed"))
            val answer = json.optString("answer", "")
            if (answer.isBlank()) throw Exception("Worker empty answer")
            return answer to json.optString("provider", "")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun askStreaming(
        question: String,
        currentRef: String,
        history: List<MessageEntity>,
        image: Bitmap?,
        bibleContext: String,
        translation: String = "NKJV"
    ): Flow<String> = flow {
        val hasPassage = bibleContext.contains("PASSAGE:")
        val hasBibleMode = bibleContext.contains("BIBLE MODE") || bibleContext.contains("BIBLE CONTEXT")
        val decision = decide(question, if (hasPassage) currentRef else "", history)
        val isRealBible = hasPassage || hasBibleMode || decision.type == ContextType.BIBLE || decision.type == ContextType.BREAKDOWN
        val effectiveRef = if (hasPassage || hasBibleMode) currentRef else ""
        val context = if (isRealBible && decision.type == ContextType.BREAKDOWN) ContextType.BREAKDOWN
            else if (isRealBible) ContextType.BIBLE else decision.type

        val message = buildPrompt(question, effectiveRef, bibleContext, translation, context, decision.action)
        try {
            val (answer, provider) = withTimeoutOrNull(STREAM_TIMEOUT_MS) {
                callWorker(message, history, bitmapToBase64(image))
            } ?: throw Exception("Timeout")
            lastProvider = provider
            val cleaned = cleanMarkdown(answer)
            var i = 0
            while (i < cleaned.length) {
                val end = minOf(i + 120, cleaned.length)
                emit(cleaned.substring(i, end))
                i = end
                delay(12)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.d("EW_AI", "askStreaming failed: ${e.message}")
            CrashReporter.groqLog("Worker failed: ${e.message}")
            emit(if ((e.message ?: "").contains("429")) "Free daily limit reached for today. Please try again tomorrow."
                else "I am busy right now. Please try again in a minute.")
        }
    }.flowOn(Dispatchers.IO)

    suspend fun askQuestion(prompt: String, image: Bitmap? = null): Result<String> {
        return try {
            val decision = decide(prompt)
            val message = buildPrompt(prompt, "", "", "NKJV", decision.type, decision.action)
            val (answer, provider) = withTimeoutOrNull(STREAM_TIMEOUT_MS) {
                callWorker(message, emptyList(), bitmapToBase64(image))
            } ?: throw Exception("Timeout")
            lastProvider = provider
            Result.success(cleanMarkdown(answer))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure(e) }
    }

    private fun buildPrompt(
        question: String,
        currentRef: String,
        bibleContext: String,
        translation: String,
        context: ContextType,
        action: ActionType
    ): String {
        val today = SimpleDateFormat("dd MMMM yyyy", Locale.ENGLISH).format(Date())
        val userForcedWeb = bibleContext.contains("USER EXPLICITLY REQUESTED WEB SEARCH")
        val sb = StringBuilder()
        sb.append("Today is $today. Use $translation when quoting Scripture.\n")
        if (currentRef.isNotBlank()) sb.append("Current reading: $currentRef.\n")

        when (context) {
            ContextType.BIBLE -> sb.append("Bible question. Answer from Scripture, quote $translation, end with practical application if natural.\n")
            ContextType.BREAKDOWN -> sb.append("Bible breakdown. Walk through THIS passage naturally - story / theme / key moments. No fixed Verse->Meaning->Application template, no Day 1 start.\n")
            ContextType.NEWS -> sb.append("Factual / news question. If no web results, answer from general knowledge and say it may have changed. Never invent URL / date.\n")
            ContextType.MIXED -> sb.append("Multiple parts. Answer EACH part under its own heading: **Part 1**, **Part 2**. Bible part from Scripture, news part from facts.\n")
            ContextType.GENERAL -> sb.append("General question. Answer directly. Do not force Bible verses.\n")
        }
        if (userForcedWeb) sb.append("User explicitly asked for WEB search. Use web + Scripture.\n")

        when (action) {
            ActionType.RECOMMEND -> sb.append("ACTION RECOMMEND: 3-5 practical ideas, each bold title + short paragraph, then 1 best pick + first step.\n")
            ActionType.COMPARE -> sb.append("ACTION COMPARE: similarities + differences, each bold title + short paragraph, end with conclusion.\n")
            ActionType.SUMMARIZE -> sb.append("ACTION SUMMARIZE: very short, main points only.\n")
            ActionType.TRANSLATE -> sb.append("ACTION TRANSLATE: only translate, no explanation unless asked.\n")
            ActionType.LIST -> sb.append("ACTION LIST: clean list, bold title + one short line each.\n")
            ActionType.EXPLAIN, ActionType.TEACH -> sb.append("ACTION TEACH: step by step, simple language, example if helpful.\n")
            ActionType.NONE -> {}
        }

        if (bibleContext.isNotBlank()) {
            if (bibleContext.contains("PASSAGE:") || bibleContext.contains("BIBLE MODE")) {
                sb.append("BIBLE CONTEXT:\n${bibleContext.take(9000)}\n")
                sb.append("RELEVANCE: If question is about passage / verse / meaning, it refers to BIBLE CONTEXT above. If unrelated (news, weather, code), IGNORE it.\n")
            } else {
                sb.append("MEMORY:\n${bibleContext.take(3000)}\nUse MEMORY only for follow-ups like 'his health'.\n")
            }
        }
        sb.append("\nUser question: $question")
        return sb.toString()
    }

    private fun cleanMarkdown(text: String): String {
        return text
            .replace(">", "").replace("|", "").replace("---", "")
            .replace("**Bold Title:**", "").replace("**Bold Title**", "")
            .replace("Bold Title:", "").replace("Bold Title", "")
            .replace("__", "")
            .replace("### ", "").replace("## ", "").replace("# ", "")
            .replace("`", "")
            .trim()
    }

    private fun bitmapToBase64(image: Bitmap?): String? {
        if (image == null) return null
        return try {
            val scaled = if (image.width > 1024) {
                val ratio = 1024f / image.width
                Bitmap.createScaledBitmap(image, 1024, (image.height * ratio).toInt(), true)
            } else image
            val bytes = ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
                out.toByteArray()
            }
            android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        } catch (_: Exception) { null }
    }
}