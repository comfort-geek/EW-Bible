package com.ewbible.app.ui.aiscreen

import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.ui.theme.Gold
import com.ewbible.app.ui.viewmodel.ChatViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val LightGray = Color(0xFFF0F0F0)
private val White = Color.White
private val Green = Color(0xFF4CAF50)
private val Red = Color(0xFFF44336)
private val Purple = Color(0xFF9C27B0)

private val Translations = listOf("NKJV", "KJV", "NIV", "ESV", "CSB")
private const val READ_MORE_LIMIT = 1200
private const val MAX_INPUT_LENGTH = 4000

private enum class AiLogoState { IDLE, THINKING, STREAMING }

private fun cleanInput(raw: String): String {
    if (raw.isEmpty()) return ""
    val capped = raw.take(MAX_INPUT_LENGTH)
    val sb = StringBuilder(capped.length)
    for (ch in capped) {
        when {
            ch == '\n' -> sb.append('\n')
            ch == '\t' -> sb.append(' ')
            ch == '\r' -> {}
            ch.code < 32 -> {}
            ch.code == 0x200B || ch.code == 0x200C || ch.code == 0x200D ||
            ch.code == 0xFEFF || ch.code == 0x00AD -> {}
            else -> sb.append(ch)
        }
    }
    var out = sb.toString()
    while (out.contains("\n\n\n\n")) out = out.replace("\n\n\n\n", "\n\n\n")
    return out
}

