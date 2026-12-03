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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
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
import com.ewbible.app.data.sync.CloudHighlight
import com.ewbible.app.data.sync.CloudNote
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

private fun cloudColorToInt(color: String): Int {
    return try {
        when (color.lowercase().trim()) {
            "yellow", "gold" -> android.graphics.Color.parseColor("#FFEB3B")
            "green" -> android.graphics.Color.parseColor("#4CAF50")
            "blue" -> android.graphics.Color.parseColor("#2196F3")
            "pink", "red" -> android.graphics.Color.parseColor("#F48FB1")
            "purple" -> android.graphics.Color.parseColor("#9C27B0")
            "orange" -> android.graphics.Color.parseColor("#FF9800")
            "" -> android.graphics.Color.parseColor("#FFEB3B")
            else -> android.graphics.Color.parseColor(color)
        }
    } catch (e: Exception) {
        android.graphics.Color.parseColor("#FFEB3B")
    }
}

private suspend fun buildLocalProgress(preferences: AppPreferences?): CloudProgress? {
    if (preferences == null) return null
    return runCatching {
        val last = preferences.getLastReading()
        val mode = preferences.lastMode.first()
        val book = runCatching { BookCatalog.name(last.bookId) }.getOrNull() ?: "Genesis"
        CloudProgress(
            mode = mode,
            book = book,
            chapter = last.chapter,
            verse = last.verse,
            scrollIndex = last.scrollIndex,
            scrollOffset = last.scrollOffset,
            updatedAt = System.currentTimeMillis()
        )
    }.getOrNull()
}

private suspend fun buildLocalReadingPlan(preferences: AppPreferences?): CloudReadingPlan? {
    if (preferences == null) return null
    return runCatching {
        val planId = preferences.readingPlanId.first()
        val day = preferences.readingPlanDay.first()
        CloudReadingPlan(
            planId = planId,
            currentDay = day,
            doneDays = emptyList(),
            updatedAt = System.currentTimeMillis()
        )
    }.getOrNull()
}

private suspend fun restoreDownloadedToLocal(
    dao: BibleDao?,
    preferences: AppPreferences?,
    downloaded: SyncDownloadResult
) {
    if (dao != null) {
        downloaded.notes.forEach { n: CloudNote ->
            runCatching {
                dao.upsertNote(
                    NoteEntity(
                        bookId = n.bookId,
                        chapter = n.chapter,
                        verse = n.verse,
                        noteText = n.noteText,
                        timestamp = if (n.timestamp != 0L) n.timestamp else System.currentTimeMillis()
                    )
                )
            }
        }
        downloaded.highlights.forEach { h: CloudHighlight ->
            runCatching {
                dao.upsertHighlight(
                    HighlightEntity(
                        bookId = h.bookId,
                        chapter = h.chapter,
                        verse = h.verse,
                        color = cloudColorToInt(h.color)
                    )
                )
            }
        }
    }
    if (preferences != null) {
        downloaded.progress?.let { p ->
            runCatching {
                preferences.saveReadingPosition(
                    book = p.book,
                    chapter = p.chapter,
                    verse = p.verse,
                    mode = p.mode,
                    scrollIndex = p.scrollIndex,
                    scrollOffset = p.scrollOffset
                )
            }
        }
        downloaded.readingPlan?.let { rp ->
            runCatching {
                preferences.saveReadingPlan(
                    planId = rp.planId,
                    day = rp.currentDay,
                    done = rp.doneDays.toSet()
                )
            }
        }
    }
}

