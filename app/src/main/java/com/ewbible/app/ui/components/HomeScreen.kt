package com.ewbible.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ewbible.app.bible.BibleTab
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.auth.GoogleAuth
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.sync.SyncManager
import com.ewbible.app.openew.OpenEWTab
import com.ewbible.app.openew.OpenEWViewModel
import com.ewbible.app.ui.aiscreen.AiChatScreen
import com.ewbible.app.ui.viewmodel.ChatViewModel
import com.ewbible.app.ui.viewmodel.HomeTab
import com.ewbible.app.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.flow.flowOf

@Composable
fun HomeScreen(
    homeViewModel: HomeViewModel,
    bibleViewModel: BibleViewModel,
    openEWViewModel: OpenEWViewModel,
    chatViewModel: ChatViewModel,
    onAskAiClick: () -> Unit = {},
    preferences: AppPreferences? = null,
    dao: BibleDao? = null,
    googleAuth: GoogleAuth? = null,
    syncManager: SyncManager? = null,
    modifier: Modifier = Modifier
) {
    val homeState by homeViewModel.state.collectAsStateWithLifecycle()
    val selectedTab = homeState.selectedTab
    val currentRef = homeState.currentRef

    var showAiChat by rememberSaveable { mutableStateOf(false) }
    var bottomBarVisible by rememberSaveable { mutableStateOf(true) }

    // FIX 2a: Hoist fontSize ONCE here, not in HomeContent on every tab switch
    val fontSizeFlow = remember(preferences) {
        preferences?.fontSize ?: flowOf(AppPreferences.DEFAULT_FONT_SIZE)
    }
    val fontSize by fontSizeFlow.collectAsStateWithLifecycle(
        initialValue = AppPreferences.DEFAULT_FONT_SIZE
    )

    LaunchedEffect(selectedTab, showAiChat) { bottomBarVisible = true }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -6) bottomBarVisible = false
                else if (available.y > 6) bottomBarVisible = true
                return Offset.Zero
            }
        }
    }

    // FIX 2b: Pre-warm Open EW in background while on Bible, so switch is instant
    LaunchedEffect(currentRef) {
        // Add this fun in OpenEWViewModel if you don't have it:
        // fun preload(ref: String) { if (cachedRef != ref) load(ref) }
        try { openEWViewModel.preload(currentRef) } catch (_: Exception) {}
    }

    val bibleListState = rememberLazyListState()
    BackHandler(enabled = showAiChat) { showAiChat = false }

    val onSelectBible = remember(homeViewModel) { { showAiChat = false; homeViewModel.selectTab(HomeTab.BIBLE) } }
    val onSelectOpenEW = remember(homeViewModel) { { showAiChat = false; homeViewModel.selectTab(HomeTab.OPEN_EW) } }
    val onSelectSearch = remember(homeViewModel) { { showAiChat = false; homeViewModel.selectTab(HomeTab.SEARCH) } }
    val onSelectSettings = remember(homeViewModel) { { showAiChat = false; homeViewModel.selectTab(HomeTab.SETTINGS) } }
    val onOpenAi = remember(onAskAiClick) { { showAiChat = true; onAskAiClick() } }
    val onBackFromAi = remember { { showAiChat = false } }

    // FIX 2c: animate offset, not AnimatedVisibility (which re-measures whole Scaffold)
    val barOffset by animateDpAsState(
        targetValue = if (bottomBarVisible) 0.dp else 72.dp,
        animationSpec = tween(180), label = "bar"
    )
    val bg = MaterialTheme.colorScheme.background

    Scaffold(
        modifier = modifier.nestedScroll(nestedScrollConnection),
        containerColor = bg,
        bottomBar = {
            HomeBottomBar(
                modifier = Modifier.offset(y = barOffset),
                selectedTab = selectedTab,
                aiSelected = showAiChat,
                onSelectBible = onSelectBible,
                onSelectOpenEW = onSelectOpenEW,
                onSelectSearch = onSelectSearch,
                onAskAiClick = onOpenAi,
                onSelectSettings = onSelectSettings
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding).background(bg)) {
            if (showAiChat) {
                AiChatScreen(viewModel = chatViewModel, onBack = onBackFromAi, currentRef = currentRef, translation = "NKJV")
            } else {
                // FIX 2d: Keep ALL tabs alive - don't dispose on switch
                Box(Modifier.fillMaxSize()) {
                    KeepAlive(visible = selectedTab == HomeTab.BIBLE) {
                        BibleTab(viewModel = bibleViewModel, fontSizeSp = fontSize, listState = bibleListState)
                    }
                    KeepAlive(visible = selectedTab == HomeTab.OPEN_EW) {
                        OpenEWTab(viewModel = openEWViewModel, onReadBible = { ref -> homeViewModel.openVerseRef(ref) }, fontSizeSp = fontSize)
                    }
                    KeepAlive(visible = selectedTab == HomeTab.SEARCH) {
                        SearchTab(onSearch = { q -> homeViewModel.searchVerses(q) }, onResultClick = { v -> homeViewModel.openVerse(v) })
                    }
                    KeepAlive(visible = selectedTab == HomeTab.SETTINGS) {
                        SettingsScreen(onOpenChapter = { id, ch -> homeViewModel.openChapter(id, ch) }, preferences = preferences, dao = dao, googleAuth = googleAuth, syncManager = syncManager)
                    }
                }
            }
        }
    }
}

