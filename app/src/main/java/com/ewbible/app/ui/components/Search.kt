package com.ewbible.app.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.logcat.CrashReporter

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
        // Matthew 40, Mark 41, Luke 42, John 43
        SearchFilter.GOSPEL -> setOf(40, 41, 42, 43)
        // Isaiah 23, Jeremiah 24, Lamentations 25, Ezekiel 26, Daniel 27, Hosea 28 to Malachi 39, Revelation 66
        SearchFilter.PROPHECY -> setOf(23, 24, 25, 26, 27) + (28..39).toSet() + setOf(66)
        // Joshua 6 to Esther 17, Acts 44
        SearchFilter.HISTORICAL -> (6..17).toSet() + setOf(44)
    }
}

@Composable
fun SearchTab(
    allVerses: List<BibleEntity>,
    onResultClick: (BibleEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(SearchFilter.ALL) }

    val allowedIds = remember(filter) { bookIdsFor(filter) }

    val results = remember(query, allVerses, allowedIds) {
        if (query.isBlank()) emptyList()
        else {
            // FIX: search crash was silent / blank screen before - now logged
            try {
                val q = query.trim().lowercase()
                allVerses.filter { it.bookId in allowedIds }.filter {
                    val bookName = BookCatalog.name(it.bookId)
                    it.text.lowercase().contains(q) ||
                    bookName.lowercase().contains(q) ||
                    "$bookName ${it.chapter}:${it.verse}".lowercase().contains(q)
                }.take(100)
            } catch (e: Exception) {
                CrashReporter.bibleLog("SEARCH FAILED query='$query' filter=$filter: ${e.message}")
                CrashReporter.recordNonFatal("SearchTab", e)
                emptyList()
            }
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(16.dp)) {
        // ✅ SEARCH CARD - not a box
        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            "Search the Bible...",
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            fontSize = 15.sp
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 15.sp
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // ✅ 3 PER ROW, ALIGNED LEFT TO RIGHT, SAME WIDTH
        val filters = SearchFilter.entries
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            filters.chunked(3).forEach { rowFilters ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowFilters.forEach { f ->
                        Box(modifier = Modifier.weight(1f)) {
                            FilterChip(
                                selected = filter == f,
                                onClick = {
                                    filter = f
                                    CrashReporter.breadcrumb("SEARCH: filter=$f query='$query'")
                                },
                                label = {
                                    Text(
                                        f.label,
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFC9A227),
                                    selectedLabelColor = Color.White
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    // If last row has less than 3, fill empty space to keep alignment
                    repeat(3 - rowFilters.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        if (query.isNotBlank()) {
            Text(
                "${results.size} results",
                modifier = Modifier.padding(top = 12.dp, bottom = 8.dp)
            )
            LazyColumn {
                items(results) { verse ->
                    val bookName = BookCatalog.name(verse.bookId)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                CrashReporter.breadcrumb("SEARCH: clicked $bookName ${verse.chapter}:${verse.verse}")
                                onResultClick(verse)
                            }
                            .padding(vertical = 10.dp)
                    ) {
                        Text("$bookName ${verse.chapter}:${verse.verse}")
                        Text(verse.text)
                    }
                }
            }
        }
    }
}