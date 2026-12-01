package com.ewbible.app.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ewbible.app.AppLogger
import com.ewbible.app.CrashReportDialog
import com.ewbible.app.CrashReporter
import com.ewbible.app.data.readingplan.getAllPlans
import com.ewbible.app.data.reminder.ReminderManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

data class SettingsPanelState(
    val visible: Boolean,
    val isLoggedIn: Boolean,
    val userName: String,
    val userEmail: String = "",
    val lastSyncMillis: Long? = null,
    val isOnline: Boolean = true,
    val hasUnsyncedChanges: Boolean = false,
    val fontSize: Float,
    val appTheme: String,
    val notesCount: Int,
    val background: Color,
    val panel: Color,
    val textColor: Color,
    val gold: Color,
    val readingPlanId: String = "bible_1yr",
    val readingPlanDay: Int = 1,
    val readingPlanDone: Set<Int> = emptySet(),
    val readingPlanStarted: Boolean = false,
    val dailyVerseText: String = "",
    val dailyVerseRef: String = "",
    val dailyVerseIsRead: Boolean = false,
    val dailyVerseIsFavorite: Boolean = false,
    val reminderEnabled: Boolean = false,
    val reminderHour: Int = 7,
    val reminderMinute: Int = 0,
)

data class SettingsPanelActions(
    val onSetReadingPlan: (String) -> Unit = {},
    val onMarkReadingDayDone: () -> Unit = {},
    val onOpenReadingPlanDay: () -> Unit = {},
    val onReadingPlanStarted: () -> Unit = {},
    val onDailyVerseRead: () -> Unit = {},
    val onDailyVerseFavorite: () -> Unit = {},
    val onOpenDailyVerse: () -> Unit = {},
    val onReminderChanged: (enabled: Boolean, hour: Int, minute: Int) -> Unit = { _, _, _ -> },
    val onClose: () -> Unit,
    val onFontSizeChange: (Float) -> Unit,
    val onAppThemeChange: (String) -> Unit,
    val onShowNotes: () -> Unit,
    val onGoogleSignIn: () -> Unit,
    val onSignOut: () -> Unit,
    val onOpenAiChat: () -> Unit = {},
)

private fun formatReminder(hour: Int, minute: Int): String {
    val h12 = when {
        hour == 0 -> 12
        hour > 12 -> hour - 12
        else -> hour
    }
    val amPm = if (hour < 12) "AM" else "PM"
    return String.format("%d:%02d %s", h12, minute, amPm)
}

