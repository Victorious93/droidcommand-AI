package ai.droidcommand.fleet.worker

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Protocol 1.3 remote wipe of VictorLaunch's Island (work by Victorious). Uses the coordinator's shared fixture, whose
 * signature was made by openssl on VictorLinux, so this also checks that Java's verifier accepts the coordinator's.
 */
class RemoteWipeTest {
    private fun fixture(): JsonObject =
        FleetProtocol.json.parseToJsonElement(
            RemoteWipeTest::class.java.getResourceAsStream("/fleet-fixtures/v1/wipe_request_island.json")!!.readBytes().toString(Charsets.UTF_8),
        ) as JsonObject

    private val env = fixture()
    private val p = env["payload"] as JsonObject
    private val dev = (env["target"] as JsonPrimitive).content
    private val pin =
        MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode((p["coordinator_key"] as JsonPrimitive).content))
            .joinToString("") { "%02x".format(it) }
    private var now = 1_790_000_000_000L + 1
    private val sent = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    private val wiped = CopyOnWriteArrayList<String>()

    private val recording =
        IslandWipeClient {
            wiped += it
            IslandWipeOutcome("wiping")
        }

    private fun live(client: IslandWipeClient? = recording, pinned: String? = pin) =
        LiveFeatures(
            { dev }, null, null, null, { t, m -> sent += t to m }, { now }, { it.run() },
            islandWipe = client, coordinatorSpki = { pinned },
        )

    private fun states() = sent.filter { it.first == "wipe_status" }.map { (it.second["state"] as JsonPrimitive).content }

    private fun detail() = sent.last { it.first == "wipe_status" }.second["detail"]?.let { (it as JsonPrimitive).content }

    @Test fun `the coordinator's signed fixture verifies against its pinned key`() {
        assertNull(LiveProtocol.checkWipeRequest(p, dev, pin, now))
    }

    @Test fun `a signed wipe for this phone reaches VictorLaunch once`() {
        val l = live()
        l.onInbound("wipe_request", p)
        l.onInbound("wipe_request", p) // redelivered: never acted on twice
        assertEquals(listOf("received", "wiping"), states())
        assertEquals(listOf((p["wipe_id"] as JsonPrimitive).content), wiped)
    }

    @Test fun `another key, another phone, an expired request or a changed field is refused before VictorLaunch`() {
        assertEquals("the key is not the paired coordinator's", LiveProtocol.checkWipeRequest(p, dev, "0".repeat(64), now))
        assertEquals("this phone has no pinned coordinator key", LiveProtocol.checkWipeRequest(p, dev, null, now))
        assertEquals("bad signature", LiveProtocol.checkWipeRequest(p, "dev-someone-else", pin, now))
        val later = JsonObject(p + ("expires_ms" to JsonPrimitive((p["expires_ms"] as JsonPrimitive).content.toLong() + 1)))
        assertEquals("bad signature", LiveProtocol.checkWipeRequest(later, dev, pin, now))
        assertEquals("the wipe request expired", LiveProtocol.checkWipeRequest(p, dev, pin, 1_790_604_800_001L))
        val l = live(pinned = "0".repeat(64))
        l.onInbound("wipe_request", p)
        assertEquals(listOf("received", "refused"), states())
        assertTrue(wiped.isEmpty())
    }

    @Test fun `VictorLaunch's own refusal and an unreachable VictorLaunch are reported`() {
        live(IslandWipeClient { IslandWipeOutcome("refused", "the remote wipe is off on this phone") }).onInbound("wipe_request", p)
        assertEquals(listOf("received", "refused"), states())
        assertEquals("the remote wipe is off on this phone", detail())
        sent.clear()
        live(IslandWipeClient { error("not bound") }).onInbound("wipe_request", p)
        assertEquals(listOf("received", "failed"), states())
        sent.clear()
        live(client = null).onInbound("wipe_request", p)
        assertEquals(listOf("received", "refused"), states())
    }

    @Test fun `a request that isn't a valid island wipe gets no status at all`() {
        live().onInbound("wipe_request", JsonObject(p + ("scope" to JsonPrimitive("device"))))
        live().onInbound("wipe_request", JsonObject(p + ("wipe_personal" to JsonPrimitive(true))))
        assertTrue(sent.isEmpty())
        assertTrue(wiped.isEmpty())
        val unknown =
            buildJsonObject {
                put("wipe_id", "w-1")
                put("state", "erased")
            }
        assertFailsWith<FleetProtocolException> { LiveProtocol.validateWipeStatus(unknown) }
    }
}
