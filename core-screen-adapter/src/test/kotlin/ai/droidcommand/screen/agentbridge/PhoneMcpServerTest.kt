package ai.droidcommand.screen.agentbridge

import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.PendingStep
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneAction
import ai.droidcommand.screen.supervised.PhoneScreenAccess
import ai.droidcommand.screen.supervised.UiDumpParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhoneMcpServerTest {
    private val screen = UiDumpParser.parse(
        "<hierarchy><node package=\"com.example.notes\" class=\"android.widget.FrameLayout\" bounds=\"[0,0][1000,2000]\">" +
            "<node text=\"New note\" clickable=\"true\" class=\"android.widget.Button\" package=\"com.example.notes\" bounds=\"[10,100][500,180]\"/>" +
            "</node></hierarchy>",
    )
    private val performed = mutableListOf<PhoneAction>()
    private val phone = object : PhoneScreenAccess {
        override fun isAvailable() = true
        override fun unavailableMessage() = ""
        override fun capture() = CaptureResult.Ok(screen)
        override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult {
            performed += action
            return PerformResult.Ok("ok")
        }
    }
    private var stepAnswer = OwnerAnswer.ALLOWED
    private val owner = object : OwnerApprover {
        override fun approveSession(client: String, timeoutMs: Long) = OwnerAnswer.ALLOWED
        override fun approveStep(client: String, step: PendingStep, timeoutMs: Long) = stepAnswer
    }
    private val bridge = PhoneAgentBridge({ true }, phone, owner, settleMs = 0, sleep = {})
    private val protocol = PhoneMcpProtocol(bridge)
    private val token = "t".repeat(40)
    private val server = PhoneMcpHttpServer(protocol, { token }, port = 0).also { it.start() }
    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    @AfterTest
    fun stop() = server.stop()

    private fun post(body: String, auth: String? = "Bearer $token", origin: String? = null): HttpResponse<String> {
        val b = HttpRequest.newBuilder(URI("http://127.0.0.1:${server.boundPort}/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body))
        auth?.let { b.header("Authorization", it) }
        origin?.let { b.header("Origin", it) }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun rpc(id: Int, method: String, params: String = "{}") =
        post("""{"jsonrpc":"2.0","id":$id,"method":"$method","params":$params}""")

    private fun json(r: HttpResponse<String>) = Json.parseToJsonElement(r.body()).jsonObject

    @Test
    fun `initialize negotiates the protocol version and names the server`() {
        val r = rpc(1, "initialize", """{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"claude-code","version":"2"}}""")
        assertEquals(200, r.statusCode())
        assertEquals("application/json", r.headers().firstValue("content-type").orElse(""))
        val result = json(r)["result"]!!.jsonObject
        assertEquals("2025-03-26", result["protocolVersion"]!!.jsonPrimitive.content)
        assertEquals("droidcommand-phone", result["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        val unknown = json(rpc(2, "initialize", """{"protocolVersion":"1999-01-01"}"""))["result"]!!.jsonObject
        assertEquals(PhoneMcpProtocol.SUPPORTED_VERSIONS.first(), unknown["protocolVersion"]!!.jsonPrimitive.content)
    }

    @Test
    fun `notifications get 202 with no body`() {
        val r = post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        assertEquals(202, r.statusCode())
        assertEquals("", r.body())
    }

    @Test
    fun `tools list has the three phone tools with input schemas`() {
        val tools = json(rpc(3, "tools/list"))["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(listOf("phone_read_screen", "phone_act", "phone_end"), tools.map { it.jsonObject["name"]!!.jsonPrimitive.content })
        assertTrue(tools.all { it.jsonObject["inputSchema"]!!.jsonObject["type"]!!.jsonPrimitive.content == "object" })
    }

    @Test
    fun `a read then an allowed tap goes end to end over HTTP`() {
        rpc(1, "initialize", """{"protocolVersion":"2025-06-18","clientInfo":{"name":"claude-code"}}""")
        val read = json(rpc(4, "tools/call", """{"name":"phone_read_screen","arguments":{}}"""))["result"]!!.jsonObject
        assertFalse(read["isError"]!!.jsonPrimitive.content.toBoolean())
        val text = read["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(text.contains("New note"))
        val id = screen.elements.first { it.text == "New note" }.id
        val act = json(rpc(5, "tools/call", """{"name":"phone_act","arguments":{"action":"tap","element":$id,"reason":"new note"}}"""))["result"]!!.jsonObject
        assertFalse(act["isError"]!!.jsonPrimitive.content.toBoolean(), act.toString())
        assertEquals(1, performed.size)
    }

    @Test
    fun `a denied step is a tool error and runs nothing`() {
        stepAnswer = OwnerAnswer.DENIED
        rpc(4, "tools/call", """{"name":"phone_read_screen","arguments":{}}""")
        val act = json(rpc(5, "tools/call", """{"name":"phone_act","arguments":{"action":"back","reason":"x"}}"""))["result"]!!.jsonObject
        assertTrue(act["isError"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(performed.isEmpty())
    }

    @Test
    fun `missing or wrong token is 401 and touches nothing`() {
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = null).statusCode())
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "Bearer wrong").statusCode())
        assertEquals(200, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""").statusCode())
    }

    @Test
    fun `a short configured token never authorizes`() {
        val weak = PhoneMcpHttpServer(protocol, { "short" }, port = 0).also { it.start() }
        try {
            val r = http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:${weak.boundPort}/mcp"))
                    .header("Authorization", "Bearer short")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(401, r.statusCode())
        } finally {
            weak.stop()
        }
    }

    @Test
    fun `a browser Origin or a foreign Host is refused`() {
        assertEquals(403, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", origin = "https://evil.example").statusCode())
        val raw = Socket("127.0.0.1", server.boundPort).use { s ->
            val body = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""
            val request = "POST /mcp HTTP/1.1\r\nHost: evil.example:${server.boundPort}\r\nAuthorization: Bearer $token\r\n" +
                "Content-Length: ${body.length}\r\n\r\n$body"
            s.getOutputStream().write(request.toByteArray())
            s.getInputStream().bufferedReader().readLine()
        }
        assertTrue(raw.startsWith("HTTP/1.1 403"), raw)
    }

    @Test
    fun `GET, other paths and batches are refused`() {
        val get = http.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:${server.boundPort}/mcp")).header("Authorization", "Bearer $token").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(405, get.statusCode())
        val other = http.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:${server.boundPort}/other")).header("Authorization", "Bearer $token")
                .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(404, other.statusCode())
        assertEquals(400, post("""[{"jsonrpc":"2.0","id":1,"method":"ping"}]""").statusCode())
        assertEquals(400, post("not json").statusCode())
    }

    @Test
    fun `an oversized body is refused`() {
        val status = Socket("127.0.0.1", server.boundPort).use { s ->
            s.getOutputStream().write(
                "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:${server.boundPort}\r\nAuthorization: Bearer $token\r\nContent-Length: ${70 * 1024}\r\n\r\n".toByteArray(),
            )
            s.getInputStream().bufferedReader().readLine()
        }
        assertTrue(status.startsWith("HTTP/1.1 413"), status)
    }

    @Test
    fun `unknown methods and tools are JSON-RPC errors`() {
        assertEquals(PhoneMcpProtocol.METHOD_NOT_FOUND.toLong(), json(rpc(9, "resources/list"))["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toLong())
        val bad = json(rpc(10, "tools/call", """{"name":"phone_unlock","arguments":{}}"""))
        assertEquals(PhoneMcpProtocol.INVALID_PARAMS.toLong(), bad["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toLong())
    }

    @Test
    fun `only the known step fields reach the planner`() {
        val reply = protocol.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_act","arguments":{"action":"back","reason":"x","approve":"true"}}}""")
        val result = Json.parseToJsonElement(reply.body!!).jsonObject["result"] as JsonObject
        assertNull(result["approve"])
        assertEquals(JsonPrimitive(true), result["isError"]) // no session yet: refused before anything else
    }

    @Test
    fun `extended actions use the same owner gate over loopback HTTP`() {
        fun invoke(fields: String): Boolean {
            rpc(1, "tools/call", """{"name":"phone_read_screen","arguments":{}}""")
            val result = json(rpc(2, "tools/call", """{"name":"phone_act","arguments":$fields}"""))["result"]!!.jsonObject
            return !result["isError"]!!.jsonPrimitive.content.toBoolean()
        }
        assertTrue(invoke("""{"action":"long_press","element":1,"reason":"menu"}"""))
        assertTrue((performed.single() as PhoneAction.Tap).longPress)
        assertTrue(invoke("""{"action":"swipe","direction":"left","percent":30,"reason":"next"}"""))
        assertEquals(30, (performed.last() as PhoneAction.Swipe).percent)
        assertTrue(invoke("""{"action":"wait_for_element","text":"New note","reason":"ready"}"""))
        stepAnswer = OwnerAnswer.DENIED
        assertFalse(invoke("""{"action":"long_press","element":1,"reason":"menu"}"""))
        assertEquals(2, performed.size)
    }
}