// Generic helper: log ANY error from this screen to all log sinks.
// Never throws.
private fun logScreenError(tag: String, action: String, e: Throwable) {
    try { AppLogger.log(tag, "$action failed: ${e.message}") } catch (_: Exception) {}
    try { CrashReporter.recordNonFatal("SettingsPanel.$action", e) } catch (_: Exception) {}
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsPanel(
    state: SettingsPanelState,
    actions: SettingsPanelActions,
) {
    val visible = state.visible
    val isLoggedIn = state.isLoggedIn
    val userName = state.userName
    val userEmail = state.userEmail
    val lastSyncMillis = state.lastSyncMillis
    val isOnline = state.isOnline
    val hasUnsyncedChanges = state.hasUnsyncedChanges
    val fontSize = state.fontSize
    val appTheme = state.appTheme
    val notesCount = state.notesCount
    val background = state.background
    val panel = state.panel
    val textColor = state.textColor
    val gold = state.gold
    val readingPlanId = state.readingPlanId
    val readingPlanDay = state.readingPlanDay
    val readingPlanDone = state.readingPlanDone
    val readingPlanStarted = state.readingPlanStarted
    val dailyVerseText = state.dailyVerseText
    val dailyVerseRef = state.dailyVerseRef
    val dailyVerseIsRead = state.dailyVerseIsRead
    val dailyVerseIsFavorite = state.dailyVerseIsFavorite
    val reminderEnabled = state.reminderEnabled
    val reminderHour = state.reminderHour
    val reminderMinute = state.reminderMinute

    val onSetReadingPlan = actions.onSetReadingPlan
    val onMarkReadingDayDone = actions.onMarkReadingDayDone
    val onOpenReadingPlanDay = actions.onOpenReadingPlanDay
    val onReadingPlanStarted = actions.onReadingPlanStarted
    val onDailyVerseRead = actions.onDailyVerseRead
    val onDailyVerseFavorite = actions.onDailyVerseFavorite
    val onOpenDailyVerse = actions.onOpenDailyVerse
    val onReminderChanged = actions.onReminderChanged
    val onClose = actions.onClose
    val onFontSizeChange = actions.onFontSizeChange
    val onAppThemeChange = actions.onAppThemeChange
    val onShowNotes = actions.onShowNotes
    val onGoogleSignIn = actions.onGoogleSignIn
    val onSignOut = actions.onSignOut
    val onOpenAiChat = actions.onOpenAiChat

    val progressBlue = Color(0xFF6750A4)

    var sliderValue by remember(fontSize) { mutableFloatStateOf(fontSize.coerceIn(12f, 20f)) }
    var showLogs by remember { mutableStateOf(false) }
    var logsText by remember { mutableStateOf("Loading logs...") }
    var showTimePicker by remember { mutableStateOf(false) }
    var dailyVerseExpanded by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val reminderText = if (reminderEnabled) formatReminder(reminderHour, reminderMinute) else "Set Reminder"

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        while (true) {
            delay(30000)
            now = System.currentTimeMillis()
        }
    }

    // Generic: load ALL logs on demand. No filter by feature/screen.
    fun reloadLogs() {
        scope.launch {
            try {
                val fileLogs = try { AppLogger.getFromFile(context) } catch (e: Exception) { "AppLogger file error: ${e.message}" }
                val reporterLogs = try { CrashReporter.getLogsForDebug() } catch (e: Exception) { "CrashReporter error: ${e.message}" }
                val lastCrash = try { CrashReporter.getLastCrashText() } catch (e: Exception) { "" }
                logsText = buildString {
                    if (lastCrash.isNotBlank()) append("=== LAST CRASH ===\n$lastCrash\n\n")
                    append("=== APP LOGGER (file, survives restart) ===\n")
                    append(if (fileLogs.isBlank()) "(empty)\n" else "$fileLogs\n")
                    append("\n=== CRASH REPORTER (in-memory) ===\n")
                    append(if (reporterLogs.isBlank()) "(empty)\n" else reporterLogs)
                }
                if (logsText.isBlank()) logsText = "(no logs captured yet)"
            } catch (e: Exception) {
                logsText = "Failed to load logs: ${e.message}\n${e.stackTraceToString().take(2000)}"
            }
        }
    }

    val syncText = when {
        !isLoggedIn -> "Not signed in"
        !isOnline -> "Not yet synced"
        hasUnsyncedChanges -> "Syncing..."
        lastSyncMillis == null -> "Not synced yet"
        now - lastSyncMillis < 5000 -> "Synced now"
        now - lastSyncMillis < 60000 -> "Synced ${(now - lastSyncMillis) / 1000}s ago"
        now - lastSyncMillis < 3600000 -> "Synced ${(now - lastSyncMillis) / 60000}m ago"
        else -> "Synced ${(now - lastSyncMillis) / 3600000}h ago"
    }

    var pendingReminderHour by remember { mutableStateOf<Int?>(null) }
    var pendingReminderMinute by remember { mutableStateOf<Int?>(null) }

    fun saveReminder(hour: Int, minute: Int) {
        try {
            ReminderManager.requestExactAlarmPermission(context)
            ReminderManager.setReminder(context, hour, minute)
            onReminderChanged(true, hour, minute)
            Toast.makeText(context, "Reminder set for ${formatReminder(hour, minute)} daily", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            logScreenError("REMINDER", "saveReminder", e)
            Toast.makeText(context, "Reminder failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun cancelReminder() {
        try {
            ReminderManager.cancelReminder(context)
            onReminderChanged(false, reminderHour, reminderMinute)
            Toast.makeText(context, "Reminder cancelled", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            logScreenError("REMINDER", "cancelReminder", e)
            Toast.makeText(context, "Cancel reminder failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // Generic safe wrapper for any callback from parent - if parent crashes, log it here
    fun safeRun(actionName: String, block: () -> Unit) {
        try { block() } catch (e: Exception) { logScreenError("SETTINGS", actionName, e) }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        try {
            if (granted) {
                val h = pendingReminderHour
                val m = pendingReminderMinute
                if (h != null && m != null) saveReminder(h, m)
            } else {
                Toast.makeText(context, "Allow notifications to get reminders", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) { logScreenError("REMINDER", "permissionResult", e) }
        pendingReminderHour = null
        pendingReminderMinute = null
    }

    if (!visible && !showLogs) return
    val scrollState = rememberScrollState()

    if (showLogs) {
        LaunchedEffect(showLogs) { if (showLogs) reloadLogs() }
        CrashReportDialog(
            crashText = logsText,
            onCopy = {
                try {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("App Logs", logsText))
                    Toast.makeText(context, "Logs copied", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) { logScreenError("SETTINGS", "copyLogs", e) }
            },
            onClear = {
                try {
                    AppLogger.clear(context)
                    CrashReporter.clearLogs(context)
                    logsText = "(cleared)"
                    Toast.makeText(context, "Logs cleared", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) { logScreenError("SETTINGS", "clearLogs", e) }
            },
            onDismiss = { showLogs = false }
        )
    }
    if (!visible) return

    if (showTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = reminderHour,
            initialMinute = reminderMinute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text("Set Bible Reading Reminder", color = textColor) },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val hour = timePickerState.hour
                        val minute = timePickerState.minute
                        showTimePicker = false
                        if (Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            pendingReminderHour = hour
                            pendingReminderMinute = minute
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            saveReminder(hour, minute)
                        }
                    } catch (e: Exception) { logScreenError("REMINDER", "confirmTimePicker", e) }
                }) { Text("Set Reminder", color = gold) }
            },
            dismissButton = {
                TextButton(onClick = {
                    try {
                        if (reminderEnabled) cancelReminder()
                        showTimePicker = false
                    } catch (e: Exception) { logScreenError("REMINDER", "dismissTimePicker", e) }
                }) { Text(if (reminderEnabled) "Cancel Reminder" else "Close", color = Color.Red) }
            },
            containerColor = background
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClose() },
        contentAlignment = Alignment.TopEnd
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.82f)
                .widthIn(max = 340.dp)
                .background(background, RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {}
                .verticalScroll(scrollState)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = textColor, modifier = Modifier.size(18.dp))
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = gold,
                    modifier = Modifier.size(32.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = if (isLoggedIn) userName.ifBlank { "My Account" } else "Guest",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = syncText,
                        fontSize = 11.sp,
                        color = if (!isOnline && isLoggedIn) Color.Red.copy(alpha = 0.8f) else textColor.copy(alpha = 0.6f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                }
                if (isLoggedIn) {
                    TextButton(onClick = { safeRun("onSignOut", onSignOut) }, modifier = Modifier.height(32.dp)) {
                        Text("Log Out", color = Color.Red, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                } else {
                    TextButton(onClick = { safeRun("onGoogleSignIn", onGoogleSignIn) }, modifier = Modifier.height(32.dp)) {
                        Text("Log In", color = gold, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                }
            }

            HorizontalDivider()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
                    .background(panel, RoundedCornerShape(10.dp))
                    .combinedClickable(
                        onClick = { safeRun("onOpenAiChat") { onOpenAiChat(); onClose() } },
                        onLongClick = { showLogs = true }
                    )
                    .padding(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.ChatBubbleOutline,
                        contentDescription = null,
                        tint = gold,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text("Ask AI", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = textColor)
                        Text("Ask anything about the Bible", fontSize = 11.sp, color = textColor.copy(alpha = 0.6f))
                    }
                }
            }

            HorizontalDivider()

            if (dailyVerseText.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { dailyVerseExpanded = !dailyVerseExpanded }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Daily Verse", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = textColor)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!dailyVerseExpanded) {
                            Text(
                                dailyVerseRef,
                                fontSize = 11.sp,
                                color = gold,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Icon(
                            imageVector = if (dailyVerseExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (dailyVerseExpanded) "Collapse Daily Verse" else "Expand Daily Verse",
                            tint = textColor.copy(alpha = 0.6f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                AnimatedVisibility(visible = dailyVerseExpanded) {
                    Column(
                        modifier = Modifier.fillMaxWidth().background(panel, RoundedCornerShape(10.dp)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("\"$dailyVerseText\"", color = textColor, fontSize = 13.sp)
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(dailyVerseRef, color = gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            IconButton(onClick = { safeRun("onDailyVerseFavorite", onDailyVerseFavorite) }, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    if (dailyVerseIsFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                    contentDescription = "Favorite",
                                    tint = if (dailyVerseIsFavorite) Color.Red else textColor,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { safeRun("onOpenDailyVerse") { onOpenDailyVerse(); onClose() } },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = gold)
                            ) { Text("Open", color = Color.White, fontSize = 13.sp) }
                            OutlinedButton(onClick = { safeRun("onDailyVerseRead", onDailyVerseRead) }, modifier = Modifier.weight(1f), enabled = !dailyVerseIsRead) {
                                Text(if (dailyVerseIsRead) "Read ✓" else "Mark Read", fontSize = 13.sp, maxLines = 1)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider()
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text("Reading Plan", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = textColor)
            Spacer(modifier = Modifier.height(6.dp))

            val plans = remember { getAllPlans() }
            val plan = plans.firstOrNull { it.id == readingPlanId } ?: plans.first()
            val today = plan.days.firstOrNull { it.day == readingPlanDay } ?: plan.days.last()
            val progress = if (plan.totalDays > 0) readingPlanDone.size.toFloat() / plan.totalDays else 0f
            val isDoneToday = readingPlanDone.contains(readingPlanDay)
            val isFinished = readingPlanDay > plan.totalDays
            var showPlanPicker by remember { mutableStateOf(false) }

            val hasStarted = readingPlanStarted || readingPlanDay > 1 || readingPlanDone.isNotEmpty()

            Column(
                modifier = Modifier.fillMaxWidth().background(panel, RoundedCornerShape(10.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(plan.title, color = textColor, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "Change",
                        color = gold,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable { showPlanPicker = !showPlanPicker }.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)
                    )
                }
                Text(plan.subtitle, color = textColor.copy(alpha = 0.6f), fontSize = 11.sp)
                if (showPlanPicker) {
                    plans.forEach { p ->
                        Row(Modifier.fillMaxWidth().clickable { safeRun("onSetReadingPlan") { onSetReadingPlan(p.id); showPlanPicker = false } }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RadioButton(selected = p.id == readingPlanId, onClick = { safeRun("onSetReadingPlan") { onSetReadingPlan(p.id); showPlanPicker = false } })
                            Column {
                                Text(p.title, color = textColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(p.subtitle, color = textColor.copy(alpha = 0.6f), fontSize = 11.sp)
                            }
                        }
                    }
                }
                if (isFinished) {
                    Text("🎉 You finished ${plan.title}!", color = textColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Pick another plan above to start again.", color = textColor.copy(alpha = 0.6f), fontSize = 12.sp)
                } else {
                    Text("Day $readingPlanDay of ${plan.totalDays} — ${today.title}", color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Box(Modifier.fillMaxWidth().height(8.dp).background(background, RoundedCornerShape(4.dp))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(progressBlue, RoundedCornerShape(4.dp)))
                    }
                    Text("${readingPlanDone.size} days done • ${(progress * 100).toInt()}%", color = textColor.copy(alpha = 0.6f), fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                safeRun("onOpenReadingPlanDay") {
                                    if (!hasStarted) onReadingPlanStarted()
                                    onOpenReadingPlanDay()
                                    onClose()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = gold)
                        ) {
                            Text(if (hasStarted) "Continue" else "Start", color = Color.White, fontSize = 13.sp)
                        }
                        OutlinedButton(onClick = { safeRun("onMarkReadingDayDone", onMarkReadingDayDone) }, modifier = Modifier.weight(1f), enabled = !isDoneToday) {
                            Text(if (isDoneToday) "Done ✓" else "Mark", fontSize = 13.sp, maxLines = 1)
                        }
                    }
                    if (isDoneToday) {
                        Text("Done for today. Tomorrow: Day ${readingPlanDay + 1}.", color = textColor.copy(alpha = 0.6f), fontSize = 11.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(10.dp))

            Text("Font Size", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = textColor)
            Slider(
                value = sliderValue,
                onValueChange = { sliderValue = it },
                onValueChangeFinished = { safeRun("onFontSizeChange") { onFontSizeChange(sliderValue) } },
                valueRange = 12f..20f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))

            Text("App Theme", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = textColor)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "light" to "Light",
                    "sepia" to "Sepia",
                    "dark" to "Dark"
                ).forEach { (value, label) ->
                    val selected = appTheme == value
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .background(
                                if (selected) gold else panel,
                                RoundedCornerShape(18.dp)
                            )
                            .clickable { safeRun("onAppThemeChange") { onAppThemeChange(value) } },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) Color.White else textColor,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider()

            Button(
                onClick = { safeRun("onShowNotes", onShowNotes) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(40.dp),
                colors = ButtonDefaults.buttonColors(containerColor = panel),
                shape = RoundedCornerShape(20.dp)
            ) {
                Icon(Icons.Default.Notes, contentDescription = null, tint = textColor, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Notes ($notesCount)", color = textColor, fontSize = 13.sp)
            }

            Button(
                onClick = { showTimePicker = true },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(40.dp),
                colors = ButtonDefaults.buttonColors(containerColor = panel),
                shape = RoundedCornerShape(20.dp)
            ) {
                Icon(Icons.Default.Alarm, contentDescription = null, tint = gold, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (!reminderEnabled) "Reminder" else "Reminder - $reminderText",
                    color = textColor, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}