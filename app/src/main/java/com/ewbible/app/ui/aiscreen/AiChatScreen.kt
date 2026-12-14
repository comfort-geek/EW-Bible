package com.ewbible.app.ui.aiscreen

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private val LightGray = Color(0xFFF0F0F0)
private val White = Color.White
private val Green = Color(0xFF4CAF50)
private val Red = Color(0xFFF44336)
private val Purple = Color(0xFF9C27B0)

private const val READ_MORE_LIMIT = 1200
private const val MAX_DOC_BYTES = 8 * 1024 * 1024
private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024

private enum class AiLogoState {
    IDLE, THINKING, STREAMING
}

private enum class AttachMode {
    NONE, IMAGE, DOCUMENT, GENERATE, EDIT, VERIFY
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class
)
@Composable
fun AiChatScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    currentRef: String = "",
    translation: String = "NKJV"
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    var input by rememberSaveable { mutableStateOf("") }
    var selectedImageUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDocUriString by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedImageUri: Uri? = selectedImageUriString?.let { Uri.parse(it) }
    val selectedDocUri: Uri? = selectedDocUriString?.let { Uri.parse(it) }

    var attachMode by rememberSaveable { mutableStateOf(AttachMode.NONE) }
    var showAttachSheet by remember { mutableStateOf(false) }

    var selectedDocName by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDocBase64 by remember { mutableStateOf<String?>(null) }
    var selectedDocMime by rememberSaveable {
        mutableStateOf("application/octet-stream")
    }
    var isReadingDoc by remember { mutableStateOf(false) }
    var docReadError by remember { mutableStateOf<String?>(null) }

    var showRecent by remember { mutableStateOf(false) }

    val recentSheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )
    val attachSheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var pendingDownloadText by remember { mutableStateOf<String?>(null) }
    var pendingDownloadBytes by remember { mutableStateOf<ByteArray?>(null) }

    val expanded = remember {
        mutableStateMapOf<String, Boolean>()
    }

    val selectedTranslation =
        if (state.currentTranslation.isNotBlank()) {
            state.currentTranslation
        } else {
            translation
        }

    val effectiveRef =
        if (state.currentBibleRef.isNotBlank()) {
            state.currentBibleRef
        } else {
            currentRef
        }

    fun loadDocInBackground(uri: Uri, mime: String, name: String) {
        isReadingDoc = true
        docReadError = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = stream.readBytes()
                        if (bytes.size > MAX_DOC_BYTES) {
                            null to "File is too large. Max 8 MB for PDF / DOCX / XLSX / PPTX."
                        } else {
                            Base64.encodeToString(bytes, Base64.NO_WRAP) to null
                        }
                    } ?: (null to "Could not read this file.")
                } catch (e: Exception) {
                    null to "Could not read this file: ${e.message ?: "unknown error"}"
                }
            }
            selectedDocBase64 = result.first
            docReadError = result.second
            isReadingDoc = false
            if (result.second != null) {
                snackbarHostState.showSnackbar(result.second!!)
            }
        }
    }

    // FIX 2 - BITMAP OFF MAIN THREAD.
    // Old: remember { uriToBitmap(it) } ran ImageDecoder on composition -> jank / null.
    // New: LaunchedEffect + Dispatchers.IO, bitmap is state.
    var selectedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isLoadingBitmap by remember { mutableStateOf(false) }

    LaunchedEffect(selectedImageUriString) {
        val uriString = selectedImageUriString
        if (uriString == null) {
            selectedBitmap = null
            isLoadingBitmap = false
            return@LaunchedEffect
        }
        isLoadingBitmap = true
        val bitmap = withContext(Dispatchers.IO) {
            try {
                val uri = Uri.parse(uriString)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ImageDecoder.decodeBitmap(
                        ImageDecoder.createSource(context.contentResolver, uri)
                    ) { decoder, info, _ ->
                        val w = info.size.width
                        val h = info.size.height
                        val maxSide = 1280
                        val scale = maxOf(w, h).toFloat() / maxSide.toFloat()
                        if (scale > 1f) {
                            decoder.setTargetSize((w / scale).toInt(), (h / scale).toInt())
                        }
                    }
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
                }
            } catch (_: Exception) {
                null
            }
        }
        selectedBitmap = bitmap
        isLoadingBitmap = false
        if (bitmap == null) {
            snackbarHostState.showSnackbar("Could not read this image.")
        }
    }

    fun uriToBitmapSync(uri: Uri): Bitmap? = selectedBitmap

    fun compressBitmapForWorker(bitmap: Bitmap): Bitmap {
        var quality = 85
        while (quality >= 50) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= MAX_IMAGE_BYTES) break
            quality -= 15
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        val bytes = out.toByteArray()
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: bitmap
    }

    val selectedImageBitmap = remember(selectedBitmap) {
        selectedBitmap?.asImageBitmap()
    }

    // Pending attach choice - what did user pick from attach sheet?
    var pendingAttachChoice by remember { mutableStateOf<AttachMode?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            val mime = context.contentResolver.getType(uri)
                ?: "application/octet-stream"
            val choice = pendingAttachChoice ?: AttachMode.NONE
            pendingAttachChoice = null
            if (mime.startsWith("image/")) {
                // FIX - If user chose GENERATE, image is for EDIT, not VISION.
                // If user chose IMAGE / NONE, image is for VISION.
                selectedImageUriString = uri.toString()
                selectedDocUriString = null
                selectedDocName = null
                selectedDocBase64 = null
                selectedDocMime = "application/octet-stream"
                docReadError = null
                attachMode = if (choice == AttachMode.GENERATE) AttachMode.EDIT else AttachMode.IMAGE
                // Keep GENERATE mode if no image picked yet - handled in send.
            } else {
                selectedImageUriString = null
                selectedDocUriString = uri.toString()
                attachMode = AttachMode.DOCUMENT
                var name: String? = null
                try {
                    context.contentResolver.query(
                        uri, null, null, null, null
                    )?.use { cursor ->
                        val index = cursor.getColumnIndex(
                            OpenableColumns.DISPLAY_NAME
                        )
                        if (cursor.moveToFirst() && index >= 0) {
                            name = cursor.getString(index)
                        }
                    }
                } catch (_: Exception) {
                }
                selectedDocName =
                    name ?: uri.lastPathSegment ?: "Document"
                selectedDocMime = mime
                selectedDocBase64 = null
                loadDocInBackground(uri, mime, selectedDocName ?: "Document")
            }
        } else {
            pendingAttachChoice = null
        }
    }

    LaunchedEffect(selectedDocUriString) {
        if (selectedDocUriString != null && selectedDocBase64 == null && !isReadingDoc) {
            val uri = selectedDocUri
            if (uri != null && attachMode == AttachMode.DOCUMENT) {
                loadDocInBackground(uri, selectedDocMime, selectedDocName ?: "Document")
            }
        }
    }

    val downloadTextLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("text/plain")
        ) { uri: Uri? ->
            val textToSave = pendingDownloadText
            pendingDownloadText = null
            if (uri != null && textToSave != null) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(textToSave.toByteArray())
                    }
                    scope.launch {
                        snackbarHostState.showSnackbar("Saved")
                    }
                } catch (_: Exception) {
                    scope.launch {
                        snackbarHostState.showSnackbar("Save failed")
                    }
                }
            }
        }

    val downloadImageLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("image/png")
        ) { uri: Uri? ->
            val bytes = pendingDownloadBytes
            pendingDownloadBytes = null
            if (uri != null && bytes != null) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(bytes)
                    }
                    scope.launch {
                        snackbarHostState.showSnackbar("Image saved")
                    }
                } catch (_: Exception) {
                    scope.launch {
                        snackbarHostState.showSnackbar("Save failed")
                    }
                }
            }
        }

    val downloadFileLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("*/*")
        ) { uri: Uri? ->
            val bytes = pendingDownloadBytes
            pendingDownloadBytes = null
            if (uri != null && bytes != null) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(bytes)
                    }
                    scope.launch {
                        snackbarHostState.showSnackbar("File saved")
                    }
                } catch (_: Exception) {
                    scope.launch {
                        snackbarHostState.showSnackbar("Save failed")
                    }
                }
            }
        }

    fun downloadMessage(
        message: com.ewbible.app.ui.viewmodel.ChatMessage
    ) {
        if (!message.imageBase64.isNullOrBlank()) {
            try {
                val clean = message.imageBase64.substringAfter(",", message.imageBase64)
                pendingDownloadBytes = Base64.decode(clean, Base64.DEFAULT)
                downloadImageLauncher.launch("EW-Bible-image.png")
                return
            } catch (_: Exception) {
            }
        }
        if (!message.fileBase64.isNullOrBlank()) {
            try {
                val clean = message.fileBase64.substringAfter(",", message.fileBase64)
                pendingDownloadBytes = Base64.decode(clean, Base64.DEFAULT)
                downloadFileLauncher.launch(
                    if (message.fileName.isNotBlank()) message.fileName else "EW-Bible-document"
                )
                return
            } catch (_: Exception) {
            }
        }
        pendingDownloadText = message.text
        downloadTextLauncher.launch("EW-Bible-AI-answer.txt")
    }

    fun copyText(text: String) {
        clipboard.setText(AnnotatedString(text))
        scope.launch {
            snackbarHostState.showSnackbar("Copied")
        }
    }

    LaunchedEffect(currentRef, translation) {
        val cleanRef = currentRef.trim()
        if (cleanRef.isNotBlank()) {
            viewModel.setScreenContext(cleanRef, translation)
        }
    }

    val totalItems =
        state.messages.size +
            if (state.streamingText.isNotBlank()) 1 else 0

    LaunchedEffect(totalItems) {
        if (totalItems == 0) return@LaunchedEffect
        val layout = listState.layoutInfo
        val total = layout.totalItemsCount
        val lastVisible =
            layout.visibleItemsInfo.lastOrNull()?.index ?: -1
        val isNearBottom =
            total == 0 ||
                lastVisible == -1 ||
                (total - 1 - lastVisible) <= 2
        if (!isNearBottom) return@LaunchedEffect
        if (listState.firstVisibleItemIndex != totalItems - 1) {
            listState.scrollToItem(totalItems - 1)
        }
    }

    val logoState = when {
        state.streamingText.isNotBlank() -> AiLogoState.STREAMING
        state.isLoading -> AiLogoState.THINKING
        else -> AiLogoState.IDLE
    }

    fun clearAttachments() {
        selectedImageUriString = null
        selectedDocUriString = null
        selectedDocName = null
        selectedDocBase64 = null
        selectedDocMime = "application/octet-stream"
        docReadError = null
        attachMode = AttachMode.NONE
        selectedBitmap = null
    }

    val canSend =
        (
            input.isNotBlank() ||
                selectedImageUri != null ||
                selectedDocName != null ||
                attachMode == AttachMode.GENERATE ||
                attachMode == AttachMode.VERIFY
            ) && !state.isLoading && !isReadingDoc && !isLoadingBitmap

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = {
            SnackbarHost(snackbarHostState)
        },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Bible Assistant",
                        color = Color.Black,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = Color.Black
                            )
                        }
                        IconButton(
                            onClick = {
                                viewModel.startNewChatForced(ref = effectiveRef)
                            }
                        ) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = "New chat",
                                tint = Color.Black
                            )
                        }
                        IconButton(
                            onClick = { showRecent = true }
                        ) {
                            Icon(
                                Icons.Filled.History,
                                contentDescription = "Recent chats",
                                tint = Color.Black
                            )
                        }
                    }
                },
                actions = {},
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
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
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(
                    items = state.messages,
                    key = { it.id },
                    contentType = { if (it.isUser) "user" else "assistant" }
                ) { message ->
                    val isExpanded = expanded[message.id] == true
                    val isLong = !message.isUser && message.text.length > READ_MORE_LIMIT
                    val displayText =
                        if (isLong && !isExpanded) {
                            message.text.take(READ_MORE_LIMIT) + "…"
                        } else {
                            message.text
                        }
                    val annotated = remember(message.id, displayText) {
                        markdownToAnnotatedString(displayText)
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment =
                            if (message.isUser) Alignment.End else Alignment.Start
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment =
                                if (message.isUser) Alignment.CenterEnd else Alignment.CenterStart
                        ) {
                            Card(
                                shape = RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = if (message.isUser) 16.dp else 4.dp,
                                    bottomEnd = if (message.isUser) 4.dp else 16.dp
                                ),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (message.isUser) Gold else White
                                ),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                modifier = Modifier
                                    .widthIn(max = 320.dp)
                                    .padding(horizontal = 4.dp)
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = { copyText(message.text) }
                                    )
                            ) {
                                Column {
                                    if (!message.imageBase64.isNullOrBlank()) {
                                        val imgBitmap = remember(message.id, message.imageBase64) {
                                            try {
                                                val clean =
                                                    message.imageBase64.substringAfter(",", message.imageBase64)
                                                val bytes = Base64.decode(clean, Base64.DEFAULT)
                                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                            } catch (_: Exception) {
                                                null
                                            }
                                        }
                                        if (imgBitmap != null) {
                                            Image(
                                                bitmap = imgBitmap,
                                                contentDescription = "Generated image",
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                contentScale = ContentScale.FillWidth
                                            )
                                        }
                                    }
                                    Text(
                                        text = annotated,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        color = if (message.isUser) Color.Black else Color(0xFF292929),
                                        lineHeight = 23.sp,
                                        fontSize = 15.sp
                                    )
                                    if (isLong) {
                                        TextButton(
                                            onClick = { expanded[message.id] = !isExpanded },
                                            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                                        ) {
                                            Text(
                                                text = if (isExpanded) "Show less" else "Read more",
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.Black
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (!message.isUser) {
                            Row(
                                modifier = Modifier.padding(start = 8.dp, top = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { copyText(message.text) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.ContentCopy,
                                        contentDescription = "Copy response",
                                        tint = Color.Gray,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { downloadMessage(message) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Download,
                                        contentDescription = "Download response",
                                        tint = Color.Gray,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                if (message.provider.isNotBlank()) {
                                    Text(
                                        text = message.provider,
                                        color = Color.Gray,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(start = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.isLoading && state.streamingText.isBlank()) {
                    item(key = "thinking", contentType = "thinking") {
                        Card(
                            shape = RoundedCornerShape(
                                topStart = 16.dp, topEnd = 16.dp,
                                bottomStart = 4.dp, bottomEnd = 16.dp
                            ),
                            colors = CardDefaults.cardColors(containerColor = White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                            modifier = Modifier.widthIn(max = 300.dp)
                        ) {
                            Text(
                                text = "Thinking",
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                color = Color.DarkGray,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
                if (state.streamingText.isNotBlank()) {
                    item(key = "streaming", contentType = "streaming") {
                        Card(
                            shape = RoundedCornerShape(
                                topStart = 16.dp, topEnd = 16.dp,
                                bottomStart = 4.dp, bottomEnd = 16.dp
                            ),
                            colors = CardDefaults.cardColors(containerColor = White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                            modifier = Modifier.widthIn(max = 320.dp)
                        ) {
                            Text(
                                text = markdownToAnnotatedString(state.streamingText),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                color = Color.DarkGray,
                                lineHeight = 23.sp,
                                fontSize = 15.sp
                            )
                        }
                    }
                }
            }

            // Mode chip - shows when GENERATE or VERIFY is active
            if (attachMode == AttachMode.GENERATE || attachMode == AttachMode.VERIFY) {
                Row(
                    modifier = Modifier
                        .padding(start = 12.dp, end = 12.dp, bottom = 5.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(White)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (attachMode == AttachMode.GENERATE) "Generate image - describe what to create" else "Verify claim - type the claim to fact-check",
                        fontSize = 13.sp,
                        color = Color.Black,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { attachMode = AttachMode.NONE },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear mode", tint = Color.Black, modifier = Modifier.size(16.dp))
                    }
                }
            }

            if (selectedDocName != null && attachMode == AttachMode.DOCUMENT) {
                Row(
                    modifier = Modifier
                        .padding(start = 12.dp, end = 12.dp, bottom = 5.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(White)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isReadingDoc) "Reading ${selectedDocName ?: "Document"}..." else (selectedDocName ?: "Document"),
                        fontSize = 13.sp,
                        color = Color.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { clearAttachments() },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Remove document",
                            tint = Color.Black,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (selectedImageUri != null) {
                Box(modifier = Modifier.padding(start = 12.dp, bottom = 6.dp)) {
                    if (selectedImageBitmap != null) {
                        Image(
                            bitmap = selectedImageBitmap,
                            contentDescription = "Selected image",
                            modifier = Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop
                        )
                    } else if (isLoadingBitmap) {
                        Box(
                            modifier = Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)).background(White),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "...", fontSize = 14.sp, color = Color.Gray)
                        }
                    }
                    IconButton(
                        onClick = { clearAttachments() },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(24.dp)
                            .background(Color.Black.copy(alpha = 0.8f), CircleShape)
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Remove image",
                            tint = White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LightGray)
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { showAttachSheet = true },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        Icons.Filled.AttachFile,
                        contentDescription = "Attach file",
                        tint = Color.DarkGray
                    )
                }
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            text = when (attachMode) {
                                AttachMode.GENERATE -> "Describe image to generate..."
                                AttachMode.VERIFY -> "Type claim to verify..."
                                AttachMode.DOCUMENT -> "Ask about this document..."
                                AttachMode.IMAGE, AttachMode.EDIT -> "Ask about this image..."
                                else -> "Message Bible Assistant"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .heightIn(min = 48.dp),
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
                    trailingIcon = { AiChatTriangleLogo(state = logoState) }
                )
                IconButton(
                    onClick = {
                        val raw = input.trim()
                        val hasImage = selectedImageUri != null
                        val hasDoc = selectedDocName != null
                        if (isReadingDoc) {
                            scope.launch {
                                snackbarHostState.showSnackbar("Still reading file, please wait...")
                            }
                        } else if (isLoadingBitmap) {
                            scope.launch {
                                snackbarHostState.showSnackbar("Still reading image, please wait...")
                            }
                        } else if (attachMode == AttachMode.DOCUMENT && selectedDocBase64.isNullOrBlank()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    docReadError ?: "Unable to read this file or it exceeds the supported size limit."
                                )
                            }
                        } else if (raw.isNotBlank() || hasImage || hasDoc || attachMode == AttachMode.GENERATE || attachMode == AttachMode.VERIFY) {
                            // FIX 1 - IMAGE + NO TEXT.
                            // Old: question = "" -> Worker /ai/text 400, /ai/vision empty.
                            // New: default prompt for each mode.
                            val question = when (attachMode) {
                                AttachMode.DOCUMENT ->
                                    raw.ifBlank {
                                        "Summarize this document and explain its important points."
                                    }
                                AttachMode.IMAGE ->
                                    raw.ifBlank {
                                        "Describe this image accurately. What is in it?"
                                    }
                                AttachMode.EDIT ->
                                    raw.ifBlank {
                                        "Describe what to change in this image."
                                    }
                                AttachMode.GENERATE ->
                                    raw.ifBlank {
                                        "Generate an image"
                                    }
                                AttachMode.VERIFY ->
                                    raw.ifBlank {
                                        "Verify this claim"
                                    }
                                else -> raw
                            }
                            val sendImage =
                                if (attachMode == AttachMode.EDIT || attachMode == AttachMode.IMAGE) {
                                    selectedBitmap?.let { compressBitmapForWorker(it) }
                                } else {
                                    null
                                }
                            // FIX 3 - ROUTES: pass intent so ViewModel can route:
                            // file -> /ai/file, image+question -> /ai/vision,
                            // generate -> /ai/image, edit -> /ai/image with image,
                            // verify -> /ai/verify, else -> /ai/text
                            // NOTE: ChatViewModel must accept intent param. If your old ViewModel
                            // does not have it yet, add: fun send(..., intent: String = "text")
                            val intent = when {
                                attachMode == AttachMode.DOCUMENT -> "file"
                                attachMode == AttachMode.GENERATE -> "generate"
                                attachMode == AttachMode.EDIT -> "edit"
                                attachMode == AttachMode.VERIFY -> "verify"
                                attachMode == AttachMode.IMAGE -> "vision"
                                hasImage -> "vision"
                                hasDoc -> "file"
                                else -> "text"
                            }
                            viewModel.send(
                                question = question,
                                ref = state.currentBibleRef,
                                image = sendImage,
                                translation = selectedTranslation,
                                model = "Auto",
                                fileBase64 =
                                    if (attachMode == AttachMode.DOCUMENT) selectedDocBase64 else null,
                                fileName =
                                    if (attachMode == AttachMode.DOCUMENT) selectedDocName.orEmpty() else "",
                                fileMime =
                                    if (attachMode == AttachMode.DOCUMENT) selectedDocMime else "",
                                intent = intent
                            )
                            input = ""
                            clearAttachments()
                            keyboardController?.hide()
                        }
                    },
                    modifier = Modifier.size(40.dp),
                    enabled = canSend
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (canSend) Gold else Color.Gray
                    )
                }
            }
        }
    }

    // FIX 3 - ATTACH SHEET: makes GENERATE / VERIFY reachable.
    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            sheetState = attachSheetState,
            containerColor = White
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(text = "Attach", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                Spacer(modifier = Modifier.size(12.dp))
                listOf(
                    "Photo - Ask about an image" to AttachMode.IMAGE,
                    "Document - PDF, Word, Excel, PowerPoint, TXT, CSV" to AttachMode.DOCUMENT,
                    "Generate image - Describe to create" to AttachMode.GENERATE,
                    "Edit image - Pick image + describe change" to AttachMode.GENERATE,
                    "Verify claim - Fact-check" to AttachMode.VERIFY
                ).forEach { (label, mode) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(LightGray)
                            .clickable {
                                showAttachSheet = false
                                when (mode) {
                                    AttachMode.IMAGE -> {
                                        pendingAttachChoice = AttachMode.IMAGE
                                        filePicker.launch(arrayOf("image/*"))
                                    }
                                    AttachMode.DOCUMENT -> {
                                        pendingAttachChoice = AttachMode.DOCUMENT
                                        filePicker.launch(arrayOf("*/*"))
                                    }
                                    AttachMode.GENERATE -> {
                                        // Two cases: Generate (no image) vs Edit (with image).
                                        // If label starts with "Edit", pick image for EDIT.
                                        if (label.startsWith("Edit")) {
                                            pendingAttachChoice = AttachMode.GENERATE
                                            attachMode = AttachMode.EDIT
                                            filePicker.launch(arrayOf("image/*"))
                                        } else {
                                            attachMode = AttachMode.GENERATE
                                            focusRequester.requestFocus()
                                        }
                                    }
                                    AttachMode.VERIFY -> {
                                        attachMode = AttachMode.VERIFY
                                        focusRequester.requestFocus()
                                    }
                                    else -> {}
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.Black)
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                }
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
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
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
                    TextButton(
                        onClick = {
                            viewModel.startNewChatForced(ref = effectiveRef)
                            showRecent = false
                        }
                    ) {
                        Text(text = "New chat", fontWeight = FontWeight.Bold, color = Color.Black)
                    }
                }
                Spacer(modifier = Modifier.size(8.dp))
                if (state.chats.isEmpty()) {
                    Text(text = "No recent chats yet", fontSize = 14.sp, color = Color.Gray)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(items = state.chats, key = { it.id }) { chat ->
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
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "Delete chat",
                                        tint = Red,
                                        modifier = Modifier.size(20.dp)
                                    )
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
private fun TriangleDots(glow: Float = 0f, active: Boolean = false) {
    val dot1Alpha = if (active) 0.70f + 0.30f * glow else 1f
    val dot2Alpha = if (active) 0.70f + 0.30f * (1f - glow) else 1f
    val dot3Alpha = if (active) 0.70f + 0.30f * kotlin.math.abs(glow - 0.5f) * 2f else 1f
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.size(8.dp).clip(CircleShape)
                .background(Green.copy(alpha = dot1Alpha))
        )
        Spacer(modifier = Modifier.size(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(
                modifier = Modifier.size(8.dp).clip(CircleShape)
                    .background(Red.copy(alpha = dot2Alpha))
            )
            Box(
                modifier = Modifier.size(8.dp).clip(CircleShape)
                    .background(Purple.copy(alpha = dot3Alpha))
            )
        }
    }
}

@Composable
private fun AiChatTriangleLogo(state: AiLogoState) {
    val active = state != AiLogoState.IDLE
    val transition = rememberInfiniteTransition(label = "EWBibleLogoGlow")
    val glow by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "logoGlow"
    )
    Box(
        modifier = Modifier.size(36.dp),
        contentAlignment = Alignment.Center
    ) {
        TriangleDots(
            glow = if (active) glow else 0f,
            active = active
        )
    }
}

private fun markdownToAnnotatedString(markdown: String): AnnotatedString {
    var text = markdown
    text = text.replace(Regex("```[a-zA-Z]*\\n?"), "")
    text = text.replace("```", "")
    val lines = text.split("\n")
    val cleanedLines = lines.map { rawLine ->
        var line = rawLine
        line = line.replace(Regex("^#{1,6}\\s+"), "")
        line = line.replace(Regex("^>\\s?"), "")
        line = line.replace(Regex("^[\\-\\*\\+]\\s+"), "• ")
        if (line.trim() in listOf("---", "***", "___")) line = "—"
        if (line.trim().startsWith("|")) {
            line = line.trim().trim('|').trim()
            if (line.all { it == '|' || it == '-' || it == ':' || it == ' ' }) line = ""
        }
        line
    }
    text = cleanedLines.filter { it != "" || true }.joinToString("\n")
    text = text.replace(Regex("\\[([^\\]]+)\\]\\([^\\)]+\\)"), "$1")
    text = text.replace(Regex("\\[([^\\]]+)\\]\\[[^\\]]*\\]"), "$1")
    text = text.replace("`", "")
    return buildAnnotatedString {
        var position = 0
        while (position < text.length) {
            val candidates = listOf("**", "__", "*", "_").mapNotNull { marker ->
                text.indexOf(marker, position).takeIf { it >= 0 }?.let { it to marker }
            }
            val match = candidates.minWithOrNull(
                compareBy<Pair<Int, String>> { it.first }.thenByDescending { it.second.length }
            )
            if (match == null) {
                append(text.substring(position))
                break
            }
            val (start, marker) = match
            append(text.substring(position, start))
            val end = text.indexOf(marker, start + marker.length)
            if (end < 0 || end == start + marker.length) {
                append(marker)
                position = start + marker.length
                continue
            }
            val style = if (marker.length == 2) {
                SpanStyle(fontWeight = FontWeight.Bold)
            } else {
                SpanStyle(fontWeight = FontWeight.Medium)
            }
            pushStyle(style)
            append(text.substring(start + marker.length, end))
            pop()
            position = end + marker.length
        }
    }
}