@Composable
fun SettingsScreen(
    onReminderClick: () -> Unit = {},
    onOpenChapter: (bookId: Int, chapter: Int) -> Unit = { _, _ -> },
    onAskAiClick: () -> Unit = {},
    preferences: AppPreferences? = null,
    dao: BibleDao? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as Activity
    val scope = rememberCoroutineScope()
    val googleAuth = remember { GoogleAuth(context) }

    val firebaseUser by googleAuth.authState.collectAsState(initial = googleAuth.currentUser())
    val isOnline by NetworkMonitor.isOnline.collectAsState()

    val savedFontSize by preferences?.fontSize?.collectAsState(initial = 16f)
        ?: remember { mutableStateOf(16f) }
    val savedThemeString by preferences?.appTheme?.collectAsState(initial = "light")
        ?: remember { mutableStateOf("light") }
    val savedKeepScreenOn by preferences?.keepScreenOn?.collectAsState(initial = false)
        ?: remember { mutableStateOf(false) }

    // FIX: Local state only - don't reset on every DataStore emit
    // Before: remember(savedFontSize) { ... } reset Slider on every emit = jumpy
    var fontSize by remember { mutableStateOf(savedFontSize) }
    var appTheme by remember { mutableStateOf(savedThemeString.toAppTheme()) }
    var keepScreenOn by remember { mutableStateOf(savedKeepScreenOn) }

    var syncStatus by remember { mutableStateOf("Not yet synced") }
    var isSyncing by remember { mutableStateOf(false) }

    var showTimePicker by remember { mutableStateOf(false) }
    var showPlans by remember { mutableStateOf(false) }

    // FIX: Debounced saves - 1 write after you stop dragging, not 100 writes
    LaunchedEffect(fontSize) {
        delay(400)
        if (preferences != null && fontSize != savedFontSize) {
            preferences.setFontSize(fontSize)
        }
    }
    LaunchedEffect(appTheme) {
        if (preferences != null && appTheme.toPrefString() != savedThemeString) {
            preferences.setAppTheme(appTheme.toPrefString())
        }
    }
    LaunchedEffect(keepScreenOn) {
        if (preferences != null && keepScreenOn != savedKeepScreenOn) {
            preferences.setKeepScreenOn(keepScreenOn)
        }
    }

    if (showPlans) {
        ReadingPlanScreen(
            onBack = { showPlans = false },
            onOpenChapter = { bookId, chapter ->
                showPlans = false
                onOpenChapter(bookId, chapter)
            }
        )
        return
    }

    SettingsTab(
        isSignedIn = firebaseUser != null,
        userName = firebaseUser?.displayName,
        isOnline = isOnline,
        syncStatus = syncStatus,
        isSyncing = isSyncing,
        fontSize = fontSize,
        // FIX: Local only - save happens in LaunchedEffect above
        onFontSizeChange = { fontSize = it },
        appTheme = appTheme,
        onThemeChange = { appTheme = it },
        keepScreenOn = keepScreenOn,
        onKeepScreenOnChange = { keepScreenOn = it },
        onSignInClick = {
            scope.launch {
                val result = googleAuth.signInWithGoogle(activity)
                if (result.isSuccess) {
                    isSyncing = true
                    syncStatus = "Syncing..."
                    val progress = buildLocalProgress(preferences)
                    val plan = buildLocalReadingPlan(preferences)
                    val downloaded = SyncManager.syncAllFromSettings(googleAuth, fontSize, appTheme.toPrefString(), keepScreenOn, progress, plan).getOrNull()
                    downloaded?.let { d ->
                        d.settings?.let { s ->
                            fontSize = s.fontSize
                            if (preferences != null) preferences.setFontSize(s.fontSize)
                            appTheme = s.theme.toAppTheme()
                            if (preferences != null) preferences.setAppTheme(s.theme)
                            keepScreenOn = s.keepScreenOn
                            if (preferences != null) preferences.setKeepScreenOn(s.keepScreenOn)
                        }
                        restoreDownloadedToLocal(dao, preferences, d)
                    }
                    isSyncing = false
                    syncStatus = "Synced"
                }
            }
        },
        onSignOutClick = {
            scope.launch {
                googleAuth.signOut()
                syncStatus = "Not yet synced"
            }
        },
        onSyncClick = {
            scope.launch {
                isSyncing = true
                syncStatus = "Syncing..."
                val progress = buildLocalProgress(preferences)
                val plan = buildLocalReadingPlan(preferences)
                val result = SyncManager.syncAllFromSettings(googleAuth, fontSize, appTheme.toPrefString(), keepScreenOn, progress, plan)
                if (result.isSuccess) {
                    result.getOrNull()?.let { d ->
                        d.settings?.let { s ->
                            fontSize = s.fontSize
                            if (preferences != null) preferences.setFontSize(s.fontSize)
                            appTheme = s.theme.toAppTheme()
                            if (preferences != null) preferences.setAppTheme(s.theme)
                            keepScreenOn = s.keepScreenOn
                            if (preferences != null) preferences.setKeepScreenOn(s.keepScreenOn)
                        }
                        restoreDownloadedToLocal(dao, preferences, d)
                    }
                    syncStatus = "Synced"
                } else {
                    syncStatus = "Sync failed - tap to try again"
                }
                isSyncing = false
            }
        },
        onReminderClick = { showTimePicker = true },
        onReadingPlanClick = { showPlans = true },
        onAskAiClick = onAskAiClick,
        modifier = modifier
    )

    if (showTimePicker) {
        DirectReminderPicker(
            onDismiss = { showTimePicker = false },
            onTimePicked = { hour, minute ->
                ReminderManager.setReminder(context, hour, minute)
                ReminderManager.requestExactAlarmPermission(context)
                showTimePicker = false
            }
        )
    }
}

