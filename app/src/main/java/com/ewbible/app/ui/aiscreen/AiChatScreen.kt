package com.ewbible.app.ui.aiscreen

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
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
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ewbible.app.ui.theme.Gold
import com.ewbible.app.ui.viewmodel.ChatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URL

private val LightGray = Color(0xFFF0F0F0)
private val White = Color.White
private val Green = Color(0xFF00E676)
private val Red = Color(0xFFFF1744)
private val Purple = Color(0xFFD500F9)

private const val READ_MORE_LIMIT = 1200
private const val MAX_DOC_BYTES = 8 * 1024 * 1024
private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
private const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 17; Pixel 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"

private enum class AiLogoState {
    IDLE, THINKING, STREAMING
}

private enum class AttachMode {
    NONE, IMAGE, DOCUMENT, GENERATE, EDIT, VERIFY
}

// v33.5 helper - download Pollinations URL to bytes with Android 17 UA, on IO
private suspend fun downloadUrlToBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
    try {
        val conn = URL(url).openConnection() as java.net.HttpURLConnection
        conn.setRequestProperty("User-Agent", BROWSER_UA)
        conn.setRequestProperty("Accept", "image/*,*/*")
        if (url.contains("ewbible.comfortcha34.workers.dev")) conn.setRequestProperty("x-api-key", "ew_4e99a7f455178c514683b4b8f3d43f779deab7f0f06f427e")
        conn.connectTimeout = 30000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        if (conn.responseCode != 200) return@withContext null
        val bytes = conn.inputStream.use { it.readBytes() }
        if (bytes.size < 500) null else bytes
    } catch (_: Exception) {
        null
    }
}

