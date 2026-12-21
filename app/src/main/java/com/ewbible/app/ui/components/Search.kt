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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.logcat.CrashReporter
import kotlinx.coroutines.CancellationException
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
        SearchFilter.ALL ->
            BookCatalog.books.map { it.id }.toSet()

        SearchFilter.OT ->
            BookCatalog.oldTestament().map { it.id }.toSet()

        SearchFilter.NT ->
            BookCatalog.newTestament().map { it.id }.toSet()

        SearchFilter.GOSPEL ->
            setOf(40, 41, 42, 43)

        SearchFilter.PROPHECY ->
            setOf(23, 24, 25, 26, 27) +
                (28..39).toSet() +
                setOf(66)

        SearchFilter.HISTORICAL ->
            (6..17).toSet() + setOf(44)
    }
}

private data class SearchDisplayItem(
    val key: String,
    val ref: String,
    val text: String,
    val entity: BibleEntity
)


// Related-word expansion: love -> loved, loving, loveth, beloved...
private fun relatedQueries(query: String): List<String> {
    val q = query.trim().lowercase()
    if (q.contains(' ')) return listOf(q)
    val stem = when {
        q.endsWith("ing") && q.length > 5 -> q.dropLast(3)
        q.endsWith("ed") && q.length > 4 -> q.dropLast(2)
        q.endsWith("es") && q.length > 4 -> q.dropLast(2)
        q.endsWith("s") && q.length > 3 -> q.dropLast(1)
        q.endsWith("e") -> q.dropLast(1)
        else -> q
    }
    val variants = linkedSetOf(q)
    listOf("e","es","s","d","ed","ing","er","ers","est","eth","ely","ly","ness","ful","fully","y","ies","ied")
        .forEach { variants.add(stem + it) }
    // Prefix pattern for any word: beloved, unholy, righteous-like forms come from stem search
    listOf("be", "un", "re").forEach { variants.add(it + q); variants.add(it + stem + "ed") }
    if (stem.length >= 3) variants.add(stem) // substring fallback: lov, pray, heal
    return variants.filter { it.length >= 2 }
}

private fun highlightedText(text: String, query: String, highlight: Color, textColor: Color): AnnotatedString {
    val terms = relatedQueries(query).sortedByDescending { it.length }
    if (terms.isEmpty()) return AnnotatedString(text)
    val pattern = Regex("\\b(" + terms.joinToString("|") { Regex.escape(it) } + ")\\w*", RegexOption.IGNORE_CASE)
    return buildAnnotatedString {
        var last = 0
        for (m in pattern.findAll(text)) {
            if (m.range.first > last) append(text.substring(last, m.range.first))
            pushStyle(SpanStyle(background = highlight.copy(alpha = 0.45f), color = textColor, fontWeight = FontWeight.Bold))
            append(m.value)
            pop()
            last = m.range.last + 1
        }
        if (last < text.length) append(text.substring(last))
    }
}