private fun cleanForSend(raw: String): String {
    val cleaned = cleanInput(raw).trim()
    if (cleaned.isEmpty()) return ""
    return cleaned.replace(Regex("\n{4,}"), "\n\n\n")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AiChatScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    currentRef: String = "",
    translation: String = "NKJV"
) {
    val state = viewModel.state.collectAsState().value
    var input by remember { mutableStateOf("") }
    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    var showRecent by remember { mutableStateOf(false) }
    val recentSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    // STABLE: Track if user scrolled up. If true, do NOT auto-scroll.
    var userScrolledUp by remember { mutableStateOf(false) }

    val selectedTranslation = if (state.currentTranslation.isNotBlank()) state.currentTranslation else translation
    val effectiveRef = if (state.currentBibleRef.isNotBlank()) state.currentBibleRef else currentRef

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? -> selectedImageUri = uri }

    fun uriToBitmap(uri: Uri) = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri))
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
        }
    } catch (_: Exception) { null }

    fun copyText(text: String) {
        clipboard.setText(AnnotatedString(text.take(10000)))
        scope.launch { snackbarHostState.showSnackbar("Copied!") }
    }

    fun doSend() {
        val question = cleanForSend(input)
        val hasImage = selectedImageUri != null
        if (state.isLoading) return
        if (question.isEmpty() && !hasImage) return
        userScrolledUp = false
        viewModel.send(
            question = question,
            ref = state.currentBibleRef,
            image = selectedImageUri?.let { uriToBitmap(it) },
            translation = state.currentTranslation,
            model = state.selectedModel
        )
        input = ""
        selectedImageUri = null
        keyboardController?.hide()
    }

    LaunchedEffect(currentRef, translation) {
        val cleanRef = currentRef.trim()
        if (cleanRef.isNotBlank()) viewModel.setScreenContext(cleanRef, translation)
    }

    // STABLE: Watch real scroll position, not layoutInfo in a LaunchedEffect that fires on every recomposition.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .distinctUntilChanged()
            .collect { (isScrolling, lastVisible) ->
                if (!isScrolling) return@collect
                val total = listState.layoutInfo.totalItemsCount
                if (total == 0 || lastVisible == null) return@collect
                // If user is more than 2 items away from bottom, they scrolled up - stop auto-scroll
                userScrolledUp = (total - 1 - lastVisible) > 2
            }
    }

    // STABLE: Only scroll when message count / streaming changes, and only if user is at bottom.
    // Uses scrollToItem (instant, no animation jump), never animateScrollToItem.
    val scrollTrigger = state.messages.size to (state.streamingText.isNotBlank())
    LaunchedEffect(scrollTrigger) {
        if (userScrolledUp) return@LaunchedEffect
        val total = state.messages.size + if (state.streamingText.isNotBlank()) 1 else 0
        if (total == 0) return@LaunchedEffect
        // Wait one frame so LazyColumn has laid out the new item, then jump once - no animation
        kotlinx.coroutines.delay(16)
        runCatching { listState.scrollToItem(total - 1) }
    }

    val logoState = when {
        state.isLoading -> AiLogoState.THINKING
        state.streamingText.isNotBlank() -> AiLogoState.STREAMING
        else -> AiLogoState.IDLE
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Bible Assistant",
                            color = Color.Black,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        // STABLE: Fixed box so logo pulse never pushes title
                        Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                            AiChatTriangleLogo(state = logoState)
                        }
                    }
                },
                navigationIcon = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(0.dp),
                        modifier = Modifier.padding(start = 2.dp)
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.ArrowBack, "Back", tint = Color.Black, modifier = Modifier.size(22.dp))
                        }
                        IconButton(onClick = { viewModel.startNewChatForced(ref = effectiveRef) }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.Add, "New chat", tint = Color.Black, modifier = Modifier.size(22.dp))
                        }
                        IconButton(onClick = { showRecent = true }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.History, "Recent chats", tint = Color.Black, modifier = Modifier.size(22.dp))
                        }
                    }
                },
                actions = {},
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = LightGray,
                    titleContentColor = Color.Black,
                    navigationIconContentColor = Color.Black,
                    actionIconContentColor = Color.Black
                )
            )
        },
        containerColor = LightGray
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
                // STABLE: Keyboard pushes content smoothly instead of jumping the whole list
                .imePadding()
        ) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().background(LightGray),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(Translations) { translationName ->
                    val isSelected = translationName == selectedTranslation
                    FilterChip(
                        selected = isSelected,
                        onClick = { if (!isSelected) viewModel.setScreenContext(effectiveRef, translationName) },
                        label = {
                            Text(
                                text = translationName,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = if (isSelected) Gold else White,
                            labelColor = if (isSelected) Color.Black else Color.DarkGray,
                            selectedContainerColor = Gold,
                            selectedLabelColor = Color.Black
                        ),
                        border = null
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // STABLE: key + contentType prevents items being recreated / jumping on streaming
                items(state.messages, key = { it.id }, contentType = { if (it.isUser) "user" else "ai" }) { message ->
                    val isExpanded = expanded[message.id] == true
                    val safeText = message.text.take(20000)
                    val isLong = !message.isUser && safeText.length > READ_MORE_LIMIT
                    val displayText = if (isLong && !isExpanded) safeText.take(READ_MORE_LIMIT) + "…" else safeText
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = if (message.isUser) Alignment.End else Alignment.Start
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = if (message.isUser) Alignment.CenterEnd else Alignment.CenterStart
                        ) {
                            Card(
                                shape = if (message.isUser) {
                                    RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp)
                                } else {
                                    RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp)
                                },
                                colors = CardDefaults.cardColors(containerColor = if (message.isUser) Gold else White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                modifier = Modifier.widthIn(max = 300.dp).padding(horizontal = 4.dp)
                                    .combinedClickable(onClick = {}, onLongClick = { copyText(message.text) })
                            ) {
                                Column {
                                    Text(
                                        text = remember(displayText) { markdownToAnnotatedString(displayText) },
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        color = if (message.isUser) Color.Black else Color.DarkGray,
                                        lineHeight = 22.sp
                                    )
                                    if (isLong) {
                                        TextButton(
                                            onClick = { expanded[message.id] = !isExpanded },
                                            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                                        ) {
                                            Text(
                                                text = if (isExpanded) "Show less" else "Read more",
                                                fontWeight = FontWeight.Bold,
                                                color = Color.Black
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (!message.isUser) {
                            Row(modifier = Modifier.padding(start = 8.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { copyText(message.text) }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Filled.ContentCopy, "Copy", tint = Color.Gray, modifier = Modifier.size(16.dp))
                                }
                                if (message.provider.isNotBlank()) {
                                    Text(text = message.provider, color = Color.Gray)
                                }
                            }
                        }
                    }
                }

                // STABLE: Streaming is always ONE item with key "streaming" - never added/removed per chunk
                if (state.streamingText.isNotBlank()) {
                    item(key = "streaming", contentType = "streaming") {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                            Card(
                                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp),
                                colors = CardDefaults.cardColors(containerColor = White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                modifier = Modifier.widthIn(max = 300.dp).padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = remember(state.streamingText) { markdownToAnnotatedString(state.streamingText.take(20000)) },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    color = Color.DarkGray,
                                    lineHeight = 22.sp
                                )
                            }
                        }
                    }
                }
            }

            if (selectedImageUri != null) {
                Box(modifier = Modifier.padding(start = 12.dp, bottom = 4.dp)) {
                    val bitmap = remember(selectedImageUri) { selectedImageUri?.let { uriToBitmap(it) } }
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Selected image",
                            modifier = Modifier.size(80.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop
                        )
                    }
                    IconButton(
                        onClick = { selectedImageUri = null },
                        modifier = Modifier.align(Alignment.TopEnd).size(24.dp).background(Color.Black, CircleShape)
                    ) {
                        Icon(Icons.Filled.Close, "Remove image", tint = White, modifier = Modifier.size(14.dp))
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().background(LightGray).navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { imagePicker.launch("image/*") }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.AttachFile, "Attach image", tint = Color.DarkGray)
                }
                TextField(
                    value = input,
                    onValueChange = { newValue ->
                        val cleaned = cleanInput(newValue)
                        input = cleaned
                    },
                    placeholder = { Text(text = "Type a message...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    // STABLE: Fixed height range - typing new lines won't push list up/down violently
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp, max = 120.dp).focusRequester(focusRequester),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = White,
                        unfocusedContainerColor = White,
                        disabledContainerColor = White,
                        cursorColor = Color.Black,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp),
                    enabled = !state.isLoading
                )
                IconButton(
                    onClick = { doSend() },
                    modifier = Modifier.size(40.dp),
                    enabled = (cleanForSend(input).isNotBlank() || selectedImageUri != null) && !state.isLoading
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if ((cleanForSend(input).isNotBlank() || selectedImageUri != null) && !state.isLoading) Gold else Color.Gray
                    )
                }
            }
        }
    }

    if (showRecent) {
        ModalBottomSheet(
            onDismissRequest = { showRecent = false },
            sheetState = recentSheetState,
            containerColor = White
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Recent chats",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Black,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        viewModel.startNewChatForced(ref = effectiveRef)
                        showRecent = false
                    }) { Text("+ New chat", fontWeight = FontWeight.Bold, color = Color.Black) }
                }
                Spacer(modifier = Modifier.size(8.dp))
                if (state.chats.isEmpty()) {
                    Text(text = "No recent chats yet.", fontSize = 14.sp, color = Color.Gray)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(state.chats, key = { it.id }) { chat ->
                            val isCurrent = chat.id == state.currentChatId
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isCurrent) Color(0xFFFFF3CD) else LightGray)
                                    .clickable { viewModel.openChat(chat.id); showRecent = false }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = chat.title.ifBlank { "New Chat" },
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.Black,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (chat.ref.isNotBlank()) {
                                        Text(text = chat.ref, fontSize = 12.sp, color = Color.Gray, maxLines = 1)
                                    }
                                    if (isCurrent) {
                                        Text(text = "Current", fontSize = 11.sp, color = Gold, fontWeight = FontWeight.Bold)
                                    }
                                }
                                IconButton(onClick = { viewModel.deleteChat(chat.id) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Filled.Delete, "Delete chat", tint = Red, modifier = Modifier.size(20.dp))
                                }
                            }
                            Spacer(modifier = Modifier.size(8.dp))
                        }
                    }
                }
                Spacer(modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun TriangleDots() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Green))
        Spacer(modifier = Modifier.size(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Red))
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Purple))
        }
    }
}

