package com.ewbible.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun DailyVerseDialog(
    dailyVerseText: String,
    gold: Color,
    textColor: Color,
    background: Color,
    fontSize: Float,
    onDismiss: () -> Unit,
) {
    // FIX: Verse from DB has \n line-breaks.
    // Center + \n = every clause on its own centered line = scattered.
    // Collapse to one flowing paragraph.
    val cleaned = remember(dailyVerseText) {
        dailyVerseText
            .replace("\r\n", " ")
            .replace("\n", " ")
            .replace("\r", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    // Keep reference on its own line if it's "text — Ezekiel 27:11"
    val parts = cleaned.split(" — ", " - ", limit = 2)
    val verseOnly = parts.getOrNull(0) ?: cleaned
    val reference = if (parts.size > 1) "— ${parts[1]}" else ""

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = background,
        title = { Text("Daily Verse", color = gold, fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    verseOnly,
                    color = textColor,
                    fontSize = fontSize.sp,
                    lineHeight = (fontSize + 8).sp,
                    // FIX: Start, not Center
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth()
                )
                if (reference.isNotBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        reference,
                        color = gold,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = gold) }
        },
        modifier = Modifier.padding(horizontal = 8.dp)
    )
}