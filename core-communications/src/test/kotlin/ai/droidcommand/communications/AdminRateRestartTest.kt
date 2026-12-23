package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.ENABLE_AUTO_REPLY
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Restarting the app must not reset the per-minute limit on admin requests (switching an auto-reply off, which needs no approval). Synthetic, file-backed. */
class AdminRateRestartTest {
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

        fun admin(): String = call("communications.set_auto_reply", """{"conversation":"c-1","bot_id":"bot-1","enabled":false,"mode":"manual"}""")

        fun call(capability: String, args: String): String {
            val n = ++seq
            val reply = broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"rate-admin-$n","nonce":"${n.toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"actor":{"bot_id":"bot-1","mode":"auto"},"capability":"$capability","args":$args}""",
            )
            val json = CommsContract.JSON.parseToJsonElement(reply) as JsonObject
            return json["code"]!!.jsonPrimitive.content
        }
    }

    private fun granted(): Instance = Instance().also {
        it.admin.addGrant("com.victorious.bots", setOf(ENABLE_AUTO_REPLY), botId = "bot-1")
    }

    private val limit = RateLimiter.defaultLimit(CommsRisk.ADMIN)

    @Test fun aRestartKeepsTheAdminRequestsAlreadyCountedThisMinute() {
        val a = granted()
        repeat(limit) { assertEquals("ok", a.admin()) }
        assertEquals("rate_limited", a.admin())

        now += 1_000
        assertEquals("rate_limited", Instance().admin())
        assertEquals(limit, backend.calls.size)
    }

    @Test fun adminRequestsOlderThanTheWindowDoNotCountAfterARestart() {
        val a = granted()
        repeat(limit) { assertEquals("ok", a.admin()) }
        now += RateLimiter.WINDOW_MS
        assertEquals("ok", Instance().admin())
    }
}
