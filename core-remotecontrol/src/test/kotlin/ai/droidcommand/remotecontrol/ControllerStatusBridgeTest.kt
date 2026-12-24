package ai.droidcommand.remotecontrol

import ai.droidcommand.security.KnownNodeSigningCatalog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControllerStatusBridgeTest {
    private val now = 1_800_000_000_000L
    private val launcher = "com.victorious.launch"
    private val launcherCert = KnownNodeSigningCatalog.VICTOR_LAUNCH_DEBUG_SHA256
    private val revoked = "1B:06:A8:9E:7F:F5:BA:21:C9:A4:F8:F1:F0:4F:95:E5:62:78:A1:22:18:AD:37:33:28:CE:E7:83:1D:4F:BA:CA"

    private fun bridge(tray: RemoteStatusTray = InMemoryRemoteStatusTray()) =
        ControllerStatusBridge(tray, ReplayGuard(nowMs = { now }), nowMs = { now })

    private fun request(
        operation: String = "node.status.get",
        nonce: String = "0123456789abcdef0123456789abcdef",
        timestampMs: Long = now,
        nested: Boolean = false,
    ): String {
        val auth = if (nested) {
            """"auth":{"nonce":"$nonce","issuedAt":$timestampMs,"ttlMs":30000}"""
        } else {
            """"nonce":"$nonce","timestampMs":$timestampMs,"ttlMs":30000"""
        }
        return """{"protocol_major":1,"request_id":"r-1","target_node_id":"controller","operation":"$operation",
            "parameters":{"targetNodeRef":"controller","actionRef":"$operation","args":{},$auth,"destructive":false}}"""
    }

    private fun parse(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private fun category(raw: String): String? =
        parse(raw)["error"]?.jsonObject?.get("category")?.jsonPrimitive?.content

    @Test
    fun `pinned VictorLaunch gets the tray as a snapshots list`() {
        val tray = InMemoryRemoteStatusTray()
        tray.consume(
            NodeStatusSnapshot.of(
                sourceNodeRef = "victorsms-0123456789abcdef0123456789abcdef",
                domain = StatusTrayDomain.SMS,
                healthy = true,
                receivedAtMs = now - 1_000,
                packageName = "com.victorious.sms",
            ),
        )
        val out = parse(bridge(tray).handle(launcher, listOf(launcherCert), request()))
        assertTrue(out["ok"]!!.jsonPrimitive.boolean)
        assertEquals("r-1", out["request_id"]!!.jsonPrimitive.content)
        val snaps = out["result"]!!.jsonObject["snapshots"]!!.jsonArray
        assertEquals(1, snaps.size)
        val snap = snaps.single().jsonObject
        assertEquals("victorsms-0123456789abcdef0123456789abcdef", snap["nodeId"]!!.jsonPrimitive.content)
        assertEquals("EXTERNAL_NODE", snap["connectionClass"]!!.jsonPrimitive.content)
        assertEquals("sms", snap["domains"]!!.jsonArray.single().jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an empty tray is still a list, never a single snapshot`() {
        val out = parse(bridge().handle(launcher, listOf(launcherCert), request()))
        assertTrue(out["ok"]!!.jsonPrimitive.boolean)
        assertEquals(0, out["result"]!!.jsonObject["snapshots"]!!.jsonArray.size)
    }

    @Test
    fun `cert comparison ignores colons and case`() {
        val lower = launcherCert.replace(":", "").lowercase()
        assertTrue(bridge().isTrusted(launcher, listOf(lower)))
    }

    @Test
    fun `wrong cert, revoked cert, unknown package and shared uid are refused`() {
        val b = bridge()
        assertEquals("unauthorized", category(b.handle(launcher, listOf(revoked), request())))
        assertEquals("unauthorized", category(b.handle(launcher, emptyList(), request())))
        assertEquals("unauthorized", category(b.handle("com.evil.app", listOf(launcherCert), request())))
        assertEquals("unauthorized", category(b.handle(null, listOf(launcherCert), request())))
    }

    @Test
    fun `DroidCommand's own public debug key does not authorize a caller`() {
        assertFalse(bridge().isTrusted(launcher, listOf(KnownNodeSigningCatalog.DROIDCOMMAND_AI_DEBUG_SHA256)))
    }

    @Test
    fun `only read operations are answered`() {
        val b = bridge()
        listOf("remote.command", "config.import", "config.export", "app.launch").forEachIndexed { i, op ->
            val nonce = "%032x".format(i + 1)
            assertEquals("unsupported_op", category(b.handle(launcher, listOf(launcherCert), request(op, nonce))))
        }
    }

    @Test
    fun `capabilities lists the two read operations`() {
        val out = parse(bridge().handle(launcher, listOf(launcherCert), request("capabilities.get")))
        val ops = out["result"]!!.jsonObject["operations"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("node.status.get", "capabilities.get"), ops)
    }

    @Test
    fun `a replayed nonce and an expired request are refused`() {
        val b = bridge()
        assertTrue(parse(b.handle(launcher, listOf(launcherCert), request()))["ok"]!!.jsonPrimitive.boolean)
        assertEquals("replay_detected", category(b.handle(launcher, listOf(launcherCert), request())))
        val stale = request(nonce = "ffffffffffffffffffffffffffffffff", timestampMs = now - 60_000)
        assertEquals("expired", category(b.handle(launcher, listOf(launcherCert), stale)))
    }

    @Test
    fun `nested auth is accepted and a missing nonce is invalid`() {
        val b = bridge()
        assertTrue(parse(b.handle(launcher, listOf(launcherCert), request(nested = true)))["ok"]!!.jsonPrimitive.boolean)
        assertEquals("invalid_parameters", category(b.handle(launcher, listOf(launcherCert), request(nonce = "short"))))
    }

    @Test
    fun `garbage and wrong protocol major are invalid parameters`() {
        val b = bridge()
        assertEquals("invalid_parameters", category(b.handle(launcher, listOf(launcherCert), "not json")))
        val v2 = request().replace("\"protocol_major\":1", "\"protocol_major\":2")
        assertEquals("invalid_parameters", category(b.handle(launcher, listOf(launcherCert), v2)))
    }
}
