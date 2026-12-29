package com.ewbible.app.ui.viewmodel

import android.graphics.Bitmap
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleTranslationEntity
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.entity.ChatEntity
import com.ewbible.app.data.entity.MessageEntity
import com.ewbible.app.data.sync.CloudMessage
import com.ewbible.app.data.sync.SyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

private val BR_REGEX = Regex("(?i)<br[^>]*>")
private val BLOCK_END_REGEX = Regex("(?i)</(p|div|h[1-6]|li)>")
private val TAG_REGEX = Regex("<[^>]+>")
private val WS_REGEX = Regex("\\s+")
private val VERSE_REF_REGEX = Regex("""\b((?:1|2|3)\s+)?([A-Za-z]+)(?:\s+chapter)?\s+(\d+)(?::(\d+)(?:-(\d+))?)?""")
private val PARSE_REF_REGEX = Regex("""^\s*(?:(1|2|3)\s+)?([A-Za-z]+)(?:\s+chapter)?\s+(\d+)(?::(\d+)(?:-(\d+))?)?\s*$""")
private val BAD_BOOK_NAMES = setOf("chapter", "verse", "verses", "book", "the", "about", "what", "explain")
private val URL_REGEX = Regex("""https?://[^\s)>\]]+""")
private val WWW_REGEX = Regex("""(?i)\bwww\.[^\s)>\]]+""")
private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)\]\([^)]+\)""")
private val SOURCE_LINE_REGEX = Regex("""(?im)^\s*(sources?|references?|further reading|learn more|read more|links?)\s*[:\-].*$""")
private val SOURCE_PAREN_REGEX = Regex("""(?i)\s*\(?\s*sources?\s*:\s*[^)\n]*\)?""")
private val EMPTY_PAREN_REGEX = Regex("""\(\s*\)""")
private val SPACES_REGEX = Regex("[ \t]+")
private val NEWLINES_REGEX = Regex("\n{3,}")
private val NON_ALNUM_REGEX = Regex("[^a-z0-9 ]")
private val CHAPTER_WORD_REGEX = Regex("(?i)\\bchapter\\b")
private val VERSE_WORD_REGEX = Regex("(?i)\\bverse\\b")
private val ASKABLE_TRANSLATIONS = listOf("NKJV", "KJV", "ESV", "NIV", "CSB", "NLT", "NASB")
private val TRANSLATION_REGEX = Regex("""\b(NKJV|KJV|ESV|NIV|CSB|NLT|NASB)\b""", RegexOption.IGNORE_CASE)
private val VERIFY_REGEX = Regex("""(?i)\b(verify|fact.?check|debunk|is this true|is this real|confirm this|is it true)\b""")
private val WEB_REGEX = Regex("""(?i)\b(latest|today|current|breaking|news|price|election|president|minister|government|malawi|lilongwe|blantyre|this week|yesterday|stock|weather|exchange rate|recently|announced)\b""")

private val BOOK_CODE_BY_ID = mapOf(
    1 to "GEN", 2 to "EXO", 3 to "LEV", 4 to "NUM", 5 to "DEU",
    6 to "JOS", 7 to "JDG", 8 to "RUT", 9 to "1SA", 10 to "2SA",
    11 to "1KI", 12 to "2KI", 13 to "1CH", 14 to "2CH", 15 to "EZR",
    16 to "NEH", 17 to "EST", 18 to "JOB", 19 to "PSA", 20 to "PRO",
    21 to "ECC", 22 to "SNG", 23 to "ISA", 24 to "JER", 25 to "LAM",
    26 to "EZK", 27 to "DAN", 28 to "HOS", 29 to "JOL", 30 to "AMO",
    31 to "OBA", 32 to "JON", 33 to "MIC", 34 to "NAM", 35 to "HAB",
    36 to "ZEP", 37 to "HAG", 38 to "ZEC", 39 to "MAL",
    40 to "MAT", 41 to "MRK", 42 to "LUK", 43 to "JHN", 44 to "ACT",
    45 to "ROM", 46 to "1CO", 47 to "2CO", 48 to "GAL", 49 to "EPH",
    50 to "PHP", 51 to "COL", 52 to "1TH", 53 to "2TH", 54 to "1TI",
    55 to "2TI", 56 to "TIT", 57 to "PHM", 58 to "HEB", 59 to "JAS",
    60 to "1PE", 61 to "2PE", 62 to "1JN", 63 to "2JN", 64 to "3JN",
    65 to "JUD", 66 to "REV"
)

private fun bookCodeForId(bookId: Int): String {
    return BOOK_CODE_BY_ID[bookId] ?: BookCatalog.name(bookId).take(3).uppercase()
}

private fun isImageAction(q: String): Boolean {
    val lower = q.lowercase()
    return q.startsWith("[GENERATE_IMAGE]") || q.startsWith("[EDIT_IMAGE]") ||
        lower.contains("generate an image") || lower.contains("create an image") ||
        lower.contains("make an image") || lower.contains("draw an image") ||
        lower.contains("generate image") || lower.contains("edit this image") ||
        lower.contains("edit the image") || lower.contains("edit my image")
}

private fun isVerifyAction(q: String): Boolean {
    val lower = q.lowercase()
    if (!VERIFY_REGEX.containsMatchIn(q)) return false
    if (lower.contains("latest news") || lower.contains("what is the latest")) return false
    return true
}

data class ChatMessage(
    val id: String = System.currentTimeMillis().toString() + "_" + (0..99999).random(),
    val text: String,
    val isUser: Boolean,
    val provider: String = "",
    val imageBase64: String? = null,
    val fileBase64: String? = null,
    val fileName: String = "",
    val fileMime: String = ""
)
data class ChatItem(val id: Int, val title: String, val ref: String)

data class ChatState(
    val chats: List<ChatItem> = emptyList(),
    val chatsLoaded: Boolean = false,
    val currentChatId: Int? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isLoading: Boolean = false,
    val streamingText: String = "",
    val currentBibleRef: String = "",
    val currentTranslation: String = "NKJV"
)

class ChatViewModel(
    private val bibleDao: BibleDao,
    private val aiRepository: AiRepository,
    private val syncManager: SyncManager? = null
) : ViewModel() {
    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state.asStateFlow()
    private var bibleRef: String = ""
    private var chatTranslation: String = "NKJV"
    private var suppressRefSave: Boolean = false
    private var pendingScreenRef: String = ""
    private var hasRestoredLastChat = false
    private var currentCloudId: String = ""

    private val liveModelsVersion: Int get() = aiRepository.liveModelsVersion
    private val liveGeminiModels: List<String> get() = aiRepository.liveGeminiModels
    private val liveGroqModels: List<String> get() = aiRepository.liveGroqModels
    private val liveOpenRouterModels: List<String> get() = aiRepository.liveOpenRouterModels
    fun mainModelChoices(): List<Pair<String,String>> = aiRepository.mainModelChoices()
    fun isModelResting(provider: String, model: String): Boolean = aiRepository.isResting(provider, model)
    var directDownloadBase64: String? = null
    var directDownloadName: String = ""
    var directDownloadMime: String = ""
    private val liveDefaultGemini: String get() = aiRepository.liveDefaultGemini
    private val liveDefaultGroq: String get() = aiRepository.liveDefaultGroq
    private val liveDefaultOpenRouter: String get() = aiRepository.liveDefaultOpenRouter
    private val liveTextPriority: List<String> get() = aiRepository.liveTextPriority
    private val liveImagePriority: List<String> get() = aiRepository.liveImagePriority

    suspend fun refreshModelsFromWorker(): Boolean {
        return aiRepository.fetchRemoteModels()
    }

    private val WORKER_BASE = "https://ewbible.comfortcha34.workers.dev"
    // FIXED v33.5 - unified UA, must match Worker + UI: Android 17 / Pixel 10 / Chrome 143
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 16; Pixel 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"

    companion object {
        const val MODELS_VERSION = 55
        val GEMINI_MODELS = listOf("gemini-3.5-flash-lite", "gemini-4-hydrogen")
        val GROQ_MODELS = listOf("qwen/qwen3.8-27b", "openai/gpt-oss-120b", "openai/gpt-oss-20b")
        val OPENROUTER_MODELS = listOf("nvidia/nemotron-3-ultra-550b-a55b:free", "openrouter/free")
        const val DEFAULT_GEMINI = "gemini-3.5-flash-lite"
        const val DEFAULT_GROQ = "qwen/qwen3.8-27b"
        const val DEFAULT_OPENROUTER = "nvidia/nemotron-3-ultra-550b-a55b:free"
        val TEXT_PRIORITY = listOf("groq", "gemini", "openrouter")
        // FIXED v33.5 - Pollinations first, matches GitHub models.json + Worker
        val IMAGE_PRIORITY = listOf("internet", "workers-ai", "gemini", "pollinations", "pollinations-classic")
        val WEB_SEARCH_PRIORITY = listOf("tavily", "tinyfish", "langsearch", "wikipedia", "googleRSS", "duckduckgo")
    }

    private fun preferredProvider(hasImage: Boolean): String {
        return liveTextPriority.firstOrNull() ?: "groq"
    }

    private fun defaultModelFor(provider: String): String {
        return when (provider.lowercase()) {
            "gemini" -> liveDefaultGemini
            "groq" -> liveDefaultGroq
            "openrouter" -> liveDefaultOpenRouter
            else -> liveDefaultGroq
        }
    }

    private fun prettyProviderName(provider: String): String {
        val lower = provider.lowercase()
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
            else -> provider
        }
    }

    init {
        viewModelScope.launch { loadChats(); restoreLastChat(); syncChatsFromCloud(); runCatching { refreshModelsFromWorker() } }
    }

    fun syncChatsFromCloud() {
        val mgr = syncManager ?: return
        viewModelScope.launch {
            val cloudChats = mgr.getChatList().getOrNull() ?: return@launch
            val localChats = runCatching { withContext(Dispatchers.IO) { bibleDao.getAllChatsSync() } }.getOrDefault(emptyList())
            val byCloudId = HashMap<String, ChatEntity>()
            val byLocalId = HashMap<Int, ChatEntity>()
            for (c in localChats) {
                if (c.cloudId.isNotBlank()) byCloudId[c.cloudId] = c
                byLocalId[c.id] = c
            }
            for (cloud in cloudChats) {
                if (cloud.chatId.isBlank()) continue
                val existing = byCloudId[cloud.chatId]
                val localId: Int
                if (existing != null) {
                    localId = existing.id
                } else {
                    val legacy = byLocalId[cloud.chatId.toIntOrNull()]
                    if (legacy != null && legacy.cloudId.isBlank()) {
                        runCatching { withContext(Dispatchers.IO) { bibleDao.updateChat(legacy.copy(cloudId = cloud.chatId)) } }
                        localId = legacy.id
                    } else {
                        localId = runCatching {
                            withContext(Dispatchers.IO) {
                                bibleDao.insertChat(ChatEntity(
                                    id = 0,
                                    title = cloud.title.ifBlank { cloud.bibleRef.ifBlank { "New Chat" } },
                                    ref = cloud.bibleRef,
                                    createdAt = cloud.createdAt,
                                    cloudId = cloud.chatId
                                )).toInt()
                            }
                        }.getOrDefault(-1)
                        if (localId == -1) continue
                    }
                }
                val cloudMsgs = mgr.getMessages(cloud.chatId).getOrNull() ?: continue
                val localMsgs = runCatching { withContext(Dispatchers.IO) { bibleDao.getMessagesForChatSync(localId) } }.getOrDefault(emptyList())
                val localSet = HashSet<Pair<String, Boolean>>(localMsgs.size * 2)
                for (m in localMsgs) localSet.add(m.text to m.isUser)
                for (cm in cloudMsgs) {
                    val isUser = cm.role == "user"
                    if ((cm.text to isUser) !in localSet) {
                        localSet.add(cm.text to isUser)
                        runCatching {
                            withContext(Dispatchers.IO) {
                                bibleDao.insertMessage(MessageEntity(
                                    chatId = localId,
                                    text = cm.text,
                                    isUser = isUser,
                                    timestamp = cm.timestamp
                                ))
                            }
                        }
                    }
                }
            }
            loadChats()
            val cur = _state.value.currentChatId
            if (cur != null) {
                val msgs = msgsMap(cur)
                if (msgs.isNotEmpty() && _state.value.messages.isEmpty()) {
                    _state.update { it.copy(messages = msgs) }
                }
            }
        }
    }

    private suspend fun restoreLastChat() {
        if (hasRestoredLastChat) return
        hasRestoredLastChat = true
        if (_state.value.currentChatId != null) return
        val entities = runCatching { withContext(Dispatchers.IO) { bibleDao.getAllChatsSync() } }.getOrDefault(emptyList())
        if (entities.isEmpty()) return
        val last = entities.maxByOrNull { it.createdAt } ?: entities.last()
        val msgs = msgsMap(last.id)
        bibleRef = last.ref
        currentCloudId = last.cloudId
        _state.update { it.copy(currentChatId = last.id, messages = msgs, currentBibleRef = last.ref, isLoading = false, streamingText = "") }
    }

    private fun userWantsSources(question: String): Boolean {
        val q = question.lowercase()
        return q.contains("source") || q.contains("link") || q.contains("reference") || q.contains("citation") ||
            q.contains("where did you get") || q.contains("give me the link") || q.contains("show me the link") ||
            q.contains("provide sources") || q.contains("include sources")
    }

    private fun stripSourcesAndLinks(text: String, wantsSources: Boolean): String {
        if (wantsSources) return text
        if (text.isBlank()) return text
        val hasLink = text.contains("http") || text.contains("www.") || text.contains("](")
        val hasSourceWord = text.contains("source", ignoreCase = true) || text.contains("reference", ignoreCase = true)
        if (!hasLink && !hasSourceWord) return text
        var out = text
        if (hasLink) {
            out = MARKDOWN_LINK_REGEX.replace(out, "$1")
            out = URL_REGEX.replace(out, "")
            out = WWW_REGEX.replace(out, "")
        }
        if (hasSourceWord) {
            val lines = out.lines()
            val cutAt = lines.indexOfFirst { SOURCE_LINE_REGEX.matches(it.trim()) }
            if (cutAt >= 0) out = lines.subList(0, cutAt).joinToString("\n")
            out = SOURCE_PAREN_REGEX.replace(out, "")
        }
        out = EMPTY_PAREN_REGEX.replace(out, "")
        out = SPACES_REGEX.replace(out, " ")
        out = NEWLINES_REGEX.replace(out, "\n\n")
        return out.trim()
    }

    fun setBibleRef(ref: String) {
        val cleanRef = ref.trim()
        if (cleanRef.isBlank() || cleanRef == bibleRef) return
        bibleRef = cleanRef; pendingScreenRef = cleanRef
        _state.update { it.copy(currentBibleRef = cleanRef) }
    }

    fun setChatTranslation(translation: String) {
        val clean = translation.ifBlank { "NKJV" }.uppercase()
        if (clean == chatTranslation) return
        chatTranslation = clean
        _state.update { it.copy(currentTranslation = clean) }
    }

    fun setScreenContext(ref: String, translation: String) {
        val cleanRef = ref.trim()
        if (cleanRef.isNotBlank()) { pendingScreenRef = cleanRef; bibleRef = cleanRef; _state.update { it.copy(currentBibleRef = cleanRef) } }
        if (translation.isNotBlank()) setChatTranslation(translation)
    }

    fun loadChats() {
        viewModelScope.launch {
            val entities = runCatching { withContext(Dispatchers.IO) { bibleDao.getAllChatsSync() } }.getOrDefault(emptyList())
            _state.update { it.copy(chats = entities.map { ChatItem(it.id, it.title, it.ref) }, chatsLoaded = true) }
        }
    }

    fun startNewChat(ref: String, translation: String = chatTranslation) {
        val cleanRef = ref.trim().ifBlank { pendingScreenRef }
        val cleanTrans = translation.ifBlank { "NKJV" }.uppercase()
        val currentId = _state.value.currentChatId
        val currentMsgs = _state.value.messages
        if (currentId != null && currentMsgs.isNotEmpty()) {
            bibleRef = cleanRef; chatTranslation = cleanTrans
            _state.update { it.copy(currentBibleRef = cleanRef, currentTranslation = cleanTrans) }
            return
        }
        if (currentId != null && currentMsgs.isEmpty()) {
            bibleRef = cleanRef; chatTranslation = cleanTrans; suppressRefSave = true
            _state.update { it.copy(currentBibleRef = cleanRef, currentTranslation = cleanTrans, messages = emptyList(), streamingText = "", isLoading = false) }
            suppressRefSave = false
            viewModelScope.launch { runCatching { val e = withContext(Dispatchers.IO) { bibleDao.getChatById(currentId) } ?: return@launch; withContext(Dispatchers.IO) { bibleDao.updateChat(e.copy(ref = cleanRef, title = if (cleanRef.isNotBlank()) cleanRef else "New Chat")) } }; loadChats() }
            return
        }
        bibleRef = cleanRef; chatTranslation = cleanTrans; suppressRefSave = true
        currentCloudId = ""
        _state.update { it.copy(currentChatId = null, messages = emptyList(), streamingText = "", isLoading = false, currentBibleRef = cleanRef, currentTranslation = cleanTrans) }
        suppressRefSave = false
    }

    fun startNewChatForced(ref: String, translation: String = chatTranslation) {
        val cleanRef = ref.trim().ifBlank { pendingScreenRef }
        val cleanTrans = translation.ifBlank { "NKJV" }.uppercase()
        bibleRef = cleanRef; chatTranslation = cleanTrans
        currentCloudId = ""
        _state.update { it.copy(currentChatId = null, messages = emptyList(), streamingText = "", isLoading = false, currentBibleRef = cleanRef, currentTranslation = cleanTrans) }
    }

    fun openChat(chatId: Int) {
        if (_state.value.currentChatId == chatId && _state.value.messages.isNotEmpty()) return
        viewModelScope.launch {
            suppressRefSave = true
            try {
                val entity = runCatching { withContext(Dispatchers.IO) { bibleDao.getChatById(chatId) } }.getOrNull() ?: return@launch
                var cloudId = entity.cloudId
                if (cloudId.isBlank()) {
                    cloudId = UUID.randomUUID().toString()
                    runCatching { withContext(Dispatchers.IO) { bibleDao.updateChat(entity.copy(cloudId = cloudId)) } }
                }
                currentCloudId = cloudId
                val liveRef = when { pendingScreenRef.isNotBlank() -> pendingScreenRef; bibleRef.isNotBlank() -> bibleRef; else -> entity.ref }
                bibleRef = liveRef
                _state.update { it.copy(currentChatId = chatId, messages = msgsMap(chatId), currentBibleRef = liveRef, currentTranslation = chatTranslation, isLoading = false, streamingText = "") }
            } finally { suppressRefSave = false }
        }
    }

    private suspend fun msgsMap(chatId: Int): List<ChatMessage> {
        val msgs = runCatching { withContext(Dispatchers.IO) { bibleDao.getMessagesForChatSync(chatId) } }.getOrDefault(emptyList())
        return msgs.map { m -> ChatMessage(m.id.toString(), m.text, m.isUser, "") }
    }

    fun deleteChat(chatId: Int) {
        viewModelScope.launch {
            val entity = runCatching { withContext(Dispatchers.IO) { bibleDao.getChatById(chatId) } }.getOrNull()
            val cloudIdToDelete = entity?.cloudId?.ifBlank { null } ?: if (chatId == _state.value.currentChatId) currentCloudId.ifBlank { null } else null
            runCatching { withContext(Dispatchers.IO) { bibleDao.deleteMessagesForChat(chatId); bibleDao.deleteChat(chatId) } }
            if (!cloudIdToDelete.isNullOrBlank()) {
                runCatching { syncManager?.deleteChat(cloudIdToDelete) }
            } else {
                runCatching { syncManager?.deleteChat(chatId.toString()) }
            }
            if (chatId == _state.value.currentChatId) currentCloudId = ""
            if (_state.value.currentChatId == chatId) {
                val remaining = runCatching { withContext(Dispatchers.IO) { bibleDao.getAllChatsSync() } }.getOrDefault(emptyList())
                val next = remaining.maxByOrNull { it.createdAt }
                if (next != null) {
                    currentCloudId = next.cloudId
                    _state.update { it.copy(currentChatId = next.id, messages = msgsMap(next.id), currentBibleRef = next.ref) }
                } else {
                    _state.update { it.copy(currentChatId = null, messages = emptyList(), currentBibleRef = pendingScreenRef) }
                }
            }
            loadChats()
        }
    }

    private suspend fun postWorker(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val conn = (URL("$WORKER_BASE$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("x-timezone", java.util.TimeZone.getDefault().id)
            setRequestProperty("x-api-key", "ew_4e99a7f455178c514683b4b8f3d43f779deab7f0f06f427e")
            doOutput = true
            connectTimeout = 15000
            readTimeout = 90000
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val responseCode = conn.responseCode
        val text = if (responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
        val json = if (text.isBlank()) JSONObject() else JSONObject(text)
        if (responseCode !in 200..299) throw Exception(json.optString("error", "Worker $path failed: $responseCode"))
        json
    }

    private fun bitmapToDataUrl(bitmap: Bitmap): String {
        val scaled = if (bitmap.width > 1024 || bitmap.height > 1024) {
            val ratio = minOf(1024f / bitmap.width, 1024f / bitmap.height)
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true)
        } else bitmap
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private suspend fun callWorkerRoute(
        rawQ: String, image: Bitmap?, fileBase64: String?, fileName: String, fileMime: String, attachmentsJson: String = "", pickedModel: String = "Auto"
    ): Triple<String, String, String?> {
        val cleanQ = rawQ.replace("[GENERATE_IMAGE]", "").replace("[EDIT_IMAGE]", "").replace("[CONVERT_DOCUMENT]", "").trim()
        val prompt = cleanQ.ifBlank { "Summarize this document and explain its important points." }
        if (!fileBase64.isNullOrBlank() || attachmentsJson.isNotBlank()) {
            val res = postWorker("/ai/file", JSONObject().apply {
                if (attachmentsJson.isNotBlank()) put("attachments", org.json.JSONArray(attachmentsJson))
                put("fileBase64", fileBase64 ?: "")
                put("fileName", fileName)
                put("fileMime", fileMime)
                put("prompt", prompt)
                put("question", prompt)
                put("model", pickedModel)
            })
            val r = res.optJSONObject("result") ?: res
            directDownloadBase64 = r.optString("downloadBase64", "").takeIf { it.isNotBlank() }
            directDownloadName = r.optString("downloadName", "")
            directDownloadMime = r.optString("downloadMime", "")
            return Triple(r.optString("text", "No readable text was found."), r.optString("provider", "").ifBlank { r.optString("model", "") }, null)
        }
        // FIXED v33.5 - URL-first, Pollinations returns url, Gemini edit returns dataUrl
        if (isImageAction(rawQ)) {
            val body = JSONObject().apply {
                put("prompt", prompt)
                if (image != null) put("image", bitmapToDataUrl(image))
            }
            val res = postWorker("/ai/image", body)
            val r = res.optJSONObject("result") ?: res
            val imgs = r.optJSONArray("images")
            val first = if (imgs != null && imgs.length() > 0) imgs.optJSONObject(0) else null
            val imageValue = when {
                !first?.optString("url", "").isNullOrBlank() -> first!!.optString("url")
                !r.optString("pollinationsUrl", "").isNullOrBlank() -> r.optString("pollinationsUrl")
                !first?.optString("dataUrl", "").isNullOrBlank() -> first!!.optString("dataUrl")
                else -> ""
            }
            val model = r.optString("model", "")
            val provider = r.optString("provider", "").ifBlank { model }
            val text = r.optString("text", "").ifBlank { "Here is your image." }
            return Triple(text, provider, imageValue.ifBlank { null })
        }
        if (isVerifyAction(rawQ)) {
            val res = postWorker("/ai/verify", JSONObject().apply { put("text", cleanQ); put("model", pickedModel) })
            val sb = StringBuilder()
            val verifyText = res.optJSONObject("result")?.optString("text", "")?.trim().orEmpty()
                .replace(Regex("(?i)^\\s*(\\*\\*)?\\s*(verdict\\s*:\\s*)?(not confirmed|partially confirmed|confirmed|disputed|contradicted)\\.?\\s*(\\*\\*)?\\s*"), "")
                .trim()
            if (verifyText.isNotBlank()) sb.append(verifyText) else {
                val results = res.optJSONArray("results")
                if (results != null) for (i in 0 until results.length()) {
                    val assess = (results.optJSONObject(i)?.optString("assessment", "") ?: continue).replace(Regex("(?i)^\\s*(\\*\\*)?\\s*(verdict\\s*:\\s*)?(not confirmed|partially confirmed|confirmed|disputed|contradicted)\\.?\\s*(\\*\\*)?\\s*"), "").trim()
                    if (assess.isNotBlank()) sb.append("$assess\n\n")
                }
            }
            if (sb.length < 30) sb.append("No live sources were found for this claim right now.")
            return Triple(sb.toString().trim(), res.optString("provider", "").ifBlank { res.optString("model", "") }.ifBlank { res.optString("models", "") }, null)
        }
        if (image != null) {
            val res = postWorker("/ai/vision", JSONObject().apply {
                put("image", bitmapToDataUrl(image))
                put("prompt", prompt.ifBlank { "Describe this image accurately." })
            })
            val r = res.optJSONObject("result") ?: res
            return Triple(r.optString("text", "I could not read this image."), r.optString("provider", "").ifBlank { r.optString("model", "gemini") }, null)
        }
        throw IllegalStateException("Not a direct worker route")
    }

    fun send(question: String, ref: String, image: Bitmap?, translation: String, model: String = "Auto", fileBase64: String? = null, fileName: String = "", fileMime: String = "", attachmentsJson: String = "") {
        val q = question.trim()
        if (q.isBlank() && image == null && fileBase64.isNullOrBlank()) return
        if (_state.value.isLoading) return
        val hasImage = image != null
        val useRef = when { ref.isNotBlank() -> ref.trim(); pendingScreenRef.isNotBlank() -> pendingScreenRef; bibleRef.isNotBlank() -> bibleRef; else -> _state.value.currentBibleRef }.trim()
        val useTranslation = translation.ifBlank { chatTranslation }.uppercase()
        val askedTrans = detectAskedTranslation(q) ?: useTranslation
        bibleRef = useRef; pendingScreenRef = useRef; chatTranslation = useTranslation
        _state.update { it.copy(currentBibleRef = useRef, currentTranslation = useTranslation) }
        viewModelScope.launch {
            var chatId = _state.value.currentChatId
            var cloudIdForThisChat = currentCloudId
            if (chatId == null) {
                cloudIdForThisChat = UUID.randomUUID().toString()
                currentCloudId = cloudIdForThisChat
                chatId = runCatching { withContext(Dispatchers.IO) { bibleDao.insertChat(ChatEntity(id = 0, title = if (useRef.isNotBlank()) useRef else "New Chat", ref = useRef, createdAt = System.currentTimeMillis(), cloudId = cloudIdForThisChat)).toInt() } }.getOrDefault(System.currentTimeMillis().toInt())
                _state.update { it.copy(currentChatId = chatId, currentBibleRef = useRef, currentTranslation = useTranslation, isLoading = false, streamingText = "") }
                loadChats()
            } else {
                if (cloudIdForThisChat.isBlank()) {
                    cloudIdForThisChat = UUID.randomUUID().toString()
                    currentCloudId = cloudIdForThisChat
                    val existing = runCatching { withContext(Dispatchers.IO) { bibleDao.getChatById(chatId) } }.getOrNull()
                    if (existing != null) runCatching { withContext(Dispatchers.IO) { bibleDao.updateChat(existing.copy(cloudId = cloudIdForThisChat)) } }
                }
            }
            val finalChatId = chatId ?: return@launch
            val finalCloudId = cloudIdForThisChat
            runCatching { syncManager?.createChat(chatId = finalCloudId, title = if (useRef.isNotBlank()) useRef else "New Chat", bibleRef = useRef, translation = askedTrans) }
            val displayQuestion = when {
                q.startsWith("[GENERATE_IMAGE]") -> q.removePrefix("[GENERATE_IMAGE]").trim().ifBlank { "Generate an image" }
                q.startsWith("[EDIT_IMAGE]") -> q.removePrefix("[EDIT_IMAGE]").trim().ifBlank { "Edit this image" }
                q.startsWith("[CONVERT_DOCUMENT]") -> q.removePrefix("[CONVERT_DOCUMENT]").trim().ifBlank { "Summarize this document" }
                q.startsWith("Generate an image:", ignoreCase = true) -> q.substringAfter(":").trim().ifBlank { "Generate an image" }
                q.startsWith("Generate image:", ignoreCase = true) -> q.substringAfter(":").trim().ifBlank { "Generate an image" }
                q.startsWith("Verify this:", ignoreCase = true) -> q.substringAfter(":").trim().ifBlank { q }
                q.isNotBlank() -> q
                else -> "Describe this image in detail."
            }
            val userMsg = ChatMessage(text = displayQuestion, isUser = true)
            _state.update { it.copy(messages = it.messages + userMsg, isLoading = true, streamingText = "") }
            val userTs = System.currentTimeMillis()
            runCatching { withContext(Dispatchers.IO) { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = displayQuestion, isUser = true, timestamp = userTs)) } }
            runCatching { syncManager?.uploadMessage(finalCloudId, CloudMessage(messageId = "u_$userTs", chatId = finalCloudId, role = "user", text = displayQuestion, bibleRef = useRef, timestamp = userTs)) }
            val localHistory = runCatching { withContext(Dispatchers.IO) { bibleDao.getMessagesForChatSync(finalChatId) } }.getOrDefault(emptyList())
            val cloudHistory = if (finalCloudId.isNotBlank()) {
                runCatching { syncManager?.getMessages(finalCloudId)?.getOrNull() ?: emptyList() }
                    .getOrDefault(emptyList())
                    .map { MessageEntity(chatId = finalChatId, text = it.text, isUser = it.role == "user", timestamp = it.timestamp) }
            } else emptyList()
            val seen = HashSet<Triple<String, Boolean, Long>>((localHistory.size + cloudHistory.size) * 2)
            val merged = ArrayList<MessageEntity>(localHistory.size + cloudHistory.size)
            for (m in localHistory) {
                val k = Triple(m.text, m.isUser, m.timestamp)
                if (seen.add(k)) merged.add(m)
            }
            for (m in cloudHistory) {
                val k = Triple(m.text, m.isUser, m.timestamp)
                if (seen.add(k)) merged.add(m)
            }
            merged.sortBy { it.timestamp }
            val history = if (merged.size > 31) merged.subList(merged.size - 31, merged.size).dropLast(1) else merged.dropLast(1)
            val historyTail = if (history.size > 30) history.takeLast(30) else history
            val questionRef = runCatching { extractVerseRef(q) }.getOrNull()
            val qLower2 = q.lowercase()
            val isThis = qLower2.contains("this passage") || qLower2.contains("this verse") || qLower2.contains("this chapter") || qLower2.contains("explain this") || qLower2.contains("what does this")
            val activeRef = questionRef ?: if (isThis) useRef else ""
            val wantsSources = userWantsSources(q)
            val biblePassage = runCatching { withContext(Dispatchers.IO) { buildBiblePassage(q, useRef, questionRef, askedTrans) } }.getOrDefault("")
            val isImageAction = isImageAction(q)
            val isDirectRoute = !fileBase64.isNullOrBlank() || attachmentsJson.isNotBlank() || isImageAction || isVerifyAction(q) || hasImage
            val resolvedProvider = ""
            val resolvedModel = if (model.isBlank() || model.equals("Auto", ignoreCase = true)) "Auto" else model
            val aiBuilder = StringBuilder(4096)
            var lastEmitAt = 0L
            var lastEmitLen = 0
            var directImageBase64: String? = null
            var directProvider = ""
            try {
                if (isDirectRoute) {
                    val (text, provider, img) = callWorkerRoute(q, image, fileBase64, fileName, fileMime, attachmentsJson, resolvedModel)
                    aiBuilder.append(text)
                    directProvider = provider
                    directImageBase64 = img
                    _state.update { it.copy(streamingText = text) }
                } else {
                    aiRepository.askStreaming(
                        question = q,
                        currentRef = activeRef,
                        history = historyTail,
                        image = null,
                        biblePassage = biblePassage,
                        translation = askedTrans,
                        model = resolvedModel,
                        provider = resolvedProvider,
                        fileBase64 = null,
                        fileName = "",
                        fileMime = ""
                    ).collect { chunk ->
                        if (chunk.isEmpty()) return@collect
                        aiBuilder.append(chunk)
                        val now = System.currentTimeMillis()
                        val len = aiBuilder.length
                        if (now - lastEmitAt >= 90 || len - lastEmitLen >= 400) {
                            lastEmitAt = now
                            lastEmitLen = len
                            val snapshot = aiBuilder.toString()
                            _state.update { it.copy(streamingText = snapshot) }
                        }
                    }
                }
            } catch (e: Exception) { if (aiBuilder.isEmpty()) aiBuilder.append("Sorry, I couldn't get an answer. Please try again.") }
            val cleanText = stripSourcesAndLinks(aiBuilder.toString(), wantsSources)
            val aiText = if (aiRepository.lastThumbnails.isNotBlank() && directImageBase64 == null)
                cleanText + "\n[[EW_THUMBS]]" + aiRepository.lastThumbnails + "[[/EW_THUMBS]]" else cleanText
            val providerName = when {
                directProvider.isNotBlank() -> prettyProviderName(directProvider)
                else -> prettyProviderName(aiRepository.lastProvider)
            }
            val imageOut = directImageBase64 ?: aiRepository.lastImageBase64
            val aiMsg = ChatMessage(text = aiText, isUser = false, provider = providerName, imageBase64 = imageOut, fileBase64 = directDownloadBase64 ?: aiRepository.lastFileBase64, fileName = directDownloadName.ifBlank { aiRepository.lastFileName }, fileMime = directDownloadMime.ifBlank { aiRepository.lastFileMime })
            _state.update { it.copy(messages = it.messages + aiMsg, isLoading = false, streamingText = "") }
            val aiTs = System.currentTimeMillis()
            runCatching { withContext(Dispatchers.IO) { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = aiText, isUser = false, timestamp = aiTs)) } }
            runCatching { syncManager?.uploadMessage(finalCloudId, CloudMessage(messageId = "a_$aiTs", chatId = finalCloudId, role = "assistant", text = aiText, bibleRef = useRef, timestamp = aiTs)) }
            runCatching { val e = withContext(Dispatchers.IO) { bibleDao.getChatById(finalChatId) } ?: return@runCatching; if (e.title == "New Chat" || e.title.isBlank()) withContext(Dispatchers.IO) { bibleDao.updateChat(e.copy(title = displayQuestion.take(50))) } }
            loadChats()
        }
    }

    private fun detectAskedTranslation(question: String): String? {
        val match = TRANSLATION_REGEX.find(question) ?: return null
        val found = match.value.uppercase()
        return if (found in ASKABLE_TRANSLATIONS) found else null
    }

    private suspend fun fetchTranslationFromWorker(translation: String, bookId: Int, chapter: Int): List<BibleTranslationEntity> = withContext(Dispatchers.IO) {
        try {
            val bookCode = bookCodeForId(bookId)
            val urlStr = "$WORKER_BASE/bible/chapter?translation=" + URLEncoder.encode(translation, "UTF-8") +
                "&book=" + URLEncoder.encode(bookCode, "UTF-8") + "&chapter=$chapter"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json, */*")
                setRequestProperty("x-api-key", "ew_4e99a7f455178c514683b4b8f3d43f779deab7f0f06f427e")
                connectTimeout = 10000
                readTimeout = 30000
                instanceFollowRedirects = true
                useCaches = false
            }
            val responseCode = conn.responseCode
            val text = if (responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else return@withContext emptyList()
            if (text.isBlank()) return@withContext emptyList()
            val json = JSONObject(text)
            val chapterData = json.optJSONObject("chapterData") ?: json.optJSONObject("data") ?: json
            val chapterObj = chapterData.optJSONObject("chapter") ?: chapterData
            val arr = chapterObj.optJSONArray("content") ?: chapterObj.optJSONArray("verses")
                ?: chapterData.optJSONArray("verses") ?: json.optJSONArray("verses")
                ?: return@withContext emptyList()
            val out = ArrayList<BibleTranslationEntity>(arr.length())
            for (i in 0 until arr.length()) {
                val v = arr.optJSONObject(i) ?: continue
                if (v.optString("type", "verse") != "verse" && !v.has("number") && !v.has("verse")) continue
                val verseNum = v.optInt("number", v.optInt("verse", v.optInt("verseNumber", v.optInt("verse_number", i + 1))))
                val contentArr = v.optJSONArray("content")
                val verseText = if (contentArr != null) {
                    (0 until contentArr.length()).mapNotNull { j ->
                        val part = contentArr.opt(j)
                        when (part) { is String -> part; is JSONObject -> part.optString("text", ""); else -> null }
                    }.joinToString(" ").replace(Regex("\\s+"), " ").trim()
                } else v.optString("text", v.optString("verseText", v.optString("content", v.optString("verse_text", "")))).trim()
                if (verseNum <= 0 || verseText.isBlank()) continue
                out.add(BibleTranslationEntity(translation = translation, bookId = bookId, chapter = chapter, verse = verseNum, text = verseText))
            }
            out.sortedBy { it.verse }
        } catch (_: Exception) { emptyList() }
    }

    private suspend fun buildOnePassageInTranslation(ref: String, translation: String): String {
        val parsed = runCatching { parseRef(ref) }.getOrNull() ?: return ""
        val (bookId, bookName, chapter, verseFrom, verseTo) = parsed
        val vFrom = verseFrom ?: 1
        val vTo = verseTo ?: verseFrom ?: 200
        var rows = runCatching { bibleDao.getTranslationVersesSync(translation, bookId, chapter) }.getOrDefault(emptyList())
            .filter { it.verse in vFrom..vTo }
        if (rows.isEmpty()) {
            val fetched = fetchTranslationFromWorker(translation, bookId, chapter)
            if (fetched.isNotEmpty()) {
                runCatching { bibleDao.insertTranslationVerses(fetched) }
                rows = runCatching { bibleDao.getTranslationVersesSync(translation, bookId, chapter) }.getOrDefault(emptyList())
                    .filter { it.verse in vFrom..vTo }
            }
        }
        if (rows.isEmpty()) return ""
        val versesRaw = rows.sortedBy { it.verse }.joinToString("\n") { "${it.verse}: ${it.text}" }.take(10000)
        val rangeLabel = if (verseFrom != null) ":$verseFrom${if (verseTo != null && verseTo != verseFrom) "-$verseTo" else ""}" else ""
        return "$bookName $chapter$rangeLabel ($translation)\n$versesRaw".trim()
    }

    private suspend fun buildBiblePassage(question: String, screenRef: String, questionRef: String?, translation: String): String {
        val qLower = question.lowercase().trim()
        val isCompare = qLower.contains("compare") || qLower.contains("difference between") || qLower.contains("differences between") || qLower.contains("vs ") || qLower.contains("versus")
        val isAboutThisPassage = qLower.contains("this passage") || qLower.contains("this verse") || qLower.contains("this chapter") ||
            qLower.contains("what does this") || qLower.contains("explain this") || qLower.contains("summarize this") ||
            qLower.contains("summary of this") || qLower.contains("it mean") || qLower == "explain" || qLower == "explain this" || qLower == "what does it mean"
        val isBibleTopic = isAboutThisPassage || questionRef != null ||
            qLower.contains("bible") || qLower.contains("scripture") || qLower.contains("verse") || qLower.contains("chapter") ||
            qLower.contains("god") || qLower.contains("jesus") || qLower.contains("christ") || qLower.contains("lord") ||
            qLower.contains("prayer") || qLower.contains("psalm") || qLower.contains("gospel") ||
            qLower.contains("nkjv") || qLower.contains("niv") || qLower.contains("esv") || qLower.contains("csb") || qLower.contains("kjv")
        if (!isBibleTopic && !isCompare) return ""
        val askedTranslation = translation.ifBlank { "NKJV" }.uppercase()
        return runCatching {
            val sb = StringBuilder(12000)
            val allRefs = extractAllVerseRefs(question)
            val useOtherTranslation = askedTranslation != "NKJV"
            if (isAboutThisPassage && screenRef.isNotBlank()) {
                val b = if (useOtherTranslation) runCatching { buildOnePassageInTranslation(screenRef, askedTranslation) }.getOrDefault("")
                else runCatching { buildOnePassage(screenRef, "NKJV") }.getOrDefault("")
                if (b.isNotBlank()) sb.append(b).append("\n\n")
            } else if (allRefs.isNotEmpty()) {
                for (ref in allRefs.take(3)) {
                    val b = if (useOtherTranslation) runCatching { buildOnePassageInTranslation(ref, askedTranslation) }.getOrDefault("")
                    else runCatching { buildOnePassage(ref, "NKJV") }.getOrDefault("")
                    if (b.isNotBlank()) sb.append(b).append("\n\n")
                }
            } else if (isBibleTopic) {
                val searched = runCatching { searchBibleByKeywords(question) }.getOrDefault("")
                if (searched.isNotBlank()) sb.append(searched).append("\n\n")
            }
            sb.toString().trim()
        }.getOrDefault("")
    }

    private suspend fun buildOnePassage(ref: String, requestedTranslation: String): String {
        val parsed = runCatching { parseRef(ref) }.getOrNull() ?: return ""
        val (bookId, bookName, chapter, verseFrom, verseTo) = parsed
        return runCatching {
            val vFrom = verseFrom ?: 1
            val vTo = verseTo ?: verseFrom ?: 200
            val rows = bibleDao.getVerseRange(bookId, chapter, vFrom, vTo)
            if (rows.isEmpty()) return@runCatching ""
            val versesRaw = rows.sortedBy { it.verse }.joinToString("\n") { "${it.verse}: ${it.text}" }.take(10000)
            if (versesRaw.isBlank()) return@runCatching ""
            val summaryRow = rows.firstOrNull { it.verse == 1 }?.takeIf { !it.summary.isNullOrBlank() } ?: rows.firstOrNull { !it.summary.isNullOrBlank() }
            val direct = runCatching { bibleDao.getVerse(bookId, chapter, 1) }.getOrNull()
            val summarySource = if (!direct?.summary.isNullOrBlank()) direct else summaryRow
            val summaryText = if (summarySource?.summary != null) {
                "Summary: ${summarySource.summary}\nWhat happened: ${summarySource.whatHappened ?: ""}\nApplication: ${summarySource.application ?: ""}"
            } else ""
            val rangeLabel = if (verseFrom != null) ":$verseFrom${if (verseTo != null && verseTo != verseFrom) "-$verseTo" else ""}" else ""
            """$bookName $chapter$rangeLabel ($requestedTranslation)
