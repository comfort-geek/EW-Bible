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

    // v16: Real models from Worker /models - no hardcoded Gemini/GPT/Claude
    // Empty = Auto (Worker uses priority groq -> gemini -> openrouter)
    var availableModels: List<String> = emptyList()
        private set

    var selectedModel: String = ""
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

    // v16: Load real models from Worker GET /models
    suspend fun refreshModels(context: Context) {
        val fetched = runCatching { fetchModelsFromWorker() }.getOrNull()
        if (!fetched.isNullOrEmpty()) {
            availableModels = fetched
            if (selectedModel.isNotBlank() && !availableModels.contains(selectedModel)) {
                selectedModel = ""
            }
        }
    }

    // FIX: Deleted fun getAvailableModels() - it clashed with var availableModels
    // Use repository.availableModels instead of repository.getAvailableModels()

    fun setSelectedModel(model: String) {
        // "" = Auto, otherwise must be groq / gemini / openrouter
        selectedModel = model.trim()
    }

    fun persistModelsMemory(context: Context) { }

    private suspend fun fetchModelsFromWorker(): List<String>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(PROXY_BASE + "models").openConnection() as HttpURLConnection).apply {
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
                else -> return null
            }
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                val name = when (item) {
                    is JSONObject -> item.optString("id").ifBlank { item.optString("name") }
                    is String -> item
                    else -> ""
                }
                if (name.isNotBlank()) list.add(name)
            }
            list.takeIf { it.isNotEmpty() }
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
        model: String = ""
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
            // v16: Follow-up - 12 messages, 3000 chars each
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
                .put("history", historyJson)
            // GOOGLE LINKED: Send Google user with EVERY search
            // Worker uses it for personalisation + per-user cache
            googleUserJson()?.let { body.put("user", it) }
            // v16: Only send model if user actually picked one.
            // Empty = Auto, Worker uses priority. Never force "Gemini".
            val useModel = model.ifBlank { selectedModel }.trim()
            if (useModel.isNotBlank()) {
                body.put("model", useModel)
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
            return answer to json.optString("provider", useModel)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    // FIXED: Matches ChatViewModel rule
    // - bibleContext != "" = NKJV from DB, copy EXACTLY
    // - bibleContext == "" + Bible question = No DB, AI provides translation from itself
    // - bibleContext == "" + Other / Internet = No DB, ignore reading ref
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
            // DB is in play - always NKJV
            if (currentRef.isNotBlank()) {
                sb.append("User is currently reading $currentRef (NKJV).\n\n")
            }
            sb.append("Attached Passage below is NKJV from the local Bible DB. If you quote it, copy it EXACTLY. Do not paraphrase or use another translation for that passage.\n")
            if (isCompare) {
                sb.append("User asked to compare translations. Use the Attached Passage for NKJV, and provide the other translation(s) from your own knowledge.\n\n")
            }
            sb.append(bibleContext.trim()).append("\n\n")
        } else {
            // NO DB - AI provides translation from itself, or other topic / internet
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

    fun askStreaming(
        question: String,
        currentRef: String,
        history: List<MessageEntity>,
        image: Bitmap?,
        bibleContext: String,
        translation: String = "NKJV",
        model: String = ""
    ): Flow<String> = flow {
        try {
            val message = buildMessage(question, currentRef, bibleContext, translation)
            val imageBase64 = bitmapToBase64(image)
            val useModel = model.ifBlank { selectedModel }.trim()
            selectedModel = useModel
            val (answer, provider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(message, history, imageBase64, model = useModel)
            } ?: throw Exception("Timeout")
            lastProvider = provider.ifBlank { useModel }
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

    suspend fun askQuestion(prompt: String, image: Bitmap? = null, model: String = ""): Result<String> {
        return try {
            val message = buildMessage(prompt, "", "", "NKJV")
            val imageBase64 = bitmapToBase64(image)
            val useModel = model.ifBlank { selectedModel }.trim()
            val (answer, provider) = withTimeoutOrNull(TIMEOUT_MS) {
                callWorker(message, emptyList(), imageBase64, model = useModel)
            } ?: throw Exception("Timeout")
            lastProvider = provider.ifBlank { useModel }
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