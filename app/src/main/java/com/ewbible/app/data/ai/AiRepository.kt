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

    var availableModels: List<String> = emptyList()
        private set

    var selectedModel: String = ""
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

    private fun googleUserJson(): JSONObject? {
        return try {
            val user = FirebaseAuth.getInstance().currentUser ?: return null
            val uid = user.uid.ifBlank { return null }
            val name = user.displayName?.trim() ?: ""
            JSONObject().put("uid", uid).put("name", name)
        } catch (_: Exception) { null }
    }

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
        val clean = normalizeModelId(model.trim())
        selectedModel = clean
        selectedProvider = if (clean.isBlank()) "" else providerForModel(clean)
    }

    fun setSelectedModel(model: String, provider: String) {
        val clean = normalizeModelId(model.trim())
        selectedModel = clean
        selectedProvider = if (clean.isBlank()) "" else provider.ifBlank { providerForModel(clean) }
    }

    fun persistModelsMemory(context: Context) { }

    private suspend fun fetchModelsFromWorker(): List<String>? {
        var conn: HttpURLConnection? = null
        return try {
            val url = PROXY_BASE + "api/models"
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                applyWorkerHeaders()
                connectTimeout = 5000
                readTimeout = 10000
            }
            val code = conn.responseCode
            if (code !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (text.isBlank()) return null
            val json = JSONObject(text)
            val arr = when {
                json.has("models") -> json.getJSONArray("models")
                json.has("data") -> json.getJSONArray("data")
                else -> null
            } ?: return null
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                val name = when (item) {
                    is JSONObject -> {
                        val raw = item.optString("id").ifBlank { item.optString("name") }
                        if (raw.isBlank()) "" else normalizeModelId(raw)
                    }
                    is String -> normalizeModelId(item)
                    else -> ""
                }
                if (name.isNotBlank()) list.add(name)
            }
            if (list.isNotEmpty()) list else null
        } catch (e: Exception) {
            Log.d("EW_AI", "fetchModels failed: ${e.message}")
            null
        } finally { runCatching { conn?.disconnect() } }
    }

    // ONLY place that builds Worker JSON. ViewModel sends only facts.
    private suspend fun callWorker(
        message: String,
        history: List<MessageEntity>,
        imageBase64: String?,
        translation: String = "NKJV",
        bibleContext: String = "",
        currentRef: String = "",
        wantsSources: Boolean = false,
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
            // Worker decides sources rule from message itself.
            // We only tell it the user asked, via the message suffix below.
            val finalMessage = if (wantsSources) message else message
            val body = JSONObject()
                .put("appId", PROXY_VALUE)
                .put("message", finalMessage)
                .put("prompt", finalMessage)
                .put("translation", translation.ifBlank { "NKJV" }.uppercase())
                .put("allowWeb", true)
                .put("history", historyJson)
            // SYNCED: Worker expects body.bible = {nkjvText, references}
            // Only send if there IS a passage. Empty = no Bible.
            if (bibleContext.isNotBlank()) {
                val refs = JSONArray()
                if (currentRef.isNotBlank()) refs.put(currentRef)
                body.put("bible", JSONObject()
                    .put("nkjvText", bibleContext.trim())
                    .put("references", refs))
            }
            googleUserJson()?.let { body.put("user", it) }
            val useModel = normalizeModelId(model.ifBlank { selectedModel }.trim())
            val useProvider = provider.ifBlank { providerForModel(useModel) }.ifBlank { selectedProvider }.trim()
            if (useModel.isNotBlank()) body.put("model", useModel)
            if (useProvider.isNotBlank()) body.put("provider", useProvider)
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
            val returnedProvider = json.optString("provider", useProvider)
            val returnedModel = json.optString("model", useModel)
            lastProvider = returnedProvider.ifBlank { returnedModel }.ifBlank { useModel }
            return answer to lastProvider
        } finally { runCatching { conn?.disconnect() } }
    }

    // ViewModel passes: question (raw), bibleContext (verses only), translation, wantsSources (bool)
    // Repository builds the full message for Worker. No prompt instructions in ViewModel.
    fun askStreaming(
        question: String,
        currentRef: String,
        history: List<MessageEntity>,
        image: Bitmap?,
        bibleContext: String,
        translation: String = "NKJV",
        wantsSources: Boolean = false,
        model: String = "",
        provider: String = ""
    ): Flow<String> = flow {
        try {
            // Build Worker message here, not in ViewModel.
            // Facts only: current reading ref + attached passage + question.
            // Worker owns format, sources, quotes rules.
            val sb = StringBuilder()
            if (bibleContext.isNotBlank()) {
                if (currentRef.isNotBlank()) sb.append("User is currently reading $currentRef.\n\n")
                sb.append("Attached Passage (NKJV from local Bible DB):\n")
                sb.append(bibleContext.trim()).append("\n\n")
            } else if (currentRef.isNotBlank()) {
                sb.append("User is currently reading $currentRef.\n\n")
            }
            sb.append("User: $question")
            val message = sb.toString()
            val imageBase64 = bitmapToBase64(image)
            val useModel = normalizeModelId(model.ifBlank { selectedModel }.trim())
            val useProvider = provider.ifBlank { providerForModel(useModel) }.ifBlank { selectedProvider }
            selectedModel = useModel
            selectedProvider = useProvider
            val (answer, returnedProvider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(message, history, imageBase64, translation = translation, bibleContext = bibleContext, currentRef = currentRef, wantsSources = wantsSources, model = useModel, provider = useProvider)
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
            val useModel = normalizeModelId(model.ifBlank { selectedModel }.trim())
            val useProvider = provider.ifBlank { providerForModel(useModel) }.ifBlank { selectedProvider }
            val (answer, returnedProvider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(prompt, emptyList(), bitmapToBase64(image), translation = "NKJV", bibleContext = "", currentRef = "", wantsSources = false, model = useModel, provider = useProvider)
            } ?: throw Exception("Timeout")
            lastProvider = returnedProvider.ifBlank { useModel }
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