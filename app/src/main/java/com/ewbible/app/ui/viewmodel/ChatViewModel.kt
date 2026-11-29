package com.ewbible.app.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.database.BibleDao
import com.ewbible.app.data.database.BookCatalog
import com.ewbible.app.data.database.ChatEntity
import com.ewbible.app.data.database.CommentaryHelper
import com.ewbible.app.data.database.MessageEntity
import com.ewbible.app.data.sync.SyncManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatMessage(
    val id: String = System.currentTimeMillis().toString() + "_" + (0..99999).random(),
    val text: String,
    val isUser: Boolean,
    val provider: String = "" // NEW - Groq / Gemini / OpenRouter
)

data class ChatItem(val id: Long, val title: String, val ref: String)

data class ChatState(
    val chats: List<ChatItem> = emptyList(),
    val chatsLoaded: Boolean = false,
    val currentChatId: Long? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isLoading: Boolean = false,
    val streamingText: String = "",
    val currentBibleRef: String = "",
    val currentTranslation: String = "NKJV",
    val availableModels: List<String> = emptyList(),
    val selectedModel: String = "openai/gpt-oss-120b"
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

    // v13 - matches models.json v13 + AiRepository v13 + Worker v13
    // Order = Groq -> Gemini -> OpenRouter LAST - NO Cloudflare
    private val availableModelsV13 = listOf(
        // Groq - DEFAULT
        "openai/gpt-oss-120b",
        "qwen/qwen3.8-27b",
        "openai/gpt-oss-20b",
        // Gemini - Fallback 1
        "gemini-4-hydrogen",
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite",
        // OpenRouter - LAST - NEW in v13
        "baidu/ernie-5.5-flash-preview:free",
        "nvidia/nemotron-3-ultra-550b-a55b:free",
        "openrouter/free"
    )

    init {
        // Fill availableModels immediately so UI never sees empty list
        _state.update { it.copy(availableModels = availableModelsV13, selectedModel = "openai/gpt-oss-120b") }
    }

    fun setSelectedModel(model: String) {
        if (model.isBlank()) return
        _state.update { it.copy(selectedModel = model) }
    }

    fun setBibleRef(ref: String) {
        val cleanRef = ref.trim()
        if (cleanRef == bibleRef) return
        bibleRef = cleanRef
        _state.update { it.copy(currentBibleRef = cleanRef) }
        saveRefToCurrentChat(cleanRef)
    }

    fun setChatTranslation(translation: String) {
        val clean = translation.ifBlank { "NKJV" }.uppercase()
        if (clean == chatTranslation) return
        chatTranslation = clean
        _state.update { it.copy(currentTranslation = clean) }
    }

    fun setScreenContext(ref: String, translation: String) {
        setBibleRef(ref)
        if (translation.isNotBlank()) setChatTranslation(translation)
    }

    private fun saveRefToCurrentChat(ref: String) {
        val chatId = _state.value.currentChatId ?: return
        viewModelScope.launch {
            runCatching {
                val existing = bibleDao.getChatById(chatId) ?: return@launch
                bibleDao.updateChat(existing.copy(ref = ref))
            }
        }
    }

    fun refreshModels(context: Context) {
        viewModelScope.launch {
            runCatching { aiRepository.refreshModels(context) }
            // After refresh, ensure UI still has v13 list (AiRepository holds remote list internally)
            // Keep local v13 list as source of truth for UI dropdown
            _state.update { it.copy(availableModels = availableModelsV13) }
        }
    }

    fun loadChats() {
        viewModelScope.launch {
            val entities = runCatching { bibleDao.getAllChatsSync() }.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    chats = entities.map { ChatItem(it.id, it.title, it.ref) },
                    chatsLoaded = true,
                    // FIX: ensure availableModels never empty after load
                    availableModels = if (it.availableModels.isEmpty()) availableModelsV13 else it.availableModels
                )
            }
        }
    }

    fun startNewChat(ref: String, translation: String = chatTranslation) {
        val cleanRef = ref.trim()
        val cleanTrans = translation.ifBlank { "NKJV" }.uppercase()
        bibleRef = cleanRef
        chatTranslation = cleanTrans
        viewModelScope.launch {
            val id = runCatching {
                bibleDao.insertChat(
                    ChatEntity(id = 0L, title = if (cleanRef.isNotBlank()) cleanRef else "New Chat", ref = cleanRef, createdAt = System.currentTimeMillis())
                )
            }.getOrDefault(System.currentTimeMillis())
            _state.update {
                it.copy(currentChatId = id, messages = emptyList(), streamingText = "", isLoading = false, currentBibleRef = cleanRef, currentTranslation = cleanTrans)
            }
            loadChats()
        }
    }

    fun openChat(chatId: Long) {
        viewModelScope.launch {
            val entity = runCatching { bibleDao.getChatById(chatId) }.getOrNull() ?: return@launch
            val msgs = runCatching { bibleDao.getMessagesForChatSync(chatId) }.getOrDefault(emptyList())
            bibleRef = entity.ref
            // FIX: Don't force NKJV - keep current translation user was using
            // chatTranslation stays as-is
            _state.update {
                it.copy(
                    currentChatId = chatId,
                    messages = msgs.map { m -> ChatMessage(m.id.toString(), m.text, m.isUser) },
                    currentBibleRef = entity.ref,
                    currentTranslation = chatTranslation,
                    isLoading = false, streamingText = ""
                )
            }
        }
    }

    fun deleteChat(chatId: Long) {
        viewModelScope.launch {
            runCatching { bibleDao.deleteMessagesForChat(chatId); bibleDao.deleteChat(chatId) }
            if (_state.value.currentChatId == chatId) {
                _state.update { it.copy(currentChatId = null, messages = emptyList()) }
            }
            loadChats()
        }
    }

    fun send(question: String, ref: String, image: Bitmap?, translation: String) {
        val q = question.trim()
        if (q.isBlank()) return
        val useRef = ref.ifBlank { bibleRef }
        val useTranslation = translation.ifBlank { chatTranslation }.uppercase()
        if (useRef.isNotBlank()) setBibleRef(useRef)
        setChatTranslation(useTranslation)

        viewModelScope.launch {
            var chatId = _state.value.currentChatId
            if (chatId == null) {
                chatId = runCatching {
                    bibleDao.insertChat(
                        ChatEntity(id = 0L, title = if (useRef.isNotBlank()) useRef else "New Chat", ref = useRef, createdAt = System.currentTimeMillis())
                    )
                }.getOrDefault(System.currentTimeMillis())
                _state.update {
                    it.copy(currentChatId = chatId, messages = emptyList(), currentBibleRef = useRef, currentTranslation = useTranslation, isLoading = false, streamingText = "")
                }
                loadChats()
            }
            val finalChatId = chatId ?: return@launch

            val userMsg = ChatMessage(text = q, isUser = true)
            _state.update { it.copy(messages = it.messages + userMsg, isLoading = true, streamingText = "") }

            runCatching {
                bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = q, isUser = true, timestamp = System.currentTimeMillis()))
            }

            val history = runCatching { bibleDao.getMessagesForChatSync(finalChatId) }.getOrDefault(emptyList())

            val wantsWebSources = userAskedForWebSources(q)
            val isBible = isBibleRelated(q)
            val breakdown = isBreakdown(q)
            val effectiveRef = if (isBible) useRef else ""
            val bibleContext = if (isBible && useRef.isNotBlank()) {
                buildBibleContext(useRef, q, useTranslation, wantsWebSources, breakdown)
            } else {
                ""
            }

            var aiText = ""
            try {
                aiRepository.askStreaming(
                    question = q,
                    currentRef = effectiveRef,
                    history = history,
                    image = image,
                    bibleContext = bibleContext,
                    translation = useTranslation
                ).collect { chunk ->
                    if (chunk.isNotEmpty()) {
                        aiText += chunk
                        _state.update { it.copy(streamingText = aiText) }
                    }
                }
            } catch (e: Exception) {
                if (aiText.isBlank()) aiText = "Sorry, I couldn't get an answer. Please try again."
            }

            // CHANGED: provider from AiRepository - Groq / Gemini / OpenRouter
            val aiMsg = ChatMessage(
                text = aiText,
                isUser = false,
                provider = aiRepository.lastProvider
            )
            _state.update { it.copy(messages = it.messages + aiMsg, isLoading = false, streamingText = "") }
            runCatching {
                bibleDao.insertMessage(MessageEntity(chatId = finalChatId, text = aiText, isUser = false, timestamp = System.currentTimeMillis()))
            }
            runCatching {
                val existing = bibleDao.getChatById(finalChatId) ?: return@runCatching
                if (existing.title == "New Chat" || existing.title.isBlank()) {
                    bibleDao.updateChat(existing.copy(title = q.take(50)))
                }
            }
            loadChats()
        }
    }

    private fun userAskedForWebSources(question: String): Boolean {
        val t = question.lowercase()
        return listOf(
            "source", "sources", "link", "links", "reference", "references",
            "cite", "citation", "where did you get", "where is this from",
            "give me the link", "send link", "show me the source",
            "web", "online", "google", "search"
        ).any { t.contains(it) }
    }

    private fun isBreakdown(question: String): Boolean {
        val q = question.lowercase()
        return listOf(
            "break down", "breakdown", "break it down", "verse by verse",
            "in portions", "in parts", "deep study", "deep dive", "go deep",
            "explain this passage", "explain this chapter"
        ).any { q.contains(it) }
    }

    private fun isBibleRelated(question: String): Boolean {
        val q = question.lowercase().trim()
        if (q in listOf("hi", "hello", "hey", "amen", "ok", "okay", "thanks", "thank you")) return false
        if (isBreakdown(q)) return true
        if (extractVerseRef(q) != null) return true
        if (listOf("bible", "scripture", "verse", "psalm", "gospel", "pray", "prayer").any { q.contains(it) }) return true
        return listOf(
            "this verse", "this chapter", "this passage", "the passage", "this psalm",
            "this scripture", "explain this", "summarize this", "summarise this",
            "what does this mean", "what does it mean", "explain it", "meaning of this",
            "help me with", "help me understand", "about this", "what is this about"
        ).any { q.contains(it) } || q in listOf("explain", "summarize", "summarise", "help me", "help")
    }

    private suspend fun buildBibleContext(ref: String, question: String, requestedTranslation: String, wantsWebSources: Boolean = false, isBreakdown: Boolean = false): String {
        val screenRef = ref.ifBlank { bibleRef }
        if (screenRef.isBlank()) return ""
        val parsedScreen = parseRef(screenRef) ?: return ""

        val questionRefRaw = extractVerseRef(question)
        val parsedQuestion = questionRefRaw?.let { parseRef(it) }
        val parsed = if (parsedQuestion != null && parsedQuestion.bookId != parsedScreen.bookId) {
            parsedQuestion
        } else {
            parsedScreen
        }

        val (bookId, bookName, chapter, verseFrom, verseTo) = parsed

        return runCatching {
            val totalBudget = if (isBreakdown) 10000 else 9000

            val versesRaw = if (verseFrom != null) {
                bibleDao.getVerseRange(bookId, chapter, verseFrom, verseTo ?: verseFrom)
            } else {
                bibleDao.getVerseRange(bookId, chapter, 1, 200)
            }.joinToString("\n") { "${it.verse}: ${it.text}" }
                .take(3500)

            val summaryRaw = runCatching { bibleDao.getSummary(bookId, chapter) }.getOrNull()
            val summaryText = if (summaryRaw != null) {
                "Summary: ${summaryRaw.summary}\nWhat happened: ${summaryRaw.whatHappened}\nApplication: ${summaryRaw.application}"
            } else ""
            val summaryCapped = summaryText.take(1000)

            val used = versesRaw.length + summaryCapped.length
            val commentaryBudget = (totalBudget - used).coerceAtLeast(0).coerceAtMost(6500)

            val compressed = runCatching { bibleDao.getCommentaryCompressed(bookId, chapter) }.getOrNull()
            val commentaryHtml = if (compressed != null) {
                CommentaryHelper.getHtmlCommentary(bookId, chapter, compressed)
            } else ""
            val commentaryPlain = stripHtml(commentaryHtml).take(commentaryBudget)

            val translationInstruction = if (requestedTranslation == "NKJV") {
                "Translation: NKJV. Quote verses exactly from text below."
            } else {
                "User requested translation for AI answer: $requestedTranslation. " +
                "Verses below are NKJV (Bible tab / local DB only has NKJV) for grounding. " +
                "You already know $requestedTranslation. " +
                "Answer/quote in $requestedTranslation, but do NOT claim NKJV text below is $requestedTranslation."
            }

            val sourceRule = if (wantsWebSources) {
                "User explicitly asked for web sources / links. You MAY add a 'Sources' section at the very end with up to 3 real web links."
            } else {
                "User did NOT ask for web sources / links. Do NOT add any Sources section, do NOT add any links, do NOT add any URLs, do NOT add any web references."
            }

            """
            $translationInstruction

            SOURCE RULE - VERY IMPORTANT:
            $sourceRule

            BIBLE SOURCE RULE:
            - The verses / summary / commentary below come from the LOCAL DATABASE (NKJV DB on the device). They are NOT from the web.
            - NEVER present Bible verses as web links. NEVER invent a biblegateway.com / biblehub.com / gotquestions.org link for a Bible verse.
            - If no web sources were asked for, just answer using the DB text below. No links needed.

            *** YOU ARE NOT BLIND - READ THIS ***
            User is RIGHT NOW reading this on screen, shown at the top of AiChatScreen:
            CURRENT PASSAGE: $bookName $chapter${if (verseFrom != null) ":$verseFrom${if (verseTo != null && verseTo != verseFrom) "-$verseTo" else ""}" else ""} ($requestedTranslation)

            - If user says "this", "this passage", "this chapter", "verse 5", "what does it mean", "summarize it", "why did he say that" - they mean THIS CURRENT PASSAGE above. Do NOT ask "which passage?".
            - Do NOT say "I don't know what you're reading". You DO know - it is $bookName $chapter.
            - Only if user names a DIFFERENT book (e.g. "what about Exodus 20?") should you switch.
            - If question is unrelated (news, weather, coding, sports) - IGNORE this passage and answer normally.

            PASSAGE: $bookName $chapter${if (verseFrom != null) ":$verseFrom${if (verseTo != null && verseTo != verseFrom) "-$verseTo" else ""}" else ""}
            VERSES (NKJV, from local DB, max 3500 chars):
            $versesRaw

            SUMMARY (from local DB, max 1000 chars):
            $summaryCapped

            COMMENTARY (plain text, from zlib compressed DB, total DB context = $totalBudget chars):
            $commentaryPlain
            """.trimIndent()
        }.getOrDefault("")
    }

    private fun stripHtml(html: String): String {
        if (html.isBlank()) return ""
        return html
            .replace(Regex("(?i)<br[^>]*>"), "\n")
            .replace(Regex("(?i)</(p|div|h[1-6]|li)>"), "\n")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("\\s+"), " ").trim()
    }

    private data class ParsedRef(val bookId: Int, val bookName: String, val chapter: Int, val verseFrom: Int?, val verseTo: Int?)

    private fun extractVerseRef(text: String): String? {
        return Regex("""\b((?:1|2|3)\s+)?([A-Za-z]+)\s+(\d+)(?::(\d+)(?:-(\d+))?)?""").find(text)?.value
    }

    private fun parseRef(ref: String): ParsedRef? {
        val m = Regex("""^\s*(?:(1|2|3)\s+)?([A-Za-z]+)\s+(\d+)(?::(\d+)(?:-(\d+))?)?\s*$""").find(ref.trim()) ?: return null
        val prefix = m.groups[1]?.value
        val nameRaw = (if (prefix != null) "$prefix ${m.groups[2]?.value}" else m.groups[2]?.value) ?: return null
        val chapter = m.groups[3]?.value?.toIntOrNull() ?: return null
        val verseFrom = m.groups[4]?.value?.toIntOrNull()
        val verseTo = m.groups[5]?.value?.toIntOrNull()
        val bookId = BookCatalog.id(nameRaw)
        return ParsedRef(bookId, BookCatalog.name(bookId), chapter, verseFrom, verseTo)
    }
}