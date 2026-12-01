package com.eveninterface.connect.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.eveninterface.connect.InterfaceConnectApp
import com.eveninterface.protocol.LinkConnectionPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground Android service hosting the Interface Connect IPC binder and loopback bridge.
 */
class InterfaceConnectService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notificationController: NotificationController
    private var observerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as InterfaceConnectApp
        notificationController = NotificationController(this)
        val initialNotification = notificationController.buildServiceNotification(
            phase = app.runtime.linkManager.telemetry.value.phase,
            activeAppName = null,
            micOwnerName = null,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NotificationController.NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NotificationController.NOTIFICATION_ID, initialNotification)
        }

        app.runtime.startBridge()

        observerJob = scope.launch {
            combine(
                app.runtime.linkManager.telemetry,
                app.runtime.sessionCoordinator.activeSessions,
                app.runtime.sessionCoordinator.micOwnerName,
            ) { tel, sessions, micOwner ->
                Triple(tel.phase, sessions.firstOrNull { it.ownsDisplay }?.displayName, micOwner)
            }.collect { (phase, activeName, micOwner) ->
                if (phase != LinkConnectionPhase.STOPPED) {
                    notificationController.updateNotification(phase, activeName, micOwner)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as InterfaceConnectApp
        app.runtime.startBridge()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        val app = application as InterfaceConnectApp
        app.runtime.startBridge()
        return app.runtime.binder
    }

    override fun onDestroy() {
        observerJob?.cancel()
        super.onDestroy()
    }
}
