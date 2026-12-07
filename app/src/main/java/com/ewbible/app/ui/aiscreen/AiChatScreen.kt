package com.ewbible.app.ui.aiscreen

import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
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
import kotlinx.coroutines.launch

private val LightGray = Color(0xFFF0F0F0)
private val White = Color.White
private val Green = Color(0xFF4CAF50)
private val Red = Color(0xFFF44336)
private val Purple = Color(0xFF9C27B0)

private val Translations = listOf("NKJV", "KJV", "NIV", "ESV", "CSB")
private const val READ_MORE_LIMIT = 1200

private enum class AiLogoState { IDLE, THINKING, STREAMING }

// SYNCED: Friendly name for provider/model shown under AI messages
private fun prettyProviderName(provider: String): String {
    val lower = provider.lowercase()
    return when {
        "hydrogen" in lower -> "Gemini 4 Hydrogen"
        "flash-lite" in lower -> "Gemini 3.5 Flash Lite"
        "120b" in lower -> "GPT OSS 120B"
        "qwen" in lower -> "Qwen 3.8"
        "20b" in lower -> "GPT OSS 20B"
        "nemotron" in lower -> "Nemotron 3 Ultra"
        "openrouter" in lower -> "OpenRouter"
        "gemini" in lower -> "Gemini"
        "groq" in lower -> "Groq"
        else -> provider
    }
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

    val selectedTranslation = if (state.currentTranslation.isNotBlank()) {
        state.currentTranslation
    } else {
        translation
    }

    val effectiveRef = if (state.currentBibleRef.isNotBlank()) {
        state.currentBibleRef
    } else {
        currentRef
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        selectedImageUri = uri
    }

    fun uriToBitmap(uri: Uri) = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(context.contentResolver, uri)
            )
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
        }
    } catch (_: Exception) {
        null
    }

    fun copyText(text: String) {
        clipboard.setText(AnnotatedString(text))
        scope.launch {
            snackbarHostState.showSnackbar("Copied!")
        }
    }

    LaunchedEffect(currentRef, translation) {
        val cleanRef = currentRef.trim()
        if (cleanRef.isNotBlank()) {
            viewModel.setScreenContext(cleanRef, translation)
        }
    }

    // SYNCED: Load real models from Worker /models - otherwise picker stays ["Auto"]
    LaunchedEffect(Unit) {
        viewModel.refreshModels(context)
    }

    val totalItems = state.messages.size + if (state.streamingText.isNotBlank()) 1 else 0

    LaunchedEffect(totalItems) {
        if (totalItems == 0) return@LaunchedEffect
        val layout = listState.layoutInfo
        val total = layout.totalItemsCount
        val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
        val isNearBottom = total == 0 ||
                (total - 1 - lastVisible) <= 2 ||
                lastVisible == -1
        if (totalItems <= 1) {
            listState.scrollToItem(totalItems - 1)
        } else if (isNearBottom) {
            listState.animateScrollToItem(totalItems - 1)
        }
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
                        AiChatTriangleLogo(state = logoState)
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
                        IconButton(
                            onClick = { viewModel.startNewChatForced(ref = effectiveRef) },
                            modifier = Modifier.size(36.dp)
                        ) {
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
        ) {
            // SYNCED: MODEL PICKER - Worker v20, 7 models + Auto
            LazyRow(
                modifier = Modifier.fillMaxWidth().background(LightGray),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(state.availableModels) { modelLabel ->
                    val isSelected = modelLabel == state.selectedModel
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            if (!isSelected) viewModel.setSelectedModel(modelLabel)
                        },
                        label = {
                            Text(
                                text = modelLabel,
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
                        onClick = {
                            if (!isSelected) viewModel.setScreenContext(effectiveRef, translationName)
                        },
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
                items(state.messages) { message ->
                    val isExpanded = expanded[message.id] == true
                    val isLong = !message.isUser && message.text.length > READ_MORE_LIMIT
                    val displayText = if (isLong && !isExpanded) {
                        message.text.take(READ_MORE_LIMIT) + "…"
                    } else {
                        message.text
                    }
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
                                    Text(
                                        text = prettyProviderName(message.provider),
                                        color = Color.Gray,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.streamingText.isNotBlank()) {
                    item {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                            Card(
                                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp),
                                colors = CardDefaults.cardColors(containerColor = White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                modifier = Modifier.widthIn(max = 300.dp).padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = remember(state.streamingText) { markdownToAnnotatedString(state.streamingText) },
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
                    onValueChange = { input = it },
                    placeholder = { Text(text = "Type a message...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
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
                    onClick = {
                        val question = input.trim()
                        val hasImage = selectedImageUri != null
                        if (question.isNotBlank() || hasImage) {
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
                    },
                    modifier = Modifier.size(40.dp),
                    enabled = (input.isNotBlank() || selectedImageUri != null) && !state.isLoading
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if ((input.isNotBlank() || selectedImageUri != null) && !state.isLoading) Gold else Color.Gray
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
                    }) {
                        Text("+ New chat", fontWeight = FontWeight.Bold, color = Color.Black)
                    }
                }
                Spacer(modifier = Modifier.size(8.dp))

                if (state.chats.isEmpty()) {
                    Text(text = "No recent chats yet.", fontSize = 14.sp, color = Color.Gray)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(state.chats, key = { it.id }) { chat ->
                            val isCurrent = chat.id == state.currentChatId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isCurrent) Color(0xFFFFF3CD) else LightGray)
                                    .clickable {
                                        viewModel.openChat(chat.id)
                                        showRecent = false
                                    }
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
                                IconButton(
                                    onClick = { viewModel.deleteChat(chat.id) },
                                    modifier = Modifier.size(36.dp)
                                ) {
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
    val rotationDuration = when (state) {
        AiLogoState.THINKING -> 1200
        AiLogoState.STREAMING -> 2000
        AiLogoState.IDLE -> 6000
    }

    val infinite = rememberInfiniteTransition(label = "logoRotate")
    val rotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(rotationDuration, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )

    if (state == AiLogoState.IDLE) {
        Box(
            modifier = Modifier
                .graphicsLayer { rotationZ = rotation }
                .alpha(0.55f)
        ) { TriangleDots() }
        return
    }

    val isThinking = state == AiLogoState.THINKING
    val pulseDuration = if (isThinking) 180 else 550
    val blurAmount = if (isThinking) 8.dp else 4.dp
    val maxScale = if (isThinking) 1.18f else 1.08f

    val pulse by infinite.animateFloat(
        initialValue = 0.7f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(pulseDuration, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "pulse"
    )
    val scale by infinite.animateFloat(
        initialValue = 1f,
        targetValue = maxScale,
        animationSpec = infiniteRepeatable(animation = tween(pulseDuration, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "scale"
    )

    Box(contentAlignment = Alignment.Center) {
        Box(modifier = Modifier.graphicsLayer { rotationZ = rotation; scaleX = scale; scaleY = scale; alpha = pulse }.blur(blurAmount)) {
            TriangleDots()
        }
        Box(modifier = Modifier.graphicsLayer { rotationZ = rotation; scaleX = scale; scaleY = scale; alpha = 0.85f + (pulse * 0.15f) }) {
            TriangleDots()
        }
    }
}

private fun markdownToAnnotatedString(markdown: String): AnnotatedString =
    buildAnnotatedString {
        var position = 0
        while (position < markdown.length) {
            val candidates = listOf("**", "__", "*", "_")
                .mapNotNull { marker ->
                    markdown.indexOf(marker, position).takeIf { it >= 0 }?.let { it to marker }
                }
            val (start, marker) = candidates.minWithOrNull(
                compareBy<Pair<Int, String>> { it.first }.thenByDescending { it.second.length }
            ) ?: run {
                append(markdown.substring(position))
                break
            }
            append(markdown.substring(position, start))
            val end = markdown.indexOf(marker, start + marker.length)
            if (end < 0 || end == start + marker.length) {
                append(marker)
                position = start + marker.length
                continue
            }
            val style = if (marker.length == 2) SpanStyle(fontWeight = FontWeight.Bold) else SpanStyle(fontWeight = FontWeight.Medium)
            pushStyle(style)
            append(markdown.substring(start + marker.length, end))
            pop()
            position = end + marker.length
        }
    }