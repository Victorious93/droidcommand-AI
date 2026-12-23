package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.ENABLE_AUTO_REPLY
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Restarting the app must not reset the per-minute limit on phone calls (placed in auto mode under an auto-reply grant). Synthetic, file-backed. */
class CallRateRestartTest {
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val dir = Files.createTempDirectory("comms-rate")
    private val backend = FakeBackend()

    private inner class Instance {
        private val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        private val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        private val kill = KillSwitch()
        private val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun placeCall(): String = call("communications.place_call", """{"to":"+1 555 010 0101"}""")

        fun call(capability: String, args: String): String {
            val n = ++seq
            val reply = broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"rate-call-$n","nonce":"${n.toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"actor":{"bot_id":"bot-1","mode":"auto"},"capability":"$capability","args":$args}""",
            )
            val json = CommsContract.JSON.parseToJsonElement(reply) as JsonObject
            return json["code"]!!.jsonPrimitive.content
        }
    }

    private fun granted(): Instance = Instance().also {
        it.admin.addGrant("com.victorious.bots", setOf(ENABLE_AUTO_REPLY, CommsPermission.PLACE_CALLS), botId = "bot-1")
    }

    private val limit = RateLimiter.defaultLimit(CommsRisk.CALL)

    @Test fun aRestartKeepsTheCallsAlreadyCountedThisMinute() {
        val a = granted()
        repeat(limit) { assertEquals("ok", a.placeCall()) }
        assertEquals("rate_limited", a.placeCall())

        now += 1_000
        assertEquals("rate_limited", Instance().placeCall())
        assertEquals(limit, backend.calls.size)
    }

    @Test fun callsOlderThanTheWindowDoNotCountAfterARestart() {
        val a = granted()
        repeat(limit) { assertEquals("ok", a.placeCall()) }
        now += RateLimiter.WINDOW_MS
        assertEquals("ok", Instance().placeCall())
    }
}
