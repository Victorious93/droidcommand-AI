package ai.droidcommand.localapi

import java.net.InetAddress
import java.net.Socket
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
