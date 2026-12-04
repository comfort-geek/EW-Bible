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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AiRepository {

    var lastProvider: String = ""
        private set

    // v14.1 worker - single POST, worker does RAG + style + provider fallback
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

    // Kept so old callers don't break. Worker owns models now.
    suspend fun refreshModels(context: Context) { }
    fun persistModelsMemory(context: Context) { }

    // --- ONE call to worker ---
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

    // Build ONLY context, NOT style. No templates, no forced endings, no categories.
    private fun buildMessage(
        question: String,
        currentRef: String,
        bibleContext: String,
        translation: String
    ): String {
        val today = SimpleDateFormat("dd MMMM yyyy", Locale.ENGLISH).format(Date())
        val sb = StringBuilder()
        sb.append("Today is $today.\n")
        if (currentRef.isNotBlank()) {
            sb.append("Current reading: $currentRef. Use $translation when quoting Scripture.\n")
        }
        if (bibleContext.isNotBlank()) {
            // Pass it raw. Worker decides if it's relevant or to ignore it.
            sb.append("\nOn-screen context:\n${bibleContext.take(9000)}\n")
        }
        sb.append("\nUser: $question")
        return sb.toString()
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
            val message = buildMessage(question, currentRef, bibleContext, translation)
            val imageBase64 = bitmapToBase64(image)
            val (answer, provider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(message, history, imageBase64)
            } ?: throw Exception("Timeout")
            lastProvider = provider
            val cleaned = answer.trim()
            // Fake-stream so UI still types out like before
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