package com.ewbible.app.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.auth.GoogleAuth
import com.ewbible.app.data.auth.findActivity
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
    AppTheme.Dark -> Color(0xFF121212)
}

private val SettingsBlue = Color(0xFF2196F3)
private val SyncGreen = Color(0xFF2E7D32)
private val SyncRed = Color(0xFFD32F2F)

private enum class SyncUiState {
    IDLE, SYNCING, SYNCED, NOT_SYNCED
}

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
    // FIXED - Old: context as? Activity = null in NavHost (ContextThemeWrapper) -> doSignIn returned early -> nothing happened
    // New: unwrap wrapper to find real Activity
    val activity = remember(context) { context.findActivity() }

    val bg = MaterialTheme.colorScheme.background
    val onBg = MaterialTheme.colorScheme.onBackground
    val surface = MaterialTheme.colorScheme.surface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    val auth = googleAuth ?: remember { GoogleAuth(context) }

    var showReadingPlans by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var syncState by remember { mutableStateOf(SyncUiState.IDLE) }
    var syncError by remember { mutableStateOf<String?>(null) }
    // FIXED - Show signing-in state + prevent double tap
    var isSigningIn by remember { mutableStateOf(false) }

    val isOnline by NetworkMonitor.isOnline.collectAsState()

    LaunchedEffect(Unit) {
        ReminderManager.preload(context.applicationContext)
        PlanProgress.preload(context.applicationContext)
    }

    val reminder by ReminderManager.reminderFlow.collectAsState()
    val reminderTimeText = reminder?.let {
        ReminderManager.getReminderText(context)
    }

    val doneSet by PlanProgress.doneFlow.collectAsState()

    val firebaseUser by auth.authState.collectAsState(
        initial = auth.currentUser()
    )

    val isLoggedIn = firebaseUser != null

    val savedName by preferences?.userName?.collectAsState(
        initial = "Guest"
    ) ?: remember { mutableStateOf("Guest") }

    val displayName = firebaseUser?.displayName?.takeIf {
        it.isNotBlank()
    } ?: savedName.takeIf {
        it.isNotBlank() && it != "Guest"
    } ?: "Guest"

    val fontSize by preferences?.fontSize?.collectAsState(
        initial = AppPreferences.DEFAULT_FONT_SIZE
    ) ?: remember {
        mutableStateOf(AppPreferences.DEFAULT_FONT_SIZE)
    }

    // FIX - FONT SLIDER HEAVY / LAGGING.
    // Old: sliderFontSize lived at top of SettingsScreen.
    // Every drag pixel -> whole SettingsScreen recomposed (all cards, all flows).
    // New: drag state lives ONLY inside FontSizeSliderRow below.
    // Drag recomposes only that row. Save still happens once on release.
    // No sliderFontSize / sliderValue here anymore.

    val themeString by preferences?.appTheme?.collectAsState(
        initial = "light"
    ) ?: remember { mutableStateOf("light") }

    val selectedTheme = themeString.toAppTheme()

    val keepScreenOnPref by preferences?.keepScreenOn?.collectAsState(
        initial = false
    ) ?: remember { mutableStateOf(false) }

    val lastMode by preferences?.lastMode?.collectAsState(
        initial = "New King James Version"
    ) ?: remember { mutableStateOf("New King James Version") }

    val lastBook by preferences?.lastBook?.collectAsState(
        initial = "Genesis"
    ) ?: remember { mutableStateOf("Genesis") }

    val lastChapter by preferences?.lastChapter?.collectAsState(
        initial = 1
    ) ?: remember { mutableStateOf(1) }

    val lastVerse by preferences?.lastVerse?.collectAsState(
        initial = 1
    ) ?: remember { mutableStateOf(1) }

    val lastScrollIndex by preferences?.lastScrollIndex?.collectAsState(
        initial = 0
    ) ?: remember { mutableStateOf(0) }

    val lastScrollOffset by preferences?.lastScrollOffset?.collectAsState(
        initial = 0
    ) ?: remember { mutableStateOf(0) }

    val readingPlanId by preferences?.readingPlanId?.collectAsState(
        initial = "bible_1yr"
    ) ?: remember { mutableStateOf("bible_1yr") }

    val readingPlanDay by preferences?.readingPlanDay?.collectAsState(
        initial = 1
    ) ?: remember { mutableStateOf(1) }

    val allThemes = remember { AppTheme.values() }

    val planDoneCount by remember(doneSet, readingPlanId) {
        derivedStateOf { doneSet.count { it.startsWith("${readingPlanId}_") } }
    }

    LaunchedEffect(keepScreenOnPref) {
        if (keepScreenOnPref) {
            activity?.window?.addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        } else {
            activity?.window?.clearFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }

    LaunchedEffect(isLoggedIn) {
        if (!isLoggedIn) {
            syncError = null
            if (syncState == SyncUiState.NOT_SYNCED) {
                syncState = SyncUiState.IDLE
            }
        }
    }

    fun doSync() {
        if (!isOnline) {
            syncState = SyncUiState.NOT_SYNCED
            syncError = "Offline"
            return
        }
        if (!isLoggedIn) {
            syncState = SyncUiState.IDLE
            syncError = null
            return
        }
        if (syncState == SyncUiState.SYNCING) return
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
            val doneDays = doneSet
                .filter { it.startsWith("${readingPlanId}_") }
                .mapNotNull {
                    it.substringAfterLast("_").toIntOrNull()
                }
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
            // FIX - SYNC DOWNLOAD WAS DISCARDED.
            // Old: only checked result.isSuccess, never used
            // result.settings / progress / readingPlan -> Device B never changed.
            // New: apply the WINNER returned by SyncManager (it already compared
            // updatedAt) to AppPreferences, so DataStore flows update the UI.
            // Only write when different, so we don't loop.
            // NOTE: progress (lastMode/book/chapter/verse/scroll) is NOT applied
            // here because AppPreferences has no saveProgress() in this file.
            // Paste AppPreferences.kt if you want progress applied too.
            if (result.isSuccess) {
                result.getOrNull()?.let { downloaded ->
                    downloaded.settings?.let { cloudSettings ->
                        if (preferences != null) {
                            if (cloudSettings.fontSize != fontSize) {
                                preferences.setFontSize(cloudSettings.fontSize)
                            }
                            val cloudThemePref =
                                cloudSettings.theme.toAppTheme().toPrefString()
                            if (cloudThemePref != selectedTheme.toPrefString()) {
                                preferences.setAppTheme(cloudThemePref)
                            }
                            if (cloudSettings.keepScreenOn != keepScreenOnPref) {
                                preferences.setKeepScreenOn(cloudSettings.keepScreenOn)
                            }
                        }
                    }
                    downloaded.readingPlan?.let { cloudPlan ->
                        if (preferences != null) {
                            if (cloudPlan.planId != readingPlanId ||
                                cloudPlan.currentDay != readingPlanDay
                            ) {
                                preferences.saveReadingPlan(
                                    cloudPlan.planId,
                                    day = cloudPlan.currentDay
                                )
                            }
                        }
                    }
                }
            }
            syncState = if (result.isSuccess) {
                SyncUiState.SYNCED
            } else {
                SyncUiState.NOT_SYNCED
            }
            if (result.isFailure) {
                syncError = result.exceptionOrNull()?.message
                    ?: "Sync failed"
            }
        }
    }

    // FIXED - Old: if activity null -> return silently, if failure -> ignored, no error shown
    // New: unwrap Activity, show error, prevent double tap
    fun doSignIn() {
        if (isSigningIn) return
        // Use fresh unwrap - activity from remember may be stale after rotation
        val act = activity ?: context.findActivity()
        if (act == null) {
            syncError = "Could not open sign-in. Close and reopen Settings."
            return
        }
        isSigningIn = true
        syncError = null
        scope.launch {
            try {
                val result = auth.signInWithGoogle(act)
                if (result.isSuccess) {
                    val name = result.getOrNull() ?: auth.userName()
                    preferences?.saveUser(name, "")
                    doSync()
                } else {
                    val msg = result.exceptionOrNull()?.message ?: "Sign-in failed"
                    // Friendly message for common cases
                    syncError = when {
                        msg.contains("No Google account", ignoreCase = true) ->
                            "No Google account on this device. Add one in Android Settings > Accounts."
                        msg.contains("cancelled", ignoreCase = true) ->
                            "Sign-in cancelled"
                        msg.contains("DEVELOPER_ERROR", ignoreCase = true) ->
                            "Sign-in config error: SHA-1 missing in Firebase. Check Firebase Console."
                        else -> "Sign-in failed: $msg"
                    }
                }
            } finally {
                isSigningIn = false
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
                    scope.launch {
                        preferences.saveReadingPlan(planId, day = 1)
                    }
                }
            },
            onOpenChapter = { bookId, chapter ->
                showReadingPlans = false
                onOpenChapter(bookId, chapter)
            },
            onSelectDay = { planId, day ->
                if (preferences != null) {
                    scope.launch {
                        preferences.saveReadingPlan(planId, day = day)
                    }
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

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(bg),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            bottom = 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(contentType = "header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 20.dp)
            ) {
                Text(
                    text = "Settings",
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold,
                    color = onBg
                )
            }
        }

        item(contentType = "account") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = surface
                ),
                elevation = CardDefaults.cardElevation(
                    defaultElevation = 1.dp
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(SettingsBlue),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = displayName.firstOrNull()
                                    ?.uppercase() ?: "G",
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = displayName,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = onBg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isLoggedIn) {
                                    "Google account connected"
                                } else {
                                    "Guest account"
                                },
                                fontSize = 12.sp,
                                color = muted
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = "Account",
                            tint = muted
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val syncText = when (syncState) {
                            SyncUiState.SYNCING -> "Syncing..."
                            SyncUiState.SYNCED -> "Synced"
                            SyncUiState.NOT_SYNCED -> "Sync failed"
                            SyncUiState.IDLE -> "Sync now"
                        }
                        val syncColor = when (syncState) {
                            SyncUiState.SYNCED -> SyncGreen
                            SyncUiState.NOT_SYNCED -> SyncRed
                            else -> SettingsBlue
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (isLoggedIn) doSync() else doSignIn()
                                }
                                .padding(vertical = 8.dp, horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (
                                    syncState == SyncUiState.SYNCED
                                ) Icons.Default.CheckCircle
                                else Icons.Default.Sync,
                                contentDescription = null,
                                tint = syncColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = syncText,
                                color = syncColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        // FIXED - Show Signing in... + disable double tap
                        TextButton(
                            onClick = {
                                if (isLoggedIn) doSignOut() else doSignIn()
                            },
                            enabled = !isSigningIn
                        ) {
                            Icon(
                                imageVector = if (isLoggedIn) {
                                    Icons.Default.Logout
                                } else {
                                    Icons.Default.Login
                                },
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = when {
                                    isSigningIn -> "Signing in..."
                                    isLoggedIn -> "Sign out"
                                    else -> "Sign in"
                                }
                            )
                        }
                    }
                    if (syncError != null) {
                        Text(
                            text = syncError ?: "",
                            color = SyncRed,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(
                                start = 10.dp,
                                top = 4.dp
                            )
                        )
                    }
                    if (!isOnline) {
                        Text(
                            text = "You are currently offline.",
                            color = muted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(
                                start = 10.dp,
                                top = 4.dp
                            )
                        )
                    }
                }
            }
        }

        item(contentType = "section-title") {
            SettingsSectionTitle(
                title = "Reading appearance",
                modifier = Modifier.padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp
                )
            )
        }

        item(contentType = "font-size") {
            SettingsCard {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.TextFields,
                            contentDescription = null,
                            tint = SettingsBlue
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Font size",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = onBg,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${fontSize.toInt()}sp",
                            fontSize = 14.sp,
                            color = SettingsBlue,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    FontSizeSliderRow(
                        fontSize = fontSize,
                        onFinished = { finalValue ->
                            if (preferences != null) {
                                scope.launch {
                                    preferences.setFontSize(
                                        finalValue
                                    )
                                }
                            }
                        }
                    )
                }
            }
        }

        item(contentType = "theme") {
            SettingsCard {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Palette,
                            contentDescription = null,
                            tint = SettingsBlue
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "App theme",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = onBg
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        allThemes.forEach { theme ->
                            val selected = selectedTheme == theme
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        if (preferences != null) {
                                            scope.launch {
                                                preferences.setAppTheme(
                                                    theme.toPrefString()
                                                )
                                            }
                                        }
                                        onThemeSelected(theme)
                                    }
                                    .padding(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .background(theme.previewColor())
                                        .border(
                                            width = if (selected) 3.dp else 1.dp,
                                            color = if (selected) {
                                                SettingsBlue
                                            } else {
                                                muted.copy(alpha = 0.4f)
                                            },
                                            shape = CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = if (
                                                theme == AppTheme.Dark
                                            ) Color.White else SettingsBlue,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(7.dp))
                                Text(
                                    text = theme.name,
                                    fontSize = 12.sp,
                                    color = if (selected) {
                                        SettingsBlue
                                    } else {
                                        muted
                                    },
                                    fontWeight = if (selected) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        item(contentType = "section-title") {
            SettingsSectionTitle(
                title = "Reading preferences",
                modifier = Modifier.padding(
                    horizontal = 16.dp,
                    vertical = 4.dp
                )
            )
        }

        item(contentType = "keep-screen") {
            SettingsCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (preferences != null) {
                                scope.launch {
                                    preferences.setKeepScreenOn(
                                        !keepScreenOnPref
                                    )
                                }
                            }
                        }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Book,
                        contentDescription = null,
                        tint = SettingsBlue
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Keep screen on",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = onBg
                        )
                        Text(
                            text = "Prevent the screen from turning off while reading",
                            fontSize = 12.sp,
                            color = muted
                        )
                    }
                    Switch(
                        checked = keepScreenOnPref,
                        onCheckedChange = { checked ->
                            if (preferences != null) {
                                scope.launch {
                                    preferences.setKeepScreenOn(checked)
                                }
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = onPrimary,
                            checkedTrackColor = SettingsBlue
                        )
                    )
                }
            }
        }

        item(contentType = "section-title") {
            SettingsSectionTitle(
                title = "Reading tools",
                modifier = Modifier.padding(
                    horizontal = 16.dp,
                    vertical = 4.dp
                )
            )
        }

        item(contentType = "tools") {
            SettingsCard {
                Column {
                    SettingsRow(
                        icon = Icons.Default.Notifications,
                        title = "Reading reminder",
                        subtitle = reminderTimeText ?: "Set a daily reminder",
                        onClick = { showReminderDialog = true }
                    )
                    SettingsDivider()
                    SettingsRow(
                        icon = Icons.Default.Book,
                        title = "Reading plans",
                        subtitle = "$planDoneCount days completed",
                        onClick = { showReadingPlans = true }
                    )
                }
            }
        }

        item(contentType = "section-title") {
            SettingsSectionTitle(
                title = "About",
                modifier = Modifier.padding(
                    horizontal = 16.dp,
                    vertical = 4.dp
                )
            )
        }

        item(contentType = "about") {
            SettingsCard {
                SettingsRow(
                    icon = Icons.Default.Share,
                    title = "Share EW-Bible",
                    subtitle = "Share the app with others",
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_SUBJECT,
                                "EW-Bible"
                            )
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "Check out EW-Bible - Read the Bible and follow reading plans."
                            )
                        }
                        context.startActivity(
                            Intent.createChooser(
                                intent,
                                "Share EW-Bible"
                            )
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun FontSizeSliderRow(
    fontSize: Float,
    onFinished: (Float) -> Unit
) {
    // FIX - FONT SLIDER HEAVY / LAGGING.
    // Drag state lives ONLY here. Drag recomposes only this Row,
    // not the whole SettingsScreen. Save happens once on release.
    var dragValue by remember(fontSize) { mutableStateOf<Float?>(null) }
    val sliderValue = dragValue ?: fontSize

    Row(
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "A-",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = SettingsBlue
        )
        Slider(
            value = sliderValue,
            onValueChange = { newValue: Float ->
                dragValue = newValue
            },
            onValueChangeFinished = {
                val finalValue = dragValue ?: return@Slider
                dragValue = null
                onFinished(finalValue)
            },
            valueRange = AppPreferences.MIN_FONT_SIZE..
                AppPreferences.MAX_FONT_SIZE,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            colors = SliderDefaults.colors(
                thumbColor = SettingsBlue,
                activeTrackColor = SettingsBlue,
                inactiveTrackColor = SettingsBlue.copy(
                    alpha = 0.25f
                )
            )
        )
        Text(
            "A+",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = SettingsBlue
        )
    }
}

