package ai.droidcommand.screen.agentbridge

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest

/**
 * The MCP endpoint `POST /mcp` on 127.0.0.1 only. Android has no `com.sun.net.httpserver`, so this is a small
 * HTTP/1.1 reader over a [ServerSocket], one thread per connection, `Connection: close` on every answer.
 *
 * Who may call: a request must carry `Authorization: Bearer <token>` matching [token] (compared in constant time).
 * Any app on the phone can open a loopback socket, so the token is the boundary; the owner hands it to Claude Code
 * themselves. Dock mode has a second key that the owner gives their dock computer; that computer reaches this port
 * only through `adb forward`. A request with an `Origin` header, or a `Host` other than this loopback address, is refused, so a web
 * page in a browser on the phone cannot reach it through DNS rebinding (the MCP transport rules ask for this).
 */
class PhoneMcpHttpServer(
    private val protocol: PhoneMcpProtocol,
    private val token: () -> String,
    private val port: Int = DEFAULT_PORT,
    /** Dock mode's own protocol, reached only with [dockToken]. Both keys use the same loopback port. */
    private val dockProtocol: PhoneMcpProtocol? = null,
    private val dockToken: () -> String = { "" },
) {
    private val lock = Any()
    private var socket: ServerSocket? = null

    @Volatile
    private var running = false

    val boundPort: Int get() = synchronized(lock) { socket?.localPort ?: 0 }

    fun isRunning(): Boolean = running

    fun start() {
        synchronized(lock) {
            if (running) return
            val s = ServerSocket(port, BACKLOG, InetAddress.getByName(HOST))
            check(s.inetAddress.isLoopbackAddress) { "refusing to listen off loopback" }
            socket = s
            running = true
            Thread({ acceptLoop(s) }, "phone-mcp-http").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            running = false
            runCatching { socket?.close() }
            socket = null
        }
    }

    private fun acceptLoop(s: ServerSocket) {
        while (running) {
            val client = try {
                s.accept()
            } catch (_: SocketException) {
                break
            } catch (_: Exception) {
                if (running) continue else break
            }
            // Nothing a caller sends may take the app down with it: a connection thread swallows everything.
            Thread({ runCatching { serve(client) } }, "phone-mcp-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun serve(client: Socket) {
        client.use { c ->
            c.soTimeout = READ_TIMEOUT_MS
            val out = c.getOutputStream()
            val request = try {
                readRequest(BufferedInputStream(c.getInputStream()))
            } catch (e: TooLarge) {
                return write(out, 413, null)
            } catch (_: Exception) {
                return write(out, 400, null)
            } ?: return
            write(out, answer(request))
        }
    }

    internal fun answer(r: HttpRequest): McpHttpReply {
        if (r.path.substringBefore('?') != PATH) return McpHttpReply(404, null)
        if (r.headers.containsKey("origin")) return McpHttpReply(403, null)
        val host = r.headers["host"].orEmpty().lowercase()
        if (host != "$HOST:$boundPort" && host != "localhost:$boundPort") return McpHttpReply(403, null)
        val header = r.headers["authorization"]
        val target = when {
            authorized(header, token()) -> protocol
            dockProtocol != null && authorized(header, dockToken()) -> dockProtocol
            else -> return McpHttpReply(401, null)
        }
        return when (r.method) {
            "POST" -> target.handle(r.body)
            else -> McpHttpReply(405, null) // no SSE stream (GET) and no sessions to DELETE
        }
    }

    private fun authorized(header: String?, expected: String): Boolean {
        if (expected.length < MIN_TOKEN_CHARS || header == null) return false
        val given = header.removePrefix("Bearer ").removePrefix("bearer ").trim()
        return MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())
    }

    internal data class HttpRequest(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private class TooLarge : Exception()

    private fun readRequest(input: InputStream): HttpRequest? {
        val head = readHead(input) ?: return null
        val lines = head.split("\r\n")
        val parts = lines.first().split(' ')
        if (parts.size < 3) throw IllegalArgumentException("bad request line")
        val headers = linkedMapOf<String, String>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        val body = when {
            headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true -> readChunked(input)
            else -> {
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                if (length > MAX_BODY_BYTES) throw TooLarge()
                readExactly(input, length)
            }
        }
        return HttpRequest(parts[0].uppercase(), parts[1], headers, String(body, Charsets.UTF_8))
    }

    private fun readHead(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var matched = 0
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else throw IllegalArgumentException("truncated head")
            buf.write(b)
            if (buf.size() > MAX_HEAD_BYTES) throw TooLarge()
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) return String(buf.toByteArray(), Charsets.ISO_8859_1).removeSuffix("\r\n\r\n")
        }
    }

    private fun readExactly(input: InputStream, n: Int): ByteArray {
        val out = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(out, off, n - off)
            if (r < 0) throw IllegalArgumentException("truncated body")
            off += r
        }
        return out
    }

    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input)
            val size = sizeLine.substringBefore(';').trim().toInt(16)
            if (size == 0) {
                while (readLine(input).isNotEmpty()) Unit // trailers
                return out.toByteArray()
            }
            if (out.size() + size > MAX_BODY_BYTES) throw TooLarge()
            out.write(readExactly(input, size))
            readLine(input)
        }
    }

    private fun readLine(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) throw IllegalArgumentException("truncated chunk")
            if (b == '\n'.code) return String(buf.toByteArray(), Charsets.ISO_8859_1).removeSuffix("\r")
            buf.write(b)
            if (buf.size() > MAX_HEAD_BYTES) throw TooLarge()
        }
    }

    private fun write(out: OutputStream, reply: McpHttpReply) = write(out, reply.status, reply.body)

    private fun write(out: OutputStream, status: Int, body: String?) {
        val bytes = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(REASONS[status] ?: "Status").append("\r\n")
            if (body != null) append("Content-Type: application/json\r\n")
            if (status == 401) append("WWW-Authenticate: Bearer\r\n")
            if (status == 405) append("Allow: POST\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            out.write(bytes)
            out.flush()
        }
    }

    companion object {
        const val HOST = "127.0.0.1"
        const val PATH = "/mcp"

        /** Fixed so Claude Code's registration (`claude mcp add ... http://127.0.0.1:47821/mcp`) keeps working. */
        const val DEFAULT_PORT = 47821
        const val MIN_TOKEN_CHARS = 32
        private const val BACKLOG = 8
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_HEAD_BYTES = 16 * 1024
        private const val MAX_BODY_BYTES = 64 * 1024
        private val REASONS = mapOf(
            200 to "OK", 202 to "Accepted", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden",
            404 to "Not Found", 405 to "Method Not Allowed", 413 to "Payload Too Large",
        )
    }
}