@Composable
fun SearchTab(
    onSearch: suspend (String) -> List<BibleEntity>,
    onResultClick: (BibleEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var debouncedQuery by remember {
        mutableStateOf("")
    }

    var filter by remember {
        mutableStateOf(SearchFilter.ALL)
    }

    var results by remember {
        mutableStateOf<List<SearchDisplayItem>>(emptyList())
    }

    var isSearching by remember {
        mutableStateOf(false)
    }

    val bg = MaterialTheme.colorScheme.background
    val surface = MaterialTheme.colorScheme.surface
    val onBg = MaterialTheme.colorScheme.onBackground
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer

    val allowedIds = remember(filter) {
        bookIdsFor(filter)
    }

    // Search only after the query has been debounced.
    LaunchedEffect(debouncedQuery, filter) {
        val query = debouncedQuery.trim()

        if (query.length < 2) {
            results = emptyList()
            isSearching = false
            return@LaunchedEffect
        }

        isSearching = true

        try {
            val merged = LinkedHashMap<String, BibleEntity>()
            for (term in relatedQueries(query)) {
                try {
                    for (e in onSearch(term)) {
                        merged.putIfAbsent("${e.bookId}:${e.chapter}:${e.verse}", e)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* one variant failing must not give 0 */ }
                if (merged.values.count { it.bookId in allowedIds } >= 100) break
            }
            val found = merged.values.toList()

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

        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CrashReporter.bibleLog(
                "SEARCH FAILED query='$query' filter=$filter: ${e.message}"
            )

            CrashReporter.recordNonFatal(
                "SearchTab",
                e
            )

            results = emptyList()
            isSearching = false
        }

        isSearching = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(bg)
            .padding(
                horizontal = 16.dp,
                vertical = 12.dp
            )
    ) {

        // Search field.
        SearchField(
            onDebouncedQuery = {
                debouncedQuery = it
            },
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            onBg = onBg
        )

        Spacer(
            modifier = Modifier.height(12.dp)
        )

        // All six categories remain visible.
        SearchFilters(
            filter = filter,
            onFilterChange = {
                filter = it
            },
            surface = surface,
            surfaceVariant = surfaceVariant,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            onSurfaceVariant = onSurfaceVariant
        )

        Spacer(
            modifier = Modifier.height(10.dp)
        )

        // Results information.
        if (debouncedQuery.isNotBlank()) {
            Text(
                text = when {
                    debouncedQuery.trim().length < 2 ->
                        "Enter at least 2 characters"

                    isSearching ->
                        "Searching..."

                    else ->
                        "${results.size} results"
                },
                fontSize = 12.sp,
                color = onSurfaceVariant,
                modifier = Modifier.padding(
                    bottom = 6.dp
                )
            )
        }

        // Only the results area scrolls.
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            items(
                results,
                key = { it.key },
                contentType = { "verse" }
            ) { item ->

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            CrashReporter.breadcrumb(
                                "SEARCH: clicked ${item.ref}"
                            )

                            onResultClick(item.entity)
                        }
                        .padding(
                            vertical = 11.dp,
                            horizontal = 2.dp
                        )
                ) {
                    Text(
                        text = item.ref,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = primary
                    )

                    Spacer(
                        modifier = Modifier.height(3.dp)
                    )

                    Text(
                        text = remember(item.key, debouncedQuery, primary) {
                            highlightedText(item.text, debouncedQuery, primary, onBg)
                        },
                        fontSize = 15.sp,
                        color = onBg,
                        lineHeight = 22.sp
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(surfaceVariant)
                )
            }

            if (
                debouncedQuery.trim().length >= 2 &&
                !isSearching &&
                results.isEmpty()
            ) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No matching verses found.",
                            fontSize = 14.sp,
                            color = onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------
// SEARCH FIELD
// ---------------------------------------------------------

@Composable
private fun SearchField(
    onDebouncedQuery: (String) -> Unit,
    surfaceVariant: Color,
    onSurfaceVariant: Color,
    onBg: Color
) {
    var query by remember {
        mutableStateOf("")
    }

    // Wait 300 ms after the last keystroke.
    LaunchedEffect(query) {
        delay(300)
        onDebouncedQuery(query)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(surfaceVariant)
            .border(
                width = 1.dp,
                color = surfaceVariant,
                shape = RoundedCornerShape(13.dp)
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 13.dp,
                    vertical = 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Search",
                tint = onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )

            Spacer(
                modifier = Modifier.width(9.dp)
            )

            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search the Bible...",
                        color = onSurfaceVariant,
                        fontSize = 15.sp
                    )
                }

                BasicTextField(
                    value = query,
                    onValueChange = {
                        query = it.take(200)
                    },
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

// ---------------------------------------------------------
// SEARCH FILTERS
// Two columns, three rows.
// All categories fit without horizontal scrolling.
// ---------------------------------------------------------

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
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {

        // Row 1
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChipBox(
                filter = SearchFilter.ALL,
                selected = filter == SearchFilter.ALL,
                modifier = Modifier.weight(1f),
                surface = surface,
                surfaceVariant = surfaceVariant,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                onSurfaceVariant = onSurfaceVariant,
                onClick = {
                    onFilterChange(SearchFilter.ALL)
                }
            )

            FilterChipBox(
                filter = SearchFilter.OT,
                selected = filter == SearchFilter.OT,
                modifier = Modifier.weight(1f),
                surface = surface,
                surfaceVariant = surfaceVariant,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                onSurfaceVariant = onSurfaceVariant,
                onClick = {
                    onFilterChange(SearchFilter.OT)
                }
            )
        }

        // Row 2
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChipBox(
                filter = SearchFilter.NT,
                selected = filter == SearchFilter.NT,
                modifier = Modifier.weight(1f),
                surface = surface,
                surfaceVariant = surfaceVariant,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                onSurfaceVariant = onSurfaceVariant,
                onClick = {
                    onFilterChange(SearchFilter.NT)
                }
            )

            FilterChipBox(
                filter = SearchFilter.GOSPEL,
                selected = filter == SearchFilter.GOSPEL,
                modifier = Modifier.weight(1f),
                surface = surface,
                surfaceVariant = surfaceVariant,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                onSurfaceVariant = onSurfaceVariant,
                onClick = {
                    onFilterChange(SearchFilter.GOSPEL)
                }
            )
        }

        // Row 3
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChipBox(
                filter = SearchFilter.PROPHECY,
                selected = filter == SearchFilter.PROPHECY,
                modifier = Modifier.weight(1f),
                surface = surface,
                surfaceVariant = surfaceVariant,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                onSurfaceVariant = onSurfaceVariant,
                onClick = {
                    onFilterChange(SearchFilter.PROPHECY)
                }
            )

            FilterChipBox(
                filter = SearchFilter.HISTORICAL,
                selected = filter == SearchFilter.HISTORICAL,
                modifier = Modifier.weight(1f),
                surface = surface,
                surfaceVariant = surfaceVariant,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                onSurfaceVariant = onSurfaceVariant,
                onClick = {
                    onFilterChange(SearchFilter.HISTORICAL)
                }
            )
        }
    }
}

// ---------------------------------------------------------
// FILTER CHIP
// ---------------------------------------------------------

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
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) primaryContainer else surface
            )
            .border(
                width = 0.7.dp,
                color = if (selected) {
                    primaryContainer
                } else {
                    surfaceVariant
                },
                shape = RoundedCornerShape(10.dp)
            )
            .clickable {
                onClick()
            }
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = filter.label,
            textAlign = TextAlign.Center,
            fontSize = 13.sp,
            fontWeight = if (selected) {
                FontWeight.Bold
            } else {
                FontWeight.Medium
            },
            color = if (selected) {
                onPrimaryContainer
            } else {
                onSurfaceVariant
            },
            maxLines = 1,
            softWrap = false
        )
    }
}
