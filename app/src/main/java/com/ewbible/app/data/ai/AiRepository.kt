package com.ewbible.app.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.ewbible.app.data.entity.MessageEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class AiRepository {

    var lastProvider: String = ""
        private set

    private val PROXY_BASE = "https://ewbible.comfortcha34.workers.dev/"
    private val PROXY_HEADER = "X-App-Id"
    private val PROXY_VALUE = "ew-bible-v1"
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro Build/UP1A.231005.007) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36"

    private val TIMEOUT_MS = 90000L

    private fun HttpURLConnection.applyWorkerHeaders() {
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty(PROXY_HEADER, PROXY_VALUE)
        setRequestProperty("User-Agent", USER_AGENT)
        setRequestProperty("Accept", "application/json, */*")
        setRequestProperty("Accept-Language", "en-US,en;q=0.9")
    }

    suspend fun refreshModels(context: Context) { }
    fun persistModelsMemory(context: Context) { }

    private suspend fun callWorker(
        message: String,
        history: List<MessageEntity>,
        imageBase64: String?
    ): Pair<String, String> {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(PROXY_BASE).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                applyWorkerHeaders()
                connectTimeout = 5000
                readTimeout = 60000
                doOutput = true
                instanceFollowRedirects = true
                useCaches = false
            }
            val historyJson = JSONArray()
            history.takeLast(6).forEach {
                historyJson.put(
                    JSONObject()
                        .put("role", if (it.isUser) "user" else "assistant")
                        .put("content", it.text.take(1500))
                )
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
            if (text.isBlank()) throw Exception("Worker empty")
            val json = JSONObject(text)
            if (!json.optBoolean("success", false)) throw Exception(json.optString("error", "Worker failed"))
            val answer = json.optString("answer", "")
            if (answer.isBlank()) throw Exception("Worker empty answer")
            return answer to json.optString("provider", "")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    // FIX: No date, no forced Bible. Bible is background only.
    private fun buildMessage(
        question: String,
        currentRef: String,
        bibleContext: String,
        translation: String
    ): String {
        val sb = StringBuilder()
        sb.append("You are a friendly assistant in a Bible app, but you can talk about ANY topic - school, football, cooking, life, homework, anything. Do not force every answer back to the Bible.\n")
        sb.append("RULES:\n")
        sb.append("- NEVER mention today's date, day, month, or year unless user directly asks for date.\n")
        sb.append("- If user just says hi/hello/hey, reply SHORT: 'Hi! How can I help?' Do NOT add date, Bible verse, or summary.\n")
        sb.append("- Be conversational, short for greetings, normal length for real questions.\n")
        sb.append("- Bible context below is BACKGROUND ONLY. Use it ONLY if user asks about the Bible / that passage. If user asks about something else, ignore it completely and answer that topic.\n")
        if (currentRef.isNotBlank()) {
            sb.append("\nBackground (do not mention unless relevant): User is currently reading $currentRef. Use $translation when quoting Scripture.\n")
        }
        if (bibleContext.isNotBlank()) {
            sb.append("\nOn-screen passage (background only, ignore if question is not about it):\n${bibleContext.take(9000)}\n")
        }
        sb.append("\nUser: $question")
        return sb.toString()
    }

    private fun isSimpleGreeting(q: String): Boolean {
        val t = q.trim().lowercase().trimEnd('.', '!', '?')
        return t in setOf("hi", "hello", "hey", "hii", "hiii", "hi there", "hello there", "hey there", "good morning", "good afternoon", "good evening", "yo", "sup", "whats up", "what's up")
    }

    fun askStreaming(
        question: String,
        currentRef: String,
        history: List<MessageEntity>,
        image: Bitmap?,
        bibleContext: String,
        translation: String = "NKJV"
    ): Flow<String> = flow {
        try {
            // FIX: Greeting never goes to worker - so worker can never add date / Genesis
            if (image == null && isSimpleGreeting(question)) {
                val reply = "Hi! 👋 How can I help?"
                emit(reply)
                return@flow
            }
            val message = buildMessage(question, currentRef, bibleContext, translation)
            val imageBase64 = bitmapToBase64(image)
            val (answer, provider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(message, history, imageBase64)
            } ?: throw Exception("Timeout")
            lastProvider = provider
            val cleaned = answer.trim()
            var i = 0
            while (i < cleaned.length) {
                val end = minOf(i + 120, cleaned.length)
                emit(cleaned.substring(i, end))
                i = end
                kotlinx.coroutines.delay(12)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.d("EW_AI", "askStreaming failed: ${e.message}")
            if ((e.message ?: "").contains("429")) {
                emit("Free daily limit reached for today. Please try again tomorrow.")
            } else {
                emit("I am busy right now. Please try again in a minute.")
            }
        }
    }.flowOn(Dispatchers.IO)

    suspend fun askQuestion(prompt: String, image: Bitmap? = null): Result<String> {
        return try {
            if (image == null && isSimpleGreeting(prompt)) {
                return Result.success("Hi! 👋 How can I help?")
            }
            val message = buildMessage(prompt, "", "", "NKJV")
            val imageBase64 = bitmapToBase64(image)
            val (answer, provider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(message, emptyList(), imageBase64)
            } ?: throw Exception("Timeout")
            lastProvider = provider
            Result.success(answer.trim())
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Result.failure(e)
        }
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