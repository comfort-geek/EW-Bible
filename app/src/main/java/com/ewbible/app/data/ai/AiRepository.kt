package com.ewbible.app.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.ewbible.app.data.entity.MessageEntity
import com.google.firebase.auth.FirebaseAuth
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

    // Kept for compatibility with ChatViewModel - picker removed, always Auto
    var availableModels: List<String> = listOf("Auto")
        private set

    var selectedModel: String = "Auto"
        private set

    var selectedProvider: String = ""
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

    // Provider only: Groq / Gemini / OpenRouter
    // Groq = openai/gpt-oss-120b, qwen/qwen3.8-27b, openai/gpt-oss-20b
    // Gemini = gemini-4-hydrogen, gemini-3.5-flash-lite
    // OpenRouter = nvidia/nemotron-3-ultra-550b-a55b:free, openrouter/free
    private fun prettyProvider(raw: String): String {
        val lower = raw.lowercase()
        return when {
            "gemini" in lower -> "Gemini"
            "groq" in lower -> "Groq"
            "openai/gpt-oss" in lower -> "Groq"
            "qwen" in lower -> "Groq"
            "gpt-oss" in lower -> "Groq"
            "openrouter" in lower -> "OpenRouter"
            "nvidia" in lower -> "OpenRouter"
            else -> raw
        }
    }

    private fun googleUserJson(): JSONObject? {
        return try {
            val user = FirebaseAuth.getInstance().currentUser ?: return null
            val uid = user.uid.ifBlank { return null }
            val name = user.displayName?.trim() ?: ""
            JSONObject().put("uid", uid).put("name", name)
        } catch (_: Exception) { null }
    }

    // No-op now - no picker to fill, always Auto
    suspend fun refreshModels(context: Context) {
        availableModels = listOf("Auto")
        selectedModel = "Auto"
        selectedProvider = ""
    }

    // No-op now - picker removed, always Auto
    fun setSelectedModel(model: String) {
        selectedModel = "Auto"
        selectedProvider = ""
    }

    // No-op now - picker removed, always Auto
    fun setSelectedModel(model: String, provider: String) {
        selectedModel = "Auto"
        selectedProvider = ""
    }

    fun persistModelsMemory(context: Context) { }

    // ONLY job: build Worker JSON from facts, POST, parse answer.
    // No prompt building, no "User is reading...", no format rules.
    // Always Auto - no model / provider sent, Worker uses priority.
    private suspend fun callWorker(
        message: String,
        history: List<MessageEntity>,
        imageBase64: String?,
        translation: String,
        biblePassage: String,
        currentRef: String,
        model: String = "",
        provider: String = ""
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
            history.takeLast(8).forEach {
                historyJson.put(JSONObject()
                    .put("role", if (it.isUser) "user" else "assistant")
                    .put("content", it.text.take(2000)))
            }
            val body = JSONObject()
                .put("appId", PROXY_VALUE)
                .put("message", message)
                .put("prompt", message)
                .put("translation", translation.ifBlank { "NKJV" }.uppercase())
                .put("allowWeb", true)
                .put("history", historyJson)
            // Worker expects body.bible = {nkjvText, references} - pure facts only
            if (biblePassage.isNotBlank()) {
                body.put("bible", JSONObject()
                    .put("nkjvText", biblePassage.trim())
                    .put("references", JSONArray().put(currentRef)))
            }
            googleUserJson()?.let { body.put("user", it) }

            // REMOVED: model / provider - always Auto, Worker uses priority
            // Groq -> Gemini -> OpenRouter for text, Gemini -> Groq -> OpenRouter for images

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

            // Provider indication only - Groq / Gemini / OpenRouter
            val returnedProvider = json.optString("provider", "")
            val returnedModel = json.optString("model", "")
            val rawProvider = returnedProvider.ifBlank { returnedModel }
            lastProvider = if (rawProvider.isNotBlank()) prettyProvider(rawProvider) else ""
            return answer to lastProvider
        } finally { runCatching { conn?.disconnect() } }
    }

    // ViewModel passes: question (raw), biblePassage (pure verses), translation, wantsSources NOT needed here -
    // Worker detects wantsSources from message itself. No prompt building here.
    fun askStreaming(
        question: String,
        currentRef: String,
        history: List<MessageEntity>,
        image: Bitmap?,
        biblePassage: String,
        translation: String = "NKJV",
        model: String = "",
        provider: String = ""
    ): Flow<String> = flow {
        try {
            val imageBase64 = bitmapToBase64(image)
            // Always Auto - ignore passed model/provider
            selectedModel = "Auto"
            selectedProvider = ""
            val (answer, returnedProvider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(question, history, imageBase64, translation, biblePassage, currentRef)
            } ?: throw Exception("Timeout")
            lastProvider = returnedProvider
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
            throw e
        }
    }.flowOn(Dispatchers.IO)

    suspend fun askQuestion(prompt: String, image: Bitmap? = null, model: String = "", provider: String = ""): Result<String> {
        return try {
            val imageBase64 = bitmapToBase64(image)
            val (answer, returnedProvider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(prompt, emptyList(), imageBase64, "NKJV", "", "")
            } ?: throw Exception("Timeout")
            lastProvider = returnedProvider
            Result.success(answer.trim())
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure(e) }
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