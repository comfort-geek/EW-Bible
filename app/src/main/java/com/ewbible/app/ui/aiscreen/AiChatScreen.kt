package com.ewbible.app.ui.aiscreen

import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.ui.viewmodel.ChatViewModel
import com.ewbible.app.logcat.CrashReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SOURCE_NUM_REGEX = Regex("(?m)^Source\\s*\\d+\\s*[-:.]\\s*")
private val SOURCE_NUM2_REGEX = Regex("(?m)^\\d+\\.\\s*Source\\s*[-:.]\\s*")
private val NUM_BEFORE_BRACKET_REGEX = Regex("(?m)^\\s*\\d+\\.\\s*(?=\\[)")
private val NUM_PAREN_BEFORE_BRACKET_REGEX = Regex("(?m)^\\s*\\d+\\)\\s*(?=\\[)")
private val QUOTE_REGEX = Regex("(?m)^\\s*>\\s*")
private val HEADING_MD_REGEX = Regex("(?m)^#{1,6}\\s*(.+)$")
private val BOLD_MD_REGEX = Regex("\\*\\*(.+?)\\*\\*")
private val BOLD_COUNT_REGEX = Regex("\\*\\*")
private val UNDER_BOLD_REGEX = Regex("__(.+?)__")
private val BULLET_REGEX = Regex("(?m)^\\s*\\*\\s+")
private val ITALIC_STAR_REGEX = Regex("(?<!\\*)\\*([^\\*\\n]+?)\\*(?!\\*)")
private val ITALIC_UNDER_REGEX = Regex("_(.+?)_")
private val HR_REGEX = Regex("(?m)^---\\s*$")
private val TRAILING_HASH_REGEX = Regex("#+\\s*$")
private val LINK_MD_REGEX = Regex("""\[([^\]]+)\]\((https?://[^)]+)\)""")
private val RAW_URL_REGEX = Regex("""https?://[^\s)]+""")
private val SOURCES_HEADING_REGEX = Regex("(?m)^\\s*(?:#{1,6}\\s*)?\\*\\*Sources\\*\\*\\s*:?\\s*$|^\\s*Sources\\s*:?\\s*$")
private val SOURCE_EXTRACT_REGEX = Regex("""\[([^\]]+)\]\((https?://[^)]+)\)|(https?://[^\s)]+)""")
private val LINK_TEXT_REGEX = Regex("""\*\*(.+?)\*\*|\*(.+?)\*|_(.+?)_|\[([^\]]+)\]\((https?://[^)]+)\)|(https?://[^\s)]+)""")
private val BOLD_CLEAN_REGEX = Regex("\\*\\*(.+?)\\*\\*")
private val UNDER_CLEAN_REGEX = Regex("__(.+?)__")

private fun cleanSourceNumbering(text: String): String {
    return text
        .replace(SOURCE_NUM_REGEX, "")
        .replace(SOURCE_NUM2_REGEX, "")
        .replace(NUM_BEFORE_BRACKET_REGEX, "")
        .replace(NUM_PAREN_BEFORE_BRACKET_REGEX, "")
}

private fun cleanMarkdownForDisplay(text: String): String {
    var t = cleanSourceNumbering(text)
    t = t.replace(QUOTE_REGEX, "")
    t = t.replace(">", "")
    t = t.replace(HEADING_MD_REGEX, "**$1**")
    t = t.replace("```", "")
    t = t.replace(HR_REGEX, "")
    val boldCount = BOLD_COUNT_REGEX.findAll(t).count()
    if (boldCount % 2 == 1) {
        val last = t.lastIndexOf("**")
        if (last >= 0) t = t.removeRange(last, last + 2)
    }
    val bolds = mutableListOf<String>()
    t = BOLD_MD_REGEX.replace(t) { match ->
        bolds.add(match.groupValues[1])
        "\u0000BOLD${bolds.size - 1}\u0000"
    }
    val bolds2 = mutableListOf<String>()
    t = UNDER_BOLD_REGEX.replace(t) { match ->
        bolds2.add(match.groupValues[1])
        "\u0000BOLD2${bolds2.size - 1}\u0000"
    }
    t = t.replace(BULLET_REGEX, "• ")
    t = ITALIC_STAR_REGEX.replace(t) { "**${it.groupValues[1]}**" }
    t = ITALIC_UNDER_REGEX.replace(t) { "**${it.groupValues[1]}**" }
    t = t.replace("`", "")
    bolds.forEachIndexed { index, bold ->
        t = t.replace("\u0000BOLD$index\u0000", "**$bold**")
    }
    bolds2.forEachIndexed { index, bold ->
        t = t.replace("\u0000BOLD2$index\u0000", "**$bold**")
    }
    t = t.replace(TRAILING_HASH_REGEX, "")
    return t.trim()
}

