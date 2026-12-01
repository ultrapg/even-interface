package com.eveninterface.connect.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.eveninterface.connect.InterfaceConnectApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? InterfaceConnectApp ?: return
        when (intent.action) {
            NotificationController.ACTION_STOP_MIC -> {
                CoroutineScope(Dispatchers.IO).launch {
                    app.runtime.emergencyStopMic()
                }
            }
            NotificationController.ACTION_STOP_SERVICE -> {
                app.runtime.stopBridge()
                context.stopService(Intent(context, InterfaceConnectService::class.java))
            }
        }
    }
}