@Composable
fun SettingsTab(
    isSignedIn: Boolean,
    userName: String?,
    isOnline: Boolean,
    syncStatus: String,
    isSyncing: Boolean,
    fontSize: Float,
    onFontSizeChange: (Float) -> Unit,
    appTheme: AppTheme,
    onThemeChange: (AppTheme) -> Unit,
    keepScreenOn: Boolean,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onSignInClick: () -> Unit,
    onSignOutClick: () -> Unit,
    onSyncClick: () -> Unit,
    onReminderClick: () -> Unit,
    onReadingPlanClick: () -> Unit = {},
    onAskAiClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                if (!isSignedIn) {
                    Text("Guest", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = onSignInClick, modifier = Modifier.fillMaxWidth()) {
                        Text("Sign in with Google")
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(48.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = (userName?.firstOrNull() ?: "C").toString(),
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            userName ?: "Comfort Chatuwa",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onSignOutClick) { Text("Sign out") }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (!isSignedIn) "Sign in to sync"
                    else if (isSyncing) "Syncing..."
                    else syncStatus,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (syncStatus == "Synced") Color(0xFF2E7D32)
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(enabled = isSignedIn && !isSyncing) { onSyncClick() }
                        .padding(vertical = 4.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onAskAiClick() },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Ask AI", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("Ask anything about the Bible", fontSize = 13.sp)
                        }
                    }
                }
                Divider(modifier = Modifier.padding(vertical = 16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Font size", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("${fontSize.toInt()}sp", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("A-", fontSize = 12.sp)
                    Box(modifier = Modifier.weight(1f).height(24.dp), contentAlignment = Alignment.Center) {
                        Slider(value = fontSize, onValueChange = onFontSizeChange, valueRange = 12f..20f, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp))
                    }
                    Text("A+", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Divider(modifier = Modifier.padding(vertical = 16.dp))
                Text("App theme", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    AppTheme.entries.forEach { theme ->
                        val selected = theme == appTheme
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onThemeChange(theme) }) {
                            Box(
                                modifier = Modifier.size(40.dp).clip(CircleShape)
                                    .background(theme.previewColor())
                                    .border(width = if (selected) 2.dp else 1.dp, color = if (selected) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.5f), shape = CircleShape)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(theme.name, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
                Divider(modifier = Modifier.padding(vertical = 16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Keep the screen on", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(checked = keepScreenOn, onCheckedChange = onKeepScreenOnChange)
                }
                Divider(modifier = Modifier.padding(vertical = 12.dp))
                Row(modifier = Modifier.fillMaxWidth().clickable { onReminderClick() }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Reminder", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                }
                Divider(modifier = Modifier.padding(vertical = 12.dp))
                Row(modifier = Modifier.fillMaxWidth().clickable { onReadingPlanClick() }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Reading Plan", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                }
                Divider(modifier = Modifier.padding(vertical = 12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        val shareText = "Check out EW-Bible - Read, Study & Grow in the Word.\nhttps://play.google.com/store/apps/details?id=com.ewbible.app"
                        val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, shareText) }
                        context.startActivity(Intent.createChooser(intent, "Share EW-Bible"))
                    }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Share", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("›", fontSize = 18.sp, color = Color.Gray)
                }
            }
        }
    }
}

@Composable
fun DirectReminderPicker(
    onDismiss: () -> Unit,
    onTimePicked: (hour: Int, minute: Int) -> Unit
) {
    val context = LocalContext.current
    val current by ReminderManager.reminderFlow.collectAsState()
    val now = Calendar.getInstance()
    // FIX: Dialog is a side-effect - must be in LaunchedEffect, not in composition
    // Before: .show() in composition could show twice / on every recompose
    LaunchedEffect(Unit) {
        val dialog = android.app.TimePickerDialog(
            context,
            { _, hour: Int, minute: Int -> onTimePicked(hour, minute) },
            current?.first ?: now.get(Calendar.HOUR_OF_DAY),
            current?.second ?: now.get(Calendar.MINUTE),
            false
        )
        dialog.setOnDismissListener { onDismiss() }
        dialog.show()
    }
}

@Composable
fun ReadingPlanScreen(
    onBack: () -> Unit,
    onOpenChapter: (bookId: Int, chapter: Int) -> Unit
) {
    val context = LocalContext.current
    val done by PlanProgress.doneFlow.collectAsState()
    var selectedPlanId by remember { mutableStateOf<String?>(null) }
    val plans = remember { getAllPlans() }
    val plan = plans.firstOrNull { it.id == selectedPlanId }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        TextButton(onClick = { if (plan != null) selectedPlanId = null else onBack() }) { Text("Back") }
        if (plan == null) {
            Text("Reading Plans", style = MaterialTheme.typography.headlineSmall)
            Spacer(modifier = Modifier.height(12.dp))
            plans.forEach { p ->
                // FIX: Use done Flow set, not PlanProgress.isDone() disk hit per row
                val completed = p.days.count { done.contains("${p.id}_${it.day}") }
                Card(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).clickable { selectedPlanId = p.id }) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(p.title, style = MaterialTheme.typography.titleMedium)
                        Text(p.subtitle)
                        Text("$completed / ${p.totalDays} days done")
                    }
                }
            }
        } else {
            Text(plan.title, style = MaterialTheme.typography.headlineSmall)
            Text(plan.subtitle)
            Spacer(modifier = Modifier.height(12.dp))
            LazyColumn {
                items(plan.days, key = { it.day }) { day ->
                    val isDone = done.contains("${plan.id}_${day.day}")
                    Card(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f).clickable { onOpenChapter(day.bookId, day.chapter) }) {
                                Text("Day ${day.day}", style = MaterialTheme.typography.labelMedium)
                                Text(day.title)
                            }
                            Checkbox(checked = isDone, onCheckedChange = { PlanProgress.toggle(context, plan.id, day.day) })
                        }
                    }
                }
            }
        }
    }
}