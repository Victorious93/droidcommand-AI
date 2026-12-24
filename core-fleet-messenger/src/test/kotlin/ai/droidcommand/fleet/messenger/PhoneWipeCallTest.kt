package ai.droidcommand.fleet.messenger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** DroidCommand's side of VictorLaunch's rooted whole-phone wipe (work by Victorious). */
class PhoneWipeCallTest {
    private val launch = ExternalNodeCatalog.VICTOR_LAUNCH

    private fun paired(channel: FakeChannel): FleetMessengerController {
        val store = InMemoryPairedNodeStore()
        val resolver = resolverOf(identity())
        val gateway = PairedNodeGateway(store, client(channel, identity()))
        val c = FleetMessengerController(store, resolver, gateway, listOf(launch), NodeTrustVerifier(resolver), 1_000)
        assertIs<PairingResult.Paired>(c.pair("victorlaunch"))
        channel.sent.clear()
        return c
    }

    @Test
    fun `the phone wipe goes wrapped and destructive, as phone dot wipe, with only the wipe id`() {
        val channel = echoing { response(it, nodeId = "victorlaunch") }
        val c = paired(channel)
        assertIs<LiveCallResult.Success>(c.callPhoneWipe("wipe-fedcba9876543210fedc", nowMs = 1_790_000_000_000L))
        val req = decodeRequest(channel.sent.single())
        assertEquals("phone.wipe", req.operation)
        assertEquals(JsonPrimitive("phone.wipe"), req.parameters["op"])
        assertEquals(JsonPrimitive(true), req.parameters["destructive"])
        assertEquals(setOf("wipe_id"), (req.parameters["params"] as JsonObject).keys)
    }

    @Test
    fun `the phone wipe op is on no other path, and its switch waits for Allow`() {
        assertEquals("phone.wipe", launch.phoneWipeOperation)
        assertFalse(launch.isLiveAllowed("phone.wipe"))
        assertTrue("phone.wipe" !in launch.approvalGatedOperations && "phone.wipe" !in launch.ownerGrantedReadOperations)
        assertTrue(ExternalNodeCatalog.VICTOR_LAUNCH_PHONE_WIPE_SET in launch.approvalGatedOperations)
        assertTrue(ExternalNodeCatalog.all.filter { it.id != "victorlaunch" }.all { it.phoneWipeOperation == null })
        val channel = echoing { response(it, nodeId = "victorlaunch") }
        val c = paired(channel)
        assertIs<LiveCallResult.Gated>(c.callApprovalGated("victorlaunch", "phone.wipe", IslandWipeTimer.phoneWipeParameters(true, false)))
        assertIs<LiveCallResult.Gated>(c.callOwnerGrantedRead("victorlaunch", "phone.wipe", JsonObject(emptyMap())))
        assertTrue(channel.sent.isEmpty())
    }

    @Test
    fun `parameters, envelope ops and the reported state`() {
        assertEquals(setOf("enabled"), IslandWipeTimer.phoneWipeParameters(false, true).keys)
        assertEquals(JsonPrimitive(true), IslandWipeTimer.phoneWipeParameters(true, true)["timer"])
        assertTrue(runCatching { IslandWipeTimer.wipeEnvelope("wipe-ok-123", 1L, "layout.set") }.isFailure)
        val s = IslandWipeTimer.parseState(Json.parseToJsonElement("""{"available":true,"phone_wipe_enabled":true,"phone_wipe_on_timer":true}""").jsonObject)!!
        assertTrue(s.phoneWipeEnabled && s.phoneWipeOnTimer)
    }
}
