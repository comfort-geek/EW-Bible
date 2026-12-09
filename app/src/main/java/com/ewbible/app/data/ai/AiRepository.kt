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

    // Worker base - NO trailing slash, endpoints are /ai/text and /ai/vision
    private val PROXY_BASE = "https://ewbible.comfortcha34.workers.dev"
    private val PROXY_HEADER = "X-App-Id"
    private val PROXY_VALUE = "ew-bible-v1"

    // LATEST - Dec 2026: Android 17, Pixel 11 Pro, Chrome 159.0.8154.58
    // Old was Android 14 / Pixel 8 Pro / Chrome 131 - Cloudflare flags old UAs
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 17; Pixel 11 Pro Build/CP4A.261205.008.B2) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.58 Mobile Safari/537.36"
    private val TIMEOUT_MS = 90000L

    private fun HttpURLConnection.applyWorkerHeaders() {
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty(PROXY_HEADER, PROXY_VALUE)
        setRequestProperty("User-Agent", USER_AGENT)
        setRequestProperty("Accept", "application/json, */*")
        setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        setRequestProperty("Sec-Fetch-Site", "same-origin")
        setRequestProperty("Sec-Fetch-Mode", "cors")
        setRequestProperty("Origin", PROXY_BASE)
        setRequestProperty("Referer", "$PROXY_BASE/")
    }

    // Provider only: Groq / Gemini / OpenRouter - matches Worker result.provider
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

    suspend fun refreshModels(context: Context) {
        availableModels = listOf("Auto")
        selectedModel = "Auto"
        selectedProvider = ""
    }

    fun setSelectedModel(model: String) {
        selectedModel = "Auto"
        selectedProvider = ""
    }

    fun setSelectedModel(model: String, provider: String) {
        selectedModel = "Auto"
        selectedProvider = ""
    }

    fun persistModelsMemory(context: Context) { }

    // Worker /ai/text - text only, Worker does GPT -> Gemini -> OpenRouter fallback internally
    // Worker /ai/vision - image, Worker does Gemini (gemini-4-hydrogen) -> Qwen (qwen/qwen3.8-27b) fallback internally
    // App does 1 call only, never its own fallback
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
        val isVision = !imageBase64.isNullOrBlank()
        val endpoint = if (isVision) "$PROXY_BASE/ai/vision" else "$PROXY_BASE/ai/text"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                applyWorkerHeaders()
                connectTimeout = 10000
                readTimeout = 90000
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
            // Build messages for /ai/text - Worker normalizeMessages handles this shape
            val messagesJson = JSONArray()
            history.takeLast(8).forEach {
                messagesJson.put(JSONObject()
                    .put("role", if (it.isUser) "user" else "assistant")
                    .put("content", it.text.take(2000)))
            }
            var fullPrompt = message
            if (biblePassage.isNotBlank()) {
                fullPrompt = "Bible passage (NKJV, for context):\n$biblePassage\n\nCurrent ref: $currentRef\nTranslation: ${translation.ifBlank { "NKJV" }.uppercase()}\n\nQuestion: $message"
            }
            messagesJson.put(JSONObject().put("role", "user").put("content", fullPrompt))

            val body = JSONObject()
                .put("appId", PROXY_VALUE)
                .put("message", message)
                .put("prompt", fullPrompt)
                .put("messages", messagesJson)
                .put("translation", translation.ifBlank { "NKJV" }.uppercase())
                .put("allowWeb", true)
                .put("history", historyJson)
            if (biblePassage.isNotBlank()) {
                body.put("bible", JSONObject()
                    .put("nkjvText", biblePassage.trim())
                    .put("references", JSONArray().put(currentRef)))
            }
            googleUserJson()?.let { body.put("user", it) }

            // Vision only: Worker expects imageBase64
            if (isVision) {
                body.put("imageBase64", imageBase64)
                body.put("imageMime", "image/jpeg")
                body.put("mimeType", "image/jpeg")
                // Legacy keys - Worker may read any of these
                body.put("image", imageBase64)
            }
            // REMOVED: model / provider - always Auto, Worker uses priority

            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val text = if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                val err = try { conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "" } catch (_: Exception) { "" }
                Log.d("EW_AI", "Worker FAILED endpoint=$endpoint code=$code err=${err.take(500)}")
                throw Exception("Worker $code $err")
            }
            if (text.isBlank()) throw Exception("Worker empty")
            val json = JSONObject(text)
            // Worker returns { ok: true, result: { text, provider, model, fallback? } }
            // Also accept legacy { success: true, answer: ... } just in case
            if (!json.optBoolean("ok", json.optBoolean("success", false))) {
                throw Exception(json.optString("error", json.optString("message", "Worker failed")))
            }
            val result = if (json.has("result")) json.optJSONObject("result") else json
            val answer = result?.optString("text", "")?.takeIf { it.isNotBlank() }
                ?: result?.optString("answer", "")?.takeIf { it.isNotBlank() }
                ?: json.optString("answer", "")
            if (answer.isBlank()) throw Exception("Worker empty answer")

            // Provider from Worker - if vision fallback happened, Worker returns provider=groq, fallback=qwen
            val returnedProvider = result?.optString("provider", "")?.takeIf { it.isNotBlank() }
                ?: json.optString("provider", "")
            val returnedModel = result?.optString("model", "") ?: json.optString("model", "")
            val fallback = result?.optString("fallback", "") ?: ""
            if (fallback.isNotBlank()) Log.d("EW_AI", "Worker fallback used: $fallback provider=$returnedProvider model=$returnedModel")
            val rawProvider = returnedProvider.ifBlank { returnedModel }
            lastProvider = if (rawProvider.isNotBlank()) prettyProvider(rawProvider) else ""
            return answer to lastProvider
        } finally { runCatching { conn?.disconnect() } }
    }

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