$versesRaw
$summaryText""".trimIndent()
        }.getOrDefault("")
    }

    private suspend fun searchBibleByKeywords(question: String): String {
        val stop = setOf("what","does","the","bible","say","about","explain","mean","means","how","why","who","is","are","was","were","in","on","of","to","for","and","a","an","this","that","please","tell","me")
        val keywords = question.lowercase().replace(NON_ALNUM_REGEX, " ").split(" ").filter { it.length > 3 && it !in stop }.distinct().take(2)
        if (keywords.isEmpty()) return ""
        val keyword = keywords[0]
        val rows = runCatching { bibleDao.searchVerses(keyword) }.getOrDefault(emptyList())
        if (rows.isEmpty()) return ""
        val top = rows.take(8)
        val sb = StringBuilder(4000)
        sb.append("Relevant verses from local BIBLE DB (NKJV ONLY, found by searching for \"$keyword\"):\n")
        for (row in top) {
            val bookName = runCatching { BookCatalog.name(row.bookId) }.getOrDefault("Book ${row.bookId}")
            sb.append("$bookName ${row.chapter}:${row.verse}: ${row.text}\n")
        }
        return sb.toString()
    }

    private fun stripHtml(html: String): String {
        if (html.isBlank()) return ""
        return html.replace(BR_REGEX, "\n").replace(BLOCK_END_REGEX, "\n").replace(TAG_REGEX, " ").replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace(WS_REGEX, " ").trim()
    }

    private data class ParsedRef(val bookId: Int, val bookName: String, val chapter: Int, val verseFrom: Int?, val verseTo: Int?)

    private fun extractVerseRef(text: String): String? {
        return extractAllVerseRefs(text).firstOrNull()
    }

    private fun extractAllVerseRefs(text: String): List<String> {
        val out = ArrayList<String>()
        val matches = VERSE_REF_REGEX.findAll(text)
        for (m in matches) {
            val prefix = m.groups[1]?.value?.trim()
            val nameRaw = m.groups[2]?.value ?: continue
            if (nameRaw.lowercase() in BAD_BOOK_NAMES) continue
            val chapter = m.groups[3]?.value ?: continue
            val verse = m.groups[4]?.value
            val verseTo = m.groups[5]?.value
            val bookPart = if (!prefix.isNullOrBlank()) "$prefix $nameRaw" else nameRaw
            if (!runCatching { BookCatalog.id(bookPart); true }.getOrDefault(false)) continue
            val ref = if (verse != null) {
                if (verseTo != null && verseTo != verse) "$bookPart $chapter:$verse-$verseTo" else "$bookPart $chapter:$verse"
            } else "$bookPart $chapter"
            if (ref !in out) out.add(ref)
        }
        return out
    }

    private fun parseRef(ref: String): ParsedRef? {
        val cleaned = ref.trim().replace(CHAPTER_WORD_REGEX, " ").replace(VERSE_WORD_REGEX, " ").replace(WS_REGEX, " ").trim()
        if (cleaned.isBlank()) return null
        val m = PARSE_REF_REGEX.find(cleaned) ?: return null
        val prefix = m.groups[1]?.value; val nameRaw = (if (prefix != null) "$prefix ${m.groups[2]?.value}" else m.groups[2]?.value) ?: return null
        if (nameRaw.lowercase() in BAD_BOOK_NAMES) return null
        val chapter = m.groups[3]?.value?.toIntOrNull() ?: return null; val verseFrom = m.groups[4]?.value?.toIntOrNull(); val verseTo = m.groups[5]?.value?.toIntOrNull()
        val bookId = runCatching { BookCatalog.id(nameRaw) }.getOrNull() ?: return null
        return ParsedRef(bookId, BookCatalog.name(bookId), chapter, verseFrom, verseTo)
    }
}
