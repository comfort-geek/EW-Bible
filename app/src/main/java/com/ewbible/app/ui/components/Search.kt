package com.ewbible.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ewbible.app.data.entity.BibleEntity

@Composable
fun SearchTab(
    allVerses: List<BibleEntity>,
    onResultClick: (BibleEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }

    val results = remember(query, allVerses) {
        if (query.isBlank()) emptyList()
        else {
            val q = query.trim().lowercase()
            allVerses.filter {
                it.text.lowercase().contains(q) ||
                it.book.lowercase().contains(q) ||
                "$${it.book} $${it.chapter}:$${it.verse}".lowercase().contains(q)
            }.take(100)
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search Bible...") },
            placeholder = { Text("e.g. faith, John 3:16, Genesis") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (query.isBlank()) {
            Text(
                "Type to search across all verses.",
                modifier = Modifier.padding(top = 16.dp)
            )
        } else if (results.isEmpty()) {
            Text(
                "No results for \"$query\"",
                modifier = Modifier.padding(top = 16.dp)
            )
        } else {
            Text(
                "$${results.size} results",
                modifier = Modifier.padding(top = 12.dp, bottom = 8.dp)
            )
            LazyColumn {
                items(results) { verse ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onResultClick(verse) }
                            .padding(vertical = 10.dp)
                    ) {
                        Text("$${verse.book} $${verse.chapter}:$${verse.verse}")
                        Text(verse.text)
                    }
                }
            }
        }
    }
}
