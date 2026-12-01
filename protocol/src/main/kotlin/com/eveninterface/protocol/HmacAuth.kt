package com.eveninterface.protocol

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Constant-time HMAC-SHA256 challenge-response authentication for local WebSocket pairing.
 */
object HmacAuth {
    private const val HMAC_SHA256 = "HmacSHA256"

    /**
     * Computes lowercase hex HMAC-SHA256 over `"$nonce:$protocolVersion:$clientId"` using [token].
     */
    fun signChallenge(token: String, nonce: String, protocolVersion: String, clientId: String): String {
        val message = "$nonce:$protocolVersion:$clientId"
        val mac = Mac.getInstance(HMAC_SHA256)
        val keySpec = SecretKeySpec(token.toByteArray(StandardCharsets.UTF_8), HMAC_SHA256)
        mac.init(keySpec)
        val digest = mac.doFinal(message.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Verifies [proofHex] in constant time against the expected HMAC-SHA256 signature.
     */
    fun verifyChallenge(
        token: String,
        nonce: String,
        protocolVersion: String,
        clientId: String,
        proofHex: String,
    ): Boolean {
        if (token.isBlank() || nonce.isBlank() || proofHex.isBlank()) return false
        val expected = signChallenge(token, nonce, protocolVersion, clientId)
            .toByteArray(StandardCharsets.US_ASCII)
        val actual = proofHex.trim().lowercase().toByteArray(StandardCharsets.US_ASCII)
        return MessageDigest.isEqual(expected, actual)
    }
}
