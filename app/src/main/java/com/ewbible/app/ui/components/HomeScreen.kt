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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.ewbible.app.bible.BibleTab
import com.ewbible.app.bible.BibleViewModel
import com.ewbible.app.data.auth.GoogleAuth
import com.ewbible.app.data.dao.BibleDao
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
    val state by homeViewModel.state.collectAsState()
    var showAiChat by remember { mutableStateOf(false) }

    val tabsReady = remember { true }

    // PRELOAD: Bible list state created ONCE here, survives tab switches
    val bibleListState = rememberLazyListState()

    val fontSizeState = preferences?.fontSize?.collectAsState(
        initial = AppPreferences.DEFAULT_FONT_SIZE
    )
    val fontSize = fontSizeState?.value ?: AppPreferences.DEFAULT_FONT_SIZE

    val bibleState by bibleViewModel.state.collectAsState()

    val currentRef = remember(
        bibleState.bookName,
        bibleState.chapter,
        state.currentRef
    ) {
        if (state.currentRef.isNotBlank()) {
            state.currentRef
        } else {
            "${bibleState.bookName} ${bibleState.chapter}"
        }
    }

    LaunchedEffect(Unit) {
        homeViewModel.selectTab(HomeTab.BIBLE)
    }

    if (showAiChat) {
        AiChatScreen(
            viewModel = chatViewModel,
            onBack = { showAiChat = false },
            currentRef = currentRef,
            translation = "NKJV"
        )
        return
    }

    val bg = MaterialTheme.colorScheme.background
    val surface = MaterialTheme.colorScheme.surface
    val dividerColor = MaterialTheme.colorScheme.surfaceVariant

    Scaffold(
        modifier = modifier,
        containerColor = bg,
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surface)
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(dividerColor)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BottomTab("Bible", state.selectedTab == HomeTab.BIBLE) {
                            homeViewModel.selectTab(HomeTab.BIBLE)
                        }
                        BottomTab("Open EW", state.selectedTab == HomeTab.OPEN_EW) {
                            homeViewModel.selectTab(HomeTab.OPEN_EW)
                        }
                        BottomTab("Search", state.selectedTab == HomeTab.SEARCH) {
                            homeViewModel.selectTab(HomeTab.SEARCH)
                        }
                        BottomTab("Settings", state.selectedTab == HomeTab.SETTINGS) {
                            homeViewModel.selectTab(HomeTab.SETTINGS)
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(bg)
        ) {
            if (tabsReady) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (state.selectedTab == HomeTab.BIBLE) 1f else 0f)
                        .zIndex(if (state.selectedTab == HomeTab.BIBLE) 1f else 0f)
                ) {
                    BibleTab(
                        viewModel = bibleViewModel,
                        fontSizeSp = fontSize,
                        listState = bibleListState
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (state.selectedTab == HomeTab.OPEN_EW) 1f else 0f)
                        .zIndex(if (state.selectedTab == HomeTab.OPEN_EW) 1f else 0f)
                ) {
                    OpenEWTab(
                        viewModel = openEWViewModel,
                        onReadBible = { ref -> homeViewModel.openVerseRef(ref) },
                        fontSizeSp = fontSize
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (state.selectedTab == HomeTab.SEARCH) 1f else 0f)
                        .zIndex(if (state.selectedTab == HomeTab.SEARCH) 1f else 0f)
                ) {
                    SearchTab(
                        onSearch = { query -> homeViewModel.searchVerses(query) },
                        onResultClick = { verse -> homeViewModel.openVerse(verse) }
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (state.selectedTab == HomeTab.SETTINGS) 1f else 0f)
                        .zIndex(if (state.selectedTab == HomeTab.SETTINGS) 1f else 0f)
                ) {
                    SettingsScreen(
                        onOpenChapter = { bookId, chapter ->
                            homeViewModel.openChapter(bookId, chapter)
                        },
                        onAskAiClick = { showAiChat = true },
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
private fun RowScope.BottomTab(
    title: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    val selectedBg = MaterialTheme.colorScheme.primaryContainer
    val selectedText = MaterialTheme.colorScheme.onPrimaryContainer
    val unselectedText = MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = Modifier
            .weight(1f)
            .height(44.dp)
            .padding(horizontal = 2.dp)
            .clip(shape)
            .background(if (selected) selectedBg else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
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