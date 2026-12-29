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

private val VERIFY_REGEX_REPO = Regex("""(?i)\b(verify|fact.?check|debunk|is this true|is this real|confirm this|is it true)\b""")
private val IMAGE_GEN_REGEX = Regex("""(?i)\b(generate an image|create an image|make an image|draw an image|generate image|edit this image|edit the image|edit my image)\b""")

class AiRepository {

    var lastProvider: String = ""
        private set
    var lastImageBase64: String? = null
    var lastThumbnails: String = ""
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
    var liveImageModels: List<String> = IMAGE_MODELS
        private set
    var liveDefaultGemini: String = DEFAULT_GEMINI
        private set
    var liveDefaultGroq: String = DEFAULT_GROQ
        private set
    var liveDefaultOpenRouter: String = DEFAULT_OPENROUTER
        private set
    var liveDefaultImage: String = DEFAULT_IMAGE
        private set
    var liveTextPriority: List<String> = TEXT_PRIORITY
        private set
    var liveImagePriority: List<String> = IMAGE_PRIORITY
        private set
    var liveWebSearchPriority: List<String> = WEB_SEARCH_PRIORITY
        private set
    var livePools: Map<String, List<String>> = mapOf("groq" to GROQ_MODELS, "openrouter" to OPENROUTER_MODELS, "gemini" to GEMINI_MODELS, "clod" to listOf("clod/gemma-4-31b-it"))
        private set
    var liveDefaults: Map<String, String> = mapOf("groq" to DEFAULT_GROQ, "openrouter" to DEFAULT_OPENROUTER, "gemini" to DEFAULT_GEMINI, "clod" to "clod/gemma-4-31b-it")
        private set
    var restingModels: Set<String> = emptySet()
        private set
    fun mainModelChoices(): List<Pair<String,String>> = liveTextPriority.mapNotNull { prov -> val m = liveDefaults[prov] ?: livePools[prov]?.firstOrNull(); if (m.isNullOrBlank()) null else prov to m }
    fun isResting(provider: String, model: String): Boolean = restingModels.contains(provider.lowercase() + ":" + model)

