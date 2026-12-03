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
import androidx.compose.runtime.derivedStateOf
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
import com.ewbible.app.bible.BibleTab
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.preferences.AppPreferences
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
    modifier: Modifier = Modifier
) {
    val state by homeViewModel.state.collectAsState()
    var showAiChat by remember { mutableStateOf(false) }

    val fontSizeState = preferences?.fontSize?.collectAsState(initial = AppPreferences.DEFAULT_FONT_SIZE)
    val fontSize = fontSizeState?.value ?: AppPreferences.DEFAULT_FONT_SIZE

    // FIX: Don't collect whole Bible state here - only book/chapter.
    // Before: every verse load recomposed whole HomeScreen + bottom bar
    val bibleState by bibleViewModel.state.collectAsState()
    val currentRef by remember {
        derivedStateOf { "${bibleState.bookName} ${bibleState.chapter}".ifBlank { state.currentRef } }
    }

    // FIX: Pager keeps all tabs alive - no destroy/rebuild on switch
    val tabs = remember { listOf(HomeTab.BIBLE, HomeTab.OPEN_EW, HomeTab.SEARCH, HomeTab.SETTINGS) }
    val pagerState = rememberPagerState(
        initialPage = tabs.indexOf(state.selectedTab).coerceIn(0, 3),
        pageCount = { tabs.size }
    )

    // Tab click -> pager
    LaunchedEffect(state.selectedTab) {
        val target = tabs.indexOf(state.selectedTab)
        if (target >= 0 && pagerState.currentPage != target) {
            pagerState.scrollToPage(target)
        }
    }
    // Pager swipe (if enabled) -> ViewModel
    LaunchedEffect(pagerState.currentPage) {
        val tab = tabs.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        if (tab != state.selectedTab) homeViewModel.selectTab(tab)
    }

    LaunchedEffect(showAiChat) {
        if (showAiChat && currentRef.isNotBlank()) {
            chatViewModel.setScreenContext(currentRef, "NKJV")
        }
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
        bottomBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomTab(title = "Bible", selected = state.selectedTab == HomeTab.BIBLE, onClick = { if (state.selectedTab != HomeTab.BIBLE) homeViewModel.selectTab(HomeTab.BIBLE) })
                BottomTab(title = "Open EW", selected = state.selectedTab == HomeTab.OPEN_EW, onClick = { if (state.selectedTab != HomeTab.OPEN_EW) homeViewModel.selectTab(HomeTab.OPEN_EW) })
                BottomTab(title = "Search", selected = state.selectedTab == HomeTab.SEARCH, onClick = { if (state.selectedTab != HomeTab.SEARCH) homeViewModel.selectTab(HomeTab.SEARCH) })
                BottomTab(title = "Settings", selected = state.selectedTab == HomeTab.SETTINGS, onClick = { if (state.selectedTab != HomeTab.SETTINGS) homeViewModel.selectTab(HomeTab.SETTINGS) })
            }
        }
    ) { padding ->
        // FIX: HorizontalPager with beyondBounds = all tabs stay composed
        // Switching = just scrollToPage, no rebuild, scroll position kept
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize().padding(padding),
            beyondBoundsPageCount = 3,
            userScrollEnabled = false // FIX: don't fight BibleTab's chapter swipe
        ) { page ->
            when (tabs[page]) {
                HomeTab.BIBLE -> BibleTab(viewModel = bibleViewModel, fontSizeSp = fontSize)
                HomeTab.OPEN_EW -> OpenEWTab(
                    viewModel = openEWViewModel,
                    onReadBible = { ref -> homeViewModel.openVerseRef(ref) },
                    fontSizeSp = fontSize
                )
                HomeTab.SEARCH -> SearchTab(
                    allVerses = state.allVerses,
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
    val gold = Color(0xFFC9A227)
    val selectedBg = gold
    val selectedText = Color.White
    val unselectedText = Color.Black
    val unselectedBorder = gold

    Box(
        modifier = Modifier
            .weight(1f)
            .height(48.dp)
            .padding(horizontal = 2.dp)
            .clip(shape)
            .background(if (selected) selectedBg else Color.White)
            .border(width = 1.dp, color = if (selected) selectedBg else unselectedBorder, shape = shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) selectedText else unselectedText,
            maxLines = 1
        )
    }
}