private fun cleanForCopy(text: String): String {
    return cleanMarkdownForDisplay(text)
        .replace(BOLD_CLEAN_REGEX, "$1")
        .replace(UNDER_CLEAN_REGEX, "$1")
        .replace("*", "")
}

private data class SourceItem(val title: String, val url: String)

private fun userAskedForSources(query: String): Boolean {
    val q = query.lowercase()
    return listOf(
        "source", "sources", "link", "links", "reference", "references",
        "citation", "citations", "cite", "where did you get",
        "where is this from", "provide link", "give me link", "send link",
        "show me the source", "share link", "url", "website",
        "web", "online", "google", "search"
    ).any { q.contains(it) }
}

private fun stripSourcesSection(text: String): String {
    val match = SOURCES_HEADING_REGEX.find(text) ?: return text
    return text.substring(0, match.range.first).trim()
}

private fun stripInlineLinks(text: String): String {
    var t = text.replace(LINK_MD_REGEX, "$1")
    t = t.replace(RAW_URL_REGEX, "")
    return t
}

private fun splitSources(text: String): Pair<String, List<SourceItem>> {
    val match = SOURCES_HEADING_REGEX.find(text) ?: return text to emptyList()
    val main = text.substring(0, match.range.first).trim()
    val raw = text.substring(match.range.last + 1).trim()
    val sources = mutableListOf<SourceItem>()
    SOURCE_EXTRACT_REGEX.findAll(raw).forEach { m ->
        val url = m.groups[2]?.value ?: m.groups[3]?.value ?: return@forEach
        val domain = domainOf(url)
        sources.add(SourceItem(domain, url))
    }
    return main to sources.distinctBy { it.url }.take(3)
}

private fun domainOf(url: String): String {
    return url.removePrefix("https://").removePrefix("http://")
        .removePrefix("www.").substringBefore("/").substringBefore("?")
}

