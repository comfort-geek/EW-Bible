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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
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
import com.ewbible.app.data.preferences.AppPreferences
import com.ewbible.app.data.readingplan.PlanProgress
import com.ewbible.app.data.readingplan.getAllPlans
import com.ewbible.app.data.reminder.ReminderManager
import com.ewbible.app.data.sync.CloudProgress
import com.ewbible.app.data.sync.CloudReadingPlan
import com.ewbible.app.data.sync.NetworkMonitor
import com.ewbible.app.data.sync.SyncManager
import kotlinx.coroutines.launch
import java.util.Calendar

enum class AppTheme { Light, Sepia, Dark }

private fun String.toAppTheme(): AppTheme = when (this) {
    "sepia" -> AppTheme.Sepia
    "dark" -> AppTheme.Dark
    else -> AppTheme.Light
}
private fun AppTheme.toPrefString(): String = when (this) {
    AppTheme.Light -> "light"
    AppTheme.Sepia -> "sepia"
    AppTheme.Dark -> "dark"
}
private fun AppTheme.previewColor(): Color = when (this) {
    AppTheme.Light -> Color(0xFFFFFFFF)
    AppTheme.Sepia -> Color(0xFFF5E6C8)
    AppTheme.Dark -> Color(0xFF1A1A1A)
}

private val Teal = Color(0xFF009688)
private val SyncGreen = Color(0xFF2E7D32)
private val SyncRed = Color(0xFFD32F2F)
private val DarkBlue = Color(0xFF1A237E)
private val DarkBlueLight = Color(0xFF3949AB)

private enum class SyncUiState { IDLE, SYNCING, SYNCED, NOT_SYNCED }

