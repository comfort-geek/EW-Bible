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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.ewbible.app.data.dao.BibleDao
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
    dao: BibleDao? = null,
    modifier: Modifier = Modifier
) {
    val state by homeViewModel.state.collectAsState()
    var showAiChat by remember { mutableStateOf(false) }
    var visitedTabs by remember { mutableStateOf(setOf(HomeTab.BIBLE)) }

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

    fun selectTab(tab: HomeTab) {
        visitedTabs = visitedTabs + tab
        homeViewModel.selectTab(tab)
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

    Scaffold(
        modifier = modifier,
        containerColor = Color.White,
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(Color(0xFFEDEFF2))
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BottomTab(
                            title = "Bible",
                            selected = state.selectedTab == HomeTab.BIBLE,
                            onClick = { selectTab(HomeTab.BIBLE) }
                        )

                        BottomTab(
                            title = "Open EW",
                            selected = state.selectedTab == HomeTab.OPEN_EW,
                            onClick = { selectTab(HomeTab.OPEN_EW) }
                        )

                        BottomTab(
                            title = "Search",
                            selected = state.selectedTab == HomeTab.SEARCH,
                            onClick = { selectTab(HomeTab.SEARCH) }
                        )

                        BottomTab(
                            title = "Settings",
                            selected = state.selectedTab == HomeTab.SETTINGS,
                            onClick = { selectTab(HomeTab.SETTINGS) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (HomeTab.BIBLE in visitedTabs) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (state.selectedTab == HomeTab.BIBLE) 1f else 0f)
                        .zIndex(if (state.selectedTab == HomeTab.BIBLE) 1f else 0f)
                ) {
                    BibleTab(
                        viewModel = bibleViewModel,
                        fontSizeSp = fontSize
                    )
                }
            }

            if (HomeTab.OPEN_EW in visitedTabs) {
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
            }

            if (HomeTab.SEARCH in visitedTabs) {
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
            }

            if (HomeTab.SETTINGS in visitedTabs) {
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
                        dao = dao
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
    val selectedBg = Color(0xFFEEF2FB)
    val darkBlue = Color(0xFF1E3A8A)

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
            color = if (selected) darkBlue else Color(0xFF6B7280),
            maxLines = 1,
            softWrap = false
        )
    }
}
