package com.eveninterface.connect

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.eveninterface.connect.service.InterfaceConnectService
import com.eveninterface.connect.ui.AppsScreen
import com.eveninterface.connect.ui.DiagnosticsScreen
import com.eveninterface.connect.ui.OverviewScreen
import com.eveninterface.connect.ui.SettingsScreen
import com.eveninterface.connect.ui.theme.InterfaceConnectTheme
import com.eveninterface.protocol.AuthorizationStatus
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Service works regardless; notification visibility is best-effort on Android 13+ */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ensureBridgeServiceStarted()
        requestNotificationPermissionIfNeeded()

        val runtime = (application as InterfaceConnectApp).runtime
        setContent {
            InterfaceConnectTheme {
                InterfaceConnectHome(
                    runtime = runtime,
                    onStartService = ::ensureBridgeServiceStarted,
                    onStopService = {
                        runtime.stopBridge()
                        stopService(Intent(this, InterfaceConnectService::class.java))
                    },
                )
            }
        }
    }

    private fun ensureBridgeServiceStarted() {
        val intent = Intent(this, InterfaceConnectService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InterfaceConnectHome(
    runtime: ConnectRuntime,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }

    val telemetry by runtime.linkManager.telemetry.collectAsState()
    val deviceInfo by runtime.linkManager.deviceInfo.collectAsState()
    val activeSessions by runtime.sessionCoordinator.activeSessions.collectAsState()
    val micOwnerName by runtime.sessionCoordinator.micOwnerName.collectAsState()
    val apps by runtime.appRegistry.apps.collectAsState()
    val diagResults by runtime.diagnosticsEngine.results.collectAsState()
    val runningAll by runtime.diagnosticsEngine.isRunningAll.collectAsState()
    val micMetrics by runtime.diagnosticsEngine.liveMicMetrics.collectAsState()
    val recentInputs by runtime.diagnosticsEngine.recentInputEvents.collectAsState()
    val imuActive by runtime.diagnosticsEngine.imuMonitorActive.collectAsState()
    val latestImu by runtime.diagnosticsEngine.latestImuSample.collectAsState()
    val logs by runtime.logs.collectAsState()

    var tokenState by remember { mutableStateOf(runtime.tokenStore.getToken()) }
    var fingerprintState by remember { mutableStateOf(runtime.tokenStore.tokenFingerprint()) }

    val pendingCount = apps.count { it.status == AuthorizationStatus.PENDING || it.pendingPermissions.isNotEmpty() }
    val titles = listOf("Interface Connect", "Authorized Apps", "Diagnostics", "Settings")

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(titles[selectedTab]) })
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Outlined.Home, contentDescription = "Overview") },
                    label = { Text("Overview") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (pendingCount > 0) Badge { Text(pendingCount.toString()) }
                            },
                        ) {
                            Icon(Icons.Outlined.Apps, contentDescription = "Apps")
                        }
                    },
                    label = { Text("Apps") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Outlined.BugReport, contentDescription = "Diagnostics") },
                    label = { Text("Diagnostics") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Outlined.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") },
                )
            }
        },
    ) { innerPadding ->
        val mod = Modifier.padding(innerPadding)
        when (selectedTab) {
            0 -> OverviewScreen(
                telemetry = telemetry,
                deviceInfo = deviceInfo,
                activeSessions = activeSessions,
                micOwnerName = micOwnerName,
                pairingToken = tokenState,
                tokenFingerprint = fingerprintState,
                onStartService = onStartService,
                onStopService = onStopService,
                onRotateToken = {
                    tokenState = runtime.rotatePairingToken()
                    fingerprintState = runtime.tokenStore.tokenFingerprint()
                },
                onStopMic = { scope.launch { runtime.emergencyStopMic() } },
                onReturnLauncher = { runtime.sessionCoordinator.returnToLauncher() },
                modifier = mod,
            )
            1 -> AppsScreen(
                apps = apps,
                activeSessions = activeSessions,
                onApprove = { pkg -> runtime.authManager.approveApp(pkg, grantPendingPermissions = true) },
                onDeny = { pkg -> runtime.authManager.denyApp(pkg) },
                onRevoke = { pkg -> runtime.authManager.revokeApp(pkg) },
                onTogglePermission = { pkg, perm, granted ->
                    runtime.authManager.setPermissionGranted(pkg, perm, granted)
                },
                onActivateSession = { pkg -> runtime.sessionCoordinator.activateAppByPackage(pkg) },
                modifier = mod,
            )
            2 -> DiagnosticsScreen(
                results = diagResults,
                isRunningAll = runningAll,
                micMetrics = micMetrics,
                recentInputs = recentInputs,
                imuActive = imuActive,
                latestImu = latestImu,
                onRunAll = { scope.launch { runtime.diagnosticsEngine.runAllTests() } },
                onRunSingle = { id -> scope.launch { runtime.diagnosticsEngine.runSingleTest(id) } },
                onStartMicTest = { scope.launch { runtime.diagnosticsEngine.startExplicitMicrophoneTest() } },
                onStopMicTest = { scope.launch { runtime.diagnosticsEngine.stopExplicitMicrophoneTest() } },
                onToggleImuMonitor = { enabled ->
                    scope.launch { runtime.diagnosticsEngine.setImuMonitorEnabled(enabled) }
                },
                exportReportJson = { runtime.diagnosticsEngine.exportSanitizedReportJson() },
                modifier = mod,
            )
            3 -> SettingsScreen(
                currentPort = telemetry.port,
                logs = logs,
                onUpdatePort = { port -> runtime.updatePort(port) },
                modifier = mod,
            )
        }
    }
}
