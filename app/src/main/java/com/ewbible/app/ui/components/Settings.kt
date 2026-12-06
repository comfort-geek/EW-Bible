package com.ewbible.app.ui.components

import android.app.Activity
import android.content.Intent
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.auth.GoogleAuth
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.HighlightEntity
import com.ewbible.app.data.entity.NoteEntity
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.readingplan.PlanProgress
import com.ewbible.app.data.readingplan.getAllPlans
import com.ewbible.app.data.reminder.ReminderManager
import com.ewbible.app.data.sync.CloudProgress
import com.ewbible.app.data.sync.CloudReadingPlan
import com.ewbible.app.data.sync.NetworkMonitor
import com.ewbible.app.data.sync.SyncDownloadResult
import com.ewbible.app.data.sync.SyncManager
import com.ewbible.app.data.util.BookCatalog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar

enum class AppTheme { Light, Sepia, Dark }

private fun AppTheme.toPrefString(): String = when (this) {
    AppTheme.Light -> "light"
    AppTheme.Sepia -> "sepia"
    AppTheme.Dark -> "dark"
}

private fun String.toAppTheme(): AppTheme = when (this.lowercase()) {
    "sepia" -> AppTheme.Sepia
    "dark" -> AppTheme.Dark
    else -> AppTheme.Light
}

private fun AppTheme.previewColor(): Color = when (this) {
    AppTheme.Light -> Color(0xFFFFFFFF)
    AppTheme.Sepia -> Color(0xFFF5E6C8)
    AppTheme.Dark -> Color(0xFF121212)
}

private fun cloudColorToInt(color: String): Int = try {
    android.graphics.Color.parseColor(color)
} catch (e: Exception) {
    android.graphics.Color.BLACK
}

@Composable
fun SettingsScreen(
    onOpenChapter: (bookId: String, chapter: Int) -> Unit,
    onAskAiClick: () -> Unit = {},
    preferences: AppPreferences? = null,
    dao: BibleDao? = null
) {
    val fontSizeState = preferences?.fontSize?.collectAsState(
        initial = AppPreferences.DEFAULT_FONT_SIZE
    )
    val fontSize = fontSizeState?.value ?: AppPreferences.DEFAULT_FONT_SIZE

    var selectedTheme by remember { mutableStateOf(AppTheme.Light) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(
                text = "Settings",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            Text(
                text = "Theme",
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppTheme.values().forEach { theme ->
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(theme.previewColor())
                            .border(
                                width = if (selectedTheme == theme) 2.dp else 1.dp,
                                color = if (selectedTheme == theme) Color(0xFF1E3A8A) else Color(0xFFD1D5DB),
                                shape = CircleShape
                            )
                            .clickable { selectedTheme = theme },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = theme.name.take(1),
                            fontWeight = FontWeight.Bold,
                            color = if (theme == AppTheme.Dark) Color.White else Color.Black
                        )
                    }
                }
            }
            Text(
                text = "Selected: ${selectedTheme.name}",
                fontSize = 13.sp,
                color = Color(0xFF6B7280)
            )
        }

        item {
            Text(
                text = "Font size: ${fontSize.toInt()}",
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp
            )
            Text(
                text = "Preview - The Lord is my shepherd",
                fontSize = fontSize.sp
            )
        }

        item {
            Button(onClick = onAskAiClick) {
                Text("Ask AI")
            }
        }

        item {
            Button(onClick = { onOpenChapter("GEN", 1) }) {
                Text("Open Genesis 1")
            }
        }
    }
}