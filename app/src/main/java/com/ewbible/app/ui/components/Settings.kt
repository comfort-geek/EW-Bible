package com.ewbible.app.ui.components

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class AppTheme { Light, Sepia, Dark }

@Composable
fun SettingsTab(
    isSignedIn: Boolean,
    userName: String?, // e.g. "Comfort Chatuwa"
    userEmail: String?, // e.g. Google account email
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

        // 1. ACCOUNT - TOP
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                if (!isSignedIn) {
                    Text("Guest", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Sign in to sync your notes and highlights.")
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(userName ?: "Comfort Chatuwa", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(userEmail ?: "", fontSize = 13.sp)
                        }
                        TextButton(onClick = onSignOutClick) { Text("Sign out") }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // SYNC STATUS
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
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
                if (!isOnline) Text("Connect to internet to sync.", fontSize = 12.sp)
                if (isOnline && !isSignedIn) Text("Sign in to enable sync.", fontSize = 12.sp)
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

        // 3. APP THEME - Light, Sepia, Dark
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("App theme", fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTheme.values().forEach { theme ->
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
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Keep the screen on", fontWeight = FontWeight.Bold)
                    Text("Screen won't sleep while reading", fontSize = 13.sp)
                }
                Switch(checked = keepScreenOn, onCheckedChange = onKeepScreenOnChange)
            }
        }

        // 5. REMINDER - goes to your Reminders.kt
        Card(
            modifier = Modifier.fillMaxWidth().clickable { onReminderClick() }
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Reminder", fontWeight = FontWeight.Bold)
                    Text("Daily reading reminder", fontSize = 13.sp)
                }
                Text(">")
            }
        }
    }
}