private suspend fun downloadImageWithFallback(url: String): ByteArray? {
    downloadUrlToBytes(url)?.let { return it }
    val clean = url.removePrefix("https://").removePrefix("http://").removePrefix("http://")
    val proxy = "https://images.weserv.nl/?url=" + java.net.URLEncoder.encode(clean, "UTF-8") + "&w=800&output=jpg"
    return downloadUrlToBytes(proxy)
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
    var pickedModel by rememberSaveable { mutableStateOf("Auto") }
    var pickedProvider by rememberSaveable { mutableStateOf("") }
    var showModelMenu by remember { mutableStateOf(false) }
    val modelChoices = remember(state.isLoading, state.currentChatId) { viewModel.mainModelChoices() }
    val blinkTransition = rememberInfiniteTransition(label = "modelBlink")
    val blinkAlpha by blinkTransition.animateFloat(initialValue = 1f, targetValue = 0.6f, animationSpec = infiniteRepeatable(animation = tween(durationMillis = 1400), repeatMode = RepeatMode.Reverse), label = "blinkAlpha")
    fun prettyModelName(provider: String, model: String): String { val low = model.lowercase(); return when { provider == "clod" || "gemma" in low -> "Gemma"; "qwen" in low -> "Qwen"; "gpt-oss" in low -> "GPT-OSS"; "nemotron" in low -> "Nemotron"; "gemini" in low -> "Gemini"; else -> provider.replaceFirstChar { it.uppercase() } } }
    var selectedImageUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDocUriString by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedImageUri: Uri? = selectedImageUriString?.let { Uri.parse(it) }
    val selectedDocUri: Uri? = selectedDocUriString?.let { Uri.parse(it) }

    var attachMode by rememberSaveable { mutableStateOf(AttachMode.NONE) }

    var selectedDocName by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDocBase64 by remember { mutableStateOf<String?>(null) }
    var attachmentsJson by remember { mutableStateOf("") }
    var selectedDocMime by rememberSaveable {
        mutableStateOf("application/octet-stream")
    }
    var isReadingDoc by remember { mutableStateOf(false) }
    var docReadError by remember { mutableStateOf<String?>(null) }

    var showRecent by remember { mutableStateOf(false) }
    var showConnections by remember { mutableStateOf(false) }
    var isListening by remember { mutableStateOf(false) }
    val micContext = androidx.compose.ui.platform.LocalContext.current
    val speechRecognizer = remember { if (SpeechRecognizer.isRecognitionAvailable(micContext)) SpeechRecognizer.createSpeechRecognizer(micContext) else null }
    DisposableEffect(speechRecognizer) { onDispose { speechRecognizer?.destroy() } }
    fun startListening() {
        val rec = speechRecognizer ?: return
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                isListening = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) input = if (input.isBlank()) text else input.trimEnd() + " " + text
            }
            override fun onError(error: Int) { isListening = false }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) input = text
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        isListening = true
        rec.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        })
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening()
    }
    if (showConnections) { AlertDialog(onDismissRequest = { showConnections = false }, confirmButton = {}, text = { ConnectionsScreen { showConnections = false } }) }
    var fullScreenImage by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }

    val recentSheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var initialPositionDone by remember { mutableStateOf(true) }
    var lastOpenedChatId by remember { mutableStateOf<Int?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var pendingDownloadText by remember { mutableStateOf<String?>(null) }
    var pendingDownloadBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingDownloadUrl by remember { mutableStateOf<String?>(null) }

    val expanded = remember {
        mutableStateMapOf<String, Boolean>()
    }

    // v33.5 cache for URL images - key = message.id, value = bitmap
    val urlBitmaps = remember { mutableStateMapOf<String, Bitmap?>() }
    val urlLoading = remember { mutableStateMapOf<String, Boolean>() }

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

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        val uri = uris.firstOrNull()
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
            if (mime.startsWith("image/")) {
                selectedImageUriString = uri.toString()
                selectedDocUriString = null
                selectedDocName = null
                selectedDocBase64 = null
                selectedDocMime = "application/octet-stream"
                docReadError = null
                attachMode = when (attachMode) {
                    AttachMode.GENERATE -> AttachMode.EDIT
                    AttachMode.VERIFY -> AttachMode.VERIFY
                    else -> AttachMode.IMAGE
                }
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
            // Read ALL attached files, not only first
            scope.launch {
                val arr = withContext(Dispatchers.IO) {
                    val ja = org.json.JSONArray()
                    for (u in uris) {
                        try {
                            val m = context.contentResolver.getType(u) ?: "application/octet-stream"
                            var n: String? = null
                            try { context.contentResolver.query(u, null, null, null, null)?.use { c -> val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (c.moveToFirst() && idx >= 0) n = c.getString(idx) } } catch (_: Exception) {}
                            val bytes = context.contentResolver.openInputStream(u)?.use { it.readBytes() }
                            if (bytes != null && bytes.size <= MAX_DOC_BYTES) {
                                ja.put(org.json.JSONObject().apply {
                                    put("fileName", n ?: u.lastPathSegment ?: "attachment")
                                    put("fileMime", m)
                                    put("fileBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                                })
                            }
                        } catch (_: Exception) {}
                    }
                    ja
                }
                if (arr.length() > 0) {
                    attachmentsJson = arr.toString()
                    val names = (0 until arr.length()).joinToString(", ") { arr.optJSONObject(it)?.optString("fileName") ?: "file" }
                    selectedDocName = names
                    attachMode = AttachMode.DOCUMENT
                    isReadingDoc = false
                }
            }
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
            val url = pendingDownloadUrl
            pendingDownloadBytes = null
            pendingDownloadUrl = null
            if (uri != null) {
                scope.launch {
                    try {
                        val data = bytes ?: if (!url.isNullOrBlank()) downloadUrlToBytes(url) else null
                        if (data != null) {
                            withContext(Dispatchers.IO) {
                                context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                            }
                            snackbarHostState.showSnackbar("Image saved")
                        } else {
                            snackbarHostState.showSnackbar("Save failed")
                        }
                    } catch (_: Exception) {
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
        val raw = message.imageBase64?.trim() ?: ""
        // v33.5 - URL image
        if (raw.startsWith("http://") || raw.startsWith("https://")) {
            pendingDownloadUrl = raw
            pendingDownloadBytes = null
            downloadImageLauncher.launch("EW-Bible-image.png")
            return
        }
        if (raw.isNotBlank()) {
            try {
                val clean = raw.substringAfter(",", raw)
                pendingDownloadBytes = Base64.decode(clean, Base64.DEFAULT)
                pendingDownloadUrl = null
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

    var selectedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(selectedImageUri) {
        val uri = selectedImageUri
        if (uri == null) {
            selectedBitmap = null
        } else {
            val bmp = withContext(Dispatchers.IO) {
                try {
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
            selectedBitmap = bmp
        }
    }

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

    LaunchedEffect(currentRef, translation) {
        val cleanRef = currentRef.trim()
        if (cleanRef.isNotBlank()) {
            viewModel.setScreenContext(cleanRef, translation)
        }
    }

    val totalItems =
        state.messages.size +
            if (state.streamingText.isNotBlank() || state.isLoading) 1 else 0

    LaunchedEffect(state.currentChatId, totalItems, state.streamingText.length / 240) {
        if (totalItems == 0) return@LaunchedEffect
        val chatChanged = lastOpenedChatId != state.currentChatId
        val layout = listState.layoutInfo
        val total = layout.totalItemsCount
        val lastVisible =
            layout.visibleItemsInfo.lastOrNull()?.index ?: -1
        val isNearBottom =
            total == 0 ||
                lastVisible == -1 ||
                (total - 1 - lastVisible) <= 2
        if (chatChanged || isNearBottom) {
            listState.scrollToItem(totalItems - 1)
        }
        lastOpenedChatId = state.currentChatId
        initialPositionDone = true
    }

    val logoState = when {
        state.streamingText.isNotBlank() -> AiLogoState.STREAMING
        state.isLoading -> AiLogoState.THINKING
        else -> AiLogoState.IDLE
    }

    val canSend =
        (
            input.isNotBlank() ||
                selectedImageUri != null ||
                selectedDocName != null ||
                attachMode == AttachMode.GENERATE ||
                attachMode == AttachMode.VERIFY
            ) && !state.isLoading && !isReadingDoc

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
                                tint = Color.Black,
                                modifier = Modifier.size(24.dp)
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
                                tint = Color.Black,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        IconButton(
                            onClick = { showRecent = true }
                        ) {
                            Icon(
                                Icons.Filled.History,
                                contentDescription = "Recent chats",
                                tint = Color.Black,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        IconButton(onClick = { showConnections = true }) {
                            Icon(
                                Icons.Filled.Link,
                                contentDescription = "Connections",
                                tint = Color.Black,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                },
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
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = attachMode == AttachMode.NONE || attachMode == AttachMode.IMAGE || attachMode == AttachMode.DOCUMENT,
                    onClick = {
                        attachMode = if (selectedDocUri != null) AttachMode.DOCUMENT
                        else if (selectedImageUri != null) AttachMode.IMAGE
                        else AttachMode.NONE
                    },
                    label = { Text("Ask", maxLines = 1, softWrap = false) }
                )
                FilterChip(
                    selected = attachMode == AttachMode.GENERATE || attachMode == AttachMode.EDIT,
                    onClick = {
                        attachMode = if (selectedImageUri != null) AttachMode.EDIT else AttachMode.GENERATE
                    },
                    label = { Text("Image", maxLines = 1, softWrap = false) }
                )
                FilterChip(
                    selected = attachMode == AttachMode.VERIFY,
                    onClick = { attachMode = AttachMode.VERIFY },
                    label = { Text("Verify", maxLines = 1, softWrap = false) }
                )
                Spacer(modifier = Modifier.weight(1f))
                Box {
                    val pickedResting = pickedModel != "Auto" && viewModel.isModelResting(pickedProvider, pickedModel)
                    FilterChip(
                        selected = pickedModel != "Auto",
                        onClick = { showModelMenu = true },
                        label = {
                            Text(
                                if (pickedModel == "Auto") "Model" else prettyModelName(pickedProvider, pickedModel),
                                modifier = Modifier.alpha(if (pickedResting) blinkAlpha else 1f),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                    DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                        DropdownMenuItem(text = { Text("Auto Model") }, onClick = { pickedModel = "Auto"; pickedProvider = ""; showModelMenu = false })
                        modelChoices.forEach { (prov, model) -> val resting = viewModel.isModelResting(prov, model); DropdownMenuItem(text = { Text(prettyModelName(prov, model), modifier = Modifier.alpha(if (resting) blinkAlpha else 1f)) }, onClick = { pickedModel = model; pickedProvider = prov; showModelMenu = false }) }
                    }
                }
            }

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
                    val cleanText = remember(message.id, message.text) { message.text
                        .replace(Regex("(?i)^Generate an image:\\s*"), "")
                        .replace(Regex("(?i)^Generate image:\\s*"), "")
                        .replace(Regex("(?i)^Verify this:\\s*"), "")
                        .replace(Regex("(?im)^Verdict:\\s*"), "") }
                    val visibleText = remember(cleanText) { cleanText
                        .replace(Regex("(?s)\\[\\[EW_?THUMBS\\]\\].*?(\\[\\[/EW_?THUMBS\\]\\]|$)"), "")
                        .replace(Regex("(?im)^\\s*(\\*\\*)?\\s*(verdict\\s*:\\s*)?(not confirmed|partially confirmed|confirmed|disputed|contradicted)\\.?\\s*(\\*\\*)?\\s*$"), "")
                        .trim() }
                    val isLong = !message.isUser && visibleText.length > READ_MORE_LIMIT
                    val displayText =
                        if (isLong && !isExpanded) {
                            visibleText.take(READ_MORE_LIMIT) + "…"
                        } else {
                            cleanText
                        }
                    // v33.5 - detect URL vs base64
                    val rawImage = message.imageBase64?.trim() ?: ""
                    val isUrlImage = rawImage.startsWith("http://") || rawImage.startsWith("https://")
                    // Download URL image once per message, on IO
                    LaunchedEffect(message.id, rawImage) {
                        if (isUrlImage && !urlBitmaps.containsKey(message.id) && urlLoading[message.id] != true) {
                            urlLoading[message.id] = true
                            val bytes = downloadImageWithFallback(rawImage)
                            val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                            if (bmp != null) urlBitmaps[message.id] = bmp
                            urlLoading[message.id] = false
                        }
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
                                    if (rawImage.isNotBlank()) {
                                        if (isUrlImage) {
                                            val bmp = urlBitmaps[message.id]
                                            if (bmp != null) {
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = "Generated image",
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .clickable { fullScreenImage = bmp.asImageBitmap() }
                                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                                    contentScale = ContentScale.FillWidth
                                                )
                                            } else if (urlLoading[message.id] == true) {
                                                Spacer(Modifier.fillMaxWidth().height(180.dp))
                                            } else {
                                                Text(
                                                    text = "Image failed to load, tap to retry",
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp).clickable {
                                                        if (urlLoading[message.id] != true) {
                                                            urlLoading[message.id] = true
                                                            scope.launch {
                                                                val bytes = downloadImageWithFallback(rawImage)
                                                                val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                                                                if (bmp != null) urlBitmaps[message.id] = bmp
                                                                urlLoading[message.id] = false
                                                            }
                                                        }
                                                    },
                                                    color = Color.Gray,
                                                    fontSize = 13.sp
                                                )
                                            }
                                        } else {
                                            val imgBitmap = remember(message.id, rawImage) {
                                                try {
                                                    val clean = rawImage.substringAfter(",", rawImage)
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
                                                        .clickable { fullScreenImage = imgBitmap }
                                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                                    contentScale = ContentScale.FillWidth
                                                )
                                            }
                                        }
                                    }
                                    MessageContent(
                                        text = displayText,
                                        isUser = message.isUser,
                                        onCopyCode = { copyText(it) }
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
                                if (!message.fileBase64.isNullOrBlank()) {
                                    TextButton(onClick = { downloadMessage(message) }) {
                                        Text("Download " + message.fileName.ifBlank { "file" }, color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                if (message.provider.isNotBlank() && !message.provider.contains("Worker", ignoreCase = true)) {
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
                        Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            AiChatTriangleLogo(state = AiLogoState.THINKING)
                            Text(text = "Thinking...", color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold)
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
                            MessageContent(
                                text = state.streamingText,
                                isUser = false,
                                onCopyCode = { copyText(it) }
                            )
                        }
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
                        onClick = {
                            selectedDocUriString = null
                            selectedDocName = null
                            selectedDocBase64 = null
                            selectedDocMime = "application/octet-stream"
                            docReadError = null
                            attachMode = AttachMode.NONE
                        },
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
                    }
                    IconButton(
                        onClick = {
                            selectedImageUriString = null
                            attachMode = AttachMode.NONE
                        },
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
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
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
                                AttachMode.GENERATE, AttachMode.EDIT -> "Describe image to generate..."
                                AttachMode.VERIFY -> "Paste claim to verify..."
                                AttachMode.DOCUMENT -> "Ask about this document..."
                                AttachMode.IMAGE -> "Ask about this image..."
                                else -> "Ask anything..."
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
                        unfocusedPlaceholderColor = Color.Gray,
                        focusedTextColor = Color.Black,
                        unfocusedTextColor = Color.Black,
                        disabledTextColor = Color.Black
                    ),
                    textStyle = TextStyle(color = Color.Black, fontSize = 16.sp, lineHeight = 22.sp, fontFamily = FontFamily.Default),
                    maxLines = 4,
                    singleLine = false,
                    trailingIcon = {
                        IconButton(onClick = {
                            if (isListening) { speechRecognizer?.stopListening(); isListening = false }
                            else if (ContextCompat.checkSelfPermission(micContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startListening()
                            else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }) {
                            Icon(
                                if (isListening) Icons.Filled.Stop else Icons.Filled.Mic,
                                contentDescription = if (isListening) "Stop voice message" else "Voice message",
                                tint = if (isListening) Color.Red else Color.DarkGray
                            )
                        }
                    },
                    shape = RoundedCornerShape(24.dp),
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
                        } else if (attachMode == AttachMode.DOCUMENT && selectedDocBase64.isNullOrBlank()) {
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    docReadError ?: "Unable to read this file or it exceeds the supported size limit."
                                )
                            }
                        } else if (raw.isNotBlank() || hasImage || hasDoc || attachMode == AttachMode.GENERATE || attachMode == AttachMode.VERIFY) {
                            val question = when (attachMode) {
                                AttachMode.DOCUMENT ->
                                    raw.ifBlank {
                                        "Summarize this document and explain its important points."
                                    }
                                AttachMode.GENERATE ->
                                    if (raw.isBlank()) "Generate an image"
                                    else "Generate an image: $raw"
                                AttachMode.EDIT ->
                                    if (raw.isBlank()) "Edit this image: make it clearer and more detailed"
                                    else "Edit this image: $raw"
                                AttachMode.VERIFY ->
                                    if (raw.isBlank()) raw
                                    else "Verify this: $raw"
                                AttachMode.IMAGE ->
                                    raw.ifBlank { "Describe this image accurately. What is in it?" }
                                else ->
                                    raw.ifBlank {
                                        if (hasImage) "Describe this image accurately. What is in it?"
                                        else raw
                                    }
                            }
                            if (question.isBlank()) {
                                scope.launch { snackbarHostState.showSnackbar("Type a message first") }
                            } else {
                                val sendImage =
                                    if (attachMode == AttachMode.EDIT || attachMode == AttachMode.IMAGE) {
                                        selectedBitmap?.let { compressBitmapForWorker(it) }
                                    } else {
                                        null
                                    }
                                viewModel.send(
                                    question = question,
                                    ref = state.currentBibleRef,
                                    image = sendImage,
                                    translation = selectedTranslation,
                                    model = pickedModel,
                                    fileBase64 =
                                        if (attachMode == AttachMode.DOCUMENT) selectedDocBase64 else null,
                                    fileName =
                                        if (attachMode == AttachMode.DOCUMENT) selectedDocName.orEmpty() else "",
                                    fileMime =
                                        if (attachMode == AttachMode.DOCUMENT) selectedDocMime else "",
                                    attachmentsJson = if (attachMode == AttachMode.DOCUMENT) attachmentsJson else ""
                                )
                                input = ""
                                selectedImageUriString = null
                                selectedDocUriString = null
                                selectedDocName = null
                                selectedDocBase64 = null
                                attachmentsJson = ""
                                selectedDocMime = "application/octet-stream"
                                docReadError = null
                                attachMode = AttachMode.NONE
                                keyboardController?.hide()
                            }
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

    if (fullScreenImage != null) {
        Dialog(
            onDismissRequest = { fullScreenImage = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable { fullScreenImage = null },
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = fullScreenImage!!,
                    contentDescription = "Generated image",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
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
private fun GlowDot(color: Color, intensity: Float) {
    // Visible glow: big soft halo + bright core + white centre. Always on,
    // pulsing stronger while thinking/streaming (intensity 0f..1f).
    val halo = 0.95f * intensity
    Box(
        modifier = Modifier
            .size(15.dp)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(color.copy(alpha = halo), color.copy(alpha = halo * 0.45f), Color.Transparent),
                        center = center,
                        radius = size.minDimension / 2f
                    ),
                    radius = size.minDimension / 2f,
                    center = center
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
    }
}

@Composable
private fun TriangleDots(glow: Float = 0f, active: Boolean = false) {
    // Equal glow: all three share same intensity, pulse together.
    val i1 = if (active) 0.55f + 0.45f * glow else 0f
    val i2 = i1
    val i3 = i1
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy((-7).dp)) {
        GlowDot(Green, i1.coerceIn(0f, 1f))
        Row(horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
            GlowDot(Red, i2.coerceIn(0f, 1f))
            GlowDot(Purple, i3.coerceIn(0f, 1f))
        }
    }
}

@Composable
private fun AiChatTriangleLogo(state: AiLogoState) {
    val active = state != AiLogoState.IDLE
    val transition = rememberInfiniteTransition(label = "EWBibleLogoGlow")
    val glow by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(durationMillis = 700), repeatMode = RepeatMode.Reverse),
        label = "logoGlow"
    )
    Box(modifier = Modifier.size(26.dp), contentAlignment = Alignment.Center) {
        TriangleDots(glow = glow, active = active)
    }
}

// ---- Chat content: normal chat text, emojis kept, code/template in own bubble ----
private sealed interface MsgSegment {
    data class Normal(val text: String) : MsgSegment
    data class Code(val language: String, val code: String) : MsgSegment
}

private fun splitMessageSegments(raw: String): List<MsgSegment> {
    val out = mutableListOf<MsgSegment>()
    val fence = Regex("```([A-Za-z0-9_+.-]*) *\n?(.*?)(?:```|$)", RegexOption.DOT_MATCHES_ALL)
    var last = 0
    for (m in fence.findAll(raw)) {
        if (m.range.first > last) {
            val before = raw.substring(last, m.range.first).trim('\n')
            if (before.isNotBlank()) out += MsgSegment.Normal(before)
        }
        val code = m.groupValues[2].trimEnd('\n')
        if (code.isNotBlank()) out += MsgSegment.Code(m.groupValues[1].ifBlank { "template" }, code)
        last = m.range.last + 1
    }
    if (last < raw.length) {
        val rest = raw.substring(last).trim('\n')
        if (rest.isNotBlank()) out += MsgSegment.Normal(rest)
    }
    return if (out.isEmpty()) listOf(MsgSegment.Normal(raw)) else out
}


@Composable
private fun NewsThumbnail(url: String, source: String) {
    var bmp by remember(url) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) {
        var bytes = downloadUrlToBytes(url)
        var decoded = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        if (decoded == null) {
            val proxy = "https://images.weserv.nl/?url=" + java.net.URLEncoder.encode(url.removePrefix("https://").removePrefix("http://"), "UTF-8") + "&w=800"
            bytes = downloadUrlToBytes(proxy)
            decoded = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }
        if (decoded == null || decoded.width < 60) failed = true else bmp = decoded
    }
    if (failed) return
    val b = bmp ?: return
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Image(bitmap = b.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(12.dp)))
        if (source.isNotBlank()) Text(source, color = Color(0xFF777777), fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
private fun MessageContent(text: String, isUser: Boolean, onCopyCode: (String) -> Unit) {
    val thumbs = remember(text) {
        Regex("\\[\\[EW_THUMBS\\]\\](.*?)\\[\\[/EW_THUMBS\\]\\]", RegexOption.DOT_MATCHES_ALL)
            .find(text)?.groupValues?.get(1)?.split(";;")?.mapNotNull {
                val p = it.split("|", limit = 2); if (p[0].startsWith("https://")) p[0] to p.getOrElse(1) { "" } else null
            } ?: emptyList()
    }
    val cleanText = remember(text) { text.replace(Regex("\\n?\\[\\[EW_THUMBS\\]\\].*?\\[\\[/EW_THUMBS\\]\\]", RegexOption.DOT_MATCHES_ALL), "") }
    val segments = remember(cleanText) { splitMessageSegments(cleanText) }
    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { seg ->
            when (seg) {
                is MsgSegment.Normal -> {
                    // Bold heading -> thumbnail -> paragraph, per story.
                    val blocks = remember(seg.text) {
                        val out = mutableListOf<Pair<Boolean, String>>(); var headingSeen = 0
                        for (part in seg.text.split(Regex("\\n\\s*\\n"))) {
                            val p = part.trim(); if (p.isBlank()) continue
                            val isHeading = p.startsWith("**") && p.indexOf("**", 2) > 0
                            if (isHeading) {
                                val end = p.indexOf("**", 2) + 2
                                out += true to p.substring(0, end)
                                val rest = p.substring(end).trim()
                                if (rest.isNotBlank()) out += false to rest
                                headingSeen++
                            } else out += false to p
                        }; out
                    }
                    var thumbIndex = 0
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        blocks.forEach { (isHeading, block) ->
                            Text(
                                text = remember(block) { markdownToAnnotatedString(block) },
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                color = if (isUser) Color.Black else Color(0xFF292929),
                                lineHeight = 23.sp, fontSize = 15.sp, fontFamily = FontFamily.Default
                            )
                            if (isHeading && !isUser && thumbIndex < thumbs.size) {
                                val th = thumbs[thumbIndex]; thumbIndex++
                                NewsThumbnail(th.first, th.second)
                            }
                        }
                    }
                }
                is MsgSegment.Code -> Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1B1B1F)).padding(10.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(seg.language, color = Color(0xFFFFD54F), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onCopyCode(seg.code) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy code", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                    Text(
                        text = seg.code,
                        color = Color(0xFFF5F5F5), fontSize = 13.sp, lineHeight = 19.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    )
                }
            }
        }
    }
}

private fun markdownToAnnotatedString(markdown: String): AnnotatedString {
    var text = markdown // emojis and symbols kept exactly as sent ✨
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
