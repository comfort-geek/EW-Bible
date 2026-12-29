package com.ewbible.app.ui.aiscreen

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ewbible.app.data.ai.AiRepository
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun ConnectionsScreen(onClose: () -> Unit) {
    val repo = remember { AiRepository() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var status by remember { mutableStateOf<JSONObject?>(null) }
    var minutes by remember { mutableIntStateOf(60) }
    var message by remember { mutableStateOf("") }
    fun refresh() { scope.launch { status = repo.connectionCall("/connect/status") } }
    LaunchedEffect(Unit) { refresh() }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Connections", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Session length")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(30, 60, 240).forEach { m ->
                FilterChip(selected = minutes == m, onClick = { minutes = m },
                    label = { Text(if (m < 60) "$m min" else "${m / 60} hr") })
            }
        }
        listOf("gmail" to "Gmail", "microsoft" to "Microsoft Outlook").forEach { (prov, label) ->
            val c = status?.optJSONObject("connections")?.optJSONObject(prov)
            val connected = c?.optBoolean("connected") == true
            val left = c?.optInt("minutesLeft", 0) ?: 0
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(label, fontWeight = FontWeight.Bold)
                    Text(when {
                        connected && left <= 5 -> "Session ending in $left min. Extend to stay connected."
                        connected -> "Connected: ${c?.optString("account")} - $left min left"
                        c != null && !c.optBoolean("configured", true) -> "Not configured in Cloudflare yet"
                        else -> "Not connected"
                    })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!connected) Button(onClick = {
                            scope.launch {
                                val r = repo.connectionCall("/connect/start",
                                    JSONObject().put("provider", prov).put("minutes", minutes))
                                val url = r.optString("authUrl")
                                if (url.isNotBlank()) context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                else message = r.optString("error", "Could not start connection")
                            }
                        }) { Text("Connect") }
                        if (connected) {
                            Button(onClick = { scope.launch {
                                repo.connectionCall("/connect/extend",
                                    JSONObject().put("provider", prov).put("minutes", minutes)); refresh()
                            } }) { Text("Extend") }
                            OutlinedButton(onClick = { scope.launch {
                                repo.connectionCall("/connect/disconnect",
                                    JSONObject().put("provider", prov)); refresh()
                            } }) { Text("Disconnect") }
                        }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { refresh() }) { Text("Refresh") }
            Button(onClick = onClose) { Text("Done") }
        }
    }
}
