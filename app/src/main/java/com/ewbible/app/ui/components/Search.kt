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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.logcat.CrashReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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

// FIX: Pre-compute bookName ONCE when results arrive, not inside LazyColumn on every scroll/keystroke
private data class SearchDisplayItem(
    val key: String,
    val ref: String,
    val text: String,
    val verse: BibleEntity
)

@Composable
fun SearchTab(
    onSearch: suspend (String) -> List<BibleEntity>,
    onResultClick: (BibleEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    // This is the DEBOUNCED query that actually triggers a search.
    // The TextField owns its own fast-typing state inside SearchField, so typing
    // does NOT recompose SearchTab / filters / results.
    var debouncedQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(SearchFilter.ALL) }
    var results by remember { mutableStateOf<List<SearchDisplayItem>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }

    val bg = MaterialTheme.colorScheme.background
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant

    val allowedIds by remember(filter) { derivedStateOf { bookIdsFor(filter) } }

    // FIX: Stable callback - same instance across recompositions
    val onFilterChange = remember { { f: SearchFilter ->
        filter = f
        CrashReporter.breadcrumb("SEARCH: filter=$f query='$debouncedQuery'")
    } }

    LaunchedEffect(debouncedQuery, filter) {
        val q = debouncedQuery.trim()
        if (q.length < 2) {
            results = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        try {
            // FIX: Force DB work off Main, even if caller forgot Dispatchers.IO
            val found = withContext(Dispatchers.IO) { onSearch(q) }
            // FIX: Filter + map + take(100) + bookName all done ONCE here, off composition
            val mapped = found.asSequence()
                .filter { it.bookId in allowedIds }
                .take(100)
                .map { v ->
                    val bookName = BookCatalog.name(v.bookId)
                    SearchDisplayItem(
                        key = "${v.bookId}:${v.chapter}:${v.verse}",
                        ref = "$bookName ${v.chapter}:${v.verse}",
                        text = v.text,
                        verse = v
                    )
                }
                .toList()
            results = mapped
        } catch (e: Exception) {
            CrashReporter.bibleLog("SEARCH FAILED query='$q' filter=$filter: ${e.message}")
            CrashReporter.recordNonFatal("SearchTab", e)
            results = emptyList()
        }
        isSearching = false
    }

    Column(modifier = modifier.fillMaxSize().background(bg).padding(horizontal = 20.dp, vertical = 16.dp)) {
        // FIX: SearchField owns its own text state. Typing recomposes ONLY SearchField.
        SearchField(onDebouncedQuery = { debouncedQuery = it })

        Spacer(modifier = Modifier.height(14.dp))

        SearchFilters(
            selected = filter,
            onSelect = onFilterChange
        )

        if (debouncedQuery.isNotBlank()) {
            Text(
                if (isSearching) "Searching..." else "${results.size} results",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 14.dp, bottom = 8.dp)
            )
            SearchResults(
                results = results,
                onResultClick = onResultClick
            )
        }
    }
}

// FIX: Isolated - typing here does NOT recompose parent, filters, or results
@Composable
private fun SearchField(
    onDebouncedQuery: (String) -> Unit
) {
    var text by remember { mutableStateOf("") }
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val onBg = MaterialTheme.colorScheme.onBackground

    // Debounce INSIDE the field: parent only gets a query after user stops typing 300ms
    LaunchedEffect(text) {
        delay(300)
        onDebouncedQuery(text)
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
                if (text.isEmpty()) {
                    Text("Search the Bible...", color = onSurfaceVariant, fontSize = 15.sp)
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it.take(200) },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(color = onBg, fontSize = 15.sp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun SearchFilters(
    selected: SearchFilter,
    onSelect: (SearchFilter) -> Unit
) {
    val surface = MaterialTheme.colorScheme.surface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChipBox(SearchFilter.ALL, selected == SearchFilter.ALL, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant, onSelect)
            FilterChipBox(SearchFilter.OT, selected == SearchFilter.OT, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant, onSelect)
            FilterChipBox(SearchFilter.GOSPEL, selected == SearchFilter.GOSPEL, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant, onSelect)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChipBox(SearchFilter.NT, selected == SearchFilter.NT, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant, onSelect)
            FilterChipBox(SearchFilter.PROPHECY, selected == SearchFilter.PROPHECY, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant, onSelect)
            FilterChipBox(SearchFilter.HISTORICAL, selected == SearchFilter.HISTORICAL, Modifier.weight(1f), surface, surfaceVariant, primaryContainer, onPrimaryContainer, onSurfaceVariant, onSelect)
        }
    }
}

@Composable
private fun SearchResults(
    results: List<SearchDisplayItem>,
    onResultClick: (BibleEntity) -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val onBg = MaterialTheme.colorScheme.onBackground
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant

    LazyColumn {
        items(
            results,
            key = { it.key },
            // FIX: contentType lets Compose reuse row compositions while scrolling
            contentType = { "verse" }
        ) { item ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        CrashReporter.breadcrumb("SEARCH: clicked ${item.ref}")
                        onResultClick(item.verse)
                    }
                    .padding(vertical = 12.dp)
            ) {
                Text(item.ref, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primary)
                Spacer(modifier = Modifier.height(2.dp))
                Text(item.text, fontSize = 15.sp, color = onBg, lineHeight = 22.sp)
            }
            Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(surfaceVariant))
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
    onClick: (SearchFilter) -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) primaryContainer else surface)
            .border(0.5.dp, if (selected) primaryContainer else surfaceVariant, RoundedCornerShape(10.dp))
            .clickable { onClick(filter) }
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