@Composable
fun SettingsScreen(
    onOpenChapter: (bookId: Int, chapter: Int) -> Unit = { _, _ -> },
    onAskAiClick: () -> Unit = {},
    preferences: AppPreferences? = null,
    dao: BibleDao? = null,
    googleAuth: GoogleAuth? = null,
    syncManager: SyncManager? = null,
    onThemeSelected: (AppTheme) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activity = context as? Activity

    val bg = MaterialTheme.colorScheme.background
    val onBg = MaterialTheme.colorScheme.onBackground
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    val auth = googleAuth ?: remember { GoogleAuth(context) }

    var showReadingPlans by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var syncState by remember { mutableStateOf(SyncUiState.IDLE) }
    var syncError by remember { mutableStateOf<String?>(null) }

    val isOnline by NetworkMonitor.isOnline.collectAsState()

    // --- REAL REMINDER ---
    LaunchedEffect(Unit) { ReminderManager.preload(context.applicationContext) }
    val reminder by ReminderManager.reminderFlow.collectAsState()
    val reminderTimeText = reminder?.let { ReminderManager.getReminderText(context) }

    // --- REAL PLAN PROGRESS ---
    LaunchedEffect(Unit) { PlanProgress.preload(context.applicationContext) }
    val doneSet by PlanProgress.doneFlow.collectAsState()

    val firebaseUser by auth.authState.collectAsState(initial = auth.currentUser())
    val isLoggedIn = firebaseUser != null
    val savedName by preferences?.userName?.collectAsState(initial = "Guest")
        ?: remember { mutableStateOf("Guest") }
    val displayName = firebaseUser?.displayName?.takeIf { it.isNotBlank() }
        ?: savedName.takeIf { it.isNotBlank() && it != "Guest" }
        ?: "Guest"

    val fontSize by preferences?.fontSize?.collectAsState(initial = AppPreferences.DEFAULT_FONT_SIZE)
        ?: remember { mutableStateOf(AppPreferences.DEFAULT_FONT_SIZE) }

    // FIX 2: Font slider - local state only while dragging, save once on release. No lag.
    var sliderFontSize by remember { mutableStateOf(fontSize) }
    LaunchedEffect(fontSize) { sliderFontSize = fontSize }

    val themeString by preferences?.appTheme?.collectAsState(initial = "light")
        ?: remember { mutableStateOf("light") }
    val selectedTheme = themeString.toAppTheme()
    val keepScreenOnPref by preferences?.keepScreenOn?.collectAsState(initial = false)
        ?: remember { mutableStateOf(false) }

    val lastMode by preferences?.lastMode?.collectAsState(initial = "New King James Version")
        ?: remember { mutableStateOf("New King James Version") }
    val lastBook by preferences?.lastBook?.collectAsState(initial = "Genesis")
        ?: remember { mutableStateOf("Genesis") }
    val lastChapter by preferences?.lastChapter?.collectAsState(initial = 1)
        ?: remember { mutableStateOf(1) }
    val lastVerse by preferences?.lastVerse?.collectAsState(initial = 1)
        ?: remember { mutableStateOf(1) }
    val lastScrollIndex by preferences?.lastScrollIndex?.collectAsState(initial = 0)
        ?: remember { mutableStateOf(0) }
    val lastScrollOffset by preferences?.lastScrollOffset?.collectAsState(initial = 0)
        ?: remember { mutableStateOf(0) }
    val readingPlanId by preferences?.readingPlanId?.collectAsState(initial = "bible_1yr")
        ?: remember { mutableStateOf("bible_1yr") }
    val readingPlanDay by preferences?.readingPlanDay?.collectAsState(initial = 1)
        ?: remember { mutableStateOf(1) }

    if (keepScreenOnPref) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // FIX 1: If user signs out, clear stale sync error. Never show "Sign in first".
    LaunchedEffect(isLoggedIn) {
        if (!isLoggedIn) {
            syncError = null
            if (syncState == SyncUiState.NOT_SYNCED) syncState = SyncUiState.IDLE
        }
    }

    fun doSync() {
        if (!isOnline) {
            syncState = SyncUiState.NOT_SYNCED
            syncError = "Offline"
            return
        }
        // FIX 1: Signed-in user is the ONLY source of truth.
        // If not signed in, just start sign-in - never show "Sign in first" error.
        if (!isLoggedIn) {
            syncState = SyncUiState.IDLE
            syncError = null
            return
        }
        syncState = SyncUiState.SYNCING
        syncError = null
        scope.launch {
            val progress = CloudProgress(
                mode = lastMode,
                book = lastBook,
                chapter = lastChapter,
                verse = lastVerse,
                scrollIndex = lastScrollIndex,
                scrollOffset = lastScrollOffset,
                updatedAt = System.currentTimeMillis()
            )
            // REAL doneDays - from PlanProgress, not emptyList()
            val doneDays = doneSet
                .filter { it.startsWith("${readingPlanId}_") }
                .mapNotNull { it.substringAfterLast("_").toIntOrNull() }
                .sorted()
            val plan = CloudReadingPlan(
                planId = readingPlanId,
                currentDay = readingPlanDay,
                doneDays = doneDays,
                updatedAt = System.currentTimeMillis()
            )
            val result = SyncManager.syncAllFromSettings(
                googleAuth = auth,
                fontSize = fontSize,
                theme = selectedTheme.toPrefString(),
                keepScreenOn = keepScreenOnPref,
                progress = progress,
                readingPlan = plan
            )
            syncState = if (result.isSuccess) SyncUiState.SYNCED else SyncUiState.NOT_SYNCED
            if (result.isFailure) syncError = result.exceptionOrNull()?.message
        }
    }

    fun doSignIn() {
        val act = activity ?: return
        scope.launch {
            val result = auth.signInWithGoogle(act)
            if (result.isSuccess) {
                val name = result.getOrNull() ?: auth.userName()
                preferences?.saveUser(name, "")
                doSync()
            }
        }
    }

    fun doSignOut() {
        scope.launch {
            auth.signOut()
            preferences?.clearUser()
            syncState = SyncUiState.IDLE
            syncError = null
        }
    }

    if (showReadingPlans) {
        ReadingPlansScreen(
            readingPlanId = readingPlanId,
            readingPlanDay = readingPlanDay,
            onBack = { showReadingPlans = false },
            onSelectPlan = { planId ->
                if (preferences != null) {
                    scope.launch { preferences.saveReadingPlan(planId, day = 1) }
                }
                // stay on plans screen so user sees days for new plan
            },
            onOpenChapter = { bookId, chapter ->
                showReadingPlans = false
                onOpenChapter(bookId, chapter)
            },
            onSelectDay = { planId, day ->
                if (preferences != null) {
                    scope.launch { preferences.saveReadingPlan(planId, day = day) }
                }
            }
        )
        return
    }

    if (showReminderDialog) {
        ReminderTimePickerDialog(
            hasReminder = reminder != null,
            onDismiss = { showReminderDialog = false },
            onConfirm = { hour, minute, isAm ->
                // TimePicker is 12h: convert to 24h correctly
                val hour24 = when {
                    isAm && hour == 12 -> 0
                    !isAm && hour != 12 -> hour + 12
                    else -> hour
                }
                ReminderManager.setReminder(context, hour24, minute)
                ReminderManager.requestExactAlarmPermission(context)
                showReminderDialog = false
            },
            onClear = {
                ReminderManager.cancelReminder(context)
                showReminderDialog = false
            }
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize().background(bg)) {
        item {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(48.dp).clip(CircleShape)
                            .background(Color(0xFF4CAF50)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = displayName.firstOrNull()?.toString() ?: "G",
                            color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = displayName,
                        fontSize = 16.sp, fontWeight = FontWeight.Medium,
                        color = onBg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 60.dp)
                ) {
                    // FIX 1: IDLE no longer shows red "Not yet Synced" when offline check is flaky.
                    // If logged in -> "Sync" (blue, tappable). If not logged in -> "Sync" still, tapping it signs you in.
                    // "Not yet Synced" only appears after a REAL failed sync while logged in.
                    val (syncText, syncColor) = when (syncState) {
                        SyncUiState.SYNCING -> "Syncing.." to onSurfaceVariant
                        SyncUiState.SYNCED -> "Synced" to SyncGreen
                        SyncUiState.NOT_SYNCED -> "Not yet Synced" to SyncRed
                        SyncUiState.IDLE -> "Sync" to Color(0xFF2196F3)
                    }
                    Text(
                        text = syncText,
                        fontSize = 13.sp,
                        color = syncColor,
                        fontWeight = if (syncState == SyncUiState.SYNCED) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.clickable {
                            if (isLoggedIn) doSync() else doSignIn()
                        }
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = if (isLoggedIn) "Sign out" else "Sign in",
                        color = Color(0xFF2196F3), fontSize = 14.sp,
                        modifier = Modifier.clickable {
                            if (isLoggedIn) doSignOut() else doSignIn()
                        }
                    )
                }
                // FIX 1: Only show error if actually logged in and sync really failed. Never "Sign in first".
                if (syncError != null && syncState == SyncUiState.NOT_SYNCED && isLoggedIn) {
                    Text(
                        text = syncError ?: "",
                        fontSize = 11.sp, color = SyncRed,
                        modifier = Modifier.padding(start = 60.dp, top = 2.dp)
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clickable { onAskAiClick() },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = surfaceVariant)
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Ask AI", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = onBg)
                        Text(text = "Ask anything about the Bible", fontSize = 13.sp, color = onSurfaceVariant)
                    }
                    // CHANGED: ">" -> "<>" , a little bit bigger - 20.sp -> 24.sp
                    Text(text = "<>", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = onSurfaceVariant)
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Font size", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = onBg)
                Text(text = "${sliderFontSize.toInt()}sp", fontSize = 14.sp, color = onSurfaceVariant)
            }
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text = "A-", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DarkBlue)
                Slider(
                    value = sliderFontSize,
                    onValueChange = { new ->
                        sliderFontSize = new // local only = instant, no DataStore write per pixel
                    },
                    onValueChangeFinished = {
                        if (preferences != null) scope.launch { preferences.setFontSize(sliderFontSize) }
                    },
                    valueRange = AppPreferences.MIN_FONT_SIZE..AppPreferences.MAX_FONT_SIZE,
                    // CHANGED: smaller slider - height 20dp + tighter padding, was default ~48dp tall
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp).height(20.dp),
                    colors = SliderDefaults.colors(
                        // CHANGED: dark blue, not black
                        thumbColor = DarkBlue,
                        activeTrackColor = DarkBlue,
                        inactiveTrackColor = DarkBlue.copy(alpha = 0.25f),
                        activeTickColor = DarkBlue,
                        inactiveTickColor = DarkBlueLight.copy(alpha = 0.4f)
                    )
                )
                Text(text = "A+", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = DarkBlue)
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        item {
            Text(text = "App theme", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = onBg, modifier = Modifier.padding(horizontal = 16.dp))
            Spacer(modifier = Modifier.height(12.dp))
            // FIX 4: Color icons smaller - 56dp -> 40dp, spacing 24dp -> 16dp
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AppTheme.values().forEach { theme ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier.size(40.dp).clip(CircleShape)
                                .background(theme.previewColor())
                                .border(
                                    width = if (selectedTheme == theme) 2.dp else 1.dp,
                                    color = if (selectedTheme == theme) onBg else onSurfaceVariant,
                                    shape = CircleShape
                                )
                                .clickable {
                                    // FIX 3: Save FIRST, then notify parent immediately so whole app re-composes.
                                    // Parent (MainActivity) must collect preferences.appTheme and pass it to EWBibleTheme at root.
                                    if (preferences != null) scope.launch { preferences.setAppTheme(theme.toPrefString()) }
                                    onThemeSelected(theme)
                                }
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = theme.name, fontSize = 12.sp, color = onSurfaceVariant)
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text = "Keep the screen on", fontSize = 16.sp, color = onBg, modifier = Modifier.weight(1f))
                Switch(
                    checked = keepScreenOnPref,
                    onCheckedChange = { checked ->
                        if (preferences != null) scope.launch { preferences.setKeepScreenOn(checked) }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = onSurfaceVariant,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = surfaceVariant
                    )
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        item {
            SettingsRow(
                title = "Reminder",
                subtitle = reminderTimeText ?: "Set Reminder",
                onClick = { showReminderDialog = true }
            )
            // Real progress from PlanProgress
            val planDone = doneSet.count { it.startsWith("${readingPlanId}_") }
            SettingsRow(
                title = "Reading Plan",
                subtitle = "$planDone days done",
                onClick = { showReadingPlans = true }
            )
            SettingsRow(
                title = "Share",
                onClick = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "EW-Bible")
                        putExtra(Intent.EXTRA_TEXT, "Check out EW-Bible - Read the Bible, ask AI, and follow reading plans.")
                    }
                    context.startActivity(Intent.createChooser(intent, "Share EW-Bible"))
                }
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsRow(title: String, subtitle: String? = null, onClick: () -> Unit) {
    val onBg = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontSize = 16.sp, color = onBg)
            if (subtitle != null) Text(text = subtitle, fontSize = 13.sp, color = Teal)
        }
        Text(text = ">", fontSize = 18.sp, color = muted)
    }
}