@Composable
private fun AiChatTriangleLogo(state: AiLogoState) {
    if (state == AiLogoState.IDLE) {
        Box(modifier = Modifier.alpha(0.55f)) { TriangleDots() }
        return
    }
    val isThinking = state == AiLogoState.THINKING
    val duration = if (isThinking) 180 else 550
    val blurAmount = if (isThinking) 8.dp else 4.dp
    val maxScale = if (isThinking) 1.18f else 1.08f
    val infinite = rememberInfiniteTransition(label = "logoGlow")
    val pulse by infinite.animateFloat(
        initialValue = 0.7f, targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(duration, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "pulse"
    )
    val scale by infinite.animateFloat(
        initialValue = 1f, targetValue = maxScale,
        animationSpec = infiniteRepeatable(animation = tween(duration, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "scale"
    )
    Box(contentAlignment = Alignment.Center) {
        Box(modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale; alpha = pulse }.blur(blurAmount)) { TriangleDots() }
        Box(modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale; alpha = 0.85f + (pulse * 0.15f) }) { TriangleDots() }
    }
}

private fun markdownToAnnotatedString(markdown: String): AnnotatedString {
    if (markdown.isEmpty()) return AnnotatedString("")
    val safe = markdown.take(20000)
    return buildAnnotatedString {
        var position = 0
        var guard = 0
        while (position < safe.length && guard < 5000) {
            guard++
            val candidates = listOf("**", "__", "*", "_")
                .mapNotNull { marker -> safe.indexOf(marker, position).takeIf { it >= 0 }?.let { it to marker } }
            val found = candidates.minWithOrNull(compareBy<Pair<Int, String>> { it.first }.thenByDescending { it.second.length })
            if (found == null) { append(safe.substring(position)); break }
            val (start, marker) = found
            append(safe.substring(position, start))
            val end = safe.indexOf(marker, start + marker.length)
            if (end < 0 || end == start + marker.length) {
                append(marker)
                position = start + marker.length
                continue
            }
            val style = if (marker.length == 2) SpanStyle(fontWeight = FontWeight.Bold) else SpanStyle(fontWeight = FontWeight.Medium)
            pushStyle(style)
            append(safe.substring(start + marker.length, end))
            pop()
            position = end + marker.length
        }
        if (position < safe.length && guard >= 5000) append(safe.substring(position))
    }
}