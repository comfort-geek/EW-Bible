package com.ewbible.app.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.data.entity.ChatEntity
import com.ewbible.app.data.util.CommentaryHelper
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
private val VERSE_REF_REGEX = Regex("""\b((?:1|2|3)\s+)?([A-Za-z]+)\s+(\d+)(?::(\d+)(?:-(\d+))?)?""")
private val PARSE_REF_REGEX = Regex("""^\s*(?:(1|2|3)\s+)?([A-Za-z]+)\s+(\d+)(?::(\d+)(?:-(\d+))?)?\s*$""")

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
    private var suppressRefSave: Boolean = false
    private var pendingScreenRef: String = ""

    private val availableModelsV13 = listOf(
        "openai/gpt-oss-120b",
        "qwen/qwen3.8-27b",
        "openai/gpt-oss-20b",
        "gemini-4-hydrogen",
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite",
        "baidu/ernie-5.5-flash-preview:free",
        "nvidia/nemotron-3-ultra-550b-a55b:free",
        "openrouter/free"
    )

    init {
        _state.update { it.copy(availableModels = availableModelsV13, selectedModel = "openai/gpt-oss-120b") }
    }

    fun setSelectedModel(model: String) {
        if (model.isBlank()) return
        _state.update { it.copy(selectedModel = model) }
    }

    fun setBibleRef(ref: String) {
        val cleanRef = ref.trim()
        if (cleanRef.isBlank() || cleanRef == bibleRef) return
        bibleRef = cleanRef
        pendingScreenRef = cleanRef
        _state.update { it.copy(currentBibleRef = cleanRef) }
    }

    fun setChatTranslation(translation: String) {
        val clean = translation.ifBlank { "NKJV" }.uppercase()
        if (clean == chatTranslation) return
        chatTranslation = clean
        _state.update { it.copy(currentTranslation = clean) }
    }

    fun setScreenContext(ref: String, translation: String) {
        // ✅ FIX: LIVE Bible ref must update state immediately
        val cleanRef = ref.trim()
        if (cleanRef.isNotBlank()) {
            pendingScreenRef = cleanRef
            bibleRef = cleanRef
            _state.update { it.copy(currentBibleRef = cleanRef) }
        }
        if (translation.isNotBlank()) setChatTranslation(translation)
    }

    private fun saveRefToCurrentChat(ref: String) {
        val chatId = _state.value.currentChatId ?: return
        if (suppressRefSave) return
        viewModelScope.launch {
            runCatching {
                val existing = bibleDao.getChatById(chatId) ?: return@launch
                if (existing.ref.isBlank() || existing.ref == "New Chat") {
                    bibleDao.updateChat(existing.copy(ref = ref))
                }
            }
        }
    }

    fun refreshModels(context: Context) {
        viewModelScope.launch {
            runCatching { aiRepository.refreshModels(context) }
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
                    availableModels = if (it.availableModels.isEmpty()) availableModelsV13 else it.availableModels
                )
            }
        }
    }

    fun startNewChat(ref: String, translation: String = chatTranslation) {
        val currentId = _state.value.currentChatId
        val currentMsgs = _state.value.messages
        if (currentId != null && currentMsgs.isEmpty()) {
            val cleanRef = ref.trim().ifBlank { pendingScreenRef }
            val cleanTrans = translation.ifBlank { "NKJV" }.uppercase()
            bibleRef = cleanRef
            chatTranslation = cleanTrans
            suppressRefSave = true
            _state.update { it.copy(currentBibleRef = cleanRef, currentTranslation = cleanTrans, messages = emptyList(), streamingText = "", isLoading = false) }
            suppressRefSave = false
            viewModelScope.launch {
                runCatching {
                    val existing = bibleDao.getChatById(currentId) ?: return@launch
                    bibleDao.updateChat(existing.copy(ref = cleanRef, title = if (cleanRef.isNotBlank()) cleanRef else "New Chat"))
                }
                loadChats()
            }
            return
        }

        val cleanRef = ref.trim().ifBlank { pendingScreenRef }
        val cleanTrans = translation.ifBlank { "NKJV" }.uppercase()
        bibleRef = cleanRef
        chatTranslation = cleanTrans
        suppressRefSave = true
        _state.update {
            it.copy(currentChatId = null, messages = emptyList(), streamingText = "", isLoading = false, currentBibleRef = cleanRef, currentTranslation = cleanTrans)
        }
        suppressRefSave = false
    }

    fun openChat(chatId: Int) {
        viewModelScope.launch {
            suppressRefSave = true
            try {
                val entity = runCatching { bibleDao.getChatById(chatId) }.getOrNull() ?: return@launch
                val msgs = runCatching { bibleDao.getMessagesForChatSync(chatId) }.getOrDefault(emptyList())
                // ✅ FIX: Do NOT overwrite live Bible ref with old chat ref
                val liveRef = pendingScreenRef.ifBlank { entity.ref }
                bibleRef = liveRef
                _state.update {
                    it.copy(
                        currentChatId = chatId,
                        messages = msgs.map { m -> ChatMessage(m.id.toString(), m.text, m.isUser, "") },
                        currentBibleRef = liveRef,
                        currentTranslation = chatTranslation,
                        isLoading = false, streamingText = ""
                    )
                }
            } finally {
                suppressRefSave = false
            }
        }
    }

    fun deleteChat(chatId: Int) {
        viewModelScope.launch {
            runCatching { bibleDao.deleteMessagesForChat(chatId); bibleDao.deleteChat(chatId) }
            if (_state.value.currentChatId == chatId) {
                _state.update { it.copy(currentChatId = null, messages = emptyList(), currentBibleRef = pendingScreenRef) }
            }
            loadChats()
        }
    }

    fun send(question: String, ref: String, image: Bitmap?, translation: String) {
        val q = question.trim()
        if (q.isBlank()) return
        // ✅ FIX: LIVE ref wins - passed ref > pendingScreenRef > bibleRef
        val useRef = when {
            ref.isNotBlank() -> ref.trim()
            pendingScreenRef.isNotBlank() -> pendingScreenRef
            bibleRef.isNotBlank() -> bibleRef
            else -> _state.value.currentBibleRef
        }
        val useTranslation = translation.ifBlank { chatTranslation }.uppercase()
        bibleRef = useRef
        pendingScreenRef = useRef
        chatTranslation = useTranslation
        _state.update { it.copy(currentBibleRef = useRef, currentTranslation = useTranslation) }

        viewModelScope.launch {
            var chatId = _state.value.currentChatId
            if (chatId == null) {
                chatId = runCatching {
                    bibleDao.insertChat(
                        ChatEntity(id = 0, title = if (useRef.isNotBlank()) useRef else "New Chat", ref = useRef, createdAt = System.currentTimeMillis())
                    ).toInt()
                }.getOrDefault(System.currentTimeMillis().toInt())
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

            // ✅ FIX: Load history BEFORE deciding if it's Bible-related
            // so follow-ups in an existing Bible chat stay Bible
            val history = runCatching { bibleDao.getMessagesForChatSync(finalChatId) }.getOrDefault(emptyList())

            val wantsWebSources = userAskedForWebSources(q)
            // ✅ FIX: If there's already a Bible conversation, keep it Bible
            val isBible = isBibleRelated(q) || (history.isNotEmpty() && useRef.isNotBlank() && !isClearlyUnrelated(q))
            val breakdown = isBreakdown(q)
            val effectiveRef = if (isBible) useRef else ""
            val bibleContext = if (isBible && useRef.isNotBlank()) {
                buildBibleContext(useRef, q, useTranslation, wantsWebSources, breakdown)
            } else {
                ""
            }

            val aiBuilder = StringBuilder()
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
                        aiBuilder.append(chunk)
                        _state.update { it.copy(streamingText = aiBuilder.toString()) }
                    }
                }
            } catch (e: Exception) {
                if (aiBuilder.isEmpty()) aiBuilder.append("Sorry, I couldn't get an answer. Please try again.")
            }
            val aiText = aiBuilder.toString()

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

    // ✅ FIX: Topics that should NEVER be treated as Bible even in a Bible chat
    private fun isClearlyUnrelated(question: String): Boolean {
        val q = question.lowercase()
        return listOf(
            "weather", "news", "football", "soccer", "cricket", "stock", "bitcoin",
            "crypto", "coding", "code", "python", "kotlin", "android studio",
            "recipe", "cooking", "movie", "song", "music", "game"
        ).any { q.contains(it) }
    }

    private fun isBibleRelated(question: String): Boolean {
        val q = question.lowercase().trim()
        if (q in listOf("hi", "hello", "hey", "amen", "ok", "okay", "thanks", "thank you")) return false
        if (isBreakdown(q)) return true
        if (extractVerseRef(q) != null) return true
        if (listOf("bible", "scripture", "verse", "psalm", "gospel", "pray", "prayer").any { q.contains(it) }) return true
        if (listOf(
            "this verse", "this chapter", "this passage", "the passage", "this psalm",
            "this scripture", "explain this", "summarize this", "summarise this",
            "what does this mean", "what does it mean", "explain it", "meaning of this",
            "help me with", "help me understand", "about this", "what is this about"
        ).any { q.contains(it) } || q in listOf("explain", "summarize", "summarise", "help me", "help")) return true

        // ✅ FIX: Follow-ups - pronouns / short questions mean CURRENT PASSAGE
        // "why did he do that?", "who is he?", "why at night?", "what happened next?"
        val isFollowUp = listOf(
            "why did he", "why did she", "why did they", "why did it",
            "why would he", "why would she", "who is he", "who is she", "who are they",
            "what did he", "what did she", "what happened", "what next",
            "why at night", "why then", "why there", "and then", "what about him",
            "what about her", "tell me more", "go on", "continue", "and", "why"
        ).any { q.contains(it) } ||
        q.startsWith("why ") || q.startsWith("who ") || q.startsWith("what ") ||
        q.startsWith("how ") || q.startsWith("when ") || q.startsWith("where ") ||
        q in listOf("why?", "who?", "what?", "how?", "really?", "and then?")

        if (isFollowUp) return true

        // ✅ FIX: If user is in a Bible chat with history and asks a short question,
        // assume it's about the passage, not a random topic
        if (q.split(" ").size <= 8 && _state.value.messages.isNotEmpty()) return true

        return false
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

            val firstVerse = runCatching { bibleDao.getVerse(bookId, chapter, 1) }.getOrNull()
            val summaryText = if (firstVerse?.summary != null) {
                "Summary: ${firstVerse.summary}\nWhat happened: ${firstVerse.whatHappened}\nApplication: ${firstVerse.application}"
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
                "User explicitly asked for web sources / links. You MAY add a 'Sources' section at the very end with up to 3 real web links."
            }

            val sourceRuleFixed = if (wantsWebSources) {
                "User explicitly asked for web sources / links. You MAY add a 'Sources' section at the very end with up to 3 real web links."
            } else {
                "User did NOT ask for web sources / links. Do NOT add any Sources section, do NOT add any links, do NOT add any URLs, do NOT add any web references."
            }

            """
            $translationInstruction

            SOURCE RULE - VERY IMPORTANT:
            $sourceRuleFixed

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
            .replace(BR_REGEX, "\n")
            .replace(BLOCK_END_REGEX, "\n")
            .replace(TAG_REGEX, " ")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace(WS_REGEX, " ").trim()
    }

    private data class ParsedRef(val bookId: Int, val bookName: String, val chapter: Int, val verseFrom: Int?, val verseTo: Int?)

    private fun extractVerseRef(text: String): String? {
        return VERSE_REF_REGEX.find(text)?.value
    }

    private fun parseRef(ref: String): ParsedRef? {
        val m = PARSE_REF_REGEX.find(ref.trim()) ?: return null
        val prefix = m.groups[1]?.value
        val nameRaw = (if (prefix != null) "$prefix ${m.groups[2]?.value}" else m.groups[2]?.value) ?: return null
        val chapter = m.groups[3]?.value?.toIntOrNull() ?: return null
        val verseFrom = m.groups[4]?.value?.toIntOrNull()
        val verseTo = m.groups[5]?.value?.toIntOrNull()
        val bookId = BookCatalog.id(nameRaw)
        return ParsedRef(bookId, BookCatalog.name(bookId), chapter, verseFrom, verseTo)
    }
}