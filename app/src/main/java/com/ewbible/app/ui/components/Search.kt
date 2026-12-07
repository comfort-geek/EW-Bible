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
import androidx.compose.material3.MaterialTheme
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

// Pre-computed once per search, NOT per composition.
// BookCatalog.name() was being called for every row, every recomposition.
private data class SearchDisplayItem(
    val key: String,
    val ref: String,
    val text: String,
    val entity: BibleEntity
)

@Composable
fun SearchTab(
    onSearch: suspend (String) -> List<BibleEntity>,
    onResultClick: (BibleEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    // Debounced query only - typing does NOT recompose results / filters
    var debouncedQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(SearchFilter.ALL) }
    var results by remember { mutableStateOf<List<SearchDisplayItem>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }

    val bg = MaterialTheme.colorScheme.background
    val surface = MaterialTheme.colorScheme.surface
    val onBg = MaterialTheme.colorScheme.onBackground
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer

    val allowedIds = remember(filter) { bookIdsFor(filter) }

    // Search ONLY on debounced query + filter, not on every keystroke
    LaunchedEffect(debouncedQuery, filter) {
        val q = debouncedQuery.trim()
        if (q.length < 2) {
            results = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        try {
            val found = onSearch(q)
            results = found
                .filter { it.bookId in allowedIds }
                .take(100)
                .map {
                    SearchDisplayItem(
                        key = "${it.bookId}:${it.chapter}:${it.verse}",
                        ref = "${BookCatalog.name(it.bookId)} ${it.chapter}:${it.verse}",
                        text = it.text,
                        entity = it
                    )
                }
        } catch (e: Exception) {
            CrashReporter.bibleLog("SEARCH FAILED query='$q' filter=$filter: ${e.message}")
            CrashReporter.recordNonFatal("SearchTab", e)
            results = emptyList()
        }
        isSearching = false
    }

    Column(modifier = modifier.fillMaxSize().background(bg).padding(horizontal = 20.dp, vertical = 16.dp)) {
        // FIX: Field owns its own text state. Parent only gets debounced query.
        SearchField(
            onDebouncedQuery = { debouncedQuery = it },
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            onBg = onBg
        )

        Spacer(modifier = Modifier.height(14.dp))

        SearchFilters(
            filter = filter,
            onFilterChange = { filter = it },
            surface = surface,
            surfaceVariant = surfaceVariant,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            onSurfaceVariant = onSurfaceVariant
        )

        if (debouncedQuery.isNotBlank()) {
            Text(
                if (isSearching) "Searching..." else "${results.size} results",
                fontSize = 13.sp,
                color = onSurfaceVariant,
                modifier = Modifier.padding(top = 14.dp, bottom = 8.dp)
            )
            LazyColumn {
                items(results, key = { it.key }, contentType = { "verse" }) { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                CrashReporter.breadcrumb("SEARCH: clicked ${item.ref}")
                                onResultClick(item.entity)
                            }
                            .padding(vertical = 12.dp)
                    ) {
                        Text(
                            item.ref,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = primary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(item.text, fontSize = 15.sp, color = onBg, lineHeight = 22.sp)
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(surfaceVariant))
                }
            }
        }
    }
}

@Composable
private fun SearchField(
    onDebouncedQuery: (String) -> Unit,
    surfaceVariant: Color,
    onSurfaceVariant: Color,
    onBg: Color
) {
    var query by remember { mutableStateOf("") }

    // Debounce INSIDE the field - 300ms after last keystroke, notify parent once
    LaunchedEffect(query) {
        delay(300)
        onDebouncedQuery(query)
    }

    Box(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(surfaceVariant).border(1.dp, surfaceVariant, RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.padding(horizontal = 4.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        "Search the Bible...",
                        color = onSurfaceVariant,
                        fontSize = 15.sp
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it.take(200) },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(
                        color = onBg,
                        fontSize = 15.sp
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun SearchFilters(
    filter: SearchFilter,
    onFilterChange: (SearchFilter) -> Unit,
    surface: Color,
    surfaceVariant: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
    onSurfaceVariant: Color
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChipBox(SearchFilter.ALL, filter == SearchFilter.ALL, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant) { onFilterChange(SearchFilter.ALL) }
            FilterChipBox(SearchFilter.OT, filter == SearchFilter.OT, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant) { onFilterChange(SearchFilter.OT) }
            FilterChipBox(SearchFilter.GOSPEL, filter == SearchFilter.GOSPEL, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant) { onFilterChange(SearchFilter.GOSPEL) }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChipBox(SearchFilter.NT, filter == SearchFilter.NT, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant) { onFilterChange(SearchFilter.NT) }
            FilterChipBox(SearchFilter.PROPHECY, filter == SearchFilter.PROPHECY, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant) { onFilterChange(SearchFilter.PROPHECY) }
            FilterChipBox(SearchFilter.HISTORICAL, filter == SearchFilter.HISTORICAL, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant) { onFilterChange(SearchFilter.HISTORICAL) }
        }
    }
}

@Composable
private fun FilterChipBox(
    filter: SearchFilter,
    selected: Boolean,
    modifier: Modifier = Modifier,
    surface: Color,
    surfaceVariant: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
    onSurfaceVariant: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) primaryContainer else surface)
            .border(0.5.dp, if (selected) primaryContainer else surfaceVariant, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp, horizontal = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            filter.label,
            textAlign = TextAlign.Center,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = if (selected) onPrimaryContainer else onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
    }
}