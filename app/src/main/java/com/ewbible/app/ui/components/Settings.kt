package com.ewbible.app.ui.components

import android.app.Activity
import android.content.Intent
import android.view.WindowManager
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.dao.BibleDao
import kotlinx.coroutines.launch
import java.util.Calendar

enum class AppTheme { Light, Sepia, Dark }

private fun AppTheme.previewColor(): Color = when (this) {
    AppTheme.Light -> Color(0xFFFFFFFF)
    AppTheme.Sepia -> Color(0xFFF5E6C8)
    AppTheme.Dark -> Color(0xFF1A1A1A)
}

private val Teal = Color(0xFF009688)
private val LightBg = Color(0xFFF5F5F5)

@Composable
fun SettingsScreen(
    onOpenChapter: (bookId: Int, chapter: Int) -> Unit = { _, _ -> },
    onAskAiClick: () -> Unit = {},
    preferences: AppPreferences? = null,
    dao: BibleDao? = null,
    userName: String = "Comfort Chatuwa",
    isSynced: Boolean = false,
    onSignOut: () -> Unit = {},
    onThemeSelected: (AppTheme) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // --- State ---
    var showReadingPlans by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var selectedTheme by remember { mutableStateOf(AppTheme.Light) }
    var keepScreenOn by remember { mutableStateOf(false) }
    var reminderTimeText by remember { mutableStateOf<String?>(null) }

    val fontSizeState = preferences?.fontSize?.collectAsState(
        initial = AppPreferences.DEFAULT_FONT_SIZE
    )
    var localFontSize by remember { mutableStateOf(AppPreferences.DEFAULT_FONT_SIZE) }
    val fontSize = fontSizeState?.value ?: localFontSize

    // Keep screen on - apply to Activity window
    val activity = context as? Activity
    if (keepScreenOn) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // --- Reading Plans sub-screen ---
    if (showReadingPlans) {
        ReadingPlansScreen(onBack = { showReadingPlans = false })
        return
    }

    // --- Reminder Dialog ---
    if (showReminderDialog) {
        ReminderTimePickerDialog(
            onDismiss = { showReminderDialog = false },
            onConfirm = { hour, minute, isAm ->
                val h12 = if (hour % 12 == 0) 12 else hour % 12
                reminderTimeText = "$h12:${minute.toString().padStart(2, '0')} ${if (isAm) "AM" else "PM"}"
                showReminderDialog = false
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Color.White),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        item {
            // ===== ACCOUNT HEADER =====
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(48.dp).clip(CircleShape)
                        .background(Color(0xFF4CAF50)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = userName.firstOrNull()?.toString() ?: "C",
                        color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = userName, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (isSynced) "Synced" else "Not yet synced",
                        fontSize = 13.sp,
                        color = Color(0xFF2196F3)
                    )
                }
                TextButton(onClick = onSignOut) {
                    Text(text = "Sign out", color = Color(0xFF2196F3), fontSize = 14.sp)
                }
            }
        }

        item {
            // ===== ASK AI =====
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clickable { onAskAiClick() },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFEEEEEE))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Ask AI", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(text = "Ask anything about the Bible", fontSize = 13.sp, color = Color(0xFF757575))
                    }
                    Text(text = ">", fontSize = 20.sp, color = Color(0xFF9E9E9E))
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            // ===== FONT SIZE =====
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Font size", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(text = "${fontSize.toInt()}sp", fontSize = 14.sp, color = Color(0xFF757575))
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "A-", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Slider(
                    value = fontSize,
                    onValueChange = { new ->
                        localFontSize = new
                        if (preferences != null) {
                            scope.launch { preferences.setFontSize(new) }
                        }
                    },
                    valueRange = 12f..28f,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.Black,
                        activeTrackColor = Color(0xFF424242),
                        inactiveTrackColor = Color(0xFFE0E0E0)
                    )
                )
                Text(text = "A+", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        item {
            // ===== APP THEME =====
            Text(
                text = "App theme",
                fontWeight = FontWeight.Bold, fontSize = 16.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                AppTheme.values().forEach { theme ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier.size(56.dp).clip(CircleShape)
                                .background(theme.previewColor())
                                .border(
                                    width = if (selectedTheme == theme) 2.dp else 1.dp,
                                    color = if (selectedTheme == theme) Color.Black else Color(0xFFBDBDBD),
                                    shape = CircleShape
                                )
                                .clickable {
                                    selectedTheme = theme
                                    onThemeSelected(theme)
                                }
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = theme.name, fontSize = 13.sp, color = Color(0xFF616161))
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            // ===== KEEP SCREEN ON =====
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Keep the screen on",
                    fontSize = 16.sp,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = keepScreenOn,
                    onCheckedChange = { keepScreenOn = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Color(0xFFBDBDBD),
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color(0xFFE0E0E0)
                    )
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        item {
            // ===== REMINDER / READING PLAN / SHARE =====
            SettingsRow(
                title = "Reminder",
                subtitle = reminderTimeText,
                onClick = { showReminderDialog = true }
            )
            SettingsRow(title = "Reading Plan", onClick = { showReadingPlans = true })
            SettingsRow(
                title = "Share",
                onClick = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "EW-Bible")
                        putExtra(
                            Intent.EXTRA_TEXT,
                            "Check out EW-Bible - Read the Bible, ask AI, and follow reading plans."
                        )
                    }
                    context.startActivity(Intent.createChooser(intent, "Share EW-Bible"))
                }
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontSize = 16.sp)
            if (subtitle != null) {
                Text(text = subtitle, fontSize = 13.sp, color = Teal)
            }
        }
        Text(text = ">", fontSize = 18.sp, color = Color(0xFF9E9E9E))
    }
}

// ===== READING PLANS SCREEN =====
@Composable
fun ReadingPlansScreen(onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().background(Color.White)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text(text = "<  Back", color = Color.Black, fontSize = 16.sp)
            }
        }
        Text(
            text = "Reading Plans",
            fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        ReadingPlanCard(
            title = "Bible in 1 Year",
            subtitle = "365 days • ~3 chapters a day",
            progressText = "0 / 365 days done"
        )
        ReadingPlanCard(
            title = "Bible in 6 Months",
            subtitle = "182 days • ~6 chapters a day",
            progressText = "0 / 182 days done"
        )
    }
}

@Composable
private fun ReadingPlanCard(title: String, subtitle: String, progressText: String) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = subtitle, fontSize = 13.sp, color = Color(0xFF757575))
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = progressText, fontSize = 13.sp, color = Color(0xFF757575))
        }
    }
}

// ===== REMINDER TIME PICKER =====
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderTimePickerDialog(
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int, isAm: Boolean) -> Unit
) {
    val now = Calendar.getInstance()
    val state = rememberTimePickerState(
        initialHour = now.get(Calendar.HOUR_OF_DAY),
        initialMinute = now.get(Calendar.MINUTE),
        is24Hour = false
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val hour = state.hour
                val isAm = hour < 12
                onConfirm(hour, state.minute, isAm)
            }) { Text("OK", color = Teal) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("CANCEL", color = Teal) }
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TimePicker(state = state)
            }
        }
    )
}