package com.ewbible.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
    // ONLY selectedTab + currentRef are read here.
    // Bible scrolling / search / fontSize must NOT recompose Scaffold + BottomBar.
    val homeState by homeViewModel.state.collectAsStateWithLifecycle()
    val selectedTab = homeState.selectedTab
    val currentRef = homeState.currentRef // HomeState.currentRef = "$currentBook $currentChapter"

    var showAiChat by remember { mutableStateOf(false) }
    val bibleListState = rememberLazyListState()

    // Stable callbacks - created once, not new lambdas every recomposition
    val onSelectBible = remember(homeViewModel) { { homeViewModel.selectTab(HomeTab.BIBLE) } }
    val onSelectOpenEW = remember(homeViewModel) { { homeViewModel.selectTab(HomeTab.OPEN_EW) } }
    val onSelectSearch = remember(homeViewModel) { { homeViewModel.selectTab(HomeTab.SEARCH) } }
    val onSelectSettings = remember(homeViewModel) { { homeViewModel.selectTab(HomeTab.SETTINGS) } }
    val onBackFromAi = remember { { showAiChat = false } }
    val onOpenAiFromSettings = remember { { showAiChat = true } }

    LaunchedEffect(Unit) {
        homeViewModel.selectTab(HomeTab.BIBLE)
    }

    if (showAiChat) {
        AiChatScreen(
            viewModel = chatViewModel,
            onBack = onBackFromAi,
            currentRef = currentRef,
            translation = "NKJV"
        )
        return
    }

    val bg = MaterialTheme.colorScheme.background

    Scaffold(
        modifier = modifier,
        containerColor = bg,
        bottomBar = {
            HomeBottomBar(
                selectedTab = selectedTab,
                onSelectBible = onSelectBible,
                onSelectOpenEW = onSelectOpenEW,
                onSelectSearch = onSelectSearch,
                onSelectSettings = onSelectSettings
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(bg)
        ) {
            HomeContent(
                selectedTab = selectedTab,
                homeViewModel = homeViewModel,
                bibleViewModel = bibleViewModel,
                openEWViewModel = openEWViewModel,
                bibleListState = bibleListState,
                preferences = preferences,
                dao = dao,
                googleAuth = googleAuth,
                syncManager = syncManager,
                onAskAiClick = onOpenAiFromSettings
            )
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
    preferences: AppPreferences?,
    dao: BibleDao?,
    googleAuth: GoogleAuth?,
    syncManager: SyncManager?,
    onAskAiClick: () -> Unit
) {
    // fontSize read ONLY here, not in HomeScreen
    val fontSize by (preferences?.fontSize?.collectAsStateWithLifecycle(
        initialValue = AppPreferences.DEFAULT_FONT_SIZE
    ) ?: remember { mutableStateOf(AppPreferences.DEFAULT_FONT_SIZE) })

    // Correct types from YOUR HomeViewModel:
    // searchVerses: suspend (String) -> List<BibleEntity>
    // openVerse: (BibleEntity) -> Unit
    // openVerseRef: (String) -> Unit
    // openChapter: (Int, Int) -> Unit
    val onReadBible = remember(homeViewModel) { { ref: String -> homeViewModel.openVerseRef(ref) } }
    val onSearch = remember(homeViewModel) { { q: String -> homeViewModel.searchVerses(q) } }
    val onResultClick = remember(homeViewModel) { { verse: BibleEntity -> homeViewModel.openVerse(verse) } }
    val onOpenChapter = remember(homeViewModel) { { bookId: Int, chapter: Int -> homeViewModel.openChapter(bookId, chapter) } }

    when (selectedTab) {
        HomeTab.BIBLE -> {
            BibleTab(
                viewModel = bibleViewModel,
                fontSizeSp = fontSize,
                listState = bibleListState
            )
        }
        HomeTab.OPEN_EW -> {
            OpenEWTab(
                viewModel = openEWViewModel,
                onReadBible = onReadBible,
                fontSizeSp = fontSize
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
                onAskAiClick = onAskAiClick,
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
    onSelectBible: () -> Unit,
    onSelectOpenEW: () -> Unit,
    onSelectSearch: () -> Unit,
    onSelectSettings: () -> Unit
) {
    val surface = MaterialTheme.colorScheme.surface
    val dividerColor = MaterialTheme.colorScheme.surfaceVariant
    Box(modifier = Modifier.fillMaxWidth().background(surface)) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(dividerColor))
            Row(
                modifier = Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomTab("Bible", selectedTab == HomeTab.BIBLE, onSelectBible)
                BottomTab("Open EW", selectedTab == HomeTab.OPEN_EW, onSelectOpenEW)
                BottomTab("Search", selectedTab == HomeTab.SEARCH, onSelectSearch)
                BottomTab("Settings", selectedTab == HomeTab.SETTINGS, onSelectSettings)
            }
        }
    }
}

@Composable
private fun RowScope.BottomTab(
    title: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    val selectedBg = MaterialTheme.colorScheme.primaryContainer
    val selectedText = MaterialTheme.colorScheme.onPrimaryContainer
    val unselectedText = MaterialTheme.colorScheme.onSurfaceVariant
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .weight(1f)
            .height(44.dp)
            .padding(horizontal = 2.dp)
            .clip(shape)
            .background(if (selected) selectedBg else Color.Transparent)
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = if (selected) selectedText else unselectedText,
            maxLines = 1,
            softWrap = false
        )
    }
}