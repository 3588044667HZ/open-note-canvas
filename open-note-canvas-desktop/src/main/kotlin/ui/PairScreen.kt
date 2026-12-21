package ui

import AppController
import ConfigStore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun PairScreen(controller: AppController) {
    val initial = controller.config
    var serverUrl by remember { mutableStateOf(initial.serverUrl.ifBlank { "http://127.0.0.1:5000" }) }
    var deviceName by remember { mutableStateOf(initial.deviceName.ifBlank { ConfigStore.defaultDeviceName() }) }
    var pairCode by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().background(PanelBg), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier.width(560.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(Modifier.padding(28.dp).verticalScroll(rememberScrollState())) {
                Text("Open Note Canvas", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = InkSlate)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Pair this desktop with your private Open Note cloud server.",
                    style = MaterialTheme.typography.bodyMedium, color = MutedText,
                )
                controller.message?.takeIf { it.isNotBlank() }?.let { msg ->
                    Spacer(Modifier.height(12.dp))
                    Text(msg, color = AmberText, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(20.dp))

                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Server URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text("Device name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = pairCode,
                    onValueChange = { pairCode = it },
                    label = { Text("Pair code (e.g. ABCD-EFGH)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        enabled = !controller.busy && pairCode.isNotBlank() && serverUrl.isNotBlank(),
                        onClick = {
                            error = null
                            info = null
                            controller.scope.launch {
                                val err = controller.pair(serverUrl, pairCode, deviceName)
                                if (err != null) error = err else info = "Paired successfully"
                            }
                        },
                    ) {
                        Text(if (controller.busy) "Pairing…" else "Pair device")
                    }
                    if (controller.busy) CircularProgressIndicator(modifier = Modifier.height(22.dp).width(22.dp), strokeWidth = 2.dp)
                }

                error?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                }
                info?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, color = AccentTeal, style = MaterialTheme.typography.bodySmall)
                }

                Spacer(Modifier.height(18.dp))
                Text(
                    "Where do I get a pair code?\n" +
                        "On the server admin console, sign in and open Devices → Generate pair code " +
                        "(POST /api/admin/devices/pair-code). The code is valid for 10 minutes. " +
                        "The device token is stored in ~/.open-note-canvas/desktop-config.json.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Local-first: the library is kept in ~/.open-note-canvas/desktop.db and keeps working offline.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText,
                )
            }
        }
    }
}
