package com.eveninterface.connect.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.eveninterface.connect.BuildConfig
import com.eveninterface.protocol.ProtocolVersion
import com.eveninterface.sdk.InterfaceSdkInfo

@Composable
fun SettingsScreen(
    currentPort: Int,
    logs: List<String>,
    onUpdatePort: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var portInput by remember(currentPort) { mutableStateOf(currentPort.toString()) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SectionHeader("Local Bridge Configuration")
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = portInput,
                    onValueChange = { portInput = it.filter(Char::isDigit).take(5) },
                    label = { Text("Loopback Port") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        portInput.toIntOrNull()?.let { onUpdatePort(it) }
                    },
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text("Apply")
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Binds strictly to 127.0.0.1. Default port 17420 matches Interface Link's manifest whitelist.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
        SectionHeader("Versions & Compatibility")

        ListItem(
            headlineContent = { Text("Interface Connect") },
            supportingContent = { Text("v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})") },
        )
        ListItem(
            headlineContent = { Text("Interface Protocol & IPC") },
            supportingContent = { Text("Protocol v${ProtocolVersion.CURRENT} • IPC v${ProtocolVersion.IPC_VERSION} • SDK v${InterfaceSdkInfo.SDK_VERSION}") },
        )

        HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
        SectionHeader("Troubleshooting")

        ListItem(
            headlineContent = { Text("Connection Checklist") },
            supportingContent = {
                Text(
                    "1. Keep Interface Connect running (foreground notification visible).\n" +
                        "2. Open Even Realities app -> Even Hub -> Interface Link.\n" +
                        "3. Paste the Pairing Token from Overview and tap Save & Connect.\n" +
                        "4. Approve third-party Android apps in the Apps tab before opening sessions.",
                )
            },
        )

        HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
        SectionHeader("Live Bridge Log (${logs.size})")

        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (logs.isEmpty()) {
                Text("No log entries yet.", style = MaterialTheme.typography.bodySmall)
            } else {
                logs.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }
    }
}
