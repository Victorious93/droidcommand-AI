package ai.droidcommand.fleet.messenger

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** DroidCommand's side of VictorLaunch's Island remote wipe (work by Victorious). */
class IslandRemoteWipeCallTest {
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
    fun `the wipe goes to VictorLaunch wrapped, destructive, for the controller, with only the wipe id`() {
        val channel = echoing { response(it, nodeId = "victorlaunch") }
        val c = paired(channel)
        assertIs<LiveCallResult.Success>(c.callIslandWipe("wipe-0123456789abcdef0123", nowMs = 1_790_000_000_000L))
        val req = decodeRequest(channel.sent.single())
        assertEquals("island.wipe", req.operation)
        val p = req.parameters
        assertEquals(JsonPrimitive(true), p["destructive"])
        assertEquals(JsonPrimitive("controller"), p["targetNodeRef"])
        assertEquals(setOf("wipe_id"), (p["params"] as JsonObject).keys)
        assertTrue(Regex("^[0-9a-f]{32}$").matches((p["nonce"] as JsonPrimitive).content))
    }

    @Test
    fun `a bad wipe id or an unpaired VictorLaunch sends nothing`() {
        val channel = echoing { response(it, nodeId = "victorlaunch") }
        val c = paired(channel)
        assertIs<LiveCallResult.Gated>(c.callIslandWipe("bad id"))
        val unpaired = InMemoryPairedNodeStore()
        val r = resolverOf(identity())
        val c2 = FleetMessengerController(unpaired, r, PairedNodeGateway(unpaired, client(channel, identity())), listOf(launch), NodeTrustVerifier(r), 1_000)
        assertIs<LiveCallResult.Untrusted>(c2.callIslandWipe("wipe-0123456789"))
        assertTrue(channel.sent.isEmpty())
    }

    @Test
    fun `the wipe op is on no other path, and the remote-wipe switch waits for Allow`() {
        assertEquals("island.wipe", launch.islandWipeOperation)
        assertTrue(!launch.isLiveAllowed("island.wipe"))
        assertTrue("island.wipe" !in launch.approvalGatedOperations && "island.wipe" !in launch.ownerGrantedReadOperations)
        assertTrue(ExternalNodeCatalog.VICTOR_LAUNCH_REMOTE_WIPE_SET in launch.approvalGatedOperations)
        assertTrue(ExternalNodeCatalog.all.filter { it.id != "victorlaunch" }.all { it.islandWipeOperation == null })
        val channel = echoing { response(it, nodeId = "victorlaunch") }
        val c = paired(channel)
        assertIs<LiveCallResult.Gated>(c.callApprovalGated("victorlaunch", "island.wipe", IslandWipeTimer.remoteWipeParameters(true)))
        assertIs<LiveCallResult.Gated>(c.callOwnerGrantedRead("victorlaunch", "island.wipe", IslandWipeTimer.remoteWipeParameters(true)))
        assertTrue(channel.sent.isEmpty())
    }

    @Test
    fun `the envelope refuses ids VictorLaunch would refuse and the state reads the switch`() {
        assertTrue(IslandWipeTimer.wipeEnvelope("short", 1L).isFailure)
        assertTrue(IslandWipeTimer.wipeEnvelope("w".repeat(65), 1L).isFailure)
        assertTrue(IslandWipeTimer.wipeEnvelope("wipe-ok-123", 1L).isSuccess)
        val s = IslandWipeTimer.parseState(kotlinx.serialization.json.Json.parseToJsonElement("""{"available":true,"remote_wipe_enabled":true}""").jsonObject)!!
        assertTrue(s.remoteWipeEnabled)
    }
}
