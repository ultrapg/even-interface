package com.eveninterface.connect.core

import android.content.Context
import com.eveninterface.protocol.AppMetadataModel
import com.eveninterface.protocol.AuthorizationStatus
import com.eveninterface.protocol.PermissionScope
import com.eveninterface.protocol.ProtocolJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class RegisteredAppRecord(
    val packageName: String,
    val displayName: String,
    val sdkVersion: String,
    val appVersion: String,
    val signingCertSha256: String,
    val status: AuthorizationStatus = AuthorizationStatus.PENDING,
    val grantedPermissions: Set<PermissionScope> = emptySet(),
    val pendingPermissions: Set<PermissionScope> = emptySet(),
    val registeredAtMs: Long = System.currentTimeMillis(),
    val lastSeenAtMs: Long = System.currentTimeMillis(),
) {
    fun toAppMetadata() = AppMetadataModel(
        packageName = packageName,
        displayName = displayName,
        sdkVersion = sdkVersion,
        appVersion = appVersion,
    )
}

/**
 * Thread-safe persistent repository of registered third-party Android applications
 * and their explicit per-app authorization and permission state.
 */
class AppRegistryRepository(context: Context?) {
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val records = LinkedHashMap<String, RegisteredAppRecord>()

    private val _apps = MutableStateFlow<List<RegisteredAppRecord>>(emptyList())
    val apps: StateFlow<List<RegisteredAppRecord>> = _apps.asStateFlow()

    init {
        loadFromPrefs()
    }

    fun get(packageName: String): RegisteredAppRecord? = synchronized(lock) {
        records[packageName]
    }

    fun listAll(): List<RegisteredAppRecord> = synchronized(lock) {
        records.values.toList()
    }

    fun upsert(record: RegisteredAppRecord) {
        synchronized(lock) {
            records[record.packageName] = record
            publishAndSaveLocked()
        }
    }

    fun update(packageName: String, transform: (RegisteredAppRecord) -> RegisteredAppRecord): RegisteredAppRecord? {
        synchronized(lock) {
            val current = records[packageName] ?: return null
            val next = transform(current)
            records[packageName] = next
            publishAndSaveLocked()
            return next
        }
    }

    fun remove(packageName: String) {
        synchronized(lock) {
            records.remove(packageName)
            publishAndSaveLocked()
        }
    }

    private fun publishAndSaveLocked() {
        val snapshot = records.values.toList()
        _apps.value = snapshot
        prefs?.edit()?.putString(KEY_RECORDS, ProtocolJson.codec.encodeToString(snapshot))?.apply()
    }

    private fun loadFromPrefs() {
        val raw = prefs?.getString(KEY_RECORDS, null) ?: return
        val list = runCatching {
            ProtocolJson.codec.decodeFromString<List<RegisteredAppRecord>>(raw)
        }.getOrNull() ?: return
        synchronized(lock) {
            records.clear()
            list.forEach { records[it.packageName] = it }
            _apps.value = records.values.toList()
        }
    }

    companion object {
        private const val PREFS_NAME = "interface_connect_apps"
        private const val KEY_RECORDS = "registered_apps_v1"
    }
}
