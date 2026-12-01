package com.eveninterface.connect.bridge

import com.eveninterface.protocol.ProtocolVersion
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin HTTP/1.1 + RFC 6455 WebSocket server bound exclusively to `127.0.0.1`.
 *
 * Serves:
 *  - `GET /v1/health` (and `OPTIONS` preflight) with full CORS + `Access-Control-Allow-Private-Network: true`
 *  - `GET /v1/link` WebSocket upgrade with text, binary, ping/pong, close, and fragmented frame support.
 */
class LocalLinkServer(
    private val port: Int,
    private val listener: Listener,
    private val healthSupplier: () -> String = { """{"status":"ok","protocol":"${ProtocolVersion.CURRENT}"}""" },
) {
    interface Listener {
        fun onPeerConnected(peer: PeerSocket)
        fun onTextMessage(peer: PeerSocket, text: String)
        fun onBinaryMessage(peer: PeerSocket, bytes: ByteArray)
        fun onPeerDisconnected(peer: PeerSocket, reason: String)
    }

    interface PeerSocket {
        val peerId: String
        val remoteAddress: String
        fun sendText(text: String): Boolean
        fun sendBinary(bytes: ByteArray): Boolean
        fun sendPing(payload: ByteArray = ByteArray(0)): Boolean
        fun close(code: Int = 1000, reason: String = "normal")
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptExecutor: ExecutorService? = null
    private var clientExecutor: ExecutorService? = null
    private val activePeers = CopyOnWriteArraySet<SocketPeer>()

    val boundPort: Int
        get() = serverSocket?.localPort ?: port

    val isRunning: Boolean
        get() = running.get()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val loopback = InetAddress.getByName("127.0.0.1")
        val ss = ServerSocket(port, 16, loopback)
        ss.reuseAddress = true
        serverSocket = ss
        acceptExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "InterfaceLinkAccept").apply { isDaemon = true }
        }
        clientExecutor = Executors.newCachedThreadPool { r ->
            Thread(r, "InterfaceLinkClient").apply { isDaemon = true }
        }
        acceptExecutor?.execute { acceptLoop(ss) }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        activePeers.toList().forEach { it.close(1001, "server stopping") }
        activePeers.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptExecutor?.shutdownNow()
        clientExecutor?.shutdownNow()
        acceptExecutor = null
        clientExecutor = null
    }

    fun disconnectAll(code: Int = 4001, reason: String = "disconnected") {
        activePeers.toList().forEach { it.close(code, reason) }
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            try {
                val socket = ss.accept()
                socket.tcpNoDelay = true
                clientExecutor?.execute { handleClient(socket) }
            } catch (_: IOException) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        var upgradedPeer: SocketPeer? = null
        var disconnectReason = "eof"
        try {
            val input = BufferedInputStream(socket.getInputStream(), 16384)
            val output = socket.getOutputStream()

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeHttpError(output, 400, "Bad Request")
                return
            }
            val method = parts[0].uppercase()
            val rawPath = parts[1].substringBefore('?')

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            if (method == "OPTIONS") {
                writeCorsPreflight(output)
                return
            }

            if (rawPath == ProtocolVersion.HEALTH_PATH && method == "GET") {
                val body = healthSupplier().toByteArray(StandardCharsets.UTF_8)
                writeHttpJson(output, 200, "OK", body)
                return
            }

            val upgrade = headers["upgrade"]?.lowercase()
            val wsKey = headers["sec-websocket-key"]
            if (rawPath != ProtocolVersion.LINK_PATH || method != "GET" || upgrade != "websocket" || wsKey.isNullOrBlank()) {
                writeHttpError(output, 404, "Not Found")
                return
            }

            val acceptKey = computeWebSocketAccept(wsKey)
            val handshake = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: ").append(acceptKey).append("\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Access-Control-Allow-Private-Network: true\r\n")
                append("\r\n")
            }
            output.write(handshake.toByteArray(StandardCharsets.US_ASCII))
            output.flush()

            val peer = SocketPeer(
                peerId = UUID.randomUUID().toString(),
                remoteAddress = "${socket.inetAddress.hostAddress}:${socket.port}",
                socket = socket,
                output = output,
            )
            upgradedPeer = peer
            activePeers.add(peer)
            listener.onPeerConnected(peer)

            readWebSocketLoop(input, peer)
        } catch (e: Exception) {
            disconnectReason = e.message ?: e.javaClass.simpleName
        } finally {
            if (upgradedPeer != null) {
                activePeers.remove(upgradedPeer)
                upgradedPeer.markClosed()
                listener.onPeerDisconnected(upgradedPeer, disconnectReason)
            }
            runCatching { socket.close() }
        }
    }

    private fun readWebSocketLoop(input: InputStream, peer: SocketPeer) {
        var fragmentedOpcode = -1
        val fragmentBuffer = ByteArrayOutputStream()

        while (running.get() && !peer.isClosed) {
            val b0 = input.read()
            if (b0 < 0) return
            val b1 = input.read()
            if (b1 < 0) return

            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()

            if (len == 126L) {
                val lenBytes = readExact(input, 2)
                len = (((lenBytes[0].toInt() and 0xFF) shl 8) or (lenBytes[1].toInt() and 0xFF)).toLong()
            } else if (len == 127L) {
                val lenBytes = readExact(input, 8)
                len = ByteBuffer.wrap(lenBytes).long
            }

            if (len < 0 || len > 4 * 1024 * 1024) {
                peer.close(1009, "message too big")
                return
            }

            val maskKey = if (masked) readExact(input, 4) else null
            val payload = readExact(input, len.toInt())
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                }
            }

            when (opcode) {
                0x8 -> { // Close
                    peer.sendFrame(0x8, payload.copyOf(minOf(payload.size, 2)))
                    peer.markClosed()
                    return
                }
                0x9 -> { // Ping
                    peer.sendFrame(0xA, payload)
                }
                0xA -> { // Pong (ignored; app-level ping/pong handles RTT)
                }
                0x1, 0x2 -> { // Text or Binary
                    if (fin) {
                        dispatchPayload(peer, opcode, payload)
                    } else {
                        fragmentedOpcode = opcode
                        fragmentBuffer.reset()
                        fragmentBuffer.write(payload)
                    }
                }
                0x0 -> { // Continuation
                    if (fragmentedOpcode == -1) {
                        peer.close(1002, "unexpected continuation")
                        return
                    }
                    fragmentBuffer.write(payload)
                    if (fin) {
                        val full = fragmentBuffer.toByteArray()
                        val op = fragmentedOpcode
                        fragmentedOpcode = -1
                        fragmentBuffer.reset()
                        dispatchPayload(peer, op, full)
                    }
                }
                else -> {
                    peer.close(1002, "unsupported opcode $opcode")
                    return
                }
            }
        }
    }

    private fun dispatchPayload(peer: SocketPeer, opcode: Int, payload: ByteArray) {
        if (opcode == 0x1) {
            listener.onTextMessage(peer, String(payload, StandardCharsets.UTF_8))
        } else if (opcode == 0x2) {
            listener.onBinaryMessage(peer, payload)
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        var prevCr = false
        while (true) {
            val ch = input.read()
            if (ch < 0) return if (sb.isEmpty()) null else sb.toString()
            if (ch == '\n'.code) {
                if (prevCr && sb.isNotEmpty()) sb.setLength(sb.length - 1)
                return sb.toString()
            }
            prevCr = ch == '\r'.code
            sb.append(ch.toChar())
            if (sb.length > 8192) throw IOException("Header line too long")
        }
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = input.read(buf, off, count - off)
            if (n < 0) throw EOFException("Unexpected EOF")
            off += n
        }
        return buf
    }

    private fun computeWebSocketAccept(key: String): String {
        val magic = "${key.trim()}258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        val sha1 = MessageDigest.getInstance("SHA-1").digest(magic.toByteArray(StandardCharsets.US_ASCII))
        return Base64.getEncoder().encodeToString(sha1)
    }

    private fun writeCorsPreflight(output: OutputStream) {
        val resp = buildString {
            append("HTTP/1.1 204 No Content\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type, Authorization\r\n")
            append("Access-Control-Allow-Private-Network: true\r\n")
            append("Access-Control-Max-Age: 86400\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(resp.toByteArray(StandardCharsets.US_ASCII))
        output.flush()
    }

    private fun writeHttpJson(output: OutputStream, status: Int, reason: String, body: ByteArray) {
        val headers = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Private-Network: true\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    private fun writeHttpError(output: OutputStream, status: Int, reason: String) {
        val body = """{"error":"$reason"}""".toByteArray(StandardCharsets.UTF_8)
        writeHttpJson(output, status, reason, body)
    }

    class SocketPeer(
        override val peerId: String,
        override val remoteAddress: String,
        private val socket: Socket,
        private val output: OutputStream,
    ) : PeerSocket {
        private val writeLock = Any()
        private val closed = AtomicBoolean(false)

        val isClosed: Boolean
            get() = closed.get() || socket.isClosed

        fun markClosed() {
            closed.set(true)
        }

        override fun sendText(text: String): Boolean =
            sendFrame(0x1, text.toByteArray(StandardCharsets.UTF_8))

        override fun sendBinary(bytes: ByteArray): Boolean =
            sendFrame(0x2, bytes)

        override fun sendPing(payload: ByteArray): Boolean =
            sendFrame(0x9, payload)

        override fun close(code: Int, reason: String) {
            if (!closed.compareAndSet(false, true)) return
            val reasonBytes = reason.toByteArray(StandardCharsets.UTF_8)
            val payload = ByteArray(2 + minOf(reasonBytes.size, 123))
            payload[0] = ((code ushr 8) and 0xFF).toByte()
            payload[1] = (code and 0xFF).toByte()
            System.arraycopy(reasonBytes, 0, payload, 2, payload.size - 2)
            runCatching {
                synchronized(writeLock) {
                    writeFrameRaw(0x8, payload)
                }
            }
            runCatching { socket.close() }
        }

        internal fun sendFrame(opcode: Int, payload: ByteArray): Boolean {
            if (isClosed) return false
            return try {
                synchronized(writeLock) {
                    if (isClosed) return false
                    writeFrameRaw(opcode, payload)
                }
                true
            } catch (_: IOException) {
                closed.set(true)
                false
            }
        }

        private fun writeFrameRaw(opcode: Int, payload: ByteArray) {
            val len = payload.size
            val header = when {
                len <= 125 -> byteArrayOf(
                    (0x80 or (opcode and 0x0F)).toByte(),
                    len.toByte(),
                )
                len <= 65535 -> byteArrayOf(
                    (0x80 or (opcode and 0x0F)).toByte(),
                    126.toByte(),
                    ((len ushr 8) and 0xFF).toByte(),
                    (len and 0xFF).toByte(),
                )
                else -> ByteBuffer.allocate(10).apply {
                    put((0x80 or (opcode and 0x0F)).toByte())
                    put(127.toByte())
                    putLong(len.toLong())
                }.array()
            }
            output.write(header)
            if (len > 0) output.write(payload)
            output.flush()
        }
    }
}
