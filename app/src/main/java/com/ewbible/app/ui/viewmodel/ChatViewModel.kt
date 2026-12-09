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

private val ASKABLE_TRANSLATIONS = listOf("NKJV", "KJV", "ESV", "NIV", "CSB", "NLT", "NASB")
private val TRANSLATION_REGEX = Regex("""\b(NKJV|KJV|ESV|NIV|CSB|NLT|NASB)\b""", RegexOption.IGNORE_CASE)

data class ChatMessage(
    val id: String = System.currentTimeMillis().toString() + "_" + (0..99999).random(),
    val text: String,
    val isUser: Boolean,
    val provider: String = ""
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
    // FIX: cloudId - UUID, unique across phones. Local id can collide (both phones make id=5), cloudId never collides.
    private var currentCloudId: String = ""

    private val WORKER_BASE = "https://ewbible.comfortcha34.workers.dev"
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android 17; Pixel 11 Pro Build/CP4A.261205.008.B2) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.58 Mobile Safari/537.36"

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
        viewModelScope.launch { loadChats(); restoreLastChat(); syncChatsFromCloud() }
    }

    // SYNC A: Download by cloudId, NOT local id. Two phones can both have local id=5, cloudId never collides.
    fun syncChatsFromCloud() {
        val mgr = syncManager ?: return
        viewModelScope.launch {
            val cloudChats = mgr.getChatList().getOrNull() ?: return@launch
            val localChats = runCatching { bibleDao.getAllChatsSync() }.getOrDefault(emptyList())
            val byCloudId = localChats.associateBy { it.cloudId }.filterKeys { it.isNotBlank() }
            val byLocalId = localChats.associateBy { it.id }

            for (cloud in cloudChats) {
                if (cloud.chatId.isBlank()) continue
                val existing = byCloudId[cloud.chatId]
                val localId: Int
                if (existing != null) {
                    localId = existing.id
                } else {
                    // New chat from other phone -> new local id, keep its cloudId
                    // Also handle old chats that were uploaded with local id as cloudId (before fix):
                    // if a local chat has id == cloud.chatId.toInt() and cloudId == "", treat it as same chat, assign cloudId
                    val legacy = byLocalId[cloud.chatId.toIntOrNull()]
                    if (legacy != null && legacy.cloudId.isBlank()) {
                        runCatching { bibleDao.updateChat(legacy.copy(cloudId = cloud.chatId)) }
                        localId = legacy.id
                    } else {
                        localId = runCatching {
                            bibleDao.insertChat(ChatEntity(
                                id = 0, // let Room assign, don't force cloudId into local id
                                title = cloud.title.ifBlank { cloud.bibleRef.ifBlank { "New Chat" } },
                                ref = cloud.bibleRef,
                                createdAt = cloud.createdAt,
                                cloudId = cloud.chatId
                            )).toInt()
                        }.getOrDefault(-1)
                        if (localId == -1) continue
                    }
                }
                val cloudMsgs = mgr.getMessages(cloud.chatId).getOrNull() ?: continue
                val localMsgs = runCatching { bibleDao.getMessagesForChatSync(localId) }.getOrDefault(emptyList())
                val localSet = localMsgs.map { it.text to it.isUser }.toSet()
                for (cm in cloudMsgs) {
                    val isUser = cm.role == "user"
                    if ((cm.text to isUser) !in localSet) {
                        runCatching {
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
        val entities = runCatching { bibleDao.getAllChatsSync() }.getOrDefault(emptyList())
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
        var out = text
        out = MARKDOWN_LINK_REGEX.replace(out, "$1")
        out = URL_REGEX.replace(out, "")
        out = WWW_REGEX.replace(out, "")
        val lines = out.lines()
        val cutAt = lines.indexOfFirst { SOURCE_LINE_REGEX.matches(it.trim()) }
        if (cutAt >= 0) out = lines.subList(0, cutAt).joinToString("\n")
        out = out.replace(Regex("""(?i)\s*\(?\s*sources?\s*:\s*[^)\n]*\)?"""), "")
        out = out.replace(Regex("""\(\s*\)"""), "")
        out = out.replace(Regex("""[ \t]+"""), " ")
        out = out.replace(Regex("""\n{3,}"""), "\n\n")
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
            val entities = runCatching { bibleDao.getAllChatsSync() }.getOrDefault(emptyList())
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
            viewModelScope.launch { runCatching { val e = bibleDao.getChatById(currentId) ?: return@launch; bibleDao.updateChat(e.copy(ref = cleanRef, title = if (cleanRef.isNotBlank()) cleanRef else "New Chat")) }; loadChats() }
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
                val entity = runCatching { bibleDao.getChatById(chatId) }.getOrNull() ?: return@launch
                // FIX: if old chat has no cloudId, generate one now so it can sync without colliding
                var cloudId = entity.cloudId
                if (cloudId.isBlank()) {
                    cloudId = UUID.randomUUID().toString()
                    runCatching { bibleDao.updateChat(entity.copy(cloudId = cloudId)) }
                }
                currentCloudId = cloudId
                val liveRef = when { pendingScreenRef.isNotBlank() -> pendingScreenRef; bibleRef.isNotBlank() -> bibleRef; else -> entity.ref }
                bibleRef = liveRef
                _state.update { it.copy(currentChatId = chatId, messages = msgsMap(chatId), currentBibleRef = liveRef, currentTranslation = chatTranslation, isLoading = false, streamingText = "") }
            } finally { suppressRefSave = false }
        }
    }
    private suspend fun msgsMap(chatId: Int): List<ChatMessage> {
        val msgs = runCatching { bibleDao.getMessagesForChatSync(chatId) }.getOrDefault(emptyList())
        return msgs.map { m -> ChatMessage(m.id.toString(), m.text, m.isUser, "") }
    }
    fun deleteChat(chatId: Int) {
        viewModelScope.launch {
            val entity = runCatching { bibleDao.getChatById(chatId) }.getOrNull()
            val cloudIdToDelete = entity?.cloudId?.ifBlank { null } ?: if (chatId == _state.value.currentChatId) currentCloudId.ifBlank { null } else null
            runCatching { bibleDao.deleteMessagesForChat(chatId); bibleDao.deleteChat(chatId) }
            // SYNC A: delete cloud by cloudId, not local id
            if (!cloudIdToDelete.isNullOrBlank()) {
                runCatching { syncManager?.deleteChat(cloudIdToDelete) }
            } else {
                // Legacy fallback: old chats uploaded with local id as cloudId
                runCatching { syncManager?.deleteChat(chatId.toString()) }
            }
            if (chatId == _state.value.currentChatId) currentCloudId = ""
            if (_state.value.currentChatId == chatId) {
                val remaining = runCatching { bibleDao.getAllChatsSync() }.getOrDefault(emptyList())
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
        val useRef = when { ref.isNotBlank() -> ref.trim(); pendingScreenRef.isNotBlank() -> pendingScreenRef; bibleRef.isNotBlank() -> bibleRef; else -> _state.value.currentBibleRef }.trim()
        val useTranslation = translation.ifBlank { chatTranslation }.uppercase()
        val askedTrans = detectAskedTranslation(q) ?: useTranslation
        bibleRef = useRef; pendingScreenRef = useRef; chatTranslation = useTranslation
        _state.update { it.copy(currentBibleRef = useRef, currentTranslation = useTranslation) }
        viewModelScope.launch {
            var chatId = _state.value.currentChatId
            var cloudIdForThisChat = currentCloudId
            if (chatId == null) {
                // FIX: new chat gets a UUID cloudId, never reuses local id
                cloudIdForThisChat = UUID.randomUUID().toString()
                currentCloudId = cloudIdForThisChat
                chatId = runCatching { bibleDao.insertChat(ChatEntity(id = 0, title = if (useRef.isNotBlank()) useRef else "New Chat", ref = useRef, createdAt = System.currentTimeMillis(), cloudId = cloudIdForThisChat)).toInt() }.getOrDefault(System.currentTimeMillis().toInt())
                _state.update { it.copy(currentChatId = chatId, currentBibleRef = useRef, currentTranslation = useTranslation, isLoading = false, streamingText = "") }
                loadChats()
            } else {
                // Existing chat with no cloudId (old chat) -> generate one now
                if (cloudIdForThisChat.isBlank()) {
                    cloudIdForThisChat = UUID.randomUUID().toString()
                    currentCloudId = cloudIdForThisChat
                    val existing = runCatching { bibleDao.getChatById(chatId) }.getOrNull()
                    if (existing != null) runCatching { bibleDao.updateChat(existing.copy(cloudId = cloudIdForThisChat)) }
                }
            }
            val finalChatId = chatId ?: return@launch
            val finalCloudId = cloudIdForThisChat
            // SYNC A: upload chat by cloudId
            runCatching { syncManager?.createChat(chatId = finalCloudId, title = if (useRef.isNotBlank()) useRef else "New Chat", bibleRef = useRef, translation = askedTrans) }
            val displayQuestion = if (q.isNotBlank()) q else "Describe this image in detail."
            val userMsg = ChatMessage(text = displayQuestion, isUser = true)
            _state.update { it.copy(messages = it.messages + userMsg, isLoading = true, streamingText = "") }
            val userTs = System.currentTimeMillis()
            runCatching { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = displayQuestion, isUser = true, timestamp = userTs)) }
            runCatching { syncManager?.uploadMessage(finalCloudId, CloudMessage(messageId = "u_$userTs", chatId = finalCloudId, role = "user", text = displayQuestion, bibleRef = useRef, timestamp = userTs)) }
            val allHistory = runCatching { bibleDao.getMessagesForChatSync(finalChatId) }.getOrDefault(emptyList())
            val history = allHistory.dropLast(1).takeLast(8)
            val questionRef = runCatching { extractVerseRef(q) }.getOrNull()
            val qLower2 = q.lowercase()
            val isThis = qLower2.contains("this passage") || qLower2.contains("this verse") || qLower2.contains("this chapter") || qLower2.contains("explain this") || qLower2.contains("what does this")
            val activeRef = questionRef ?: if (isThis) useRef else ""
            val wantsSources = userWantsSources(q)
            val biblePassage = runCatching { buildBiblePassage(q, useRef, questionRef, askedTrans) }.getOrDefault("")
            val aiBuilder = StringBuilder()
            try {
                aiRepository.askStreaming(question = q, currentRef = activeRef, history = history, image = image, biblePassage = biblePassage, translation = askedTrans).collect { chunk ->
                    if (chunk.isNotEmpty()) {
                        aiBuilder.append(chunk)
                        val cleanStreaming = stripSourcesAndLinks(aiBuilder.toString(), wantsSources)
                        _state.update { it.copy(streamingText = cleanStreaming) }
                    }
                }
            } catch (e: Exception) { if (aiBuilder.isEmpty()) aiBuilder.append("Sorry, I couldn't get an answer. Please try again.") }
            val aiText = stripSourcesAndLinks(aiBuilder.toString(), wantsSources)
            val aiMsg = ChatMessage(text = aiText, isUser = false, provider = prettyProviderName(aiRepository.lastProvider))
            _state.update { it.copy(messages = it.messages + aiMsg, isLoading = false, streamingText = "") }
            val aiTs = System.currentTimeMillis()
            runCatching { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = aiText, isUser = false, timestamp = aiTs)) }
            runCatching { syncManager?.uploadMessage(finalCloudId, CloudMessage(messageId = "a_$aiTs", chatId = finalCloudId, role = "assistant", text = aiText, bibleRef = useRef, timestamp = aiTs)) }
            runCatching { val e = bibleDao.getChatById(finalChatId) ?: return@runCatching; if (e.title == "New Chat" || e.title.isBlank()) bibleDao.updateChat(e.copy(title = q.take(50))) }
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
            val out = mutableListOf<BibleTranslationEntity>()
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
            val sb = StringBuilder()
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
        val keywords = question.lowercase().replace(Regex("[^a-z0-9 ]"), " ").split(" ").filter { it.length > 3 && it !in stop }.distinct().take(2)
        if (keywords.isEmpty()) return ""
        val keyword = keywords[0]
        val rows = runCatching { bibleDao.searchVerses(keyword) }.getOrDefault(emptyList())
        if (rows.isEmpty()) return ""
        val top = rows.take(8)
        val sb = StringBuilder()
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
        val out = mutableListOf<String>()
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
        val cleaned = ref.trim().replace(Regex("(?i)\\bchapter\\b"), " ").replace(Regex("(?i)\\bverse\\b"), " ").replace(WS_REGEX, " ").trim()
        if (cleaned.isBlank()) return null
        val m = PARSE_REF_REGEX.find(cleaned) ?: return null
        val prefix = m.groups[1]?.value; val nameRaw = (if (prefix != null) "$prefix ${m.groups[2]?.value}" else m.groups[2]?.value) ?: return null
        if (nameRaw.lowercase() in BAD_BOOK_NAMES) return null
        val chapter = m.groups[3]?.value?.toIntOrNull() ?: return null; val verseFrom = m.groups[4]?.value?.toIntOrNull(); val verseTo = m.groups[5]?.value?.toIntOrNull()
        val bookId = runCatching { BookCatalog.id(nameRaw) }.getOrNull() ?: return null
        return ParsedRef(bookId, BookCatalog.name(bookId), chapter, verseFrom, verseTo)
    }
}