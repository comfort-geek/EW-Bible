package com.ewbible.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

    // ✅ CLEANED: HomeState already has currentRef = "$currentBook $currentChapter"
    // e.g. "Genesis 1" / "John 3" — no manual remember needed
    val currentRef = state.currentRef

    // ✅ Tell ChatViewModel what user is reading, as soon as AI opens
    LaunchedEffect(showAiChat, currentRef) {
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
            NavigationBar {
                NavigationBarItem(
                    selected = state.selectedTab == HomeTab.BIBLE,
                    onClick = { homeViewModel.selectTab(HomeTab.BIBLE) },
                    icon = { Text("B") },
                    label = { Text("Bible") }
                )
                NavigationBarItem(
                    selected = state.selectedTab == HomeTab.OPEN_EW,
                    onClick = { homeViewModel.selectTab(HomeTab.OPEN_EW) },
                    icon = { Text("O") },
                    label = { Text("Open EW") }
                )
                NavigationBarItem(
                    selected = state.selectedTab == HomeTab.SEARCH,
                    onClick = { homeViewModel.selectTab(HomeTab.SEARCH) },
                    icon = { Text("S") },
                    label = { Text("Search") }
                )
                NavigationBarItem(
                    selected = state.selectedTab == HomeTab.SETTINGS,
                    onClick = { homeViewModel.selectTab(HomeTab.SETTINGS) },
                    icon = { Text("G") },
                    label = { Text("Settings") }
                )
                NavigationBarItem(
                    selected = false,
                    onClick = {
                        onAskAiClick()
                        showAiChat = true
                    },
                    icon = { Text("A") },
                    label = { Text("Ask AI") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (state.selectedTab) {
                HomeTab.BIBLE -> BibleTab(viewModel = bibleViewModel)
                HomeTab.OPEN_EW -> OpenEWTab(
                    viewModel = openEWViewModel,
                    onReadBible = { ref -> homeViewModel.openVerseRef(ref) }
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