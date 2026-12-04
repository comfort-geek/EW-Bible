package com.ewbible.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.bible.BibleTab
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.openew.OpenEWTab
import com.ewbible.app.openew.OpenEWViewModel
import com.ewbible.app.ui.aiscreen.AiChatScreen
import com.ewbible.app.ui.viewmodel.ChatViewModel
import com.ewbible.app.ui.viewmodel.HomeTab
import com.ewbible.app.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    homeViewModel: HomeViewModel,
    bibleViewModel: BibleViewModel,
    openEWViewModel: OpenEWViewModel,
    chatViewModel: ChatViewModel,
    onAskAiClick: () -> Unit = {},
    preferences: AppPreferences? = null,
    modifier: Modifier = Modifier
) {
    val state by homeViewModel.state.collectAsState()

    // FIX: plain remember, NOT rememberSaveable
    // AI screen is NEVER restored after app close
    var showAiChat by remember { mutableStateOf(false) }

    // FIX: Gate first frame - show white blank until pager is ready
    // This kills the flash of Settings / last tab
    var isReady by remember { mutableStateOf(false) }

    val fontSizeState = preferences?.fontSize?.collectAsState(initial = AppPreferences.DEFAULT_FONT_SIZE)
    val fontSize = fontSizeState?.value ?: AppPreferences.DEFAULT_FONT_SIZE

    val bibleState by bibleViewModel.state.collectAsState()

    val currentRef = remember(bibleState.bookName, bibleState.chapter, state.currentRef) {
        if (state.currentRef.isNotBlank()) state.currentRef
        else "${bibleState.bookName} ${bibleState.chapter}"
    }

    val tabs = remember { listOf(HomeTab.BIBLE, HomeTab.OPEN_EW, HomeTab.SEARCH, HomeTab.SETTINGS) }

    // FIX: ALWAYS start on Bible (page 0), ignore restored selectedTab
    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { tabs.size }
    )

    // FIX: On first launch, force ViewModel back to BIBLE, then show UI
    LaunchedEffect(Unit) {
        homeViewModel.selectTab(HomeTab.BIBLE)
        // Wait 1 frame for pager to settle on Bible, then show
        delay(50)
        isReady = true
    }

    LaunchedEffect(state.selectedTab) {
        if (!isReady) return@LaunchedEffect
        val target = tabs.indexOf(state.selectedTab)
        if (target >= 0 && pagerState.currentPage != target) {
            pagerState.scrollToPage(target)
        }
    }
    LaunchedEffect(pagerState.currentPage) {
        val tab = tabs.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        if (tab != state.selectedTab) homeViewModel.selectTab(tab)
    }

    LaunchedEffect(showAiChat) {
        if (showAiChat && currentRef.isNotBlank()) {
            chatViewModel.setScreenContext(currentRef, "NKJV")
        }
    }

    // FIX: Show blank white while settling - no flash of Settings
    if (!isReady) {
        Box(modifier = Modifier.fillMaxSize().background(Color.White))
        return
    }

    if (showAiChat) {
        AiChatScreen(
            viewModel = chatViewModel,
            currentRef = currentRef,
            background = MaterialTheme.colorScheme.background,
            textColor = MaterialTheme.colorScheme.onBackground,
            gold = Color(0xFFC9A227),
            panel = MaterialTheme.colorScheme.surfaceVariant,
            onClose = { showAiChat = false }
        )
        return
    }

    Scaffold(
        modifier = modifier,
        containerColor = Color.White,
        bottomBar = {
            // White + shadow + top border = light & visible
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(8.dp, spotColor = Color.Black.copy(alpha = 0.12f))
                    .background(Color.White)
                    .border(
                        width = 1.dp,
                        color = Color(0xFFE5E7EB)
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BottomTab(title = "Bible", selected = state.selectedTab == HomeTab.BIBLE, onClick = { if (state.selectedTab != HomeTab.BIBLE) homeViewModel.selectTab(HomeTab.BIBLE) })
                    BottomTab(title = "Open EW", selected = state.selectedTab == HomeTab.OPEN_EW, onClick = { if (state.selectedTab != HomeTab.OPEN_EW) homeViewModel.selectTab(HomeTab.OPEN_EW) })
                    BottomTab(title = "Search", selected = state.selectedTab == HomeTab.SEARCH, onClick = { if (state.selectedTab != HomeTab.SEARCH) homeViewModel.selectTab(HomeTab.SEARCH) })
                    BottomTab(title = "Settings", selected = state.selectedTab == HomeTab.SETTINGS, onClick = { if (state.selectedTab != HomeTab.SETTINGS) homeViewModel.selectTab(HomeTab.SETTINGS) })
                }
            }
        }
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize().padding(padding),
            beyondViewportPageCount = 3,
            userScrollEnabled = false
        ) { page ->
            when (tabs[page]) {
                HomeTab.BIBLE -> BibleTab(viewModel = bibleViewModel, fontSizeSp = fontSize)
                HomeTab.OPEN_EW -> OpenEWTab(
                    viewModel = openEWViewModel,
                    onReadBible = { ref -> homeViewModel.openVerseRef(ref) },
                    fontSizeSp = fontSize
                )
                HomeTab.SEARCH -> SearchTab(
                    onSearch = { q -> homeViewModel.searchVerses(q) },
                    onResultClick = { homeViewModel.openVerse(it) }
                )
                HomeTab.SETTINGS -> SettingsScreen(
                    onOpenChapter = { bookId, chapter ->
                        homeViewModel.openChapter(bookId, chapter)
                    },
                    onAskAiClick = {
                        onAskAiClick()
                        showAiChat = true
                    },
                    preferences = preferences
                )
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
    val faintDarkBlue = Color(0xFFE2E9F7)
    val darkBlue = Color(0xFF1E3A8A)
    val selectedBg = faintDarkBlue
    val selectedText = darkBlue
    val unselectedText = Color(0xFF4B5563)
    val unselectedBorder = Color.Transparent

    Box(
        modifier = Modifier
            .weight(1f)
            .height(52.dp)
            .padding(horizontal = 1.dp)
            .clip(shape)
            .background(if (selected) selectedBg else Color.Transparent)
            .border(width = 1.dp, color = if (selected) selectedBg else unselectedBorder, shape = shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) selectedText else unselectedText,
            maxLines = 1,
            softWrap = false
        )
    }
}