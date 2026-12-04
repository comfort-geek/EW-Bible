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
// FIX: Never treat chapter/verse/book as a book name. Allow "Genesis chapter 1" form.
private val VERSE_REF_REGEX = Regex("""\b((?:1|2|3)\s+)?([A-Za-z]+)(?:\s+chapter)?\s+(\d+)(?::(\d+)(?:-(\d+))?)?""")
private val PARSE_REF_REGEX = Regex("""^\s*(?:(1|2|3)\s+)?([A-Za-z]+)(?:\s+chapter)?\s+(\d+)(?::(\d+)(?:-(\d+))?)?\s*$""")
private val BAD_BOOK_NAMES = setOf("chapter", "verse", "verses", "book", "the", "about", "what", "explain")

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

    // Kept so old callers don't break. Worker owns models now, no picker.
    fun refreshModels(context: Context) {
        viewModelScope.launch {
            runCatching { aiRepository.refreshModels(context) }
        }
    }

    // Kept for old UI callers that still call setSelectedModel()
    fun setSelectedModel(model: String) { /* no-op: worker picks model */ }

    fun loadChats() {
        viewModelScope.launch {
            val entities = runCatching { bibleDao.getAllChatsSync() }.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    chats = entities.map { ChatItem(it.id, it.title, it.ref) },
                    chatsLoaded = true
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
                val liveRef = when {
                    pendingScreenRef.isNotBlank() -> pendingScreenRef
                    bibleRef.isNotBlank() -> bibleRef
                    else -> entity.ref
                }
                bibleRef = liveRef
                _state.update {
                    it.copy(
                        currentChatId = chatId,
                        messages = msgsMap(chatId),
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

    private suspend fun msgsMap(chatId: Int): List<ChatMessage> {
        val msgs = runCatching { bibleDao.getMessagesForChatSync(chatId) }.getOrDefault(emptyList())
        return msgs.map { m -> ChatMessage(m.id.toString(), m.text, m.isUser, "") }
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
        }.trim()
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

            // FULL BIBLE DB ACCESS, NO DECISIONS:
            // Send BOTH screen passage AND mentioned passage.
            // Worker decides which is relevant.
            val questionRef = runCatching { extractVerseRef(q) }.getOrNull()
            val activeRef = questionRef ?: useRef.ifBlank { "" }
            val bibleContext = runCatching {
                buildFullDbContext(
                    question = q,
                    screenRef = useRef,
                    questionRef = questionRef,
                    translation = useTranslation
                )
            }.getOrDefault("")

            val aiBuilder = StringBuilder()
            try {
                aiRepository.askStreaming(
                    question = q,
                    currentRef = activeRef,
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

    // ---------- PRIMARY = BIBLE DB, NOT COMMENTARY ----------
    // Chat context comes from BIBLE DB only.
    // Commentary is NOT loaded for chat - it lives only in Commentary tab.
    // Returns BOTH passages so Worker has full BIBLE DB to decide from.
    private suspend fun buildFullDbContext(
        question: String,
        screenRef: String,
        questionRef: String?,
        translation: String
    ): String {
        return runCatching {
            val sb = StringBuilder()

            // 1. Screen passage - BIBLE DB ONLY
            if (screenRef.isNotBlank()) {
                val screenBlock = runCatching { buildOnePassage(screenRef, "ON-SCREEN PASSAGE", translation, includeCommentary = false) }.getOrDefault("")
                if (screenBlock.isNotBlank()) sb.append(screenBlock).append("\n\n")
            }

            // 2. Mentioned passage - BIBLE DB ONLY, even if different from screen
            // e.g. screen = Genesis 1, question = "explain John 3:16" -> send both
            if (!questionRef.isNullOrBlank() && questionRef.trim() != screenRef.trim()) {
                val mentionedBlock = runCatching { buildOnePassage(questionRef, "MENTIONED IN QUESTION", translation, includeCommentary = false) }.getOrDefault("")
                if (mentionedBlock.isNotBlank()) sb.append(mentionedBlock).append("\n\n")
            }

            sb.toString().trim()
        }.getOrDefault("")
    }

    private suspend fun buildOnePassage(
        ref: String,
        label: String,
        requestedTranslation: String,
        includeCommentary: Boolean = false // PRIMARY = BIBLE, commentary OFF by default for chat
    ): String {
        // FIX: parseRef can throw - never let DB context crash chat
        val parsed = runCatching { parseRef(ref) }.getOrNull() ?: return "Current passage: $ref ($requestedTranslation)"
        val (bookId, bookName, chapter, verseFrom, verseTo) = parsed
        return runCatching {
            // 1. PRIMARY: BIBLE DB - always load this first, always return this even if rest fails
            val versesRaw = bibleDao.getVerseRange(bookId, chapter, 1, 200)
                .joinToString("\n") { "${it.verse}: ${it.text}" }
                .take(9000)

            if (versesRaw.isBlank()) {
                return@runCatching "Current passage: $ref ($requestedTranslation)"
            }

            // 2. SECONDARY: Summary from BIBLE DB (same row, cheap) - NOT commentary
            val firstVerse = runCatching { bibleDao.getVerse(bookId, chapter, 1) }.getOrNull()
            val summaryText = if (firstVerse?.summary != null) {
                "Summary: ${firstVerse.summary}\nWhat happened: ${firstVerse.whatHappened}\nApplication: ${firstVerse.application}"
            } else ""
            val summaryCapped = summaryText.take(1500)

            // 3. TERTIARY: Commentary - ONLY if explicitly asked, capped small, never blocks Bible
            var commentaryPlain = ""
            if (includeCommentary) {
                commentaryPlain = runCatching {
                    val compressed = bibleDao.getCommentaryCompressed(bookId, chapter) ?: return@runCatching ""
                    val html = CommentaryHelper.getHtmlCommentary(bookId, chapter, compressed)
                    stripHtml(html).take(1500) // was 6500 -> now 1500, Bible stays primary
                }.getOrDefault("")
            }

            """
            $label: $bookName $chapter${if (verseFrom != null) ":$verseFrom${if (verseTo != null && verseTo != verseFrom) "-$verseTo" else ""}" else ""} ($requestedTranslation)
            Verses (from local BIBLE DB - FULL CHAPTER):
            $versesRaw
            Summary (from local BIBLE DB):
            $summaryCapped
            ${if (commentaryPlain.isNotBlank()) "Commentary (from local DB - secondary):\n$commentaryPlain" else ""}
            """.trimIndent()
        }.getOrDefault("Current passage: $ref ($requestedTranslation)")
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
        // Find all matches, skip "chapter 1" / "verse 2" junk, keep first real book
        val matches = VERSE_REF_REGEX.findAll(text)
        for (m in matches) {
            val prefix = m.groups[1]?.value?.trim()
            val nameRaw = m.groups[2]?.value ?: continue
            if (nameRaw.lowercase() in BAD_BOOK_NAMES) continue
            val chapter = m.groups[3]?.value ?: continue
            val verse = m.groups[4]?.value
            val verseTo = m.groups[5]?.value
            val bookPart = if (!prefix.isNullOrBlank()) "$prefix $nameRaw" else nameRaw
            // Validate it's a real book - if not, skip it, don't crash
            val isReal = runCatching { BookCatalog.id(bookPart); true }.getOrDefault(false)
            if (!isReal) continue
            return if (verse != null) {
                if (verseTo != null && verseTo != verse) "$bookPart $chapter:$verse-$verseTo"
                else "$bookPart $chapter:$verse"
            } else {
                "$bookPart $chapter"
            }
        }
        return null
    }

    private fun parseRef(ref: String): ParsedRef? {
        // Normalize "Genesis chapter 1" -> "Genesis 1", "Genesis 1:1" stays
        val cleaned = ref.trim()
            .replace(Regex("(?i)\\bchapter\\b"), " ")
            .replace(Regex("(?i)\\bverse\\b"), " ")
            .replace(WS_REGEX, " ")
            .trim()
        if (cleaned.isBlank()) return null
        val m = PARSE_REF_REGEX.find(cleaned) ?: return null
        val prefix = m.groups[1]?.value
        val nameRaw = (if (prefix != null) "$prefix ${m.groups[2]?.value}" else m.groups[2]?.value) ?: return null
        if (nameRaw.lowercase() in BAD_BOOK_NAMES) return null
        val chapter = m.groups[3]?.value?.toIntOrNull() ?: return null
        val verseFrom = m.groups[4]?.value?.toIntOrNull()
        val verseTo = m.groups[5]?.value?.toIntOrNull()
        // FIX: Never throw - return null if unknown book
        val bookId = runCatching { BookCatalog.id(nameRaw) }.getOrNull() ?: return null
        return ParsedRef(bookId, BookCatalog.name(bookId), chapter, verseFrom, verseTo)
    }
}