// --- REAL READING PLANS ---
@Composable
fun ReadingPlansScreen(
    readingPlanId: String = "bible_1yr",
    readingPlanDay: Int = 1,
    onBack: () -> Unit,
    onSelectPlan: (String) -> Unit = {},
    onOpenChapter: (bookId: Int, chapter: Int) -> Unit = { _, _ -> },
    onSelectDay: (planId: String, day: Int) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val bg = MaterialTheme.colorScheme.background
    val onBg = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val plans = remember { getAllPlans() }
    val doneSet by PlanProgress.doneFlow.collectAsState()
    val selectedPlan = plans.firstOrNull { it.id == readingPlanId } ?: plans.first()

    Column(modifier = Modifier.fillMaxSize().background(bg)) {
        Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(text = "<  Back", color = onBg, fontSize = 16.sp) }
        }
        Text(text = "Reading Plans", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = onBg, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

        // Plan picker - real progress
        plans.forEach { plan ->
            val doneCount = doneSet.count { it.startsWith("${plan.id}_") }
            ReadingPlanCard(
                title = plan.title,
                subtitle = plan.subtitle,
                progressText = "$doneCount / ${plan.totalDays} days done",
                isSelected = plan.id == readingPlanId,
                onClick = { onSelectPlan(plan.id) }
            )
        }

        Text(
            text = "${selectedPlan.title} - Day $readingPlanDay",
            fontSize = 16.sp, fontWeight = FontWeight.Bold, color = onBg,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(selectedPlan.days) { day ->
                val done = PlanProgress.isDone(selectedPlan.id, day.day)
                val isCurrent = day.day == readingPlanDay
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clickable {
                            onSelectDay(selectedPlan.id, day.day)
                            onOpenChapter(day.bookId, day.chapter)
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = done,
                        onCheckedChange = {
                            PlanProgress.toggle(context, selectedPlan.id, day.day)
                        }
                    )
                    Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(
                            text = "Day ${day.day}: ${day.title}",
                            fontSize = 15.sp,
                            color = if (isCurrent) Teal else onBg,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                        )
                        if (isCurrent) Text(text = "Current", fontSize = 12.sp, color = Teal)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingPlanCard(title: String, subtitle: String, progressText: String, isSelected: Boolean = false, onClick: () -> Unit = {}) {
    val surface = MaterialTheme.colorScheme.surface
    val onBg = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = onBg)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = subtitle, fontSize = 13.sp, color = muted)
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = progressText, fontSize = 13.sp, color = muted)
            if (isSelected) Text(text = "Selected", fontSize = 12.sp, color = Teal, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderTimePickerDialog(
    hasReminder: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int, isAm: Boolean) -> Unit,
    onClear: () -> Unit = {}
) {
    val now = Calendar.getInstance()
    val state = rememberTimePickerState(initialHour = now.get(Calendar.HOUR_OF_DAY), initialMinute = now.get(Calendar.MINUTE), is24Hour = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onConfirm(state.hour, state.minute, state.hour < 12) }) { Text("OK", color = Teal) } },
        dismissButton = {
            Row {
                if (hasReminder) {
                    TextButton(onClick = onClear) { Text("CLEAR", color = SyncRed) }
                }
                TextButton(onClick = onDismiss) { Text("CANCEL", color = Teal) }
            }
        },
        text = { Column(horizontalAlignment = Alignment.CenterHorizontally) { TimePicker(state = state) } }
    )
}