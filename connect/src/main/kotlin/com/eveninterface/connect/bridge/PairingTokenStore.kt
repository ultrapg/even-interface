package com.eveninterface.connect.bridge

import android.content.Context
import com.eveninterface.protocol.ProtocolVersion
import java.security.SecureRandom

/**
 * Generates and persists the local WebSocket pairing secret and bridge port in app-private storage.
 */
class PairingTokenStore(
    context: Context?,
    private val initialInMemoryToken: String? = null,
) {
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val random = SecureRandom()

    @Volatile
    private var cachedToken: String = loadOrCreateToken()

    @Volatile
    private var cachedPort: Int = prefs?.getInt(KEY_PORT, ProtocolVersion.DEFAULT_LINK_PORT)
        ?: ProtocolVersion.DEFAULT_LINK_PORT

    fun getToken(): String = cachedToken

    fun getPort(): Int = cachedPort

    fun setPort(port: Int) {
        val valid = port.coerceIn(1024, 65535)
        cachedPort = valid
        prefs?.edit()?.putInt(KEY_PORT, valid)?.apply()
    }

    fun rotateToken(): String {
        val next = generateToken()
        cachedToken = next
        prefs?.edit()?.putString(KEY_TOKEN, next)?.apply()
        return next
    }

    /** Short human-readable fingerprint for UI confirmation without exposing full secret. */
    fun tokenFingerprint(): String {
        val t = cachedToken
        return if (t.length >= 8) "${t.take(4)}…${t.takeLast(4)}" else "****"
    }

    private fun loadOrCreateToken(): String {
        if (!initialInMemoryToken.isNullOrBlank()) return initialInMemoryToken
        val existing = prefs?.getString(KEY_TOKEN, null)
        if (!existing.isNullOrBlank()) return existing
        val fresh = generateToken()
        prefs?.edit()?.putString(KEY_TOKEN, fresh)?.apply()
        return fresh
    }

    private fun generateToken(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val PREFS_NAME = "interface_connect_pairing"
        private const val KEY_TOKEN = "pairing_token_v1"
        private const val KEY_PORT = "link_port_v1"
    }
}
