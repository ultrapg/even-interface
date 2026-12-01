package com.eveninterface.connect.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.eveninterface.connect.core.RegisteredAppRecord
import com.eveninterface.protocol.AuthorizationStatus
import com.eveninterface.protocol.PermissionScope
import com.eveninterface.protocol.SessionStateModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppsScreen(
    apps: List<RegisteredAppRecord>,
    activeSessions: List<SessionStateModel>,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
    onRevoke: (String) -> Unit,
    onTogglePermission: (String, PermissionScope, Boolean) -> Unit,
    onActivateSession: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pending = apps.filter { it.status == AuthorizationStatus.PENDING || it.pendingPermissions.isNotEmpty() }
    val others = apps.filter { it.status != AuthorizationStatus.PENDING }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        if (pending.isNotEmpty()) {
            SectionHeader("Pending Authorization")
            pending.forEach { app ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(app.displayName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${app.packageName} • SDK ${app.sdkVersion}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = "Cert SHA-256: ${app.signingCertSha256.take(16)}…",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        if (app.pendingPermissions.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Requested: ${app.pendingPermissions.joinToString(", ")}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onApprove(app.packageName) }) {
                                Text("Approve")
                            }
                            OutlinedButton(onClick = { onDeny(app.packageName) }) {
                                Text("Deny")
                            }
                        }
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
        }

        SectionHeader("Registered Android Applications (${apps.size})")

        if (others.isEmpty() && pending.isEmpty()) {
            ListItem(
                headlineContent = { Text("No Android applications registered") },
                supportingContent = {
                    Text("Launch an app built with Interface SDK (or any of the 4 example apps) to authorize it here.")
                },
            )
        }

        others.forEach { app ->
            val activeSession = activeSessions.firstOrNull { it.packageName == app.packageName }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.displayName, style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = app.packageName,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = buildString {
                                append("Status: ${app.status.name}")
                                if (activeSession != null) {
                                    append(" • Session ${activeSession.state.name}")
                                    if (activeSession.ownsDisplay) append(" (Display)")
                                    if (activeSession.ownsMicrophone) append(" (Mic)")
                                }
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row {
                        if (app.status == AuthorizationStatus.AUTHORIZED && activeSession != null && !activeSession.ownsDisplay) {
                            TextButton(onClick = { onActivateSession(app.packageName) }) {
                                Text("Show")
                            }
                        }
                        if (app.status == AuthorizationStatus.AUTHORIZED) {
                            TextButton(onClick = { onRevoke(app.packageName) }) {
                                Text("Revoke")
                            }
                        } else {
                            TextButton(onClick = { onApprove(app.packageName) }) {
                                Text("Allow")
                            }
                        }
                    }
                }

                if (app.status == AuthorizationStatus.AUTHORIZED) {
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PermissionScope.entries.forEach { scope ->
                            val granted = app.grantedPermissions.contains(scope)
                            FilterChip(
                                selected = granted,
                                onClick = { onTogglePermission(app.packageName, scope, !granted) },
                                label = { Text(scope.name.lowercase().replace('_', ' ')) },
                            )
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}