@Composable
private fun SettingsSectionTitle(
    title: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = title,
        modifier = modifier,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun SettingsCard(
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 1.dp
        )
    ) {
        content()
    }
}

@Composable
private fun SettingsDivider() {
    androidx.compose.material3.HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(
            alpha = 0.5f
        )
    )
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    SettingsBlue.copy(alpha = 0.10f)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = SettingsBlue,
                modifier = Modifier.size(21.dp)
            )
        }
        Spacer(Modifier.width(13.dp))
        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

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
    val selectedPlan = plans.firstOrNull {
        it.id == readingPlanId
    } ?: plans.first()
    val doneCounts by remember(doneSet, plans) {
        derivedStateOf {
            plans.associate { it.id to doneSet.count { d -> d.startsWith("${it.id}_") } }
        }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(bg),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            bottom = 24.dp
        )
    ) {
        item(contentType = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.IconButton(
                    onClick = onBack
                ) {
                    Icon(
                        Icons.Default.ArrowBack,
                        contentDescription = "Back",
                        tint = onBg
                    )
                }
                Text(
                    text = "Reading plans",
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = onBg
                )
            }
            Text(
                text = "Choose a plan and follow your daily readings.",
                fontSize = 13.sp,
                color = muted,
                modifier = Modifier.padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 12.dp
                )
            )
        }
        items(
            items = plans,
            key = { it.id },
            contentType = { "plan-card" }
        ) { plan ->
            val doneCount = doneCounts[plan.id] ?: 0
            ReadingPlanCard(
                title = plan.title,
                subtitle = plan.subtitle,
                progressText = "$doneCount / ${plan.totalDays} days completed",
                isSelected = plan.id == readingPlanId,
                onClick = { onSelectPlan(plan.id) }
            )
        }
        item(contentType = "current-day-header") {
            Text(
                text = "${selectedPlan.title} - Day $readingPlanDay",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = onBg,
                modifier = Modifier.padding(
                    horizontal = 16.dp,
                    vertical = 16.dp
                )
            )
        }
        items(
            items = selectedPlan.days,
            key = { "${selectedPlan.id}_${it.day}" },
            contentType = { "plan-day" }
        ) { day ->
            val done = PlanProgress.isDone(
                selectedPlan.id,
                day.day
            )
            val isCurrent = day.day == readingPlanDay
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onSelectDay(selectedPlan.id, day.day)
                        onOpenChapter(day.bookId, day.chapter)
                    }
                    .padding(
                        horizontal = 16.dp,
                        vertical = 10.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = done,
                    onCheckedChange = {
                        PlanProgress.toggle(
                            context,
                            selectedPlan.id,
                            day.day
                        )
                    }
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp)
                ) {
                    Text(
                        text = "Day ${day.day}: ${day.title}",
                        fontSize = 15.sp,
                        color = if (isCurrent) {
                            SettingsBlue
                        } else {
                            onBg
                        },
                        fontWeight = if (isCurrent) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        }
                    )
                    if (isCurrent) {
                        Text(
                            text = "Current reading",
                            fontSize = 12.sp,
                            color = SettingsBlue
                        )
                    }
                }
                if (done) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Completed",
                        tint = SyncGreen,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadingPlanCard(
    title: String,
    subtitle: String,
    progressText: String,
    isSelected: Boolean = false,
    onClick: () -> Unit = {}
) {
    val onBg = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                SettingsBlue.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = if (isSelected) {
            androidx.compose.foundation.BorderStroke(
                1.dp,
                SettingsBlue.copy(alpha = 0.6f)
            )
        } else {
            null
        },
        elevation = CardDefaults.cardElevation(
            defaultElevation = 1.dp
        )
    ) {
        Column(
            modifier = Modifier.padding(15.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = onBg,
                    modifier = Modifier.weight(1f)
                )
                if (isSelected) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = "Selected",
                        tint = SettingsBlue,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = muted
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = progressText,
                fontSize = 12.sp,
                color = if (isSelected) SettingsBlue else muted,
                fontWeight = FontWeight.Medium
            )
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
    val primary = SettingsBlue
    val state = rememberTimePickerState(
        initialHour = now.get(Calendar.HOUR_OF_DAY),
        initialMinute = now.get(Calendar.MINUTE),
        is24Hour = false
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Reading reminder",
                fontWeight = FontWeight.Bold
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val hour24 = state.hour
                    val hour12 = when {
                        hour24 == 0 -> 12
                        hour24 > 12 -> hour24 - 12
                        else -> hour24
                    }
                    onConfirm(
                        hour12,
                        state.minute,
                        hour24 < 12
                    )
                }
            ) {
                Text("Save", color = primary)
            }
        },
        dismissButton = {
            Row {
                if (hasReminder) {
                    TextButton(onClick = onClear) {
                        Text("Clear", color = SyncRed)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = primary)
                }
            }
        },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Choose when you would like to be reminded to read.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                TimePicker(state = state)
            }
        }
    )
}
