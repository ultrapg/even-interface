package com.eveninterface.protocol

/**
 * Semantic versioning constants and negotiation rules for the Interface Protocol.
 */
object ProtocolVersion {
    const val CURRENT = "1.0"
    const val MIN_SUPPORTED = "1.0"
    const val IPC_VERSION = 1
    const val DEFAULT_LINK_PORT = 17420
    const val LINK_PATH = "/v1/link"
    const val HEALTH_PATH = "/v1/health"

    /**
     * Parses a `major.minor` string into (major, minor). Returns null if malformed.
     */
    fun parse(version: String): Pair<Int, Int>? {
        val parts = version.trim().split('.')
        if (parts.size < 2) return null
        val major = parts[0].toIntOrNull() ?: return null
        val minor = parts[1].toIntOrNull() ?: return null
        if (major < 0 || minor < 0) return null
        return major to minor
    }

    /**
     * Returns true if [remoteVersion] is wire-compatible with [CURRENT] and >= [MIN_SUPPORTED].
     */
    fun isCompatible(remoteVersion: String): Boolean {
        val current = parse(CURRENT) ?: return false
        val min = parse(MIN_SUPPORTED) ?: return false
        val remote = parse(remoteVersion) ?: return false
        if (remote.first != current.first) return false
        return remote.second >= min.second
    }

    /**
     * Negotiates the highest mutually supported protocol version, or null if incompatible.
     */
    fun negotiate(remoteVersion: String): String? {
        if (!isCompatible(remoteVersion)) return null
        val current = parse(CURRENT) ?: return null
        val remote = parse(remoteVersion) ?: return null
        val negotiatedMinor = minOf(current.second, remote.second)
        return "${current.first}.$negotiatedMinor"
    }
}
