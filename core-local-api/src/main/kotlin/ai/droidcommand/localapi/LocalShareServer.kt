package ai.droidcommand.localapi

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException

/**
 * Tiny HTTP/1.1 loopback server. Android does not ship `com.sun.net.httpserver`, so this is a
 * `ServerSocket` bound to 127.0.0.1 only. One connection at a time is enough for the one-request
 * gate; extra connections still get a fair HTTP reply (often 429).
 */
class LocalShareServer(
    private val handler: LocalShareHandler,
    private val limits: LocalShareLimits = LocalShareLimits(),
    private val bindAddress: InetAddress = LocalShareBind.loopback(),
    private val requestedPort: Int = 0,
) {
    private val lock = Any()
    private var server: ServerSocket? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    val boundPort: Int
        get() = synchronized(lock) { server?.localPort ?: 0 }

    val boundHost: String
        get() = LocalShareBind.HOST

    fun baseUrl(): String = "http://$boundHost:$boundPort"

    fun start() {
        synchronized(lock) {
            if (running) return
            val address = LocalShareBind.requireLoopback(bindAddress)
            val port = LocalShareBind.requirePort(requestedPort)
            val socket = ServerSocket(port, BACKLOG, address)
            if (!socket.inetAddress.isLoopbackAddress) {
                socket.close()
                error("Refusing to listen on ${socket.inetAddress.hostAddress}")
            }
            server = socket
            running = true
            thread = Thread({ acceptLoop(socket) }, "local-share-http").also {
                it.isDaemon = true
                it.start()
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            running = false
            runCatching { server?.close() }
            server = null
            thread?.interrupt()
            thread = null
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (_: SocketException) {
                break
            } catch (_: Exception) {
                if (!running) break else continue
            }
            Thread({ serve(client) }, "local-share-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun serve(client: Socket) {
        client.use { socket ->
            try {
                socket.soTimeout = 15_000
                val remote = socket.inetAddress
                val loopback = remote != null && remote.isLoopbackAddress
                val request = readRequest(socket.getInputStream(), loopback) ?: return
                val reply = handler.handle(request)
                writeReply(socket.getOutputStream(), reply)
            } catch (_: Exception) {
                // Drop the connection rather than leak a stack that might hold a bearer token.
            }
        }
    }

    private fun readRequest(input: InputStream, loopback: Boolean): LocalShareHttpRequest? {
        val line = readLine(input) ?: return null
        val parts = line.split(' ')
        if (parts.size < 2) return null
        val method = parts[0]
        val path = parts[1]
        val headers = linkedMapOf<String, String>()
        while (true) {
            val header = readLine(input) ?: break
            if (header.isEmpty()) break
            val colon = header.indexOf(':')
            if (colon <= 0) continue
            val name = header.substring(0, colon).trim().lowercase()
            val value = header.substring(colon + 1).trim()
            headers[name] = value
        }
        val declared = headers["content-length"]?.toIntOrNull() ?: 0
        if (declared < 0) return null
        val toRead = minOf(declared, limits.maxBodyBytes + 1)
        val body = readExact(input, toRead)
        return LocalShareHttpRequest(
            method = method,
            path = path,
            headers = headers,
            body = body,
            remoteLoopback = loopback,
        )
    }

    private fun writeReply(output: OutputStream, reply: LocalShareHttpReply) {
        val buffered = BufferedOutputStream(output)
        val streaming = reply.sseChunks != null
        val extra = buildString {
            append("HTTP/1.1 ${reply.status} ${reply.reason}\r\n")
            append("Content-Type: ${reply.contentType}\r\n")
            append("Connection: close\r\n")
            append("Cache-Control: no-store\r\n")
            if (!streaming) append("Content-Length: ${reply.body.size}\r\n")
            for ((name, value) in reply.extraHeaders) {
                append("$name: $value\r\n")
            }
            append("\r\n")
        }
        buffered.write(extra.toByteArray(Charsets.US_ASCII))
        if (streaming) {
            for (chunk in reply.sseChunks.orEmpty()) {
                buffered.write(chunk.toByteArray(Charsets.UTF_8))
                buffered.flush()
            }
        } else {
            buffered.write(reply.body)
        }
        buffered.flush()
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString(Charsets.US_ASCII.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString(Charsets.US_ASCII.name())
    }

    private fun readExact(input: InputStream, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val out = ByteArray(length)
        var n = 0
        while (n < length) {
            val r = input.read(out, n, length - n)
            if (r < 0) return out.copyOf(n)
            n += r
        }
        return out
    }

    companion object {
        private const val BACKLOG = 16
    }
}
