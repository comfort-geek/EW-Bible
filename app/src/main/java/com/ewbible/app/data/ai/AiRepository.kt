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

    // v20: Real models from Worker /api/models - no hardcoded Gemini/GPT/Claude
    // Empty = Auto (Worker uses priority groq -> gemini -> openrouter)
    var availableModels: List<String> = emptyList()
        private set

    var selectedModel: String = ""
        private set

    // SYNCED: selectedProvider kept alongside selectedModel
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

    // SYNCED WITH WORKER v20 + ChatViewModel
    // AiRepository may get "groq/openai/gpt-oss-120b" - Worker wants bare ID + separate provider
    private fun normalizeModelId(id: String): String {
        val t = id.trim()
        return when {
            t.startsWith("gemini/", ignoreCase = true) -> t.substring(7)
            t.startsWith("groq/", ignoreCase = true) -> t.substring(5)
            t.startsWith("openrouter/", ignoreCase = true) && t.lowercase() != "openrouter/free" && t.count { it == '/' } > 1 -> t.substring(11)
            else -> t
        }
    }

    private fun providerForModel(model: String): String {
        val lower = normalizeModelId(model).lowercase()
        val raw = model.lowercase()
        return when {
            model.isBlank() -> ""
            raw.startsWith("groq/") -> "groq"
            raw.startsWith("openrouter/") -> "openrouter"
            raw.startsWith("gemini/") -> "gemini"
            lower.startsWith("gemini") -> "gemini"
            lower.startsWith("openai/") || lower.startsWith("qwen/") -> "groq"
            lower.startsWith("nvidia/") || lower.startsWith("openrouter/") -> "openrouter"
            else -> ""
        }
    }

    // GOOGLE LINKED: Every search linked to Google account
    // Only uid + name, NO email - matches GoogleAuth.kt rule
    // If signed out, returns null -> Worker falls back to anonymous
    private fun googleUserJson(): JSONObject? {
        return try {
            val user = FirebaseAuth.getInstance().currentUser ?: return null
            val uid = user.uid.ifBlank { return null }
            val name = user.displayName?.trim() ?: ""
            JSONObject()
                .put("uid", uid)
                .put("name", name)
            // NOTE: Deliberately NO email, NO photoUrl
        } catch (_: Exception) {
            null
        }
    }

    // v20: Load real models from Worker GET /api/models
    suspend fun refreshModels(context: Context) {
        val fetched = runCatching { fetchModelsFromWorker() }.getOrNull()
        if (!fetched.isNullOrEmpty()) {
            availableModels = fetched
            if (selectedModel.isNotBlank() && !availableModels.map { normalizeModelId(it) }.contains(normalizeModelId(selectedModel))) {
                selectedModel = ""
                selectedProvider = ""
            }
        }
    }

    fun setSelectedModel(model: String) {
        // "" = Auto, otherwise exact Worker v20 ID, e.g. "openai/gpt-oss-120b"
        // ChatViewModel already normalizes, but normalize again for safety
        val clean = normalizeModelId(model.trim())
        selectedModel = clean
        selectedProvider = if (clean.isBlank()) "" else providerForModel(clean)
    }

    // NEW: ChatViewModel calls setSelectedModel(label) -> this keeps provider in sync
    // If you call this directly with provider, use it:
    fun setSelectedModel(model: String, provider: String) {
        val clean = normalizeModelId(model.trim())
        selectedModel = clean
        selectedProvider = if (clean.isBlank()) "" else provider.ifBlank { providerForModel(clean) }
    }

    fun persistModelsMemory(context: Context) { }

    private suspend fun fetchModelsFromWorker(): List<String>? {
        var conn: HttpURLConnection? = null
        return try {
            // FIX: Worker v20 serves /api/models, not /models
            // Try /api/models first, fall back to /models for old Worker
            val urls = listOf(PROXY_BASE + "api/models", PROXY_BASE + "models")
            for (url in urls) {
                try {
                    conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        applyWorkerHeaders()
                        connectTimeout = 5000
                        readTimeout = 10000
                    }
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        runCatching { conn?.disconnect() }
                        conn = null
                        continue
                    }
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    if (text.isBlank()) {
                        runCatching { conn?.disconnect() }
                        conn = null
                        continue
                    }
                    val json = JSONObject(text)
                    val arr = when {
                        json.has("models") -> json.getJSONArray("models")
                        json.has("data") -> json.getJSONArray("data")
                        else -> null
                    } ?: continue
                    val list = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val item = arr.opt(i)
                        val name = when (item) {
                            is JSONObject -> {
                                // Worker v20: {"id": "gemini-4-hydrogen", "provider": "gemini", ...}
                                // or {"id": "groq/openai/gpt-oss-120b"} - normalize below
                                val raw = item.optString("id").ifBlank { item.optString("name") }
                                if (raw.isBlank()) "" else normalizeModelId(raw)
                            }
                            is String -> normalizeModelId(item)
                            else -> ""
                        }
                        if (name.isNotBlank()) list.add(name)
                    }
                    if (list.isNotEmpty()) return list
                } catch (_: Exception) {
                    runCatching { conn?.disconnect() }
                    conn = null
                    continue
                } finally {
                    runCatching { conn?.disconnect() }
                    conn = null
                }
            }
            null
        } catch (e: Exception) {
            Log.d("EW_AI", "fetchModels failed: ${e.message}")
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private suspend fun callWorker(
        message: String,
        history: List<MessageEntity>,
        imageBase64: String?,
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
            history.takeLast(12).forEach {
                historyJson.put(
                    JSONObject()
                        .put("role", if (it.isUser) "user" else "assistant")
                        .put("content", it.text.take(3000))
                )
            }
            val body = JSONObject()
                .put("appId", PROXY_VALUE)
                .put("message", message)
                .put("prompt", message)
                .put("history", historyJson)
            googleUserJson()?.let { body.put("user", it) }

            // v20: Send BOTH provider + model, exactly like Python 7/7 tests
            // Empty = Auto, Worker uses priority
            val useModel = normalizeModelId(model.ifBlank { selectedModel }.trim())
            val useProvider = provider.ifBlank { providerForModel(useModel) }.ifBlank { selectedProvider }.trim()
            if (useModel.isNotBlank()) {
                body.put("model", useModel)
            }
            if (useProvider.isNotBlank()) {
                body.put("provider", useProvider)
            }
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
            // Worker returns provider + model - use them for lastProvider
            val returnedProvider = json.optString("provider", useProvider)
            val returnedModel = json.optString("model", useModel)
            lastProvider = returnedProvider.ifBlank { returnedModel }.ifBlank { useModel }
            return answer to lastProvider
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun buildMessage(
        question: String,
        currentRef: String,
        bibleContext: String,
        translation: String
    ): String {
        val sb = StringBuilder()
        val trans = translation.ifBlank { "NKJV" }.uppercase()
        val qLower = question.lowercase()

        val isCompare = qLower.contains("compare") ||
                qLower.contains("difference between") ||
                qLower.contains("vs ") ||
                qLower.contains("versus")

        if (bibleContext.isNotBlank()) {
            if (currentRef.isNotBlank()) {
                sb.append("User is currently reading $currentRef (NKJV).\n\n")
            }
            sb.append("Attached Passage below is NKJV from the local Bible DB. If you quote it, copy it EXACTLY. Do not paraphrase or use another translation for that passage.\n")
            if (isCompare) {
                sb.append("User asked to compare translations. Use the Attached Passage for NKJV, and provide the other translation(s) from your own knowledge.\n\n")
            }
            sb.append(bibleContext.trim()).append("\n\n")
        } else {
            if (currentRef.isNotBlank()) {
                sb.append("User is currently reading $currentRef in $trans. No Bible DB passage was provided.\n")
                sb.append("If the question is about the Bible, answer in $trans from your own knowledge. Do NOT claim it is from the DB.\n")
                sb.append("If the question is NOT about the Bible, or is an internet / search / other-topic question, ignore the reading ref completely and answer normally from your own knowledge.\n\n")
            } else {
                sb.append("No Bible DB passage was provided. Answer from your own knowledge. If the question is not about the Bible, answer normally.\n\n")
            }
        }
        sb.append("User: $question")
        return sb.toString()
    }

    // SYNCED: Now accepts provider, matches ChatViewModel call
    fun askStreaming(
        question: String,
        currentRef: String,
        history: List<MessageEntity>,
        image: Bitmap?,
        bibleContext: String,
        translation: String = "NKJV",
        model: String = "",
        provider: String = ""
    ): Flow<String> = flow {
        try {
            val message = buildMessage(question, currentRef, bibleContext, translation)
            val imageBase64 = bitmapToBase64(image)
            val useModel = normalizeModelId(model.ifBlank { selectedModel }.trim())
            val useProvider = provider.ifBlank { providerForModel(useModel) }.ifBlank { selectedProvider }
            selectedModel = useModel
            selectedProvider = useProvider
            val (answer, returnedProvider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(message, history, imageBase64, model = useModel, provider = useProvider)
            } ?: throw Exception("Timeout")
            lastProvider = returnedProvider.ifBlank { useModel }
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
            val message = buildMessage(prompt, "", "", "NKJV")
            val imageBase64 = bitmapToBase64(image)
            val useModel = normalizeModelId(model.ifBlank { selectedModel }.trim())
            val useProvider = provider.ifBlank { providerForModel(useModel) }.ifBlank { selectedProvider }
            val (answer, returnedProvider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(message, emptyList(), imageBase64, model = useModel, provider = useProvider)
            } ?: throw Exception("Timeout")
            lastProvider = returnedProvider.ifBlank { useModel }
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