package com.ewbible.app.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.util.CommentaryHelper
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

// FREE FORMAT - AI decides how to explain, not a locked template
private const val FORMAT_RULE = """
Be natural, not a template. Do NOT always use the same structure, same headings, or same order.
Choose the best way to explain THIS question. Vary your style. Sometimes tell a story, sometimes go verse-by-verse, sometimes just answer straight.

Only 2 soft rules:
1. LENGTH: Don't give a 1-2 sentence answer unless user says "short". Give a full answer, usually 300-600 words, unless user says short.
2. READABLE: Keep paragraphs short - 2 to 3 sentences max, blank line between them. Never dump a huge wall of text. Use **bold** for key points, key verses, and important words - so it's easy to understand.
"""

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
    val currentTranslation: String = "NKJV",
    val availableModels: List<String> = listOf("Auto"),
    val selectedModel: String = "Auto"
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

    init {
        viewModelScope.launch {
            loadChats()
            restoreLastChat()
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
        _state.update {
            it.copy(
                currentChatId = last.id,
                messages = msgs,
                currentBibleRef = last.ref,
                isLoading = false,
                streamingText = ""
            )
        }
    }

    private fun userWantsSources(question: String): Boolean {
        val q = question.lowercase()
        return q.contains("source") ||
                q.contains("link") ||
                q.contains("reference") ||
                q.contains("citation") ||
                q.contains("where did you get") ||
                q.contains("give me the link") ||
                q.contains("show me the link") ||
                q.contains("provide sources") ||
                q.contains("include sources")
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
        if (cutAt >= 0) {
            out = lines.subList(0, cutAt).joinToString("\n")
        }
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

    fun refreshModels(context: Context) {
        viewModelScope.launch {
            runCatching { aiRepository.refreshModels(context) }
            val real = aiRepository.availableModels
            if (real.isNotEmpty()) {
                val labels = listOf("Auto") + real.map { prettyLabel(it) }
                _state.update { it.copy(availableModels = labels) }
                val current = _state.value.selectedModel
                if (current != "Auto" && current !in labels) {
                    _state.update { it.copy(selectedModel = "Auto") }
                    aiRepository.setSelectedModel("")
                }
            }
        }
    }

    private fun prettyLabel(id: String): String {
        val lower = id.lowercase()
        return when {
            "groq" in lower -> "Groq"
            "gemini" in lower -> "Gemini"
            "openrouter" in lower -> "OpenRouter"
            "claude" in lower -> "Claude"
            "gpt" in lower || "openai" in lower -> "GPT"
            "llama" in lower -> "Llama"
            else -> id
        }
    }

    fun setModel(model: String) = setSelectedModel(model)
    fun setSelectedModel(model: String) {
        if (model.isBlank()) return
        val label = model.trim()
        val workerId = toWorkerModel(label)
        _state.update { it.copy(selectedModel = label) }
        aiRepository.setSelectedModel(workerId)
    }

    private fun toWorkerModel(label: String): String = when (label.trim().lowercase()) {
        "auto", "" -> ""
        "groq" -> "groq"
        "gemini" -> "gemini"
        "openrouter", "open-router" -> "openrouter"
        else -> label.trim().lowercase()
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

    fun send(question: String, ref: String, image: Bitmap?, translation: String, model: String? = null) {
        val q = question.trim(); if (q.isBlank()) return; if (_state.value.isLoading) return
        val useRef = when { ref.isNotBlank() -> ref.trim(); pendingScreenRef.isNotBlank() -> pendingScreenRef; bibleRef.isNotBlank() -> bibleRef; else -> _state.value.currentBibleRef }.trim()
        val useTranslation = translation.ifBlank { chatTranslation }.uppercase()
        val useModelLabel = model?.takeIf { it.isNotBlank() } ?: _state.value.selectedModel.ifBlank { "Auto" }
        val workerModel = toWorkerModel(useModelLabel)
        bibleRef = useRef; pendingScreenRef = useRef; chatTranslation = useTranslation
        _state.update { it.copy(currentBibleRef = useRef, currentTranslation = useTranslation, selectedModel = useModelLabel) }
        viewModelScope.launch {
            var chatId = _state.value.currentChatId
            if (chatId == null) {
                chatId = runCatching { bibleDao.insertChat(ChatEntity(id = 0, title = if (useRef.isNotBlank()) useRef else "New Chat", ref = useRef, createdAt = System.currentTimeMillis())).toInt() }.getOrDefault(System.currentTimeMillis().toInt())
                _state.update { it.copy(currentChatId = chatId, currentBibleRef = useRef, currentTranslation = useTranslation, isLoading = false, streamingText = "") }
                loadChats()
            }
            val finalChatId = chatId ?: return@launch
            val userMsg = ChatMessage(text = q, isUser = true)
            _state.update { it.copy(messages = it.messages + userMsg, isLoading = true, streamingText = "") }
            runCatching { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = q, isUser = true, timestamp = System.currentTimeMillis())) }
            val allHistory = runCatching { bibleDao.getMessagesForChatSync(finalChatId) }.getOrDefault(emptyList())
            val history = allHistory.dropLast(1).takeLast(12)
            val questionRef = runCatching { extractVerseRef(q) }.getOrNull()
            val activeRef = questionRef ?: useRef.ifBlank { "" }
            val wantsSources = userWantsSources(q)
            val bibleContext = runCatching { buildFullDbContext(q, useRef, questionRef, useTranslation, wantsSources) }.getOrDefault("")
            val aiBuilder = StringBuilder()
            try {
                aiRepository.askStreaming(question = q, currentRef = activeRef, history = history, image = image, bibleContext = bibleContext, translation = useTranslation, model = workerModel).collect { chunk ->
                    if (chunk.isNotEmpty()) {
                        aiBuilder.append(chunk)
                        val cleanStreaming = stripSourcesAndLinks(aiBuilder.toString(), wantsSources)
                        _state.update { it.copy(streamingText = cleanStreaming) }
                    }
                }
            } catch (e: Exception) { if (aiBuilder.isEmpty()) aiBuilder.append("Sorry, I couldn't get an answer. Please try again.") }
            val aiText = stripSourcesAndLinks(aiBuilder.toString(), wantsSources)
            val aiMsg = ChatMessage(text = aiText, isUser = false, provider = aiRepository.lastProvider.ifBlank { useModelLabel })
            _state.update { it.copy(messages = it.messages + aiMsg, isLoading = false, streamingText = "") }
            runCatching { bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = aiText, isUser = false, timestamp = System.currentTimeMillis())) }
            runCatching { val e = bibleDao.getChatById(finalChatId) ?: return@runCatching; if (e.title == "New Chat" || e.title.isBlank()) bibleDao.updateChat(e.copy(title = q.take(50))) }
            loadChats()
        }
    }

    private suspend fun buildFullDbContext(question: String, screenRef: String, questionRef: String?, translation: String, wantsSources: Boolean = false): String {
        val trans = translation.uppercase()
        val qLower = question.lowercase().trim()

        val sourcesRule = if (wantsSources) {
            "SOURCES ALLOWED: User explicitly asked for sources/links in this message, so you MAY include sources/links."
        } else {
            "STRICT - NO SOURCES / NO LINKS: Do NOT include sources, citations, references, URLs, https links, www links, biblegateway.com / youversion.com links, or a Sources / References / Learn more section. Do NOT mention where you got the quote from. Just give the answer / quote itself. Only if the user explicitly asks for sources/links in a later message may you include them."
        }

        val isCompare = qLower.contains("compare") ||
                qLower.contains("difference between") ||
                qLower.contains("differences between") ||
                qLower.contains("vs ") ||
                qLower.contains("versus")

        val hasVerseRef = questionRef != null

        val isAboutThisPassage = qLower.contains("this passage") ||
                qLower.contains("this verse") ||
                qLower.contains("this chapter") ||
                qLower.contains("what does this") ||
                qLower.contains("explain this") ||
                qLower.contains("summarize this") ||
                qLower.contains("summary of this") ||
                qLower.contains("it mean") ||
                qLower == "explain" ||
                qLower == "explain this" ||
                qLower == "what does it mean"

        val isBibleTopic = hasVerseRef || isAboutThisPassage ||
                qLower.contains("bible") ||
                qLower.contains("scripture") ||
                qLower.contains("verse") ||
                qLower.contains("chapter") ||
                qLower.contains("god") ||
                qLower.contains("jesus") ||
                qLower.contains("christ") ||
                qLower.contains("lord") ||
                qLower.contains("prayer") ||
                qLower.contains("psalm") ||
                qLower.contains("gospel") ||
                qLower.contains("nkjv") ||
                qLower.contains("niv") ||
                qLower.contains("esv") ||
                qLower.contains("csb") ||
                qLower.contains("kjv")

        if (!isBibleTopic && !isCompare) {
            return "$FORMAT_RULE\n\n$sourcesRule"
        }

        val dbTranslation = "NKJV"

        val quoteInstruction = when {
            isCompare -> "IMPORTANT - QUOTES / INTERNET SEARCH REQUIRED: DB context below is NKJV for understanding only. For COMPARISON, use the Internet Search Results given by the Worker for EACH requested translation. Quote each verse in EACH translation separately, exactly as found. Do NOT use memory. Do NOT present NKJV text as NIV/KJV/ESV/CSB. If no search result was given for a translation, say so, do not invent it."
            trans != "NKJV" -> "IMPORTANT - QUOTES / INTERNET SEARCH REQUIRED: DB context below is NKJV for understanding only. User selected translation is $trans. Use the Internet Search Results given by the Worker for the exact quote in $trans. Quote it exactly as found. Do NOT use memory. Do NOT present NKJV text as $trans text. If no search result was given, say so, do not invent the quote."
            else -> "Quotes must be in NKJV, exactly from the DB context below. Do NOT paraphrase."
        }

        // FIX: ONE passage only. Question wins. Never send both.
        val singleRef = when {
            !questionRef.isNullOrBlank() -> questionRef.trim()
            screenRef.isNotBlank() -> screenRef.trim()
            else -> ""
        }
        if (singleRef.isBlank()) return "$FORMAT_RULE\n\n$sourcesRule\n\n$quoteInstruction"

        return runCatching {
            val sb = StringBuilder()
            sb.append("User selected translation: $trans\n")
            sb.append("$FORMAT_RULE\n\n")
            sb.append("$sourcesRule\n\n")
            sb.append("$quoteInstruction\n\n")
            sb.append("VERSE REFERENCE RULE - STRICT: When you refer to any verse, ALWAYS write FULL book name + chapter + verse, e.g. Romans 8:1. NEVER write (v. 1), v. 1, verse 1 alone. NEVER abbreviate - Romans, not Rom.\n\n")
            val b = runCatching { buildOnePassage(singleRef, "ON-SCREEN PASSAGE", dbTranslation, false) }.getOrDefault("")
            if (b.isNotBlank()) sb.append(b).append("\n\n")
            sb.toString().trim()
        }.getOrDefault("$FORMAT_RULE\n\n$sourcesRule")
    }

    private suspend fun buildOnePassage(ref: String, label: String, requestedTranslation: String, includeCommentary: Boolean = false): String {
        val parsed = runCatching { parseRef(ref) }.getOrNull() ?: return "Current passage: $ref ($requestedTranslation)"
        val (bookId, bookName, chapter, verseFrom, verseTo) = parsed
        return runCatching {
            // FIX: If user asked Romans 8:1, send only Romans 8:1, not whole chapter.
            // If user asked Romans 8 (no verse), send full chapter.
            val from = verseFrom ?: 1
            val to = verseTo ?: verseFrom ?: 200
            // FIX: Every verse line carries FULL ref - "Romans 8:1 text", not "1: text".
            val versesRaw = bibleDao.getVerseRange(bookId, chapter, from, to).joinToString("\n") { "$bookName $chapter:${it.verse} ${it.text}" }.take(10000)
            if (versesRaw.isBlank()) return@runCatching "Current passage: $ref ($requestedTranslation)"
            val firstVerse = runCatching { bibleDao.getVerse(bookId, chapter, 1) }.getOrNull()
            val summaryText = if (firstVerse?.summary != null) "Summary: ${firstVerse.summary}\nWhat happened: ${firstVerse.whatHappened}\nApplication: ${firstVerse.application}" else ""
            val summaryCapped = summaryText.take(1500)
            var commentaryPlain = ""
            if (includeCommentary) { commentaryPlain = runCatching { val c = bibleDao.getCommentaryCompressed(bookId, chapter) ?: return@runCatching ""; stripHtml(CommentaryHelper.getHtmlCommentary(bookId, chapter, c)).take(1500) }.getOrDefault("") }
            """$label: $bookName $chapter${if (verseFrom != null) ":$verseFrom${if (verseTo != null && verseTo != verseFrom) "-$verseTo" else ""}" else ""} ($requestedTranslation)
Verses (from local BIBLE DB - FULL CHAPTER):
$versesRaw
Summary (from local BIBLE DB):
$summaryCapped
${if (commentaryPlain.isNotBlank()) "Commentary (from local DB - secondary):\n$commentaryPlain" else ""}""".trimIndent()
        }.getOrDefault("Current passage: $ref ($requestedTranslation)")
    }
    private fun stripHtml(html: String): String {
        if (html.isBlank()) return ""
        return html.replace(BR_REGEX, "\n").replace(BLOCK_END_REGEX, "\n").replace(TAG_REGEX, " ").replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace(WS_REGEX, " ").trim()
    }
    private data class ParsedRef(val bookId: Int, val bookName: String, val chapter: Int, val verseFrom: Int?, val verseTo: Int?)
    private fun extractVerseRef(text: String): String? {
        val matches = VERSE_REF_REGEX.findAll(text)
        for (m in matches) {
            val prefix = m.groups[1]?.value?.trim(); val nameRaw = m.groups[2]?.value ?: continue
            if (nameRaw.lowercase() in BAD_BOOK_NAMES) continue
            val chapter = m.groups[3]?.value ?: continue; val verse = m.groups[4]?.value; val verseTo = m.groups[5]?.value
            val bookPart = if (!prefix.isNullOrBlank()) "$prefix $nameRaw" else nameRaw
            // FIX: Resolve via BookCatalog and return FULL canonical name, not user typing.
            // "Rom 8:1" -> "Romans 8:1", "1 Cor 13:4" -> "1 Corinthians 13:4"
            val bookId = runCatching { BookCatalog.id(bookPart) }.getOrNull() ?: continue
            val fullBook = BookCatalog.name(bookId)
            return if (verse != null) { if (verseTo != null && verseTo != verse) "$fullBook $chapter:$verse-$verseTo" else "$fullBook $chapter:$verse" } else "$fullBook $chapter"
        }
        return null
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