@Composable
private fun LinkText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    isUser: Boolean = false
) {
    val uriHandler = LocalUriHandler.current
    val cleanText = remember(text, isUser) { if (isUser) text else cleanMarkdownForDisplay(text) }
    val linkStyle = SpanStyle(color = Color(0xFF1A73E8), textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Bold)
    val annotated = remember(cleanText, color) {
        buildAnnotatedString {
            var lastIndex = 0
            LINK_TEXT_REGEX.findAll(cleanText).forEach { match ->
                if (match.range.first > lastIndex) {
                    append(cleanText.substring(lastIndex, match.range.first))
                }
                val boldText = match.groups[1]?.value
                val italicStar = match.groups[2]?.value
                val italicUnder = match.groups[3]?.value
                val linkTitle = match.groups[4]?.value
                val linkUrl = match.groups[5]?.value
                val rawUrl = match.groups[6]?.value
                when {
                    boldText != null -> {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(boldText) }
                    }
                    italicStar != null -> {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold)) { append(italicStar) }
                    }
                    italicUnder != null -> {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold)) { append(italicUnder) }
                    }
                    linkTitle != null && linkUrl != null -> {
                        val finalUrl = linkUrl
                        withLink(
                            LinkAnnotation.Url(
                                url = finalUrl,
                                styles = TextLinkStyles(style = linkStyle),
                                linkInteractionListener = {
                                    try { uriHandler.openUri(finalUrl) } catch (e: Exception) {
                                        CrashReporter.recordNonFatal("AiChat-OpenLink", e)
                                    }
                                }
                            )
                        ) { append(linkTitle) }
                    }
                    rawUrl != null -> {
                        var cleaned: String = rawUrl
                        while (cleaned.endsWith(".") || cleaned.endsWith(",") || cleaned.endsWith(")") || cleaned.endsWith("]")) {
                            cleaned = cleaned.dropLast(1)
                        }
                        val finalUrl = cleaned
                        withLink(
                            LinkAnnotation.Url(
                                url = finalUrl,
                                styles = TextLinkStyles(style = linkStyle.copy(fontWeight = FontWeight.Normal)),
                                linkInteractionListener = {
                                    try { uriHandler.openUri(finalUrl) } catch (e: Exception) {
                                        CrashReporter.recordNonFatal("AiChat-OpenLink", e)
                                    }
                                }
                            )
                        ) { append(finalUrl) }
                    }
                }
                lastIndex = match.range.last + 1
            }
            if (lastIndex < cleanText.length) append(cleanText.substring(lastIndex))
        }
    }
    Text(
        text = annotated,
        style = LocalTextStyle.current.copy(color = color, fontSize = 15.sp, lineHeight = 22.sp),
        modifier = modifier
    )
}

