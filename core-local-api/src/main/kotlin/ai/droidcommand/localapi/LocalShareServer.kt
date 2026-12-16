package ai.droidcommand.localapi

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.Semaphore

/**
 * Tiny HTTP/1.1 loopback server. Android does not ship `com.sun.net.httpserver`, so this is a
 * `ServerSocket` bound to 127.0.0.1 only. Up to [MAX_CONNECTIONS] connections are read at once;
 * beyond that a caller gets 503 and the connection is closed. The handler's one-completion gate
 * still turns a second concurrent completion into 429.
 *
 * Everything before the handler's token check is bounded: the request line ([MAX_LINE_BYTES]),
 * the header count ([MAX_HEADERS]) and their total size ([MAX_HEADER_BYTES]), and the whole read
 * of one request ([REQUEST_DEADLINE_MS]), so a caller without a token cannot hold threads or
 * memory by sending slowly or without end.
 */
class LocalShareServer(
    private val handler: LocalShareHandler,
    private val limits: LocalShareLimits = LocalShareLimits(),
    private val bindAddress: InetAddress = LocalShareBind.loopback(),
    private val requestedPort: Int = 0,
    private val maxConnections: Int = MAX_CONNECTIONS,
    private val requestDeadlineMs: Long = REQUEST_DEADLINE_MS,
) {
    private val lock = Any()
    private val slots = Semaphore(maxConnections)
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
            if (!slots.tryAcquire()) {
                refuseBusy(client)
                continue
            }
            try {
                Thread({ serveAndRelease(client) }, "local-share-conn").apply {
                    isDaemon = true
                    start()
                }
            } catch (_: Throwable) {
                slots.release()
                runCatching { client.close() }
            }
        }
    }

    private fun serveAndRelease(client: Socket) {
        try {
            serve(client)
        } finally {
            slots.release()
        }
    }

    private fun serve(client: Socket) {
        client.use { socket ->
            try {
                socket.soTimeout = READ_TIMEOUT_MS
                val remote = socket.inetAddress
                val loopback = remote != null && remote.isLoopbackAddress
                val input = BufferedInputStream(DeadlineInputStream(socket, requestDeadlineMs))
                val request = try {
                    readRequest(input, loopback) ?: return
                } catch (_: RequestTooLarge) {
                    writeReply(socket.getOutputStream(), tooLarge())
                    return
                }
                val reply = handler.handle(request)
                writeReply(socket.getOutputStream(), reply)
            } catch (_: Exception) {
                // Drop the connection rather than leak a stack that might hold a bearer token.
            }
        }
    }

    private fun readRequest(input: InputStream, loopback: Boolean): LocalShareHttpRequest? {
        val line = readLine(input, MAX_LINE_BYTES) ?: return null
        val parts = line.split(' ')
        if (parts.size < 2) return null
        val method = parts[0]
        val path = parts[1]
        val headers = linkedMapOf<String, String>()
        var headerCount = 0
        var headerBytes = 0
        while (true) {
            val header = readLine(input, MAX_LINE_BYTES) ?: break
            if (header.isEmpty()) break
            headerCount += 1
            headerBytes += header.length
            if (headerCount > MAX_HEADERS || headerBytes > MAX_HEADER_BYTES) throw RequestTooLarge()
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

    private fun readLine(input: InputStream, maxBytes: Int): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString(Charsets.US_ASCII.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > maxBytes) throw RequestTooLarge()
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

    private fun refuseBusy(client: Socket) {
        client.use { socket ->
            runCatching {
                socket.soTimeout = 1_000
                writeReply(
                    socket.getOutputStream(),
                    LocalShareHttpReply.json(
                        503,
                        "Service Unavailable",
                        LocalShareCodec.errorJson("The on-phone model server is busy. Try again."),
                        mapOf("Retry-After" to "1"),
                    ),
                )
            }
        }
    }

    private fun tooLarge(): LocalShareHttpReply =
        LocalShareHttpReply.json(
            431,
            "Request Header Fields Too Large",
            LocalShareCodec.errorJson("Request line or headers are too large."),
        )

    private class RequestTooLarge : IOException("request line or headers too large")

    /** Fails a read once the whole request has taken longer than [deadlineMs], however slowly it trickles in. */
    private class DeadlineInputStream(private val socket: Socket, deadlineMs: Long) : InputStream() {
        private val input = socket.getInputStream()
        private val deadline = System.nanoTime() + deadlineMs * 1_000_000L

        private fun arm() {
            val leftMs = (deadline - System.nanoTime()) / 1_000_000L
            if (leftMs <= 0) throw SocketTimeoutException("request deadline passed")
            socket.soTimeout = minOf(leftMs, READ_TIMEOUT_MS.toLong()).toInt().coerceAtLeast(1)
        }

        override fun read(): Int {
            arm()
            return input.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            arm()
            return input.read(b, off, len)
        }
    }

    companion object {
        private const val BACKLOG = 16
        private const val READ_TIMEOUT_MS = 15_000
        const val MAX_CONNECTIONS = 8
        const val MAX_LINE_BYTES = 8 * 1024
        const val MAX_HEADERS = 64
        const val MAX_HEADER_BYTES = 16 * 1024
        const val REQUEST_DEADLINE_MS = 30_000L
    }
}
