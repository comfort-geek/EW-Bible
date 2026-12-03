package com.ewbible.app.ui.components

import android.app.Activity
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.ewbible.app.data.auth.GoogleAuth
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.readingplan.PlanProgress
import com.ewbible.app.data.readingplan.getAllPlans
import com.ewbible.app.data.reminder.ReminderManager
import com.ewbible.app.data.sync.NetworkMonitor
import com.ewbible.app.data.sync.SyncManager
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

// Real color for each theme - so you can see it
private fun AppTheme.previewColor(): Color = when (this) {
    AppTheme.Light -> Color(0xFFFFFFFF)
    AppTheme.Sepia -> Color(0xFFF5E6C8)
    AppTheme.Dark -> Color(0xFF121212)
}

@Composable
fun SettingsScreen(
    onReminderClick: () -> Unit = {},
    onOpenChapter: (bookId: Int, chapter: Int) -> Unit = { _, _ -> },
    onAskAiClick: () -> Unit = {},
    preferences: AppPreferences? = null,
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

    var fontSize by remember(savedFontSize) { mutableStateOf(savedFontSize) }
    var appTheme by remember(savedThemeString) { mutableStateOf(savedThemeString.toAppTheme()) }
    var keepScreenOn by remember(savedKeepScreenOn) { mutableStateOf(savedKeepScreenOn) }

    // Real sync status - not just online/offline
    var syncStatus by remember { mutableStateOf("Not yet synced") }
    var isSyncing by remember { mutableStateOf(false) }

    var showReminderDialog by remember { mutableStateOf(false) }
    var showPlans by remember { mutableStateOf(false) }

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
        onFontSizeChange = {
            fontSize = it
            if (preferences != null) scope.launch { preferences.setFontSize(it) }
        },
        appTheme = appTheme,
        onThemeChange = {
            appTheme = it
            if (preferences != null) scope.launch { preferences.setAppTheme(it.toPrefString()) }
        },
        keepScreenOn = keepScreenOn,
        onKeepScreenOnChange = {
            keepScreenOn = it
            if (preferences != null) scope.launch { preferences.setKeepScreenOn(it) }
        },
        onSignInClick = {
            scope.launch {
                val result = googleAuth.signInWithGoogle(activity)
                if (result.isSuccess) {
                    isSyncing = true
                    syncStatus = "Syncing..."
                    val loaded = SyncManager.loadSettings(googleAuth).getOrNull()
                    loaded?.let {
                        (it["fontSize"] as? Number)?.let { v ->
                            fontSize = v.toFloat()
                            if (preferences != null) preferences.setFontSize(v.toFloat())
                        }
                        (it["theme"] as? String)?.let { t ->
                            appTheme = t.toAppTheme()
                            if (preferences != null) preferences.setAppTheme(t)
                        }
                        (it["keepScreenOn"] as? Boolean)?.let { k ->
                            keepScreenOn = k
                            if (preferences != null) preferences.setKeepScreenOn(k)
                        }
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
                val result = SyncManager.syncNow(googleAuth, fontSize, appTheme.toPrefString(), keepScreenOn)
                isSyncing = false
                syncStatus = if (result.isSuccess) "Synced" else "Sync failed - tap to try again"
            }
        },
        onReminderClick = {
            onReminderClick()
            showReminderDialog = true
        },
        onReadingPlanClick = { showPlans = true },
        onAskAiClick = onAskAiClick,
        modifier = modifier
    )

    if (showReminderDialog) {
        ReminderDialog(onDismiss = { showReminderDialog = false })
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
    // FIXED: Now scrollable - so Reading Plan + Reminders below are reachable
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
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
                Spacer(modifier = Modifier.height(12.dp))
                // FIXED: Real sync status, not just online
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
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Ask AI", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("Ask anything about the Bible", fontSize = 13.sp)
                        }
                        // REMOVED: ">" symbol
                    }
                }
            }
        }
        // FIXED: Smaller / compact font slider
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Font size", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("${fontSize.toInt()}sp", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("A-", fontSize = 12.sp)
                    Box(modifier = Modifier.weight(1f).height(28.dp), contentAlignment = Alignment.Center) {
                        Slider(
                            value = fontSize,
                            onValueChange = onFontSizeChange,
                            valueRange = 12f..20f,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                        )
                    }
                    Text("A+", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        // FIXED: Theme shows its real color
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("App theme", fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTheme.entries.forEach { theme ->
                        val selected = theme == appTheme
                        Column(
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(
                                    width = if (selected) 2.dp else 0.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { onThemeChange(theme) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Real theme color dot
                            Box(
                                modifier = Modifier.size(28.dp).clip(CircleShape)
                                    .background(theme.previewColor())
                                    .border(1.dp, Color.Gray, CircleShape)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                theme.name,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Keep the screen on", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Switch(checked = keepScreenOn, onCheckedChange = onKeepScreenOnChange)
            }
        }
        // These were hidden before because screen didn't scroll - now visible below
        Card(modifier = Modifier.fillMaxWidth().clickable { onReminderClick() }) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Reminder", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                // REMOVED: ">" symbol
            }
        }
        Card(modifier = Modifier.fillMaxWidth().clickable { onReadingPlanClick() }) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Reading Plan", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                // REMOVED: ">" symbol
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

// ---------- REMINDER DIALOG ----------
@Composable
fun ReminderDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val current by ReminderManager.reminderFlow.collectAsState()
    var showPicker by remember { mutableStateOf(false) }
    if (showPicker) {
        val now = Calendar.getInstance()
        android.app.TimePickerDialog(
            context,
            { _, hour: Int, minute: Int ->
                ReminderManager.setReminder(context, hour, minute)
                ReminderManager.requestExactAlarmPermission(context)
                showPicker = false
                onDismiss()
            },
            current?.first ?: now.get(Calendar.HOUR_OF_DAY),
            current?.second ?: now.get(Calendar.MINUTE),
            false
        ).show()
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reminder") },
        text = { Text(if (current == null) "Set a daily time to read" else "Current: ${ReminderManager.getReminderText(context)}") },
        confirmButton = {
            TextButton(onClick = { showPicker = true }) {
                Text(if (current == null) "Set Time" else "Change Time")
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (current != null) ReminderManager.cancelReminder(context)
                onDismiss()
            }) { Text(if (current != null) "Cancel Reminder" else "Close") }
        }
    )
}

// ---------- READING PLAN SCREEN ----------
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
        TextButton(onClick = {
            if (plan != null) selectedPlanId = null else onBack()
        }) { Text("Back") }
        if (plan == null) {
            Text("Reading Plans", style = MaterialTheme.typography.headlineSmall)
            Spacer(modifier = Modifier.height(12.dp))
            plans.forEach { p ->
                val completed = p.days.count { PlanProgress.isDone(p.id, it.day) }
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
                items(plan.days) { day ->
                    val isDone = done.contains("${plan.id}_${day.day}")
                    Card(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f).clickable { onOpenChapter(day.bookId, day.chapter) }) {
                                Text("Day ${day.day}", style = MaterialTheme.typography.labelMedium)
                                Text(day.title)
                            }
                            Checkbox(
                                checked = isDone,
                                onCheckedChange = { PlanProgress.toggle(context, plan.id, day.day) }
                            )
                        }
                    }
                }
            }
        }
    }
}