package com.ewbible.app.ui.viewmodel

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.entity.ChatEntity
import com.ewbible.app.data.entity.MessageEntity
import com.ewbible.app.data.sync.SyncManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    // REMOVED: availableModels / selectedModel - no picker, always Auto, Worker decides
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

    // Provider only - matches Worker: Groq / Gemini / OpenRouter
    // Worker /ai/vision fallback: Gemini (gemini-4-hydrogen) -> Groq Qwen (qwen/qwen3.8-27b)
    // Worker returns provider + fallback field, repo exposes lastProvider, we just display it.
    // Do NOT do fallback here - Worker already does it in 1 call.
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
        viewModelScope.launch { loadChats(); restoreLastChat() }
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

    // REMOVED: refreshModels(), prettyLabel(), toWorkerModel(), providerForModel(), setSelectedModel()
    // No picker - App is always Auto, Worker uses priority GPT -> Gemini -> OpenRouter for text,
    // Gemini -> Qwen for vision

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
        _state.update { it.copy(currentChatId = null, messages = emptyList(), streamingText = "", isLoading = false, currentBibleRef = cleanRef, currentTranslation = cleanTrans) }
        suppressRefSave = false
    }

    fun startNewChatForced(ref: String, translation: String = chatTranslation) {
        val cleanRef = ref.trim().ifBlank { pendingScreenRef }
        val cleanTrans = translation.ifBlank { "NKJV" }.uppercase()
        bibleRef = cleanRef; chatTranslation = cleanTrans
        _state.update { it.copy(currentChatId = null, messages = emptyList(), streamingText = "", isLoading = false, currentBibleRef = cleanRef, currentTranslation = cleanTrans) }
    }

    fun openChat(chatId: Int) {
        if (_state.value.currentChatId == chatId && _state.value.messages.isNotEmpty()) return
        viewModelScope.launch {
            suppressRefSave = true
            try {
                val entity = runCatching { bibleDao.getChatById(chatId) }.getOrNull() ?: return@launch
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
            runCatching { bibleDao.deleteMessagesForChat(chatId); bibleDao.deleteChat(chatId) }
            if (_state.value.currentChatId == chatId) {
                val remaining = runCatching { bibleDao.getAllChatsSync() }.getOrDefault(emptyList())
                val next = remaining.maxByOrNull { it.createdAt }
                if (next != null) {
                    _state.update { it.copy(currentChatId = next.id, messages = msgsMap(next.id), currentBibleRef = next.ref) }
                } else {
                    _state.update { it.copy(currentChatId = null, messages = emptyList(), currentBibleRef = pendingScreenRef) }
                }
            }
            loadChats()
        }
    }

    // FIXED: Added model param to match AiChatScreen call: viewModel.send(..., model = "Auto")
    // Model is ignored - Worker decides: /ai/text = GPT first, /ai/vision = Gemini -> Qwen fallback
    fun send(question: String, ref: String, image: Bitmap?, translation: String, model: String = "Auto") {
        val q = question.trim()
        // Allow image-only send (question can be blank if image present) - matches Screen logic
        if (q.isBlank() && image == null) return
        if (_state.value.isLoading) return
        val useRef = when { ref.isNotBlank() -> ref.trim(); pendingScreenRef.isNotBlank() -> pendingScreenRef; bibleRef.isNotBlank() -> bibleRef; else -> _state.value.currentBibleRef }.trim()
        val useTranslation = translation.ifBlank { chatTranslation }.uppercase()
        bibleRef = useRef; pendingScreenRef = useRef; chatTranslation = useTranslation
        _state.update { it.copy(currentBibleRef = useRef, currentTranslation = useTranslation) }
        viewModelScope.launch {
            var chatId = _state.value.currentChatId
            if (chatId == null) {
                chatId = runCatching { bibleDao.insertChat(ChatEntity(id = 0, title = if (useRef.isNotBlank()) useRef else "New Chat", ref = useRef, createdAt = System.currentTimeMillis())).toInt() }.getOrDefault(System.currentTimeMillis().toInt())
                _state.update { it.copy(currentChatId = chatId, currentBibleRef = useRef, currentTranslation = useTranslation, isLoading = false, streamingText = "") }
                loadChats()
            }
            val finalChatId = chatId ?: return@launch
            val displayQuestion = if (q.isNotBlank()) q else "Describe this image in detail."
            val userMsg = ChatMessage(text = displayQuestion, isUser = true)
            _state.update { it.copy(messages = it.messages + userMsg, isLoading = true, streamingText = "") }
            runCatching { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = displayQuestion, isUser = true, timestamp = System.currentTimeMillis())) }
            val allHistory = runCatching { bibleDao.getMessagesForChatSync(finalChatId) }.getOrDefault(emptyList())
            val history = allHistory.dropLast(1).takeLast(8)
            val questionRef = runCatching { extractVerseRef(q) }.getOrNull()
            val qLower2 = q.lowercase()
            val isThis = qLower2.contains("this passage") || qLower2.contains("this verse") || qLower2.contains("this chapter") || qLower2.contains("explain this") || qLower2.contains("what does this")
            val activeRef = questionRef ?: if (isThis) useRef else ""
            val wantsSources = userWantsSources(q)
            val biblePassage = runCatching { buildBiblePassage(q, useRef, questionRef, useTranslation) }.getOrDefault("")
            val aiBuilder = StringBuilder()
            try {
                // Always Auto - no model / provider sent, Worker uses priority
                // Text: POST /ai/text (GPT first) | Image: POST /ai/vision (Gemini -> Qwen fallback, 1 call)
                aiRepository.askStreaming(question = q, currentRef = activeRef, history = history, image = image, biblePassage = biblePassage, translation = useTranslation).collect { chunk ->
                    if (chunk.isNotEmpty()) {
                        aiBuilder.append(chunk)
                        val cleanStreaming = stripSourcesAndLinks(aiBuilder.toString(), wantsSources)
                        _state.update { it.copy(streamingText = cleanStreaming) }
                    }
                }
            } catch (e: Exception) { if (aiBuilder.isEmpty()) aiBuilder.append("Sorry, I couldn't get an answer. Please try again.") }
            val aiText = stripSourcesAndLinks(aiBuilder.toString(), wantsSources)
            // Provider only: Groq / Gemini / OpenRouter - from Worker result.provider
            // If vision fallback happened, Worker returns provider=groq, model=qwen/qwen3.8-27b, fallback=qwen
            val aiMsg = ChatMessage(text = aiText, isUser = false, provider = prettyProviderName(aiRepository.lastProvider))
            _state.update { it.copy(messages = it.messages + aiMsg, isLoading = false, streamingText = "") }
            runCatching { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = aiText, isUser = false, timestamp = System.currentTimeMillis())) }
            runCatching { val e = bibleDao.getChatById(finalChatId) ?: return@runCatching; if (e.title == "New Chat" || e.title.isBlank()) bibleDao.updateChat(e.copy(title = q.take(50))) }
            loadChats()
        }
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

        return runCatching {
            val sb = StringBuilder()
            val allRefs = extractAllVerseRefs(question)
            if (isAboutThisPassage && screenRef.isNotBlank()) {
                val b = runCatching { buildOnePassage(screenRef, "NKJV") }.getOrDefault("")
                if (b.isNotBlank()) sb.append(b).append("\n\n")
            } else if (allRefs.isNotEmpty()) {
                for (ref in allRefs.take(3)) {
                    val b = runCatching { buildOnePassage(ref, "NKJV") }.getOrDefault("")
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