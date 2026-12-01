package com.eveninterface.connect.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.eveninterface.connect.MainActivity
import com.eveninterface.protocol.LinkConnectionPhase

class NotificationController(private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        ensureChannels()
    }

    fun ensureChannels() {
        val statusChannel = NotificationChannel(
            CHANNEL_SERVICE,
            "Interface Connect Bridge",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Persistent status of the local Even Realities bridge service."
        }
        val micChannel = NotificationChannel(
            CHANNEL_MIC,
            "Active Glasses Microphone",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Visible alert whenever an application or diagnostic test streams microphone audio."
        }
        manager.createNotificationChannel(statusChannel)
        manager.createNotificationChannel(micChannel)
    }

    fun buildServiceNotification(
        phase: LinkConnectionPhase,
        activeAppName: String?,
        micOwnerName: String?,
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = when {
            micOwnerName != null -> "Glasses Mic Active — $micOwnerName"
            phase == LinkConnectionPhase.CONNECTED -> "Connected to Interface Link"
            phase == LinkConnectionPhase.RECONNECTING -> "Reconnecting to Interface Link"
            else -> "Waiting for Interface Link"
        }

        val text = buildString {
            append(if (activeAppName != null) "Active app: $activeAppName" else "No active glasses app")
            if (micOwnerName != null) append(" • Tap Stop Mic to mute immediately")
        }

        val builder = NotificationCompat.Builder(
            context,
            if (micOwnerName != null) CHANNEL_MIC else CHANNEL_SERVICE,
        )
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(micOwnerName == null)

        if (micOwnerName != null) {
            val stopMicIntent = PendingIntent.getBroadcast(
                context,
                1,
                Intent(ACTION_STOP_MIC).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(android.R.drawable.ic_media_pause, "Stop Mic", stopMicIntent)
        } else {
            val stopServiceIntent = PendingIntent.getBroadcast(
                context,
                2,
                Intent(ACTION_STOP_SERVICE).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Service", stopServiceIntent)
        }

        return builder.build()
    }

    fun updateNotification(
        phase: LinkConnectionPhase,
        activeAppName: String?,
        micOwnerName: String?,
    ) {
        manager.notify(NOTIFICATION_ID, buildServiceNotification(phase, activeAppName, micOwnerName))
    }

    companion object {
        const val CHANNEL_SERVICE = "interface_connect_service"
        const val CHANNEL_MIC = "interface_connect_mic"
        const val NOTIFICATION_ID = 1742
        const val ACTION_STOP_MIC = "com.eveninterface.connect.ACTION_STOP_MIC"
        const val ACTION_STOP_SERVICE = "com.eveninterface.connect.ACTION_STOP_SERVICE"
    }
}
