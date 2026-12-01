package com.eveninterface.sdk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Discovery helpers for locating and launching the installed Interface Connect service.
 */
object ConnectDiscovery {

    data class ConnectInstallation(
        val installed: Boolean,
        val versionName: String? = null,
        val versionCode: Long? = null,
        val serviceComponent: ComponentName? = null,
    )

    fun serviceIntent(): Intent = Intent(InterfaceSdkInfo.CONNECT_ACTION).apply {
        setPackage(InterfaceSdkInfo.CONNECT_PACKAGE)
    }

    fun inspectInstallation(context: Context): ConnectInstallation {
        val pm = context.packageManager
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(InterfaceSdkInfo.CONNECT_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(InterfaceSdkInfo.CONNECT_PACKAGE, 0)
            }
        }.getOrNull() ?: return ConnectInstallation(installed = false)

        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveService(serviceIntent(), PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveService(serviceIntent(), 0)
        }
        val component = resolved?.serviceInfo?.let { ComponentName(it.packageName, it.name) }
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }
        return ConnectInstallation(
            installed = true,
            versionName = pkgInfo.versionName,
            versionCode = code,
            serviceComponent = component,
        )
    }

    fun createOpenConnectIntent(context: Context): Intent? =
        context.packageManager.getLaunchIntentForPackage(InterfaceSdkInfo.CONNECT_PACKAGE)
}
