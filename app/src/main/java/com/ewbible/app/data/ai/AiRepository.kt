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
    var lastImageBase64: String? = null
        private set
    var lastFileBase64: String? = null
        private set
    var lastFileName: String = ""
        private set
    var lastFileMime: String = ""
        private set

    var availableModels: List<String> = listOf("Auto")
        private set

    var selectedModel: String = "Auto"
        private set

    var selectedProvider: String = ""
        private set

    var liveModelsVersion: Int = MODELS_VERSION
        private set
    var liveGeminiModels: List<String> = GEMINI_MODELS
        private set
    var liveGroqModels: List<String> = GROQ_MODELS
        private set
    var liveOpenRouterModels: List<String> = OPENROUTER_MODELS
        private set
    var liveDefaultGemini: String = DEFAULT_GEMINI
        private set
    var liveDefaultGroq: String = DEFAULT_GROQ
        private set
    var liveDefaultOpenRouter: String = DEFAULT_OPENROUTER
        private set
    var liveTextPriority: List<String> = TEXT_PRIORITY
        private set
    var liveImagePriority: List<String> = IMAGE_PRIORITY
        private set
    var liveWebSearchPriority: List<String> = WEB_SEARCH_PRIORITY
        private set

    fun liveModelsFor(provider: String): List<String> = when (provider.lowercase()) {
        "gemini" -> liveGeminiModels
        "groq" -> liveGroqModels
        "openrouter" -> liveOpenRouterModels
        else -> liveGroqModels
    }
    fun liveDefaultFor(provider: String): String = when (provider.lowercase()) {
        "gemini" -> liveDefaultGemini
        "openrouter" -> liveDefaultOpenRouter
        else -> liveDefaultGroq
    }
    private fun jsonStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) { val s = arr.optString(i, "").trim(); if (s.isNotEmpty()) out.add(s) }
        return out
    }
    private fun applyRemoteConfig(config: JSONObject): Boolean {
        val gemini = jsonStringList(config.optJSONArray("gemini"))
        val groq = jsonStringList(config.optJSONArray("groq"))
        val openrouter = jsonStringList(config.optJSONArray("openrouter"))
        if (gemini.isEmpty() || groq.isEmpty() || openrouter.isEmpty()) return false
        val defaults = config.optJSONObject("defaults") ?: return false
        val dGemini = defaults.optString("gemini", "").trim()
        val dGroq = defaults.optString("groq", "").trim()
        val dOpenRouter = defaults.optString("openrouter", "").trim()
        if (dGemini.isEmpty() || dGroq.isEmpty() || dOpenRouter.isEmpty()) return false
        liveGeminiModels = gemini; liveGroqModels = groq; liveOpenRouterModels = openrouter
        liveDefaultGemini = dGemini; liveDefaultGroq = dGroq; liveDefaultOpenRouter = dOpenRouter
        val tp = jsonStringList(config.optJSONArray("textPriority")); if (tp.isNotEmpty()) liveTextPriority = tp
        val ip = jsonStringList(config.optJSONArray("imagePriority")); if (ip.isNotEmpty()) liveImagePriority = ip
        val wp = jsonStringList(config.optJSONArray("webSearchPriority")); if (wp.isNotEmpty()) liveWebSearchPriority = wp
        val mv = config.optInt("modelsVersion", config.optInt("version", MODELS_VERSION))
        if (mv > 0) liveModelsVersion = mv
        availableModels = listOf("Auto") + liveGroqModels + liveGeminiModels + liveOpenRouterModels
        return true
    }
    suspend fun fetchRemoteModels(): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$PROXY_BASE/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"; applyWorkerHeaders()
                connectTimeout = CONNECT_TIMEOUT_MS; readTimeout = 8000
                instanceFollowRedirects = true; useCaches = false
            }
            if (conn.responseCode !in 200..299) return false
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (text.isBlank()) return false
            val json = JSONObject(text)
            val config = if (json.has("config")) json.optJSONObject("config") else json
            if (config == null) return false
            applyRemoteConfig(config)
        } catch (_: Exception) { false } finally { runCatching { conn?.disconnect() } }
    }

    private val PROXY_BASE = "https://ewbible.comfortcha34.workers.dev"
    // v32.4 does not require an app-ID header. Do not embed APP_API_KEY in the APK.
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
        // Requests are public unless APP_API_KEY is configured on the Worker.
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
            model in liveGeminiModels || "gemini" in lower -> "gemini"
            model in liveGroqModels || "gpt-oss" in lower || "qwen" in lower -> "groq"
            model in liveOpenRouterModels || "nemotron" in lower || "openrouter" in lower -> "openrouter"
            else -> "groq"
        }
    }

    private fun resolveModelAndProvider(model: String, provider: String, hasImage: Boolean): Pair<String, String> {
        val cleanModel = model.trim()
        if (cleanModel.isNotBlank() && !cleanModel.equals("Auto", ignoreCase = true)) {
            val p = if (provider.isNotBlank()) provider.lowercase() else providerForModel(cleanModel)
            return cleanModel to p
        }
        val p = if (provider.isNotBlank()) provider.lowercase() else if (hasImage) liveImagePriority.firstOrNull() ?: "gemini" else liveTextPriority.firstOrNull() ?: "groq"
        val m = when (p) {
            "gemini" -> liveDefaultGemini
            "openrouter" -> liveDefaultOpenRouter
            else -> liveDefaultGroq
        }
        return m to p
    }

    private fun endpointFor(message: String, hasImage: Boolean, hasFile: Boolean = false): String {
        return when {
            message.startsWith("[GENERATE_IMAGE]") || message.startsWith("[EDIT_IMAGE]") -> "$PROXY_BASE/ai/image"
            hasFile || message.startsWith("[CONVERT_DOCUMENT]") -> "$PROXY_BASE/ai/file"
            hasImage -> "$PROXY_BASE/ai/vision"
            else -> "$PROXY_BASE/ai/text"
        }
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
        runCatching { withTimeoutOrNull(8000L) { fetchRemoteModels() } }
        availableModels = listOf("Auto") + liveGroqModels + liveGeminiModels + liveOpenRouterModels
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

    private fun buildWorkerBody(
        message: String,
        history: List<MessageEntity>,
        imageBase64: String?,
        translation: String,
        biblePassage: String,
        currentRef: String,
        model: String,
        provider: String,
        fileBase64: String? = null,
        fileName: String = "",
        fileMime: String = ""
    ): JSONObject {
        val isVision = !imageBase64.isNullOrBlank()
        val trans = translation.ifBlank { "NKJV" }.uppercase()
        val trimmedMessage = message.take(MAX_PROMPT_CHARS)
        val cleanMessage = trimmedMessage
            .removePrefix("[GENERATE_IMAGE]")
            .removePrefix("[EDIT_IMAGE]")
            .removePrefix("[CONVERT_DOCUMENT]")
            .trim()
        val hasBible = biblePassage.isNotBlank()
        val fullPrompt = if (hasBible) {
            "Bible passage ($trans, for context):\n${biblePassage.take(MAX_PROMPT_CHARS)}\n\nCurrent ref: $currentRef\nTranslation: $trans\n\nQuestion: $cleanMessage"
        } else {
            cleanMessage
        }
        val action = when {
            trimmedMessage.startsWith("[GENERATE_IMAGE]") -> "generate_image"
            trimmedMessage.startsWith("[EDIT_IMAGE]") -> "edit_image"
            trimmedMessage.startsWith("[CONVERT_DOCUMENT]") -> "convert_document"
            else -> if (isVision) "vision" else "text"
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
            .put("message", cleanMessage)
            .put("prompt", fullPrompt)
            .put("messages", messagesJson)
            .put("translation", trans)
            .put("allowWeb", true)
            .put("model", model)
            .put("provider", provider)
            .put("modelsVersion", liveModelsVersion)
            .put("action", action)
            .put("imageAction", action)
            .put("stream", true)
            .put("context", if (hasBible) biblePassage.trim().take(MAX_PROMPT_CHARS) else "")
        // Send an explicit Bible mode only when Scripture context is present.
        // Otherwise omit mode so v32.4 can auto-select general, web, or advanced.
        if (hasBible) body.put("mode", "bible")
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
            // v32.4 expects a data URL in body.image, not raw Base64.
            body.put("image", "data:image/jpeg;base64,$imageBase64")
            body.put("imageBase64", imageBase64)
            body.put("imageMime", "image/jpeg")
            body.put("mimeType", "image/jpeg")
        }
        if (action == "convert_document" && !fileBase64.isNullOrBlank()) {
            body.put("fileBase64", fileBase64)
            body.put("fileName", fileName.ifBlank { "attachment" })
            body.put("fileMime", fileMime.ifBlank { "application/octet-stream" })
            body.put("prompt", cleanMessage.ifBlank { "Summarize this document and explain its important points." })
            body.put("question", cleanMessage)
        }
        if (action == "edit_image" && isVision) {
            body.put("inputImageBase64", imageBase64)
            body.put("inputImage", "data:image/jpeg;base64,$imageBase64")
        }
        return body
    }

    private fun extractWorkerImage(result: JSONObject?, root: JSONObject? = null): Pair<String, String>? {
        val direct = result?.optString("imageBase64", "")?.takeIf { it.isNotBlank() }
            ?: result?.optString("image", "")?.takeIf { it.isNotBlank() && it.length > 100 }
            ?: result?.optString("base64", "")?.takeIf { it.isNotBlank() }
            ?: root?.optString("imageBase64", "")?.takeIf { it.isNotBlank() }
            ?: root?.optString("base64", "")?.takeIf { it.isNotBlank() }
        if (direct != null) {
            val mime = result?.optString("mimeType", "")?.takeIf { it.isNotBlank() } ?: "image/png"
            return direct to mime
        }

        // v32.4 returns generated images as result.images[].dataUrl.
        val firstImage = result?.optJSONArray("images")?.optJSONObject(0) ?: return null
        val dataUrl = firstImage.optString("dataUrl", "").takeIf { it.isNotBlank() } ?: return null
        val comma = dataUrl.indexOf(',')
        val base64 = if (dataUrl.startsWith("data:") && comma >= 0) dataUrl.substring(comma + 1) else dataUrl
        if (base64.isBlank()) return null
        val mime = firstImage.optString("mimeType", "").ifBlank {
            dataUrl.substringAfter("data:", "").substringBefore(";").ifBlank { "image/png" }
        }
        return base64 to mime
    }

    private fun applyWorkerResult(json: JSONObject, resolvedModel: String, resolvedProvider: String): String {
        if (!json.optBoolean("ok", json.optBoolean("success", false))) {
            throw Exception(json.optString("error", json.optString("message", "Worker failed")))
        }
        val result = if (json.has("result")) json.optJSONObject("result") else json
        val imagePayload = extractWorkerImage(result, json)
        val imgEarly = imagePayload?.first
        var answer = result?.optString("text", "")?.takeIf { it.isNotBlank() }
            ?: result?.optString("answer", "")?.takeIf { it.isNotBlank() }
            ?: json.optString("answer", "")
        if (answer.isBlank() && imgEarly != null) {
            answer = "Image generated"
        }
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
        lastImageBase64 = null; lastFileBase64 = null; lastFileName = ""; lastFileMime = ""
        if (imagePayload != null) {
            lastImageBase64 = imagePayload.first
            lastFileMime = imagePayload.second
        }
        val fb = result?.optString("fileBase64", "")?.takeIf { it.isNotBlank() }
            ?: result?.optString("documentBase64", "")?.takeIf { it.isNotBlank() }
            ?: result?.optString("convertedBase64", "")?.takeIf { it.isNotBlank() }
        if (fb != null) {
            lastFileBase64 = fb
            lastFileName = result?.optString("fileName", "")?.takeIf { it.isNotBlank() }
                ?: result?.optString("file_name", "")?.takeIf { it.isNotBlank() }
                ?: json.optString("fileName", "")?.takeIf { it.isNotBlank() }
                ?: "converted-document.txt"
            lastFileMime = result?.optString("fileMime", "")?.takeIf { it.isNotBlank() }
                ?: result?.optString("mimeType", "")?.takeIf { it.isNotBlank() }
                ?: "text/plain"
        }
        if (json.has("fileName") && lastFileName.isBlank()) {
            lastFileName = json.optString("fileName", "")
        }
        return answer
    }

    private suspend fun callWorker(
        message: String,
        history: List<MessageEntity>,
        imageBase64: String?,
        translation: String,
        biblePassage: String,
        currentRef: String,
        model: String = "",
        provider: String = "",
        fileBase64: String? = null,
        fileName: String = "",
        fileMime: String = ""
    ): Pair<String, String> {
        val isVision = !imageBase64.isNullOrBlank()
        val hasFile = !fileBase64.isNullOrBlank()
        val endpoint = endpointFor(message, isVision, hasFile)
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
            val body = buildWorkerBody(message, history, imageBase64, translation, biblePassage, currentRef, resolvedModel, resolvedProvider, fileBase64, fileName, fileMime)
            body.put("stream", false)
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
            val answer = applyWorkerResult(json, resolvedModel, resolvedProvider)
            return answer to lastProvider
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
        provider: String = "",
        fileBase64: String? = null,
        fileName: String = "",
        fileMime: String = ""
    ): Flow<String> = flow {
        val imageBase64 = bitmapToBase64(image)
        val hasFile = !fileBase64.isNullOrBlank()
        val resolved = resolveModelAndProvider(model, provider, imageBase64 != null)
        selectedModel = resolved.first
        selectedProvider = resolved.second
        val isVision = imageBase64 != null
        val endpoint = endpointFor(question, isVision, hasFile)
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                applyWorkerHeaders()
                setRequestProperty("Accept", "text/event-stream")
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = TIMEOUT_MS.toInt()
                doOutput = true
                instanceFollowRedirects = true
                useCaches = false
            }
            val body = buildWorkerBody(question, history, imageBase64, translation, biblePassage, currentRef, resolved.first, resolved.second, fileBase64, fileName, fileMime)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = try { conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "" } catch (_: Exception) { "" }
                throw Exception("Worker $code $err")
            }
            val contentType = (conn.getHeaderField("Content-Type") ?: "").lowercase()
            val isSse = contentType.contains("text/event-stream")
            if (!isSse) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                if (text.isBlank()) throw Exception("Worker empty")
                if (text.trimStart().startsWith("data:")) {
                    parseSseText(text) { emit(it) }
                } else {
                    val json = JSONObject(text)
                    val answer = applyWorkerResult(json, resolved.first, resolved.second)
                    lastProvider = lastProvider.ifBlank { prettyProvider(resolved.second) }
                    emit(answer)
                }
                return@flow
            }
            var sawAnyChunk = false
            val reader = conn.inputStream.bufferedReader()
            var line: String?
            var finalJson: JSONObject? = null
            while (reader.readLine().also { line = it } != null) {
                val l = line!!.trim()
                if (l.isEmpty() || l.startsWith(":")) continue
                if (!l.startsWith("data:")) continue
                val payload = l.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") break
                val obj = runCatching { JSONObject(payload) }.getOrNull() ?: run {
                    if (payload.isNotBlank()) { sawAnyChunk = true; emit(payload) }
                    continue
                }
                if (obj.optBoolean("done", false)) {
                    finalJson = obj
                    break
                }
                if (obj.has("result") || (obj.has("ok") && !obj.has("delta") && !obj.has("text"))) {
                    finalJson = obj
                    continue
                }
                val delta = obj.optString("delta", "")
                    .ifBlank { obj.optString("text", "") }
                    .ifBlank { obj.optString("content", "") }
                if (delta.isNotBlank()) {
                    sawAnyChunk = true
                    emit(delta)
                }
                val prov = obj.optString("provider", "")
                if (prov.isNotBlank()) lastProvider = prettyProvider(prov)
            }
            if (finalJson != null) {
                val result = if (finalJson!!.has("result")) finalJson!!.optJSONObject("result") else finalJson
                if (result != null) {
                    val returnedProvider = result.optString("provider", "").ifBlank { finalJson!!.optString("provider", "") }
                    if (returnedProvider.isNotBlank()) lastProvider = prettyProvider(returnedProvider)
                    val returnedModel = result.optString("model", "").ifBlank { finalJson!!.optString("model", "") }
                    if (returnedModel.isNotBlank()) {
                        selectedModel = returnedModel
                        selectedProvider = providerForModel(returnedModel)
                    }
                    val imagePayload = extractWorkerImage(result, finalJson)
                    if (imagePayload != null) {
                        lastImageBase64 = imagePayload.first
                        lastFileMime = imagePayload.second
                    }
                    val fb = result.optString("fileBase64", "").takeIf { it.isNotBlank() }
                        ?: result.optString("documentBase64", "").takeIf { it.isNotBlank() }
                    if (fb != null) {
                        lastFileBase64 = fb
                        lastFileName = result.optString("fileName", "").ifBlank { "converted-document.txt" }
                        lastFileMime = result.optString("fileMime", "").ifBlank { "text/plain" }
                    }
                }
            }
            if (!sawAnyChunk && finalJson == null) throw Exception("Worker empty stream")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun parseSseText(text: String, onChunk: suspend (String) -> Unit) {
        for (rawLine in text.lines()) {
            val l = rawLine.trim()
            if (!l.startsWith("data:")) continue
            val payload = l.removePrefix("data:").trim()
            if (payload.isEmpty() || payload == "[DONE]") continue
            val obj = runCatching { JSONObject(payload) }.getOrNull()
            if (obj == null) {
                if (payload.isNotBlank()) onChunk(payload)
                continue
            }
            val delta = obj.optString("delta", "").ifBlank { obj.optString("text", "") }
            if (delta.isNotBlank()) onChunk(delta)
        }
    }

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
