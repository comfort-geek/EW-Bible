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

    var availableModels: List<String> = listOf("Auto")
        private set

    var selectedModel: String = "Auto"
        private set

    var selectedProvider: String = ""
        private set

    private val PROXY_BASE = "https://ewbible.comfortcha34.workers.dev"
    private val PROXY_HEADER = "X-App-Id"
    private val PROXY_VALUE = "ew-bible-v1"
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 17; Pixel 11 Pro Build/CP4A.261205.008.B2) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.58 Mobile Safari/537.36"
    private val TIMEOUT_MS = 90000L
    private val CONNECT_TIMEOUT_MS = 10000

    companion object {
        const val MODELS_VERSION = 32
        val GEMINI_MODELS = listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite")
        val GROQ_MODELS = listOf("openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b")
        val OPENROUTER_MODELS = listOf("nvidia/nemotron-3-ultra-550b-a55b:free", "openrouter/free")
        const val DEFAULT_GEMINI = "gemini-4-hydrogen"
        const val DEFAULT_GROQ = "openai/gpt-oss-120b"
        const val DEFAULT_OPENROUTER = "nvidia/nemotron-3-ultra-550b-a55b:free"
        val TEXT_PRIORITY = listOf("groq", "gemini", "openrouter")
        val IMAGE_PRIORITY = listOf("gemini")
        val WEB_SEARCH_PRIORITY = listOf("tavily", "tinyfish", "langsearch", "wikipedia", "googleRSS")
        private const val MAX_HISTORY = 30
        private const val MAX_HISTORY_CHARS = 2000
        private const val MAX_PROMPT_CHARS = 12000
        private const val MAX_IMAGE_WIDTH = 1024
        private const val IMAGE_QUALITY = 70
        private const val STREAM_CHUNK_SIZE = 240
        private const val PREFS_NAME = "ew_ai_models"
        private const val KEY_MODEL = "selected_model"
        private const val KEY_PROVIDER = "selected_provider"
    }

    private fun HttpURLConnection.applyWorkerHeaders() {
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty(PROXY_HEADER, PROXY_VALUE)
        setRequestProperty("User-Agent", USER_AGENT)
        setRequestProperty("Accept", "application/json, */*")
        setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        setRequestProperty("Connection", "keep-alive")
    }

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

    private fun providerForModel(model: String): String {
        val lower = model.lowercase()
        return when {
            model in GEMINI_MODELS || "gemini" in lower -> "gemini"
            model in GROQ_MODELS || "gpt-oss" in lower || "qwen" in lower -> "groq"
            model in OPENROUTER_MODELS || "nemotron" in lower || "openrouter" in lower -> "openrouter"
            else -> "groq"
        }
    }

    private fun resolveModelAndProvider(model: String, provider: String, hasImage: Boolean): Pair<String, String> {
        val cleanModel = model.trim()
        if (cleanModel.isNotBlank() && !cleanModel.equals("Auto", ignoreCase = true)) {
            val p = if (provider.isNotBlank()) provider.lowercase() else providerForModel(cleanModel)
            return cleanModel to p
        }
        val p = if (provider.isNotBlank()) provider.lowercase() else if (hasImage) IMAGE_PRIORITY.firstOrNull() ?: "gemini" else TEXT_PRIORITY.firstOrNull() ?: "groq"
        val m = when (p) {
            "gemini" -> DEFAULT_GEMINI
            "openrouter" -> DEFAULT_OPENROUTER
            else -> DEFAULT_GROQ
        }
        return m to p
    }

    private fun googleUserJson(): JSONObject? {
        return try {
            val user = FirebaseAuth.getInstance().currentUser ?: return null
            val uid = user.uid.ifBlank { return null }
            val name = user.displayName?.trim() ?: ""
            JSONObject().put("uid", uid).put("name", name)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun refreshModels(context: Context) {
        val prefs = runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull()
        val savedModel = prefs?.getString(KEY_MODEL, null).orEmpty()
        val savedProvider = prefs?.getString(KEY_PROVIDER, null).orEmpty()
        availableModels = listOf("Auto") + GROQ_MODELS + GEMINI_MODELS + OPENROUTER_MODELS
        if (savedModel.isNotBlank() && !savedModel.equals("Auto", ignoreCase = true)) {
            selectedModel = savedModel
            selectedProvider = if (savedProvider.isNotBlank()) savedProvider.lowercase() else providerForModel(savedModel)
        } else {
            selectedModel = "Auto"
            selectedProvider = ""
        }
    }

    fun setSelectedModel(model: String) {
        if (model.isBlank()) return
        if (model.equals("Auto", ignoreCase = true)) {
            selectedModel = "Auto"
            selectedProvider = ""
            return
        }
        selectedModel = model
        selectedProvider = providerForModel(model)
    }

    fun setSelectedModel(model: String, provider: String) {
        if (model.isBlank()) return
        if (model.equals("Auto", ignoreCase = true)) {
            selectedModel = "Auto"
            selectedProvider = ""
            return
        }
        selectedModel = model
        selectedProvider = if (provider.isNotBlank()) provider.lowercase() else providerForModel(model)
    }

    fun persistModelsMemory(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_MODEL, selectedModel)
                .putString(KEY_PROVIDER, selectedProvider)
                .apply()
        }
    }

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
        val resolved = resolveModelAndProvider(model, provider, isVision)
        val resolvedModel = resolved.first
        val resolvedProvider = resolved.second
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                applyWorkerHeaders()
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = TIMEOUT_MS.toInt()
                doOutput = true
                instanceFollowRedirects = true
                useCaches = false
            }
            val trans = translation.ifBlank { "NKJV" }.uppercase()
            val trimmedMessage = message.take(MAX_PROMPT_CHARS)
            val hasBible = biblePassage.isNotBlank()
            val fullPrompt = if (hasBible) {
                "Bible passage ($trans, for context):\n${biblePassage.take(MAX_PROMPT_CHARS)}\n\nCurrent ref: $currentRef\nTranslation: $trans\n\nQuestion: $trimmedMessage"
            } else {
                trimmedMessage
            }
            val messagesJson = JSONArray()
            val tail = if (history.size > MAX_HISTORY) history.subList(history.size - MAX_HISTORY, history.size) else history
            for (item in tail) {
                if (item.text.isBlank()) continue
                messagesJson.put(
                    JSONObject()
                        .put("role", if (item.isUser) "user" else "assistant")
                        .put("content", item.text.take(MAX_HISTORY_CHARS))
                )
            }
            messagesJson.put(JSONObject().put("role", "user").put("content", fullPrompt))
            val body = JSONObject()
                .put("appId", PROXY_VALUE)
                .put("message", trimmedMessage)
                .put("prompt", fullPrompt)
                .put("messages", messagesJson)
                .put("translation", trans)
                .put("allowWeb", true)
                .put("model", resolvedModel)
                .put("provider", resolvedProvider)
                .put("modelsVersion", MODELS_VERSION)
                .put("mode", if (hasBible) "bible" else "general")
                .put("context", if (hasBible) biblePassage.trim().take(MAX_PROMPT_CHARS) else "")
            if (hasBible) {
                body.put(
                    "bible", JSONObject()
                        .put("text", biblePassage.trim().take(MAX_PROMPT_CHARS))
                        .put("translation", trans)
                        .put("references", JSONArray().put(currentRef))
                )
            }
            googleUserJson()?.let { body.put("user", it) }
            if (isVision) {
                body.put("imageBase64", imageBase64)
                body.put("imageMime", "image/jpeg")
                body.put("mimeType", "image/jpeg")
                body.put("image", imageBase64)
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                val err = try {
                    conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                } catch (_: Exception) {
                    ""
                }
                Log.d("EW_AI", "Worker FAILED endpoint=$endpoint code=$code err=${err.take(500)}")
                throw Exception("Worker $code $err")
            }
            if (text.isBlank()) throw Exception("Worker empty")
            val json = JSONObject(text)
            if (!json.optBoolean("ok", json.optBoolean("success", false))) {
                throw Exception(json.optString("error", json.optString("message", "Worker failed")))
            }
            val result = if (json.has("result")) json.optJSONObject("result") else json
            val answer = result?.optString("text", "")?.takeIf { it.isNotBlank() }
                ?: result?.optString("answer", "")?.takeIf { it.isNotBlank() }
                ?: json.optString("answer", "")
            if (answer.isBlank()) throw Exception("Worker empty answer")
            val returnedProvider = result?.optString("provider", "")?.takeIf { it.isNotBlank() }
                ?: json.optString("provider", "")
            val returnedModel = result?.optString("model", "") ?: json.optString("model", "")
            val fallback = result?.optString("fallback", "") ?: ""
            if (fallback.isNotBlank()) Log.d("EW_AI", "Worker fallback used: $fallback provider=$returnedProvider model=$returnedModel")
            val rawProvider = returnedProvider.ifBlank { returnedModel.ifBlank { resolvedProvider } }
            val displayProvider = if (rawProvider.isNotBlank()) prettyProvider(rawProvider) else prettyProvider(resolvedProvider)
            lastProvider = displayProvider
            selectedModel = if (returnedModel.isNotBlank()) returnedModel else resolvedModel
            selectedProvider = providerForModel(selectedModel).takeIf { it.isNotBlank() } ?: resolvedProvider
            if (returnedProvider.isNotBlank()) {
                val normalized = returnedProvider.lowercase()
                if (normalized in listOf("groq", "gemini", "openrouter")) selectedProvider = normalized
            }
            return answer to displayProvider
        } finally {
            runCatching { conn?.disconnect() }
        }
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
        val imageBase64 = bitmapToBase64(image)
        val resolved = resolveModelAndProvider(model, provider, imageBase64 != null)
        selectedModel = resolved.first
        selectedProvider = resolved.second
        val (answer, returnedProvider) = withTimeoutOrNull(TIMEOUT_MS) {
            callWorker(question, history, imageBase64, translation, biblePassage, currentRef, resolved.first, resolved.second)
        } ?: throw Exception("Timeout")
        lastProvider = returnedProvider
        val cleaned = answer.trim()
        if (cleaned.isEmpty()) return@flow
        var i = 0
        while (i < cleaned.length) {
            val end = minOf(i + STREAM_CHUNK_SIZE, cleaned.length)
            emit(cleaned.substring(i, end))
            i = end
        }
    }.flowOn(Dispatchers.IO)

    suspend fun askQuestion(prompt: String, image: Bitmap? = null, model: String = "", provider: String = ""): Result<String> {
        return try {
            val imageBase64 = bitmapToBase64(image)
            val resolved = resolveModelAndProvider(model, provider, imageBase64 != null)
            selectedModel = resolved.first
            selectedProvider = resolved.second
            val (answer, returnedProvider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(prompt, emptyList(), imageBase64, "NKJV", "", "", resolved.first, resolved.second)
            } ?: throw Exception("Timeout")
            lastProvider = returnedProvider
            Result.success(answer.trim())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun bitmapToBase64(image: Bitmap?): String? {
        if (image == null) return null
        if (image.isRecycled) return null
        var scaled: Bitmap? = null
        return try {
            scaled = if (image.width > MAX_IMAGE_WIDTH) {
                val ratio = MAX_IMAGE_WIDTH.toFloat() / image.width.toFloat()
                val h = (image.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(image, MAX_IMAGE_WIDTH, h, true)
            } else {
                image
            }
            if (scaled == null || scaled.isRecycled) return null
            val bytes = ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, IMAGE_QUALITY, out)
                out.toByteArray()
            }
            if (bytes.isEmpty()) null else android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        } finally {
            if (scaled != null && scaled !== image) {
                runCatching { scaled.recycle() }
            }
        }
    }
}