    fun liveModelsFor(provider: String): List<String> = livePools[provider.lowercase()] ?: liveGroqModels
    fun liveDefaultFor(provider: String): String = liveDefaults[provider.lowercase()] ?: livePools[provider.lowercase()]?.firstOrNull() ?: liveDefaultGroq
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
        val image = jsonStringList(config.optJSONArray("image"))
        if (gemini.isEmpty() || groq.isEmpty() || openrouter.isEmpty()) return false
        val defaults = config.optJSONObject("defaults") ?: return false
        val dGemini = defaults.optString("gemini", "").trim()
        val dGroq = defaults.optString("groq", "").trim()
        val dOpenRouter = defaults.optString("openrouter", "").trim()
        val dImage = defaults.optString("image", "").trim()
        if (dGemini.isEmpty() || dGroq.isEmpty() || dOpenRouter.isEmpty()) return false
        liveGeminiModels = gemini; liveGroqModels = groq; liveOpenRouterModels = openrouter; if (image.isNotEmpty()) liveImageModels = image; if (dImage.isNotEmpty()) liveDefaultImage = dImage
        liveDefaultGemini = dGemini; liveDefaultGroq = dGroq; liveDefaultOpenRouter = dOpenRouter
        val tp = jsonStringList(config.optJSONArray("textPriority")); if (tp.isNotEmpty()) liveTextPriority = tp
        val ip = jsonStringList(config.optJSONArray("imagePriority")); if (ip.isNotEmpty()) liveImagePriority = ip
        val wp = jsonStringList(config.optJSONArray("webSearchPriority")); if (wp.isNotEmpty()) liveWebSearchPriority = wp
        val mv = config.optInt("modelsVersion", config.optInt("version", MODELS_VERSION))
        if (mv > 0) liveModelsVersion = mv
        val pools = mutableMapOf<String, List<String>>(); val defs = mutableMapOf<String, String>()
        val keys = config.keys(); while (keys.hasNext()) { val k = keys.next(); val list = jsonStringList(config.optJSONArray(k)); if (list.isNotEmpty()) pools[k.lowercase()] = list }
        val dkeys = defaults.keys(); while (dkeys.hasNext()) { val k = dkeys.next(); val v = defaults.optString(k, "").trim(); if (v.isNotEmpty()) defs[k.lowercase()] = v }
        if (pools.isNotEmpty()) livePools = pools; if (defs.isNotEmpty()) liveDefaults = defs
        availableModels = listOf("Auto") + mainModelChoices().map { it.second }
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
            val config = json.optJSONObject("models")
                ?: json.optJSONObject("config")
                ?: json
            if (config == null) return false
            restingModels = jsonStringList(json.optJSONArray("resting")).toSet()
            applyRemoteConfig(config)
        } catch (_: Exception) { false } finally { runCatching { conn?.disconnect() } }
    }

    private val PROXY_BASE = "https://ewbible.comfortcha34.workers.dev"
    // FIXED v33.5 - unified UA: Android 17 / Pixel 10 / Chrome 143, must match Worker + UI + ViewModel
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 16; Pixel 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"
    private val TIMEOUT_MS = 90000L
    private val CONNECT_TIMEOUT_MS = 10000

    companion object {
        const val MODELS_VERSION = 58
        val GEMINI_MODELS = listOf("gemini-3.5-flash-lite", "gemini-4-hydrogen")
        val GROQ_MODELS = listOf("qwen/qwen3.8-27b", "openai/gpt-oss-120b", "openai/gpt-oss-20b")
        val OPENROUTER_MODELS = listOf("nvidia/nemotron-3-ultra-550b-a55b:free", "openrouter/free")
        const val DEFAULT_GEMINI = "gemini-3.5-flash-lite"
        const val DEFAULT_GROQ = "qwen/qwen3.8-27b"
        const val DEFAULT_OPENROUTER = "nvidia/nemotron-3-ultra-550b-a55b:free"
        val IMAGE_MODELS = listOf("gemini-nano-banana-2.1", "gemini-3.1-flash-image")
        const val DEFAULT_IMAGE = "gemini-nano-banana-2.1"
        val TEXT_PRIORITY = listOf("groq", "openrouter", "gemini", "clod")
        // FIXED v33.5 - Pollinations first, matches GitHub + Worker + ViewModel
        val IMAGE_PRIORITY = listOf("internet", "workers-ai", "gemini", "pollinations", "pollinations-classic")
        val WEB_SEARCH_PRIORITY = listOf("tavily", "tinyfish", "langsearch", "wikipedia", "googleRSS", "duckduckgo")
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
        setRequestProperty("User-Agent", USER_AGENT)
        setRequestProperty("Accept", "application/json, */*")
        setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        setRequestProperty("Connection", "keep-alive")
        setRequestProperty("x-timezone", java.util.TimeZone.getDefault().id)
        setRequestProperty("x-api-key", "ew_4e99a7f455178c514683b4b8f3d43f779deab7f0f06f427e")
    }

    private fun prettyProvider(raw: String): String {
        val lower = raw.lowercase()
        return when {
            "internet" in lower || "openverse" in lower || "wikimedia" in lower -> "Internet"
            "pollinations" in lower -> "Pollinations"
            "gemini" in lower -> "Gemini"
            "groq" in lower -> "Groq"
            "openai/gpt-oss" in lower -> "Groq"
            "qwen" in lower -> "Groq"
            "gpt-oss" in lower -> "Groq"
            "openrouter" in lower -> "OpenRouter"
            "nvidia" in lower -> "OpenRouter"
            "workers-ai" in lower || "workers ai" in lower || "flux" in lower -> "Workers AI"
            lower == "worker" || lower.isBlank() -> ""
            else -> raw
        }
    }

    private fun providerForModel(model: String): String {
        for ((prov, list) in livePools) if (model in list) return prov
        val lower = model.lowercase()
        return when { "clod" in lower || "gemma" in lower -> "clod"; "gemini" in lower -> "gemini"; "gpt-oss" in lower || "qwen" in lower -> "groq"; "nemotron" in lower || "openrouter" in lower -> "openrouter"; "pollinations" in lower -> "pollinations"; else -> liveTextPriority.firstOrNull() ?: "groq" }
    }

    private fun resolveModelAndProvider(model: String, provider: String, hasImage: Boolean): Pair<String, String> {
        val cleanModel = model.trim()
        if (cleanModel.isNotBlank() && !cleanModel.equals("Auto", ignoreCase = true)) {
            val p = if (provider.isNotBlank()) provider.lowercase() else providerForModel(cleanModel)
            return cleanModel to p
        }
        return "Auto" to ""
    }

    private fun endpointFor(message: String, hasImage: Boolean, hasFile: Boolean = false): String {
        val lower = message.lowercase()
        val isVerify = VERIFY_REGEX_REPO.containsMatchIn(message) &&
            !lower.contains("latest news") && !lower.contains("what is the latest")
        return when {
            message.startsWith("[GENERATE_IMAGE]") || message.startsWith("[EDIT_IMAGE]") ||
                IMAGE_GEN_REGEX.containsMatchIn(message) -> "$PROXY_BASE/ai/image"
            hasFile || message.startsWith("[CONVERT_DOCUMENT]") -> "$PROXY_BASE/ai/file"
            isVerify -> "$PROXY_BASE/ai/verify"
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
        val hasFile = !fileBase64.isNullOrBlank()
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

        val endpoint = endpointFor(message, isVision, hasFile)
        val body = JSONObject()
        body.put("timezone", java.util.TimeZone.getDefault().id)

        when {
            endpoint.endsWith("/ai/verify") -> {
                body.put("text", cleanMessage)
                body.put("query", cleanMessage)
                return body
            }
            endpoint.endsWith("/ai/file") -> {
                body.put("fileBase64", fileBase64 ?: "")
                body.put("fileName", fileName.ifBlank { "attachment" })
                body.put("fileMime", fileMime.ifBlank { "application/octet-stream" })
                body.put("prompt", cleanMessage.ifBlank { "Summarize this document and explain its important points." })
                body.put("question", cleanMessage.ifBlank { "Summarize this document and explain its important points." })
                body.put("instruction", cleanMessage.ifBlank { "Summarize this document and explain its important points." })
                return body
            }
            endpoint.endsWith("/ai/image") -> {
                body.put("prompt", cleanMessage)
                if (isVision) {
                    body.put("image", "data:image/jpeg;base64,$imageBase64")
                }
                return body
            }
            endpoint.endsWith("/ai/vision") -> {
                body.put("image", "data:image/jpeg;base64,$imageBase64")
                body.put("prompt", cleanMessage.ifBlank { "Describe the image accurately." })
                return body
            }
            else -> {
                body.put("message", cleanMessage)
                body.put("prompt", fullPrompt)
                body.put("messages", messagesJson)
                body.put("translation", trans)
                body.put("allowWeb", true)
                body.put("model", model)
                body.put("provider", provider)
                body.put("modelsVersion", liveModelsVersion)
                body.put("action", action)
                body.put("imageAction", action)
                body.put("stream", true)
                body.put("context", if (hasBible) biblePassage.trim().take(MAX_PROMPT_CHARS) else "")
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
                return body
            }
        }
    }

    // FIXED v33.5 - URL-first: Pollinations returns url, Gemini edit returns dataUrl
    // Returns Pair(value, mime) where value is either URL or base64 - UI/ViewModel detect by http prefix
    private fun extractWorkerImage(result: JSONObject?, root: JSONObject? = null): Pair<String, String>? {
        // 1. Top-level pollinationsUrl
        val topUrl = result?.optString("pollinationsUrl", "")?.takeIf { it.isNotBlank() }
            ?: root?.optString("pollinationsUrl", "")?.takeIf { it.isNotBlank() }
        if (topUrl != null) return topUrl to "image/jpeg"
        // 2. images[0].url
        val firstImage = result?.optJSONArray("images")?.optJSONObject(0)
        val imgUrl = firstImage?.optString("url", "")?.takeIf { it.isNotBlank() }
        if (imgUrl != null) return imgUrl to (firstImage.optString("mimeType", "").ifBlank { "image/jpeg" })
        // 3. Old base64 paths
        val direct = result?.optString("imageBase64", "")?.takeIf { it.isNotBlank() }
            ?: result?.optString("image", "")?.takeIf { it.isNotBlank() && it.length > 100 }
            ?: result?.optString("base64", "")?.takeIf { it.isNotBlank() }
            ?: root?.optString("imageBase64", "")?.takeIf { it.isNotBlank() }
            ?: root?.optString("base64", "")?.takeIf { it.isNotBlank() }
        if (direct != null) {
            val mime = result?.optString("mimeType", "")?.takeIf { it.isNotBlank() } ?: "image/png"
            val clean = if (direct.startsWith("data:")) direct.substringAfter(",", direct) else direct
            // If direct is actually a URL, return as-is
            if (clean.startsWith("http://") || clean.startsWith("https://")) return clean to "image/jpeg"
            return clean to mime
        }
        if (firstImage == null) return null
        val dataUrl = firstImage.optString("dataUrl", "").takeIf { it.isNotBlank() } ?: return null
        if (dataUrl.startsWith("http://") || dataUrl.startsWith("https://")) return dataUrl to "image/jpeg"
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
        if (answer.isBlank() && json.has("verdict")) {
            val results = json.optJSONArray("results")
            val sb = StringBuilder()
            if (results != null) {
                for (i in 0 until results.length()) {
                    val item = results.optJSONObject(i) ?: continue
                    val assess = item.optString("assessment", "")
                    if (assess.isNotBlank()) sb.append("$assess\n\n")
                }
            }
            if (sb.length < 30) sb.append("No live sources could confirm this claim. Treat it as unverified.")
            answer = sb.toString().trim()
        }
        if (answer.isBlank() && imgEarly != null) {
            answer = "Image generated"
        }
        if (answer.isBlank()) throw Exception("Worker empty answer")
        val returnedProvider = listOf(
            result?.optString("provider", "") ?: "",
            json.optString("provider", ""),
            result?.optString("models", "") ?: "",
            json.optString("models", "")
        ).firstOrNull { it.isNotBlank() && !it.equals("worker", ignoreCase = true) } ?: ""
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
            if (normalized in listOf("groq", "gemini", "openrouter", "pollinations")) selectedProvider = normalized
        }
        lastImageBase64 = null; lastFileBase64 = null; lastFileName = ""; lastFileMime = ""
        if (imagePayload != null) {
            // v33.5: lastImageBase64 can hold URL or base64 - UI detects by http prefix
            lastImageBase64 = imagePayload.first
            lastFileMime = imagePayload.second
        }
        val fb = result?.optString("downloadBase64", "")?.takeIf { it.isNotBlank() }
            ?: result?.optString("fileBase64", "")?.takeIf { it.isNotBlank() }
            ?: result?.optString("documentBase64", "")?.takeIf { it.isNotBlank() }
            ?: result?.optString("convertedBase64", "")?.takeIf { it.isNotBlank() }
        if (fb != null) {
            lastFileBase64 = fb
            lastFileName = result?.optString("downloadName", "")?.takeIf { it.isNotBlank() }
                ?: result?.optString("fileName", "")?.takeIf { it.isNotBlank() }
                ?: result?.optString("file_name", "")?.takeIf { it.isNotBlank() }
                ?: json.optString("fileName", "")?.takeIf { it.isNotBlank() }
                ?: "converted-document.txt"
            lastFileMime = result?.optString("downloadMime", "")?.takeIf { it.isNotBlank() }
                ?: result?.optString("fileMime", "")?.takeIf { it.isNotBlank() }
                ?: result?.optString("mimeType", "")?.takeIf { it.isNotBlank() }
                ?: "text/plain"
        }
        if (json.has("fileName") && lastFileName.isBlank()) {
            lastFileName = json.optString("fileName", "")
        }
        if (result?.has("fileName") == true && lastFileName.isBlank()) {
            lastFileName = result.optString("fileName", "")
        }
        lastThumbnails = run {
            val arr = json.optJSONArray("thumbnails")
            if (arr == null) "" else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val u = o.optString("url", "").trim()
                if (!u.startsWith("https://")) null else u + "|" + o.optString("source", "").trim()
            }.joinToString(";;")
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
                Log.d("EW_AI", "Worker FAILED endpoint=$endpoint code=$code err=${err.take(500)}")
                throw Exception("Worker $code $err")
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (text.isBlank()) throw Exception("Worker empty")
            val json = JSONObject(text)
            val answer = applyWorkerResult(json, resolved.first, resolved.second)
            lastProvider = lastProvider.ifBlank { prettyProvider(resolved.second) }
            var idx = 0
            while (idx < answer.length) {
                val end = (idx + STREAM_CHUNK_SIZE).coerceAtMost(answer.length)
                emit(answer.substring(idx, end))
                idx = end
            }
        } finally {
            runCatching { conn?.disconnect() }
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

    // Connections: Gmail / Microsoft timed sessions
    suspend fun connectionCall(path: String, body: JSONObject? = null): JSONObject =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val conn = (URL("$PROXY_BASE$path").openConnection() as HttpURLConnection).apply {
                requestMethod = if (body == null) "GET" else "POST"; applyWorkerHeaders()
                connectTimeout = CONNECT_TIMEOUT_MS; readTimeout = 20000; useCaches = false
                if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json") }
            }
            try {
                if (body != null) conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
                runCatching { JSONObject(text) }.getOrElse { JSONObject().put("ok", false).put("error", text.take(200)) }
            } finally { runCatching { conn.disconnect() } }
        }
}
