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
import androidx.compose.foundation.layout.width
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

    val isAiActive = state.isLoading || state.streamingText.isNotBlank()

    val recentTitle = state.messages.firstOrNull { it.isUser }?.text?.take(60)
        ?: if (effectiveRef.isNotBlank()) effectiveRef else "New chat"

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
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = Color.Black,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                viewModel.startNewChat(ref = effectiveRef)
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "New chat",
                                tint = Color.Black,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        IconButton(
                            onClick = { showRecent = true },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.History,
                                contentDescription = "Recent chats",
                                tint = Color.Black,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                },
                actions = {
                    // TRIANGLE LOGO - far right only
                    Box(modifier = Modifier.padding(end = 12.dp)) {
                        AiChatTriangleLogo(isActive = isAiActive)
                    }
                },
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
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LightGray),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(Translations) { translationName ->
                    val isSelected = translationName == selectedTranslation

                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            if (!isSelected) {
                                viewModel.setScreenContext(
                                    effectiveRef,
                                    translationName
                                )
                            }
                        },
                        label = {
                            Text(
                                text = translationName,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = if (isSelected) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.SemiBold
                                }
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = if (isSelected) Gold else White,
                            labelColor = if (isSelected) {
                                Color.Black
                            } else {
                                Color.DarkGray
                            },
                            selectedContainerColor = Gold,
                            selectedLabelColor = Color.Black
                        ),
                        border = null
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.messages) { message ->
                    val isExpanded = expanded[message.id] == true
                    val isLong = !message.isUser &&
                            message.text.length > READ_MORE_LIMIT

                    val displayText = if (isLong && !isExpanded) {
                        message.text.take(READ_MORE_LIMIT) + "…"
                    } else {
                        message.text
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = if (message.isUser) {
                            Alignment.End
                        } else {
                            Alignment.Start
                        }
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = if (message.isUser) {
                                Alignment.CenterEnd
                            } else {
                                Alignment.CenterStart
                            }
                        ) {
                            Card(
                                shape = if (message.isUser) {
                                    RoundedCornerShape(
                                        topStart = 16.dp,
                                        topEnd = 16.dp,
                                        bottomStart = 16.dp,
                                        bottomEnd = 4.dp
                                    )
                                } else {
                                    RoundedCornerShape(
                                        topStart = 16.dp,
                                        topEnd = 16.dp,
                                        bottomStart = 4.dp,
                                        bottomEnd = 16.dp
                                    )
                                },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (message.isUser) {
                                        Gold
                                    } else {
                                        White
                                    }
                                ),
                                elevation = CardDefaults.cardElevation(
                                    defaultElevation = 1.dp
                                ),
                                modifier = Modifier
                                    .widthIn(max = 300.dp)
                                    .padding(horizontal = 4.dp)
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            copyText(message.text)
                                        }
                                    )
                            ) {
                                Column {
                                    Text(
                                        text = remember(displayText) {
                                            markdownToAnnotatedString(displayText)
                                        },
                                        modifier = Modifier.padding(
                                            horizontal = 12.dp,
                                            vertical = 10.dp
                                        ),
                                        color = if (message.isUser) {
                                            Color.Black
                                        } else {
                                            Color.DarkGray
                                        }
                                    )

                                    if (isLong) {
                                        TextButton(
                                            onClick = {
                                                expanded[message.id] = !isExpanded
                                            },
                                            modifier = Modifier.padding(
                                                start = 4.dp,
                                                bottom = 2.dp
                                            )
                                        ) {
                                            Text(
                                                text = if (isExpanded) {
                                                    "Show less"
                                                } else {
                                                    "Read more"
                                                },
                                                fontWeight = FontWeight.Bold,
                                                color = Color.Black
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (!message.isUser) {
                            Row(
                                modifier = Modifier.padding(
                                    start = 8.dp,
                                    top = 2.dp
                                ),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { copyText(message.text) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = "Copy",
                                        tint = Color.Gray,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                if (message.provider.isNotBlank()) {
                                    Text(
                                        text = message.provider,
                                        color = Color.Gray
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.streamingText.isNotBlank()) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Card(
                                shape = RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = 4.dp,
                                    bottomEnd = 16.dp
                                ),
                                colors = CardDefaults.cardColors(
                                    containerColor = White
                                ),
                                elevation = CardDefaults.cardElevation(
                                    defaultElevation = 1.dp
                                ),
                                modifier = Modifier
                                    .widthIn(max = 300.dp)
                                    .padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = remember(state.streamingText) {
                                        markdownToAnnotatedString(state.streamingText)
                                    },
                                    modifier = Modifier.padding(
                                        horizontal = 12.dp,
                                        vertical = 10.dp
                                    ),
                                    color = Color.DarkGray
                                )
                            }
                        }
                    }
                }
            }

            if (selectedImageUri != null) {
                Box(
                    modifier = Modifier.padding(
                        start = 12.dp,
                        bottom = 4.dp
                    )
                ) {
                    val bitmap = remember(selectedImageUri) {
                        selectedImageUri?.let { uriToBitmap(it) }
                    }

                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Selected image",
                            modifier = Modifier
                                .size(80.dp)
                                .clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop
                        )
                    }

                    IconButton(
                        onClick = { selectedImageUri = null },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(24.dp)
                            .background(Color.Black, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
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
                    onClick = { imagePicker.launch("image/*") },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AttachFile,
                        contentDescription = "Attach image",
                        tint = Color.DarkGray
                    )
                }

                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            text = "Type a message...",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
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
                                image = selectedImageUri?.let {
                                    uriToBitmap(it)
                                },
                                translation = state.currentTranslation,
                                model = state.selectedModel
                            )

                            input = ""
                            selectedImageUri = null
                            keyboardController?.hide()
                        }
                    },
                    modifier = Modifier.size(40.dp),
                    enabled = (input.isNotBlank() || selectedImageUri != null) &&
                            !state.isLoading
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if ((input.isNotBlank() || selectedImageUri != null) &&
                            !state.isLoading
                        ) {
                            Gold
                        } else {
                            Color.Gray
                        }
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Recent chats",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.Black
                )
                Spacer(modifier = Modifier.size(12.dp))

                if (state.messages.isEmpty()) {
                    Text(
                        text = "No recent chats yet.",
                        fontSize = 14.sp,
                        color = Color.Gray
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(LightGray)
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = recentTitle,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.Black,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${state.messages.size} messages",
                                fontSize = 12.sp,
                                color = Color.Gray
                            )
                        }
                        IconButton(
                            onClick = {
                                viewModel.startNewChat(ref = effectiveRef)
                                showRecent = false
                                scope.launch {
                                    snackbarHostState.showSnackbar("Chat deleted")
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Delete chat",
                                tint = Red,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun AiChatTriangleLogo(isActive: Boolean) {
    if (!isActive) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Green)
            )

            Spacer(modifier = Modifier.size(2.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Red)
                )

                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Purple)
                )
            }
        }
        return
    }

    val infinite = rememberInfiniteTransition(label = "logoGlow")
    val pulse by infinite.animateFloat(
        initialValue = 0.7f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(280, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val scale by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(280, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scale"
    )

    Box(contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .graphicsLayer { scaleX = scale; scaleY = scale; alpha = pulse }
                .blur(4.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Green))
            Spacer(modifier = Modifier.size(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Red))
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Purple))
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale; alpha = 0.85f + (pulse * 0.15f) }
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Green))
            Spacer(modifier = Modifier.size(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Red))
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Purple))
            }
        }
    }
}

/** Renders common Markdown emphasis so model output such as **bold** isn't shown with asterisks. */
private fun markdownToAnnotatedString(markdown: String): AnnotatedString =
    buildAnnotatedString {
        var position = 0

        while (position < markdown.length) {
            val candidates = listOf("**", "__", "*", "_")
                .mapNotNull { marker ->
                    markdown.indexOf(marker, position)
                        .takeIf { it >= 0 }
                        ?.let { it to marker }
                }

            val (start, marker) = candidates.minWithOrNull(
                compareBy<Pair<Int, String>> { it.first }
                    .thenByDescending { it.second.length }
            ) ?: run {
                append(markdown.substring(position))
                break
            }

            append(markdown.substring(position, start))

            val end = markdown.indexOf(
                marker,
                start + marker.length
            )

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
            append(markdown.substring(start + marker.length, end))
            pop()

            position = end + marker.length
        }
    }