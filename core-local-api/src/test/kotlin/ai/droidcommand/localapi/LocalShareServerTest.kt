package ai.droidcommand.localapi

import java.net.InetAddress
import java.net.Socket
import java.net.SocketException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LocalShareServerTest {
    private var server: LocalShareServer? = null

    @AfterTest
    fun tearDown() {
        server?.stop()
    }

    @Test
    fun `refuses a non-loopback bind`() {
        val handler = handler()
        assertFailsWith<IllegalArgumentException> {
            LocalShareServer(handler, bindAddress = InetAddress.getByName("0.0.0.0")).start()
        }
    }

    @Test
    fun `listens on 127_0_0_1 only and serves chat completions`() {
        val tokens = InMemoryLocalShareTokenStore()
        val created = tokens.create("Notes")
        val settings = InMemoryLocalShareSettingsStore(LocalShareSettings(enabled = true))
        val handler = LocalShareHandler(
            settings = settings,
            tokens = tokens,
            completer = FakeShareCompleter(reply = "pong"),
            ids = { "chatcmpl-live" },
            nowMs = { 0L },
        )
        val started = LocalShareServer(handler, requestedPort = 0).also { server = it }
        started.start()
        assertTrue(started.boundPort in 1024..65535)
        assertEquals("127.0.0.1", started.boundHost)
        val models = http(started.boundPort, "GET", "/v1/models", created.plaintext)
        assertTrue(models.contains("HTTP/1.1 200"))
        assertTrue(models.contains("phone-gguf"))
        val chat = http(
            started.boundPort,
            "POST",
            "/v1/chat/completions",
            created.plaintext,
            """{"messages":[{"role":"user","content":"hi"}]}""",
        )
        assertTrue(chat.contains("HTTP/1.1 200"))
        assertTrue(chat.contains("pong"))
        val denied = http(started.boundPort, "GET", "/v1/models", "dca_" + "ff".repeat(32))
        assertTrue(denied.contains("HTTP/1.1 401"))
    }

    @Test
    fun `an endless request line gets 431 before any token check`() {
        val started = LocalShareServer(handler()).also { server = it }
        started.start()
        // One byte past the cap and no newline: the server has read everything sent when it answers.
        val reply = raw(started.boundPort, "GET /" + "a".repeat(LocalShareServer.MAX_LINE_BYTES - 4))
        assertTrue(reply.startsWith("HTTP/1.1 431"), reply)
    }

    @Test
    fun `too many headers get 431`() {
        val started = LocalShareServer(handler()).also { server = it }
        started.start()
        val headers = (1..LocalShareServer.MAX_HEADERS + 1).joinToString("") { "X-Pad-$it: 1\r\n" }
        // No blank line after the last header, so the server has read everything sent when it answers.
        val reply = raw(started.boundPort, "GET /v1/models HTTP/1.1\r\n$headers")
        assertTrue(reply.startsWith("HTTP/1.1 431"), reply)
    }

    @Test
    fun `a request that trickles past the deadline is dropped`() {
        val started = LocalShareServer(handler(), requestDeadlineMs = 300).also { server = it }
        started.start()
        Socket("127.0.0.1", started.boundPort).use { socket ->
            socket.soTimeout = 5_000
            val out = socket.getOutputStream()
            out.write("GET /v1/models HTTP/1.1\r\n".toByteArray())
            out.flush()
            val began = System.nanoTime()
            val first = try {
                socket.getInputStream().read()
            } catch (_: SocketException) {
                -1
            }
            val waitedMs = (System.nanoTime() - began) / 1_000_000L
            assertEquals(-1, first)
            assertTrue(waitedMs < 4_000, "closed after $waitedMs ms")
        }
    }

    @Test
    fun `connections beyond the cap get 503 and the slot frees up`() {
        val started = LocalShareServer(handler(), maxConnections = 2).also { server = it }
        started.start()
        val idle = List(2) { Socket("127.0.0.1", started.boundPort) }
        try {
            Thread.sleep(200)
            val busy = raw(started.boundPort, "")
            assertTrue(busy.startsWith("HTTP/1.1 503"), busy)
        } finally {
            idle.forEach { it.close() }
        }
        Thread.sleep(300)
        val after = raw(started.boundPort, "GET /v1/models HTTP/1.1\r\nConnection: close\r\n\r\n")
        assertTrue(after.startsWith("HTTP/1.1 401"), after)
    }

    private fun raw(port: Int, request: String): String {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            val out = socket.getOutputStream()
            if (request.isNotEmpty()) {
                out.write(request.toByteArray(Charsets.US_ASCII))
                out.flush()
            }
            return socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        }
    }

    private fun handler(): LocalShareHandler {
        val tokens = InMemoryLocalShareTokenStore()
        tokens.create("x")
        return LocalShareHandler(
            InMemoryLocalShareSettingsStore(LocalShareSettings(enabled = true)),
            tokens,
            FakeShareCompleter(),
        )
    }

    private fun http(port: Int, method: String, path: String, token: String, body: String = ""): String {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            val payload = body.toByteArray()
            val req = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$port\r\n")
                append("Authorization: Bearer $token\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ${payload.size}\r\n")
                append("Connection: close\r\n\r\n")
            }
            val out = socket.getOutputStream()
            out.write(req.toByteArray())
            if (payload.isNotEmpty()) out.write(payload)
            out.flush()
            return socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        }
    }
}
