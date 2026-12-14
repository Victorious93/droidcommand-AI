package ai.droidcommand.localapi

import ai.droidcommand.security.AuditEventType
import ai.droidcommand.security.InMemoryAuditLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LocalShareHandlerTest {
    private val tokens = InMemoryLocalShareTokenStore()
    private val settings = InMemoryLocalShareSettingsStore(LocalShareSettings(enabled = true, port = 0))
    private val completer = FakeShareCompleter()
    private val audit = InMemoryAuditLog()
    private val receipts = InMemoryLocalShareReceiptStore()
    private val created = tokens.create("Notes")

    private fun handler(
        limits: LocalShareLimits = LocalShareLimits(),
        gate: LocalShareGate = LocalShareGate(),
        rate: LocalShareRateLimiter = LocalShareRateLimiter(limits),
        store: LocalShareSettingsStore = settings,
        tokenStore: LocalShareTokenStore = tokens,
        model: FakeShareCompleter = completer,
    ) = LocalShareHandler(
        settings = store,
        tokens = tokenStore,
        completer = model,
        limits = limits,
        rateLimiter = rate,
        gate = gate,
        audit = audit,
        receipts = receipts,
        nowMs = { 1_700_000_000_000L },
        ids = { "chatcmpl-test" },
    )

    private fun request(
        method: String,
        path: String,
        body: String = "",
        token: String? = created.plaintext,
        loopback: Boolean = true,
        host: String = "127.0.0.1:18432",
    ) = LocalShareHttpRequest(
        method = method,
        path = path,
        headers = buildMap {
            put("host", host)
            if (token != null) put("authorization", "Bearer $token")
        },
        body = body.toByteArray(),
        remoteLoopback = loopback,
    )

    @Test
    fun `default off refuses even with a valid token`() {
        val off = InMemoryLocalShareSettingsStore()
        assertFalse(off.load().enabled)
        val reply = handler(store = off).handle(request("GET", "/v1/models"))
        assertEquals(403, reply.status)
        assertTrue(String(reply.body).contains("off"))
        completer.cloudFallbackUsed = false
        assertFalse(completer.cloudFallbackUsed)
    }

    @Test
    fun `missing wrong and revoked tokens are 401 and never logged`() {
        val missing = handler().handle(request("GET", "/v1/models", token = null))
        assertEquals(401, missing.status)
        val wrong = handler().handle(request("GET", "/v1/models", token = "dca_" + "00".repeat(32)))
        assertEquals(401, wrong.status)
        tokens.revoke(created.record.id)
        val revoked = handler().handle(request("GET", "/v1/models"))
        assertEquals(401, revoked.status)
        val logged = audit.all().joinToString { it.detail + it.subject }
        assertFalse(logged.contains(created.plaintext))
        assertFalse(logged.contains("dca_" + "00".repeat(32)))
        assertTrue(audit.all().any { it.type == AuditEventType.ACCESS_DENIED })
    }

    @Test
    fun `non-loopback is forbidden`() {
        val reply = handler().handle(request("GET", "/v1/models", loopback = false))
        assertEquals(403, reply.status)
        val lanHost = handler().handle(request("GET", "/v1/models", host = "192.168.1.5:18432"))
        assertEquals(403, lanHost.status)
    }

    @Test
    fun `lists the loaded model and completes text without tools`() {
        val listed = handler().handle(request("GET", "/v1/models"))
        assertEquals(200, listed.status)
        assertTrue(String(listed.body).contains("phone-gguf"))
        val body = """{"messages":[{"role":"user","content":"secret prompt"}],"stream":false}"""
        val reply = handler().handle(request("POST", "/v1/chat/completions", body))
        assertEquals(200, reply.status)
        val json = String(reply.body)
        assertTrue(json.contains("hello from the phone"))
        assertTrue(json.contains("chat.completion"))
        assertFalse(json.contains("tool_calls"))
        assertEquals("secret prompt", completer.lastTurn!!.messages.single().content)
        assertTrue(completer.lastTurn!!.messages.single().toolCalls.isEmpty())
        val receipt = receipts.all().last { it.path == "/v1/chat/completions" }
        assertEquals("Notes", receipt.appName)
        assertFalse(receipt.detail.contains("secret prompt"))
        val granted = audit.all().last { it.type == AuditEventType.ACCESS_GRANTED }
        assertFalse(granted.detail.contains("secret prompt"))
        assertFalse(granted.detail.contains(created.plaintext))
        assertTrue(granted.subject.contains("Notes"))
    }

    @Test
    fun `streams OpenAI SSE chunks then DONE`() {
        val body = """{"messages":[{"role":"user","content":"hi"}],"stream":true}"""
        val reply = handler().handle(request("POST", "/v1/chat/completions", body))
        assertEquals(200, reply.status)
        assertEquals("text/event-stream", reply.contentType)
        val sse = reply.sseChunks!!.joinToString("")
        assertTrue(sse.contains("chat.completion.chunk"))
        assertTrue(sse.contains("hello from the phone"))
        assertTrue(sse.contains("data: [DONE]"))
        assertFalse(sse.contains("tool_calls"))
    }

    @Test
    fun `tools are refused and no-model never falls back to cloud`() {
        val tools = handler().handle(
            request("POST", "/v1/chat/completions", """{"messages":[{"role":"user","content":"x"}],"tools":[]}"""),
        )
        assertEquals(400, tools.status)
        assertTrue(String(tools.body).contains("does not run tools"))
        completer.model = null
        val none = handler().handle(
            request("POST", "/v1/chat/completions", """{"messages":[{"role":"user","content":"x"}]}"""),
        )
        assertEquals(503, none.status)
        assertTrue(String(none.body).contains("never sends"))
        assertEquals(0, completer.completeCalls)
        assertFalse(completer.cloudFallbackUsed)
    }

    @Test
    fun `rate limit and oversized body`() {
        val rateLimits = LocalShareLimits(maxRequestsPerMinute = 2)
        val h = handler(limits = rateLimits)
        val small = """{"messages":[{"role":"user","content":"x"}]}"""
        assertEquals(200, h.handle(request("POST", "/v1/chat/completions", small)).status)
        assertEquals(200, h.handle(request("POST", "/v1/chat/completions", small)).status)
        assertEquals(429, h.handle(request("POST", "/v1/chat/completions", small)).status)
        val sizeLimits = LocalShareLimits(maxBodyBytes = 32)
        val huge = handler(limits = sizeLimits).handle(
            request("POST", "/v1/chat/completions", "x".repeat(40)),
        )
        assertEquals(413, huge.status)
    }

    @Test
    fun `one request at a time returns 429 not a queue`() {
        val gate = LocalShareGate()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val busy = FakeShareCompleter(holdMs = 0, entered = {
            entered.countDown()
            release.await(2, TimeUnit.SECONDS)
        })
        val first = Thread {
            handler(gate = gate, model = busy).handle(
                request("POST", "/v1/chat/completions", """{"messages":[{"role":"user","content":"a"}]}"""),
            )
        }
        first.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        val second = handler(gate = gate).handle(
            request("POST", "/v1/chat/completions", """{"messages":[{"role":"user","content":"b"}]}"""),
        )
        assertEquals(429, second.status)
        assertTrue(String(second.body).contains("busy"))
        release.countDown()
        first.join(2_000)
        assertNotNull(busy.lastTurn)
    }
}
