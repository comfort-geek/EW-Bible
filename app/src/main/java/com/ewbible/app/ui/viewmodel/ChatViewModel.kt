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

            val allHistory = runCatching { bibleDao.getMessagesForChatSync(finalChatId) }.getOrDefault(emptyList())
            val history = allHistory.dropLast(1).takeLast(12)
            val memoryBlock = buildMemoryBlock(history, q)
            val wantsWebSources = userAskedForWebSources(q)
            val wantsWebSearch = userAskedForWebSearch(q)
            val wantsWebSourcesExplicit = userAskedForWebSourcesExplicit(q)

            // NEWS FIRST - before Bible
            val isNewsQuestion = isClearlyNews(q, history)
            val lastTopicWasBible = wasLastTopicBible(history)
            val hasBibleKeyword = hasBibleKeyword(q)
            val isPronounFollowUp = isPronounFollowUp(q)

            val isBible = when {
                isNewsQuestion -> false
                hasBibleKeyword -> true
                isBreakdown(q) -> true
                extractVerseRef(q) != null -> true
                isPronounFollowUp -> lastTopicWasBible
                q.split(" ").size <= 8 && history.isNotEmpty() -> lastTopicWasBible
                else -> isBibleRelated(q)
            }

            val breakdown = isBreakdown(q)
            val effectiveRef = if (isBible) useRef else ""
            // Bible mode even with NO passage + Web override marker
            val bibleContext = when {
                isBible && useRef.isNotBlank() -> buildBibleContext(useRef, q, useTranslation, wantsWebSources, breakdown, wantsWebSearch, wantsWebSourcesExplicit)
                isBible -> """
                    *** BIBLE MODE - NO PASSAGE ON SCREEN ***
                    User did NOT open AI from a specific passage, but this IS a Bible question.
                    Answer from Scripture in $useTranslation. Quote verses where helpful.
                    Do NOT say "I don't know what passage you're reading" - there is no passage, just answer the Bible question directly.
                    ${if (wantsWebSearch) "*** USER EXPLICITLY REQUESTED WEB SEARCH ***\nUser asked for web search for this Bible question. Do NOT block web search. Use BOTH: DB verses (your knowledge) + Web results. If user asked for web sources, give real web URLs in Sources." else "Do NOT force web links / Sources unless user asked."}
                    SOURCE RULE: ${when {
                        wantsWebSourcesExplicit -> "User explicitly asked for WEB sources - give Sources as real web URLs + verse refs from DB."
                        wantsWebSources -> "User asked for sources - give Sources as VERSE REFERENCES from DB (e.g. Genesis 1:1 NKJV), NOT web links."
                        else -> "User did NOT ask for sources - Do NOT add Sources / links / URLs."
                    }}
                """.trimIndent()
                else -> ""
            }

            val combinedContext = if (bibleContext.isNotBlank()) {
                "$memoryBlock\n\n$bibleContext"
            } else {
                memoryBlock
            }

            val aiBuilder = StringBuilder()
            try {
                aiRepository.askStreaming(
                    question = q,
                    currentRef = effectiveRef,
                    history = history,
                    image = image,
                    bibleContext = combinedContext,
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

    private fun buildMemoryBlock(history: List<MessageEntity>, currentQ: String): String {
        if (history.isEmpty()) return ""
        val recent = history.takeLast(6)
        val convo = recent.joinToString("\n") { m ->
            val who = if (m.isUser) "User" else "Assistant"
            val txt = m.text.take(600).replace("\n", " ")
            "$who: $txt"
        }
        val lastUser = history.lastOrNull { it.isUser }?.text ?: ""
        return """
        *** CONVERSATION MEMORY - READ THIS FIRST ***
        This is ONE continuous conversation. Do NOT treat the new question as standalone.
        Previous conversation:
        $convo
        MEMORY RULES - VERY IMPORTANT:
        - Resolve ALL pronouns (he, him, his, she, her, they, them, it, that, this) from the conversation above.
        - If user says "his health", "tell me about him", "what about her", it means the LAST PERSON discussed above.
        - Example: If conversation was about Peter Mutharika and user says "his health", they mean Peter Mutharika's health. Do NOT switch to Donald Trump or any other person.
        - Example: If conversation was about David and user says "what about his son?", they mean David's son. Stay in Bible mode.
        - Do NOT switch topic/person unless user names a NEW person/place/topic explicitly.
        - If user asks a follow-up, continue the SAME topic. Do not restart.
        Last user topic: $lastUser
        Current question: $currentQ
        """.trimIndent()
    }

    private fun isClearlyNews(question: String, history: List<MessageEntity>): Boolean {
        val q = question.lowercase()
        val newsWords = listOf("mutharika", "chakwera", "trump", "president", "election", "health", "news", "football", "soccer", "weather", "stock", "bitcoin", "price", "latest", "today", "yesterday", "who won", "what happened")
        if (newsWords.any { q.contains(it) }) return true
        if (isPronounFollowUp(question) && history.isNotEmpty()) {
            val recent = history.takeLast(4).joinToString(" ").lowercase()
            if (newsWords.any { recent.contains(it) }) return true
        }
        return false
    }

    private fun wasLastTopicBible(history: List<MessageEntity>): Boolean {
        if (history.isEmpty()) return false
        val recent = history.takeLast(4).joinToString(" ").lowercase()
        val nonBibleSignals = listOf(
            "mutharika", "trump", "chakwera", "president", "election",
            "health condition", "health", "news", "football", "soccer",
            "weather", "stock", "bitcoin", "recipe", "coding", "movie"
        )
        if (nonBibleSignals.any { recent.contains(it) }) return false
        if (hasBibleKeyword(recent)) return true
        val bibleNames = listOf("david", "moses", "paul", "jesus", "abraham", "jacob", "joseph", "peter", "john")
        if (bibleNames.any { recent.contains(it) }) return true
        return false
    }

    private fun hasBibleKeyword(text: String): Boolean {
        val q = text.lowercase()
        return listOf(
            "bible", "scripture", "verse", "psalm", "gospel", "pray", "prayer",
            "this verse", "this chapter", "this passage", "the passage", "this psalm",
            "explain this", "summarize this", "what does this mean", "meaning of this"
        ).any { q.contains(it) } || extractVerseRef(text) != null || isBreakdown(text)
    }

    private fun isPronounFollowUp(question: String): Boolean {
        val q = question.lowercase()
        return listOf(
            "his ", "her ", "their ", "him", "he ", "she ", "they ",
            "tell me about his", "tell me about her", "tell me about him",
            "what about him", "what about her", "what about his", "what about their",
            "his health", "his wife", "his family", "how is he", "how is she",
            "is he", "is she", "where is he", "where is she", "and then", "what next"
        ).any { q.contains(it) } || q.startsWith("his ") || q.startsWith("her ")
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

    private fun userAskedForWebSearch(question: String): Boolean {
        val t = question.lowercase()
        return listOf(
            "search web", "search online", "search the web", "web search",
            "search on web", "search on google", "google it", "google this",
            "look it up online", "check online", "check the web",
            "on the web", "from the web", "from internet", "on internet",
            "web sources", "online sources", "search"
        ).any { t.contains(it) }
    }

    private fun userAskedForWebSourcesExplicit(question: String): Boolean {
        val t = question.lowercase()
        return listOf("web sources", "web source", "online sources", "online source", "web links", "web link", "search web", "google").any { t.contains(it) }
    }

    private fun isBreakdown(question: String): Boolean {
        val q = question.lowercase()
        return listOf(
            "break down", "breakdown", "break it down", "verse by verse",
            "in portions", "in parts", "deep study", "deep dive", "go deep",
            "explain this passage", "explain this chapter"
        ).any { q.contains(it) }
    }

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
        if (hasBibleKeyword(q)) return true
        val bibleNames = listOf("david", "moses", "paul", "jesus", "abraham", "jacob", "joseph", "peter", "john", "solomon", "samuel", "elijah", "elisha", "ruth", "esther", "mary", "apostle", "prophet", "disciple")
        if (bibleNames.any { q.contains(it) }) return true
        if (q.contains("bible") || q.contains("scripture") || q.contains("god") || q.contains("lord") || q.contains("christ")) return true
        return false
    }

    private suspend fun buildBibleContext(ref: String, question: String, requestedTranslation: String, wantsWebSources: Boolean = false, isBreakdown: Boolean = false, wantsWebSearch: Boolean = false, wantsWebSourcesExplicit: Boolean = false): String {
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
            // SOURCE RULE: Bible sources = verse refs, Web sources = real URLs
            val sourceRuleFixed = when {
                wantsWebSourcesExplicit -> "User explicitly asked for WEB sources. Give Sources at end as BOTH: (1) Verse refs from DB below (e.g. Genesis 1:1 NKJV) + (2) Up to 3 real web URLs. Do NOT invent URLs."
                wantsWebSources -> "User asked for sources. Give Sources as VERSE REFERENCES from DB text below (e.g. Genesis 1:1 NKJV), NOT web links. Do NOT invent biblegateway / biblehub URLs."
                else -> "User did NOT ask for sources / links. Do NOT add any Sources section, do NOT add any links, do NOT add any URLs, do NOT add any web references."
            }
            val webOverride = if (wantsWebSearch) {
                "*** USER EXPLICITLY REQUESTED WEB SEARCH ***\nUser asked for web search for this Bible question. Do NOT block web search. Use BOTH: DB verses below + Web results. If user asked for web sources, give real web URLs in Sources."
            } else {
                "Web search NOT requested for this Bible question. Use DB verses below. Do NOT force web links."
            }
            """
            $translationInstruction
            $webOverride
            SOURCE RULE - VERY IMPORTANT:
            $sourceRuleFixed
            BIBLE SOURCE RULE:
            - The verses / summary / commentary below come from the LOCAL DATABASE (NKJV DB on the device). They are NOT from the web.
            - NEVER present Bible verses as web links. NEVER invent a biblegateway.com / biblehub.com / gotquestions.org link for a Bible verse unless user explicitly asked for WEB sources AND you have real web results.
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