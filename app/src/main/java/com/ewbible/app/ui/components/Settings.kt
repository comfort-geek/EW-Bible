package com.ewbible.app.ui.components

import android.app.Activity
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ewbible.app.data.auth.GoogleAuth
import com.ewbible.app.data.util.NetworkMonitor
import com.ewbible.app.data.util.SyncManager
import kotlinx.coroutines.launch

enum class AppTheme { Light, Sepia, Dark }

// ---------- WIRED SCREEN - use this one in your Nav / Main ----------
@Composable
fun SettingsScreen(
    onReminderClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as Activity
    val scope = rememberCoroutineScope()
    val googleAuth = remember { GoogleAuth(context) }

    val firebaseUser by googleAuth.authState.collectAsState(initial = googleAuth.currentUser())
    val isOnline by NetworkMonitor.isOnline.collectAsState()

    var fontSize by remember { mutableStateOf(18f) }
    var appTheme by remember { mutableStateOf(AppTheme.Light) }
    var keepScreenOn by remember { mutableStateOf(false) }

    SettingsTab(
        isSignedIn = firebaseUser != null,
        userName = firebaseUser?.displayName,
        isOnline = isOnline,
        fontSize = fontSize,
        onFontSizeChange = { fontSize = it },
        appTheme = appTheme,
        onThemeChange = { appTheme = it },
        keepScreenOn = keepScreenOn,
        onKeepScreenOnChange = { keepScreenOn = it },
        onSignInClick = {
            scope.launch {
                val result = googleAuth.signInWithGoogle(activity)
                if (result.isSuccess) {
                    // Pull saved settings back after sign-in
                    val loaded = SyncManager.loadSettings(googleAuth).getOrNull()
                    loaded?.let {
                        (it["fontSize"] as? Number)?.let { v -> fontSize = v.toFloat() }
                        (it["theme"] as? String)?.let { t -> appTheme = AppTheme.valueOf(t) }
                        (it["keepScreenOn"] as? Boolean)?.let { k -> keepScreenOn = k }
                    }
                }
                // If UserCancelled -> do nothing
            }
        },
        onSignOutClick = { scope.launch { googleAuth.signOut() } },
        onSyncClick = {
            scope.launch {
                SyncManager.syncNow(googleAuth, fontSize, appTheme.name, keepScreenOn)
            }
        },
        onReminderClick = onReminderClick,
        modifier = modifier
    )
}

// ---------- UI ONLY - no logic here ----------
@Composable
fun SettingsTab(
    isSignedIn: Boolean,
    userName: String?,
    isOnline: Boolean,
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
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. ACCOUNT - TOP - NO EMAIL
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

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isOnline) "Sync now" else "Not yet synced",
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = onSyncClick,
                        enabled = isOnline && isSignedIn
                    ) {
                        Text(if (isOnline) "Sync now" else "Offline")
                    }
                }
            }
        }

        // 2. FONT SIZE - A- slider A+
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Font size", fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("A-", fontSize = 14.sp)
                    Slider(
                        value = fontSize,
                        onValueChange = onFontSizeChange,
                        valueRange = 12f..28f,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    Text("A+", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Text("${fontSize.toInt()}sp", fontSize = 12.sp)
            }
        }

        // 3. APP THEME
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("App theme", fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTheme.entries.forEach { theme ->
                        val selected = theme == appTheme
                        Box(
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .clickable { onThemeChange(theme) }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                theme.name,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // 4. KEEP SCREEN ON
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Keep the screen on", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Switch(checked = keepScreenOn, onCheckedChange = onKeepScreenOnChange)
            }
        }

        // 5. REMINDER
        Card(modifier = Modifier.fillMaxWidth().clickable { onReminderClick() }) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Reminder", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(">")
            }
        }
    }
}
