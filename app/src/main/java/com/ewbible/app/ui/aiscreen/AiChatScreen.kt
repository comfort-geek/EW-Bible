package com.ewbible.app.ui.aiscreen

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ewbible.app.ui.theme.Gold
import com.ewbible.app.ui.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

private val LightGray = Color(0xFFF0F0F0)
private val White = Color.White
private val Green = Color(0xFF4CAF50)
private val Red = Color(0xFFF44336)
private val Purple = Color(0xFF9C27B0)

private const val READ_MORE_LIMIT = 1200

private enum class AiLogoState { IDLE, THINKING, STREAMING }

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

private enum class AttachMode { NONE, IMAGE, DOCUMENT, GENERATE, EDIT }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AiChatScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    currentRef: String = "",
    translation: String = "NKJV"
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var attachMode by remember { mutableStateOf(AttachMode.NONE) }
    var selectedDocName by remember { mutableStateOf<String?>(null) }
    var selectedDocText by remember { mutableStateOf<String?>(null) }
    var showRecent by remember { mutableStateOf(false) }
    val recentSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingDownloadText by remember { mutableStateOf<String?>(null) }
    var pendingDownloadBytes by remember { mutableStateOf<ByteArray?>(null) }
    // FIX 1: scope must be declared BEFORE the launchers that use it
    val scope = rememberCoroutineScope()
    val downloadTextLauncher = rememberLauncherForActivityResult(contract = ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        val textToSave = pendingDownloadText
        pendingDownloadText = null
        if (uri != null && textToSave != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(textToSave.toByteArray()) }
                scope.launch { snackbarHostState.showSnackbar("Downloaded!") }
            } catch (_: Exception) {
                scope.launch { snackbarHostState.showSnackbar("Download failed") }
            }
        }
    }
    val downloadImageLauncher = rememberLauncherForActivityResult(contract = ActivityResultContracts.CreateDocument("image/png")) { uri: Uri? ->
        val bytes = pendingDownloadBytes
        pendingDownloadBytes = null
        if (uri != null && bytes != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                scope.launch { snackbarHostState.showSnackbar("Image downloaded!") }
            } catch (_: Exception) {
                scope.launch { snackbarHostState.showSnackbar("Download failed") }
            }
        }
    }
    val downloadFileLauncher = rememberLauncherForActivityResult(contract = ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        val bytes = pendingDownloadBytes
        pendingDownloadBytes = null
        if (uri != null && bytes != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                scope.launch { snackbarHostState.showSnackbar("File downloaded!") }
            } catch (_: Exception) {
                scope.launch { snackbarHostState.showSnackbar("Download failed") }
            }
        }
    }
    fun downloadMessage(message: com.ewbible.app.ui.viewmodel.ChatMessage) {
        // Image first (generated / edited photo)
        if (!message.imageBase64.isNullOrBlank()) {
            try {
                val clean = message.imageBase64.substringAfter(",", message.imageBase64)
                pendingDownloadBytes = Base64.decode(clean, Base64.DEFAULT)
                downloadImageLauncher.launch("EW-Bible-image.png")
                return
            } catch (_: Exception) { }
        }
        // Converted document file (base64)
        if (!message.fileBase64.isNullOrBlank()) {
            try {
                val clean = message.fileBase64.substringAfter(",", message.fileBase64)
                pendingDownloadBytes = Base64.decode(clean, Base64.DEFAULT)
                downloadFileLauncher.launch(if (message.fileName.isNotBlank()) message.fileName else "EW-Bible-document")
                return
            } catch (_: Exception) { }
        }
        // Text / converted document as text
        pendingDownloadText = message.text
        downloadTextLauncher.launch("EW-Bible-AI-answer.txt")
    }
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
        if (uri != null) {
            selectedImageUri = uri
            if (attachMode == AttachMode.NONE) attachMode = AttachMode.IMAGE
        }
    }
    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            attachMode = AttachMode.DOCUMENT
            selectedImageUri = null
            var name: String? = null
            try {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (c.moveToFirst() && idx >= 0) name = c.getString(idx)
                }
            } catch (_: Exception) { }
            selectedDocName = name ?: uri.lastPathSegment ?: "document"
            selectedDocText = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { bytes ->
                    val text = String(bytes, Charsets.UTF_8)
                    if (text.length > 8000) text.take(8000) else text
                }
            } catch (_: Exception) { null }
        }
    }

    fun uriToBitmap(uri: Uri): Bitmap? = try {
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

    val selectedBitmap: Bitmap? = remember(selectedImageUri) {
        selectedImageUri?.let { uriToBitmap(it) }
    }
    val selectedImageBitmap = remember(selectedBitmap) {
        selectedBitmap?.asImageBitmap()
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

    val totalItems = state.messages.size + if (state.streamingText.isNotBlank()) 1 else 0

    LaunchedEffect(totalItems) {
        if (totalItems == 0) return@LaunchedEffect
        val layout = listState.layoutInfo
        val total = layout.totalItemsCount
        val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
        val isNearBottom = total == 0 || lastVisible == -1 || (total - 1 - lastVisible) <= 2
        if (!isNearBottom) return@LaunchedEffect
        if (listState.firstVisibleItemIndex != totalItems - 1) {
            listState.scrollToItem(totalItems - 1)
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
                    Text(
                        text = "Bible Assistant",
                        color = Color.Black,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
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
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.messages, key = { it.id }, contentType = { if (it.isUser) "user" else "ai" }) { message ->
                    val isExpanded = expanded[message.id] == true
                    val isLong = !message.isUser && message.text.length > READ_MORE_LIMIT
                    val displayText = if (isLong && !isExpanded) {
                        message.text.take(READ_MORE_LIMIT) + "…"
                    } else {
                        message.text
                    }
                    val annotated = remember(message.id, displayText) {
                        markdownToAnnotatedString(displayText)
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
                                    if (!message.imageBase64.isNullOrBlank()) {
                                        val imgBitmap = remember(message.id, message.imageBase64) {
                                            try {
                                                val clean = message.imageBase64.substringAfter(",", message.imageBase64)
                                                val bytes = Base64.decode(clean, Base64.DEFAULT)
                                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                            } catch (_: Exception) { null }
                                        }
                                        if (imgBitmap != null) {
                                            Image(bitmap = imgBitmap, contentDescription = "Generated image", modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp), contentScale = ContentScale.FillWidth)
                                        }
                                    }
                                    Text(
                                        text = annotated,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        color = if (message.isUser) Color.Black else Color.DarkGray,
                                        lineHeight = 22.sp,
                                        fontSize = 15.sp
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
                                IconButton(onClick = { downloadMessage(message) }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Filled.Download, if (!message.imageBase64.isNullOrBlank()) "Download image" else if (!message.fileBase64.isNullOrBlank()) "Download document" else "Download", tint = Color.Gray, modifier = Modifier.size(16.dp))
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

                if (state.isLoading && state.streamingText.isBlank()) {
                    item(key = "thinking", contentType = "thinking") {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                            Card(
                                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp),
                                colors = CardDefaults.cardColors(containerColor = White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                modifier = Modifier.widthIn(max = 300.dp).padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = "Thinking...",
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    color = Color.DarkGray,
                                    lineHeight = 22.sp,
                                    fontSize = 15.sp
                                )
                            }
                        }
                    }
                }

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
                                    text = state.streamingText,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    color = Color.DarkGray,
                                    lineHeight = 22.sp,
                                    fontSize = 15.sp
                                )
                            }
                        }
                    }
                }
            }

            if (selectedDocName != null && attachMode == AttachMode.DOCUMENT) {
                Box(modifier = Modifier.padding(start = 12.dp, bottom = 4.dp)) {
                    Row(modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "📄 ${selectedDocName}", fontSize = 13.sp, color = Color.Black, modifier = Modifier.weight(1f, fill = false))
                        IconButton(onClick = { selectedDocName = null; selectedDocText = null; attachMode = AttachMode.NONE }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.Close, "Remove document", tint = Color.Black, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
            if (selectedImageUri != null) {
                Box(modifier = Modifier.padding(start = 12.dp, bottom = 4.dp)) {
                    if (selectedImageBitmap != null) {
                        Image(
                            bitmap = selectedImageBitmap,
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

            if (attachMode != AttachMode.NONE || selectedDocName != null) {
                Row(
                    // FIX 2: was .padding(horizontal = 12.dp, bottom = 2.dp) - illegal mix
                    modifier = Modifier.fillMaxWidth().background(LightGray).padding(horizontal = 12.dp).padding(bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val modeLabel = when (attachMode) {
                        AttachMode.GENERATE -> "Generate photo"
                        AttachMode.EDIT -> "Edit photo"
                        AttachMode.DOCUMENT -> "Document: ${selectedDocName ?: "file"}"
                        AttachMode.IMAGE -> "Image: vision"
                        AttachMode.NONE -> selectedDocName ?: ""
                    }
                    Text(text = modeLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black, modifier = Modifier.weight(1f, fill = false))
                    TextButton(onClick = { attachMode = AttachMode.NONE; selectedImageUri = null; selectedDocName = null; selectedDocText = null }) {
                        Text("Clear", fontSize = 12.sp, color = Color.Gray)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().background(LightGray).navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { showAttachMenu = true }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.AttachFile, "Attach image", tint = Color.DarkGray)
                }
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text(text = "Type a message...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.weight(1f).focusRequester(focusRequester).heightIn(min = 48.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = White,
                        unfocusedContainerColor = White,
                        disabledContainerColor = White,
                        cursorColor = Color.Black,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        errorIndicatorColor = Color.Transparent,
                        focusedPlaceholderColor = Color.Gray,
                        unfocusedPlaceholderColor = Color.Gray
                    ),
                    maxLines = 4,
                    singleLine = false,
                    shape = RoundedCornerShape(24.dp),
                    enabled = true,
                    trailingIcon = {
                        Box(
                            modifier = Modifier.size(28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            AiChatTriangleLogo(state = logoState)
                        }
                    }
                )
                IconButton(
                    onClick = {
                        val raw = input.trim()
                        val hasImage = selectedImageUri != null
                        val hasDoc = selectedDocName != null
                        if (raw.isNotBlank() || hasImage || hasDoc) {
                            val question = when (attachMode) {
                                AttachMode.GENERATE -> "[GENERATE_IMAGE] $raw"
                                AttachMode.EDIT -> "[EDIT_IMAGE] $raw"
                                AttachMode.DOCUMENT -> {
                                    val docPart = if (!selectedDocText.isNullOrBlank()) "\n\n--- Attached document: ${selectedDocName} ---\n${selectedDocText}" else "\n\n--- Attached document: ${selectedDocName} (convert / edit this file as asked) ---"
                                    if (raw.isBlank()) "[CONVERT_DOCUMENT] Please convert / edit the attached document.$docPart" else "$raw$docPart"
                                }
                                else -> raw
                            }
                            val sendImage = if (attachMode == AttachMode.EDIT || attachMode == AttachMode.IMAGE) selectedBitmap else null
                            viewModel.send(
                                question = question,
                                ref = state.currentBibleRef,
                                image = sendImage,
                                translation = state.currentTranslation,
                                model = "Auto"
                            )
                            input = ""
                            selectedImageUri = null
                            selectedDocName = null
                            selectedDocText = null
                            attachMode = AttachMode.NONE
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

    if (showAttachMenu) {
        ModalBottomSheet(
            onDismissRequest = { showAttachMenu = false },
            sheetState = recentSheetState,
            containerColor = White
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(text = "Attach", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                Spacer(modifier = Modifier.size(12.dp))
                listOf(
                    "Photo - ask about this image" to { attachMode = AttachMode.IMAGE; showAttachMenu = false; imagePicker.launch("image/*") },
                    "Document - PDF / Word / Text (convert or edit)" to { attachMode = AttachMode.DOCUMENT; showAttachMenu = false; docPicker.launch("*/*") },
                    "Generate photo - describe the photo to create" to { attachMode = AttachMode.GENERATE; showAttachMenu = false },
                    "Edit photo - pick a photo, then describe the edit" to { attachMode = AttachMode.EDIT; showAttachMenu = false; imagePicker.launch("image/*") }
                ).forEach { (label, action) ->
                    Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { action() }.padding(vertical = 14.dp, horizontal = 8.dp)) {
                        Text(text = label, fontSize = 15.sp, color = Color.Black)
                    }
                }
                Text(text = "Tip: for Generate / Edit, type your description in the message box, then tap Send. The Worker must handle [GENERATE_IMAGE] / [EDIT_IMAGE] / [CONVERT_DOCUMENT] prefixes.", fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(vertical = 8.dp))
                Spacer(modifier = Modifier.size(24.dp))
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
    Box(modifier = Modifier.alpha(0.85f)) { TriangleDots() }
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
