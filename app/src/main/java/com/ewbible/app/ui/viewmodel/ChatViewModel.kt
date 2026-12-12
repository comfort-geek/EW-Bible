package com.ewbible.app.ui.viewmodel

import android.graphics.Bitmap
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

    // Live models from Worker GET /models (GitHub models.json). Companion = FALLBACK only.
    var liveModelsVersion: Int = MODELS_VERSION
        private set
    private var liveGeminiModels: List<String> = GEMINI_MODELS
    private var liveGroqModels: List<String> = GROQ_MODELS
    private var liveOpenRouterModels: List<String> = OPENROUTER_MODELS
    private var liveDefaultGemini: String = DEFAULT_GEMINI
    private var liveDefaultGroq: String = DEFAULT_GROQ
    private var liveDefaultOpenRouter: String = DEFAULT_OPENROUTER
    private var liveTextPriority: List<String> = TEXT_PRIORITY
    private var liveImagePriority: List<String> = IMAGE_PRIORITY

    private fun jsonStringList(arr: org.json.JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) { val s = arr.optString(i, "").trim(); if (s.isNotEmpty()) out.add(s) }
        return out
    }
    suspend fun refreshModelsFromWorker(): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$WORKER_BASE/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json, */*")
                setRequestProperty("X-App-Id", "ew-bible-v1")
                connectTimeout = 10000; readTimeout = 8000
                instanceFollowRedirects = true; useCaches = false
            }
            if (conn.responseCode !in 200..299) return false
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (text.isBlank()) return false
            val json = JSONObject(text)
            val config = if (json.has("config")) json.optJSONObject("config") else json
            if (config == null) return false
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
            val mv = config.optInt("modelsVersion", -1); if (mv > 0) liveModelsVersion = mv
            true
        } catch (_: Exception) { false } finally { runCatching { conn?.disconnect() } }
    }

    private val WORKER_BASE = "https://ewbible.comfortcha34.workers.dev"
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 17; Pixel 11 Pro Build/CP4A.261205.008.B2) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.58 Mobile Safari/537.36"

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
    }

    private fun preferredProvider(hasImage: Boolean): String {
        return if (hasImage) liveImagePriority.firstOrNull() ?: "gemini" else liveTextPriority.firstOrNull() ?: "groq"
    }

    private fun defaultModelFor(provider: String): String {
        return when (provider.lowercase()) {
            "gemini" -> liveDefaultGemini
            "groq" -> liveDefaultGroq
            "openrouter" -> liveDefaultOpenRouter
            else -> liveDefaultGroq
        }
    }

    private fun modelFor(provider: String, index: Int): String {
        val list = when (provider.lowercase()) {
            "gemini" -> liveGeminiModels
            "groq" -> liveGroqModels
            "openrouter" -> liveOpenRouterModels
            else -> liveGroqModels
        }
        return list.getOrElse(index) { list.firstOrNull() ?: liveDefaultGroq }
    }

    private fun prettyProviderName(provider: String): String {
        val lower = provider.lowercase()
        return when {
            "gemini" in lower -> "Gemini"
            "groq" in lower -> "Groq"
            "openai/gpt-oss" in lower -> "Groq"
            "qwen" in lower -> "Groq"
            "gpt-oss" in lower -> "Groq"
            "openrouter" in lower -> "OpenRouter"
            "nvidia" in lower -> "OpenRouter"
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

    fun send(question: String, ref: String, image: Bitmap?, translation: String, model: String = "Auto") {
        val q = question.trim()
        if (q.isBlank() && image == null) return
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
            val displayQuestion = if (q.isNotBlank()) q else "Describe this image in detail."
            val userMsg = ChatMessage(text = displayQuestion, isUser = true)
            _state.update { it.copy(messages = it.messages + userMsg, isLoading = true, streamingText = "") }
            val userTs = System.currentTimeMillis()
            runCatching { withContext(Dispatchers.IO) { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = displayQuestion, isUser = true, timestamp = userTs)) } }
            runCatching { syncManager?.uploadMessage(finalCloudId, CloudMessage(messageId = "u_$userTs", chatId = finalCloudId, role = "user", text = displayQuestion, bibleRef = useRef, timestamp = userTs)) }
            val localHistory = runCatching { withContext(Dispatchers.IO) { bibleDao.getMessagesForChatSync(finalChatId) } }.getOrDefault(emptyList())
            val cloudHistory = if (finalCloudId.isNotBlank()) {
                runCatching { syncManager?.getMessages(finalCloudId)?.getOrNull() ?: emptyList() }
                    .getOrDefault(emptyList())
                    .map {
                        MessageEntity(
                            chatId = finalChatId,
                            text = it.text,
                            isUser = it.role == "user",
                            timestamp = it.timestamp
                        )
                    }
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
            val resolvedModel = if (model.isBlank() || model.equals("Auto", ignoreCase = true)) {
                val p = preferredProvider(hasImage)
                defaultModelFor(p)
            } else model
            val aiBuilder = StringBuilder(4096)
            var lastEmitAt = 0L
            var lastEmitLen = 0
            try {
                aiRepository.askStreaming(question = q, currentRef = activeRef, history = historyTail, image = image, biblePassage = biblePassage, translation = askedTrans, model = resolvedModel).collect { chunk ->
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
            } catch (e: Exception) { if (aiBuilder.isEmpty()) aiBuilder.append("Sorry, I couldn't get an answer. Please try again.") }
            val aiText = stripSourcesAndLinks(aiBuilder.toString(), wantsSources)
            val aiMsg = ChatMessage(text = aiText, isUser = false, provider = prettyProviderName(aiRepository.lastProvider), imageBase64 = aiRepository.lastImageBase64, fileBase64 = aiRepository.lastFileBase64, fileName = aiRepository.lastFileName, fileMime = aiRepository.lastFileMime)
            val finalAiMsg = if ((q.startsWith("[GENERATE_IMAGE]") || q.startsWith("[EDIT_IMAGE]")) && aiMsg.imageBase64.isNullOrBlank() && aiMsg.fileBase64.isNullOrBlank() && !aiText.contains("image", ignoreCase = true)) {
                aiMsg.copy(text = aiText + "\n\n[Note: Worker did not return an image. Worker must implement /ai/image for [GENERATE_IMAGE] / [EDIT_IMAGE].]")
            } else aiMsg
            _state.update { it.copy(messages = it.messages + finalAiMsg, isLoading = false, streamingText = "") }
            val aiTs = System.currentTimeMillis()
            runCatching { withContext(Dispatchers.IO) { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = aiText, isUser = false, timestamp = aiTs)) } }
            runCatching { syncManager?.uploadMessage(finalCloudId, CloudMessage(messageId = "a_$aiTs", chatId = finalCloudId, role = "assistant", text = aiText, bibleRef = useRef, timestamp = aiTs)) }
            runCatching { val e = withContext(Dispatchers.IO) { bibleDao.getChatById(finalChatId) } ?: return@runCatching; if (e.title == "New Chat" || e.title.isBlank()) withContext(Dispatchers.IO) { bibleDao.updateChat(e.copy(title = q.take(50))) } }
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
            val bookName = BookCatalog.name(bookId)
            val urlStr = "$WORKER_BASE/bible/chapter?book=" + URLEncoder.encode(bookName, "UTF-8") +
                "&bookId=$bookId&chapter=$chapter&translation=${URLEncoder.encode(translation, "UTF-8")}"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json, */*")
                setRequestProperty("X-App-Id", "ew-bible-v1")
                connectTimeout = 10000
                readTimeout = 30000
                instanceFollowRedirects = true
                useCaches = false
            }
            val code = conn.responseCode
            val text = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else return@withContext emptyList()
            if (text.isBlank()) return@withContext emptyList()
            val json = JSONObject(text)
            val result = if (json.has("result")) json.optJSONObject("result") else json
            val arr = when {
                result?.has("verses") == true -> result.optJSONArray("verses")
                json.has("verses") -> json.optJSONArray("verses")
                else -> null
            } ?: return@withContext emptyList()
            val out = ArrayList<BibleTranslationEntity>(arr.length())
            for (i in 0 until arr.length()) {
                val v = arr.optJSONObject(i) ?: continue
                val verseNum = v.optInt("verse", v.optInt("verseNumber", i + 1))
                val verseText = v.optString("text", v.optString("verseText", "")).trim()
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
