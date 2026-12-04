package com.ewbible.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.logcat.CrashReporter
import kotlinx.coroutines.delay

enum class SearchFilter(val label: String) {
    ALL("All"),
    OT("Old Testament"),
    NT("New Testament"),
    GOSPEL("Gospel"),
    PROPHECY("Prophecy"),
    HISTORICAL("Historical")
}

private fun bookIdsFor(filter: SearchFilter): Set<Int> {
    return when (filter) {
        SearchFilter.ALL -> BookCatalog.books.map { it.id }.toSet()
        SearchFilter.OT -> BookCatalog.oldTestament().map { it.id }.toSet()
        SearchFilter.NT -> BookCatalog.newTestament().map { it.id }.toSet()
        SearchFilter.GOSPEL -> setOf(40, 41, 42, 43)
        SearchFilter.PROPHECY -> setOf(23, 24, 25, 26, 27) + (28..39).toSet() + setOf(66)
        SearchFilter.HISTORICAL -> (6..17).toSet() + setOf(44)
    }
}

@Composable
fun SearchTab(
    onSearch: suspend (String) -> List<BibleEntity>,
    onResultClick: (BibleEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(SearchFilter.ALL) }
    var results by remember { mutableStateOf<List<BibleEntity>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }

    val allowedIds = remember(filter) { bookIdsFor(filter) }

    LaunchedEffect(query, filter) {
        val q = query.trim()
        if (q.length < 2) {
            results = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        delay(300)
        isSearching = true
        try {
            val found = onSearch(q)
            results = found.filter { it.bookId in allowedIds }.take(100)
        } catch (e: Exception) {
            CrashReporter.bibleLog("SEARCH FAILED query='$query' filter=$filter: ${e.message}")
            CrashReporter.recordNonFatal("SearchTab", e)
            results = emptyList()
        }
        isSearching = false
    }

    Column(modifier = modifier.fillMaxSize().background(Color.White).padding(horizontal = 20.dp, vertical = 16.dp)) {
        // LIGHT: No Card shadow, just soft bg + hairline
        Box(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF9FAFB)).border(0.5.dp, Color(0xFFEDEFF2), RoundedCornerShape(14.dp))
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = Color(0xFF9CA3AF),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            "Search the Bible...",
                            color = Color(0xFF9CA3AF),
                            fontSize = 15.sp
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(
                            color = Color.Black,
                            fontSize = 15.sp
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        val filters = SearchFilter.entries
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            filters.chunked(3).forEach { rowFilters ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowFilters.forEach { f ->
                        val selected = filter == f
                        Box(
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color(0xFFEEF2FB) else Color.White)
                                .border(0.5.dp, if (selected) Color(0xFFEEF2FB) else Color(0xFFEDEFF2), RoundedCornerShape(10.dp))
                                .clickable {
                                    filter = f
                                    CrashReporter.breadcrumb("SEARCH: filter=$f query='$query'")
                                }
                                .padding(vertical = 9.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                f.label,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                softWrap = false,
                                color = if (selected) Color(0xFF1E3A8A) else Color(0xFF4B5563)
                            )
                        }
                    }
                    repeat(3 - rowFilters.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        if (query.isNotBlank()) {
            Text(
                if (isSearching) "Searching..." else "${results.size} results",
                fontSize = 13.sp,
                color = Color(0xFF6B7280),
                modifier = Modifier.padding(top = 14.dp, bottom = 8.dp)
            )
            LazyColumn {
                items(results, key = { "${it.bookId}:${it.chapter}:${it.verse}" }) { verse ->
                    val bookName = BookCatalog.name(verse.bookId)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                CrashReporter.breadcrumb("SEARCH: clicked $bookName ${verse.chapter}:${verse.verse}")
                                onResultClick(verse)
                            }
                            .padding(vertical = 12.dp)
                    ) {
                        Text(
                            "$bookName ${verse.chapter}:${verse.verse}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF1E3A8A)
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(verse.text, fontSize = 15.sp, color = Color.Black, lineHeight = 22.sp)
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(Color(0xFFEDEFF2)))
                }
            }
        } else {
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                "Try searching for a word, like \"love\" or \"faith\"",
                fontSize = 14.sp,
                color = Color(0xFF9CA3AF),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }
    }
}