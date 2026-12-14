package com.ewbible.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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

    // CHANGE 3a: fontSize collected ONCE here, not in HomeContent on every tab switch
    val fontSizeFlow = remember(preferences) {
        preferences?.fontSize ?: flowOf(AppPreferences.DEFAULT_FONT_SIZE)
    }
    val fontSize by fontSizeFlow.collectAsStateWithLifecycle(
        initialValue = AppPreferences.DEFAULT_FONT_SIZE
    )

    var showAiChat by rememberSaveable { mutableStateOf(false) }

    // Auto-hide bottom bar
    var bottomBarVisible by rememberSaveable { mutableStateOf(true) }

    // Always show bar again when you switch tabs / open AI
    LaunchedEffect(selectedTab, showAiChat) {
        bottomBarVisible = true
    }

    // Hide on scroll down, show on scroll up / swipe up from bottom
    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -6) {
                    bottomBarVisible = false
                } else if (available.y > 6) {
                    bottomBarVisible = true
                }
                return Offset.Zero
            }
        }
    }

    val stateHolder = rememberSaveableStateHolder()
    val bibleListState = rememberLazyListState()

    BackHandler(enabled = showAiChat) {
        showAiChat = false
    }

    val onSelectBible = remember(homeViewModel) {
        {
            showAiChat = false
            homeViewModel.selectTab(HomeTab.BIBLE)
        }
    }

    val onSelectOpenEW = remember(homeViewModel) {
        {
            showAiChat = false
            homeViewModel.selectTab(HomeTab.OPEN_EW)
        }
    }

    val onSelectSearch = remember(homeViewModel) {
        {
            showAiChat = false
            homeViewModel.selectTab(HomeTab.SEARCH)
        }
    }

    val onSelectSettings = remember(homeViewModel) {
        {
            showAiChat = false
            homeViewModel.selectTab(HomeTab.SETTINGS)
        }
    }

    val onOpenAi = remember(onAskAiClick) {
        {
            showAiChat = true
            onAskAiClick()
        }
    }

    val onBackFromAi = remember {
        { showAiChat = false }
    }

    val bg = MaterialTheme.colorScheme.background

    Scaffold(
        modifier = modifier.nestedScroll(nestedScrollConnection),
        containerColor = bg,
        bottomBar = {
            AnimatedVisibility(
                visible = bottomBarVisible,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it })
            ) {
                HomeBottomBar(
                    selectedTab = selectedTab,
                    aiSelected = showAiChat,
                    onSelectBible = onSelectBible,
                    onSelectOpenEW = onSelectOpenEW,
                    onSelectSearch = onSelectSearch,
                    onAskAiClick = onOpenAi,
                    onSelectSettings = onSelectSettings
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(bg)
        ) {
            if (showAiChat) {
                stateHolder.SaveableStateProvider("ask_a_z") {
                    AiChatScreen(
                        viewModel = chatViewModel,
                        onBack = onBackFromAi,
                        currentRef = currentRef,
                        translation = "NKJV"
                    )
                }
            } else {
                stateHolder.SaveableStateProvider("tab_${selectedTab.name}") {
                    HomeContent(
                        selectedTab = selectedTab,
                        homeViewModel = homeViewModel,
                        bibleViewModel = bibleViewModel,
                        openEWViewModel = openEWViewModel,
                        bibleListState = bibleListState,
                        fontSizeSp = fontSize,
                        preferences = preferences,
                        dao = dao,
                        googleAuth = googleAuth,
                        syncManager = syncManager
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeContent(
    selectedTab: HomeTab,
    homeViewModel: HomeViewModel,
    bibleViewModel: BibleViewModel,
    openEWViewModel: OpenEWViewModel,
    bibleListState: LazyListState,
    fontSizeSp: Float,
    preferences: AppPreferences?,
    dao: BibleDao?,
    googleAuth: GoogleAuth?,
    syncManager: SyncManager?
) {
    // CHANGE 3b: fontSize collect REMOVED from here - now passed in as fontSizeSp

    val onReadBible = remember(homeViewModel) {
        { ref: String -> homeViewModel.openVerseRef(ref) }
    }

    val onSearch: suspend (String) -> List<BibleEntity> =
        remember(homeViewModel) {
            { query: String -> homeViewModel.searchVerses(query) }
        }

    val onResultClick = remember(homeViewModel) {
        { verse: BibleEntity -> homeViewModel.openVerse(verse) }
    }

    val onOpenChapter = remember(homeViewModel) {
        { bookId: Int, chapter: Int ->
            homeViewModel.openChapter(bookId, chapter)
        }
    }

    when (selectedTab) {
        HomeTab.BIBLE -> {
            BibleTab(
                viewModel = bibleViewModel,
                fontSizeSp = fontSizeSp,
                listState = bibleListState
            )
        }

        HomeTab.OPEN_EW -> {
            OpenEWTab(
                viewModel = openEWViewModel,
                onReadBible = onReadBible,
                fontSizeSp = fontSizeSp
            )
        }

        HomeTab.SEARCH -> {
            SearchTab(
                onSearch = onSearch,
                onResultClick = onResultClick
            )
        }

        HomeTab.SETTINGS -> {
            SettingsScreen(
                onOpenChapter = onOpenChapter,
                preferences = preferences,
                dao = dao,
                googleAuth = googleAuth,
                syncManager = syncManager
            )
        }
    }
}

@Composable
private fun HomeBottomBar(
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(surface)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.7.dp)
                .background(dividerColor)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomTab(
                modifier = Modifier.weight(1f),
                title = "Bible",
                icon = Icons.Filled.MenuBook,
                selected = selectedTab == HomeTab.BIBLE && !aiSelected,
                onClick = onSelectBible
            )

            BottomTab(
                modifier = Modifier.weight(1f),
                title = "Open EW",
                icon = Icons.Filled.AutoStories,
                selected = selectedTab == HomeTab.OPEN_EW && !aiSelected,
                onClick = onSelectOpenEW
            )

            BottomTab(
                modifier = Modifier.weight(1f),
                title = "Search",
                icon = Icons.Filled.Search,
                selected = selectedTab == HomeTab.SEARCH && !aiSelected,
                onClick = onSelectSearch
            )

            BottomTab(
                modifier = Modifier.weight(1f),
                title = "Ask A-Z",
                icon = GeminiSparkle,
                selected = aiSelected,
                onClick = onAskAiClick
            )

            BottomTab(
                modifier = Modifier.weight(1f),
                title = "More",
                icon = Icons.Filled.MoreVert,
                selected = selectedTab == HomeTab.SETTINGS && !aiSelected,
                onClick = onSelectSettings
            )
        }
    }
}

@Composable
private fun BottomTab(
    modifier: Modifier = Modifier,
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = remember { RoundedCornerShape(11.dp) }
    val selectedBg = MaterialTheme.colorScheme.primaryContainer
    val selectedText = MaterialTheme.colorScheme.onPrimaryContainer
    // CHANGE 1: onSurfaceVariant -> onSurface - same color as others, no more faint grey
    val unselectedText = MaterialTheme.colorScheme.onSurface

    Column(
        modifier = modifier
            .height(58.dp)
            .padding(horizontal = 2.dp)
            .clip(shape)
            .background(
                if (selected) selectedBg else Color.Transparent
            )
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick
            )
            .semantics {
                this.selected = selected
                role = Role.Tab
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            // CHANGE 2: height(21.dp) -> size(24.dp) - Gemini was collapsing to a sliver
            modifier = Modifier.size(24.dp),
            tint = if (selected) selectedText else unselectedText
        )

        Text(
            text = title,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) selectedText else unselectedText,
            maxLines = 1,
            softWrap = false
        )
    }
}

// Gemini-style 4-point sparkle — one big star, using lineTo only (cubicTo does not exist here)
val GeminiSparkle: ImageVector
    get() = ImageVector.Builder(
        name = "GeminiSparkle",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            pathFillType = PathFillType.NonZero
        ) {
            moveTo(12f, 2f)
            lineTo(14.2f, 9.8f)
            lineTo(22f, 12f)
            lineTo(14.2f, 14.2f)
            lineTo(12f, 22f)
            lineTo(9.8f, 14.2f)
            lineTo(2f, 12f)
            lineTo(9.8f, 9.8f)
            close()
        }
    }.build()