@Composable
private fun MessageBubble(
    text: String,
    isUser: Boolean,
    textColor: Color,
    gold: Color,
    panel: Color,
    showSources: Boolean = false,
    provider: String = "",
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val textForDisplay = remember(text, isUser, showSources) {
        if (isUser || showSources) text else stripInlineLinks(stripSourcesSection(text))
    }
    val cleanTextForCopy = remember(textForDisplay) { cleanForCopy(textForDisplay) }
    val (mainText, sources) = remember(textForDisplay, isUser, showSources) {
        if (isUser || !showSources) textForDisplay to emptyList() else splitSources(textForDisplay)
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(if (isUser) 0.85f else 0.95f)
                .background(if (isUser) gold else panel, RoundedCornerShape(12.dp))
                .padding(12.dp)
        ) {
            Column {
                LinkText(text = mainText, color = if (isUser) Color.White else textColor, modifier = Modifier.fillMaxWidth(), isUser = isUser)
                if (sources.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(top = 12.dp, bottom = 8.dp), color = Color(0xFFE0E0E0))
                    Text(text = "Sources", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                    sources.forEach { s ->
                        Text(
                            text = s.title,
                            fontSize = 13.sp,
                            color = Color(0xFF1A73E8),
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier.fillMaxWidth().clickable {
                                try { uriHandler.openUri(s.url) } catch (e: Exception) {
                                    CrashReporter.recordNonFatal("AiChat-OpenSource", e)
                                }
                            }.padding(vertical = 5.dp)
                        )
                    }
                }
            }
        }
        if (!isUser) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Copied", cleanTextForCopy)))
                            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(imageVector = Icons.Default.ContentCopy, contentDescription = "Copy", tint = Color.Gray, modifier = Modifier.size(16.dp))
                }
                if (provider.isNotBlank()) {
                    Text(text = "Answered by $provider", fontSize = 10.sp, color = Color.Gray)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiChatScreen(
    viewModel: ChatViewModel,
    currentRef: String,
    background: Color,
    textColor: Color,
    gold: Color,
    panel: Color,
    onClose: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    var input by remember { mutableStateOf("") }
    var selectedImage by remember { mutableStateOf<Bitmap?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    var selectedTranslation by remember { mutableStateOf("NKJV") }
    val translations = remember { listOf("NKJV", "KJV", "NIV", "ESV", "CSB") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            scope.launch(Dispatchers.IO) {
                val bitmap = runCatching {
                    val source = ImageDecoder.createSource(context.contentResolver, it)
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        val max = 1024
                        val scale = maxOf(info.size.width / max.toFloat(), info.size.height / max.toFloat(), 1f)
                        if (scale > 1f) decoder.setTargetSize((info.size.width / scale).toInt(), info.size.height / scale.toInt())
                    }
                }.onFailure { CrashReporter.recordNonFatal("AiChat-DecodeImage", it) }.getOrNull()
                if (bitmap != null) withContext(Dispatchers.Main) { selectedImage = bitmap }
            }
        }
    }

    LaunchedEffect(currentRef) {
        if (currentRef.isNotBlank()) {
            viewModel.setScreenContext(currentRef, selectedTranslation)
        }
    }

    LaunchedEffect(state.currentTranslation) {
        if (selectedTranslation != state.currentTranslation) {
            selectedTranslation = state.currentTranslation
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshModels(context)
        viewModel.loadChats()
    }

    // ✅ RESUME + MULTI-CONVERSATION
    // Don't create a DB chat on open. Resume last chat if any.
    // User switches chats ONLY via History sheet or + button.
    LaunchedEffect(state.chatsLoaded) {
        if (!state.chatsLoaded) return@LaunchedEffect
        if (state.currentChatId == null && state.chats.isNotEmpty()) {
            viewModel.openChat(state.chats.first().id)
        }
    }

    var userAtBottom by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total == 0) true
            else {
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= total - 2
            }
        }.collect { userAtBottom = it }
    }

    val totalItems = state.messages.size + if (state.isLoading) 1 else 0
    LaunchedEffect(state.messages.size, state.isLoading) {
        if (totalItems == 0) return@LaunchedEffect
        if (!userAtBottom) return@LaunchedEffect
        runCatching { listState.scrollToItem(totalItems - 1) }
    }

    val showSourcesById = remember(state.messages) {
        val map = mutableMapOf<String, Boolean>()
        var lastUserAsked = false
        for (msg in state.messages) {
            if (msg.isUser) {
                lastUserAsked = userAskedForSources(msg.text)
                map[msg.id] = false
            } else {
                map[msg.id] = lastUserAsked
            }
        }
        map
    }
    val lastUserAskedForStreaming = remember(state.messages) {
        state.messages.lastOrNull { it.isUser }?.let { userAskedForSources(it.text) } ?: false
    }
    val displayStreaming = remember(state.streamingText, lastUserAskedForStreaming) {
        if (lastUserAskedForStreaming) state.streamingText else stripInlineLinks(stripSourcesSection(state.streamingText))
    }

    val gray = remember { Color.Gray }
    val titleText = "Ask Anything"
    val thinkingText = "Thinking..."
    // Show current chat ref if any, else screen ref
    val headerRef = state.currentBibleRef.ifBlank { currentRef }
    val currentChatTitle = state.chats.firstOrNull { it.id == state.currentChatId }?.title ?: ""

    if (showHistory) {
        ModalBottomSheet(onDismissRequest = { showHistory = false }) {
            Column(modifier = Modifier.fillMaxHeight(0.7f)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Chat History", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    // ✅ New conversation from History too
                    TextButton(onClick = {
                        viewModel.startNewChat(currentRef, selectedTranslation)
                        showHistory = false
                    }) { Text("New Chat", color = gold, fontWeight = FontWeight.Bold) }
                }
                if (state.chats.isEmpty()) {
                    Text("No chats yet. Tap New Chat to start.", color = gray, fontSize = 14.sp, modifier = Modifier.padding(16.dp))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxHeight(), contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(state.chats, key = { it.id }) { chat ->
                            val isActive = chat.id == state.currentChatId
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .background(if (isActive) panel else Color.Transparent)
                                    .clickable { viewModel.openChat(chat.id); showHistory = false }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        chat.title,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (isActive) gold else textColor
                                    )
                                    Text(chat.ref, fontSize = 12.sp, color = gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (isActive) Text("Current", fontSize = 11.sp, color = gold, fontWeight = FontWeight.Bold)
                                }
                                IconButton(onClick = { viewModel.deleteChat(chat.id) }) { Icon(Icons.Default.Delete, null, tint = gray) }
                            }
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        containerColor = background,
        topBar = {
            Column(modifier = Modifier.background(background).statusBarsPadding()) {
                Row(modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Close, null, tint = textColor) }
                    IconButton(onClick = { showHistory = true }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.History, null, tint = textColor) }
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = titleText,
                            color = textColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (currentChatTitle.isNotBlank()) {
                            Text(
                                text = currentChatTitle,
                                color = gray,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (headerRef.isNotBlank()) {
                        Text(
                            text = headerRef,
                            color = gold,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    // ✅ + = New Conversation, clean history, no confusion
                    IconButton(onClick = { viewModel.startNewChat(currentRef, selectedTranslation) }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Add, null, tint = gold) }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    translations.forEach { t ->
                        val isSelected = selectedTranslation == t
                        Box(
                            modifier = Modifier.weight(1f).height(32.dp).background(if (isSelected) gold else panel, shape = RoundedCornerShape(16.dp))
                                .clickable {
                                    selectedTranslation = t
                                    viewModel.setChatTranslation(t)
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(t, color = if (isSelected) Color.White else textColor, fontSize = 12.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding).background(background)) {
            // ✅ Empty state for multi-chat: show hint, don't auto-create DB chat
            if (state.messages.isEmpty() && !state.isLoading) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (state.currentChatId == null && state.chats.isNotEmpty()) "Resuming your last chat..." else if (headerRef.isNotBlank()) "Ask about $headerRef" else "Ask anything",
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = textColor
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Tap + for a new conversation.\nTap History to switch chats.",
                            fontSize = 13.sp,
                            color = gray,
                            lineHeight = 19.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp)
                ) {
                    items(state.messages, key = { it.id }, contentType = { if (it.isUser) "user" else "ai" }) { msg ->
                        MessageBubble(
                            text = msg.text,
                            isUser = msg.isUser,
                            textColor = textColor,
                            gold = gold,
                            panel = panel,
                            showSources = showSourcesById[msg.id] ?: false,
                            provider = msg.provider
                        )
                    }
                    if (state.isLoading) {
                        item(key = "loading", contentType = "loading") {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                                Box(modifier = Modifier.fillMaxWidth(0.95f).background(panel, RoundedCornerShape(12.dp)).padding(10.dp)) {
                                    if (state.streamingText.isNotEmpty()) {
                                        LinkText(text = displayStreaming, color = textColor, modifier = Modifier.fillMaxWidth())
                                    } else {
                                        Text(text = thinkingText, color = textColor, fontSize = 15.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (selectedImage != null) {
                Row(modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Image attached ✓", color = gold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { selectedImage = null }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) { Text("Remove", fontSize = 12.sp) }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(background)
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { picker.launch("image/*") }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Image, null, tint = gold, modifier = Modifier.size(20.dp)) }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text(if (state.isLoading) "Type next question..." else "Ask anything...", maxLines = 1, fontSize = 14.sp) },
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp, max = 110.dp),
                    maxLines = 3,
                    singleLine = false,
                    enabled = true,
                    textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
                    shape = RoundedCornerShape(22.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = panel,
                        unfocusedContainerColor = panel
                    )
                )
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = {
                        val q = input.trim()
                        if (q.isBlank()) return@IconButton
                        // ✅ Send uses current chat's ref if set, else screen ref
                        // This keeps Genesis 12 chat on Genesis 12 even after you switch Bible tabs
                        val refToSend = state.currentBibleRef.ifBlank { currentRef }
                        viewModel.send(q, refToSend, selectedImage, selectedTranslation)
                        input = ""
                        selectedImage = null
                        userAtBottom = true
                    },
                    enabled = input.isNotBlank(),
                    modifier = Modifier.size(36.dp)
                ) { Icon(Icons.AutoMirrored.Filled.Send, null, tint = if (input.isNotBlank()) gold else gray, modifier = Modifier.size(20.dp)) }
            }
        }
    }
}