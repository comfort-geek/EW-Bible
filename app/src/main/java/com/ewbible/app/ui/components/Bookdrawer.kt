package com.ewbible.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.util.BookCatalog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDrawer(
    currentBookId: Int,
    currentChapter: Int,
    onDismiss: () -> Unit,
    onBookChapterSelected: (bookId: Int, chapter: Int) -> Unit
) {
    // null = show books list, not null = show chapters for that book
    var selectedBookId by remember { mutableStateOf<Int?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxHeight(0.85f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (selectedBookId == null) {
                    Text(
                        text = "Select Book",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    Text(
                        text = BookCatalog.name(selectedBookId!!),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { selectedBookId = null }
                    )
                    Text(
                        text = "← Books",
                        fontSize = 15.sp,
                        modifier = Modifier.clickable { selectedBookId = null }
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            if (selectedBookId == null) {
                // --- BOOKS LIST ---
                LazyColumn(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items((1..BookCatalog.totalBooks()).toList()) { bookId ->
                        val name = BookCatalog.name(bookId)
                        val isCurrent = bookId == currentBookId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedBookId = bookId }
                                .padding(vertical = 12.dp, horizontal = 8.dp)
                        ) {
                            Text(
                                text = name,
                                fontSize = 16.sp,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            if (isCurrent) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "• Ch. $currentChapter",
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            } else {
                // --- CHAPTERS GRID ---
                val bookId = selectedBookId!!
                val total = BookCatalog.chapters(bookId)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    contentPadding = PaddingValues(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items((1..total).toList()) { chapter ->
                        val isCurrent = bookId == currentBookId && chapter == currentChapter
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clickable {
                                    onBookChapterSelected(bookId, chapter)
                                    onDismiss()
                                }
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = androidx.compose.ui.Alignment.Center
                            ) {
                                Text(
                                    text = "$chapter",
                                    fontSize = 16.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isCurrent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