// Keeps composition alive, just collapses layout when hidden = instant tab switch
@Composable
private fun KeepAlive(visible: Boolean, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .layout { measurable, constraints ->
                if (!visible) {
                    // Measure 0x0, don't draw, but keep composition
                    val placeable = measurable.measure(constraints.copy(maxWidth = 0, maxHeight = 0))
                    layout(0, 0) { placeable.place(0, 0) }
                } else {
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
            }
    ) { content() }
}

@Composable
private fun HomeBottomBar(
    modifier: Modifier = Modifier,
    selectedTab: HomeTab,
    aiSelected: Boolean,
    onSelectBible: () -> Unit,
    onSelectOpenEW: () -> Unit,
    onSelectSearch: () -> Unit,
    onAskAiClick: () -> Unit,
    onSelectSettings: () -> Unit
) {
    val surface = MaterialTheme.colorScheme.surface
    val dividerColor = MaterialTheme.colorScheme.outlineVariant
    Column(modifier = modifier.fillMaxWidth().background(surface)) {
        Box(Modifier.fillMaxWidth().height(0.7.dp).background(dividerColor))
        Row(Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BottomTab(Modifier.weight(1f), "Bible", Icons.Filled.MenuBook, selectedTab == HomeTab.BIBLE && !aiSelected, onSelectBible)
            BottomTab(Modifier.weight(1f), "Open EW", Icons.Filled.AutoStories, selectedTab == HomeTab.OPEN_EW && !aiSelected, onSelectOpenEW)
            BottomTab(Modifier.weight(1f), "Search", Icons.Filled.Search, selectedTab == HomeTab.SEARCH && !aiSelected, onSelectSearch)
            BottomTab(Modifier.weight(1f), "Ask A-Z", GeminiSparkle, aiSelected, onAskAiClick)
            BottomTab(Modifier.weight(1f), "More", Icons.Filled.MoreVert, selectedTab == HomeTab.SETTINGS && !aiSelected, onSelectSettings)
        }
    }
}

@Composable
private fun BottomTab(
    modifier: Modifier = Modifier,
    title: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = remember { RoundedCornerShape(11.dp) }
    val selectedBg = MaterialTheme.colorScheme.primaryContainer
    val selectedText = MaterialTheme.colorScheme.onPrimaryContainer
    val unselectedText = MaterialTheme.colorScheme.onSurfaceVariant
    // FIX 1: Same color logic for ALL icons, including Gemini - no special faint tint
    val tint = if (selected) selectedText else unselectedText

    Column(
        modifier = modifier.height(58.dp).padding(horizontal = 2.dp).clip(shape)
            .background(if (selected) selectedBg else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected; role = Role.Tab }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            // FIX 1: size(24.dp) not height(21.dp) - height-only collapsed Gemini to a sliver
            modifier = Modifier.size(24.dp),
            tint = tint
        )
        Text(text = title, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, color = tint, maxLines = 1, softWrap = false)
    }
}

val GeminiSparkle: ImageVector
    get() = ImageVector.Builder(name = "GeminiSparkle", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
        path(pathFillType = PathFillType.NonZero) {
            moveTo(12f, 2f); lineTo(14.2f, 9.8f); lineTo(22f, 12f); lineTo(14.2f, 14.2f); lineTo(12f, 22f); lineTo(9.8f, 14.2f); lineTo(2f, 12f); lineTo(9.8f, 9.8f); close()
        }
    }.build()
