package ai.droidcommand.fleet.worker

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Scope `phone`: the rooted whole-phone wipe goes only to the phone-wipe client (work by Victorious). */
class PhoneWipeTest {
    private fun load(name: String): JsonObject =
        FleetProtocol.json.parseToJsonElement(
            PhoneWipeTest::class.java.getResourceAsStream("/fleet-fixtures/v1/$name.json")!!.readBytes().toString(Charsets.UTF_8),
        ) as JsonObject

    private val env = load("wipe_request_phone")
    private val p = env["payload"] as JsonObject
    private val dev = (env["target"] as JsonPrimitive).content
    private val pin =
        MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode((p["coordinator_key"] as JsonPrimitive).content))
            .joinToString("") { "%02x".format(it) }
    private val now = 1_790_000_000_000L + 1
    private val sent = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    private val island = CopyOnWriteArrayList<String>()
    private val phone = CopyOnWriteArrayList<String>()

    private fun recording(into: MutableList<String>) =
        IslandWipeClient {
            into += it
            IslandWipeOutcome("wiping")
        }

    private fun live(withPhone: Boolean = true) =
        LiveFeatures(
            { dev }, null, null, null, { t, m -> sent += t to m }, { now }, { it.run() },
            islandWipe = recording(island),
            coordinatorSpki = { pin },
            phoneWipe = if (withPhone) recording(phone) else null,
        )

    private fun states() = sent.filter { it.first == "wipe_status" }.map { (it.second["state"] as JsonPrimitive).content }

    @Test fun `the phone-scope fixture verifies and is signed over phone, not island`() {
        assertNull(LiveProtocol.checkWipeRequest(p, dev, pin, now))
        val asIsland = JsonObject(p + ("scope" to JsonPrimitive("island")))
        assertEquals("bad signature", LiveProtocol.checkWipeRequest(asIsland, dev, pin, now))
    }

    @Test fun `a phone wipe reaches only the phone client`() {
        live().onInbound("wipe_request", p)
        assertEquals(listOf("received", "wiping"), states())
        assertEquals(listOf("wipe-fedcba9876543210fedc"), phone)
        assertTrue(island.isEmpty())
    }

    @Test fun `without a phone client a phone wipe is refused, not turned into an Island wipe`() {
        live(withPhone = false).onInbound("wipe_request", p)
        assertEquals(listOf("received", "refused"), states())
        assertTrue(island.isEmpty() && phone.isEmpty())
    }
}
