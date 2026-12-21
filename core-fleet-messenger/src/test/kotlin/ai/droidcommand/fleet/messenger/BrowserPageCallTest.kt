package ai.droidcommand.fleet.messenger

import ai.droidcommand.rootforge.BridgeErrorBody
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BrowserPageCallTest {
    private val browser = ExternalNodeSpec(
        id = "browser",
        displayName = "Browser",
        nodeId = NODE_ID,
        packages = listOf(PKG),
        capabilitiesOperation = "browser.capabilities.get",
        statusOperation = "browser.proxy.status",
        ownerGrantedReadOperations = BrowserBridgeOps.READ_AND_NAVIGATE,
        approvalGatedOperations = BrowserBridgeOps.CONFIRM_GATED,
    )
    private val clickParams = buildJsonObject { put("ref", JsonPrimitive("el-1")) }
    private val readParams = buildJsonObject { put("maxChars", JsonPrimitive(512)) }

    private fun paired(channel: FakeChannel): FleetMessengerController {
        val store = InMemoryPairedNodeStore()
        val resolver = resolverOf(identity())
        val c = FleetMessengerController(store, resolver, PairedNodeGateway(store, client(channel, identity())), listOf(browser), NodeTrustVerifier(resolver), 1_000)
        assertIs<PairingResult.Paired>(c.pair("browser"))
        channel.sent.clear()
        return c
    }

    @Test
    fun `tab list and page read go through the owner-granted path with their parameters`() {
        val channel = echoing { response(it, result = buildJsonObject { put("untrustedContent", true) }) }
        val c = paired(channel)
        assertIs<LiveCallResult.Success>(c.callOwnerGrantedRead("browser", BrowserBridgeOps.TAB_LIST, buildJsonObject { put("limit", JsonPrimitive(5)) }))
        assertIs<LiveCallResult.Success>(c.callOwnerGrantedRead("browser", BrowserBridgeOps.PAGE_READ, readParams))
        assertEquals(2, channel.sent.size)
        assertTrue(channel.sent[0].contains(BrowserBridgeOps.TAB_LIST))
        assertTrue(channel.sent[1].contains(BrowserBridgeOps.PAGE_READ))
        assertTrue(channel.sent[1].contains("512"))
    }

    @Test
    fun `click without confirmId is a remote error that keeps confirm metadata and is not retried`() {
        val confirm = buildJsonObject {
            put("confirmId", "c-owner-1")
            put("op", BrowserBridgeOps.PAGE_CLICK)
            put("tabId", "t1")
            put("url", "https://example.com")
            put("summary", "Click Submit")
            put("expiresAtMs", 1_234L)
        }
        val channel = echoing {
            response(it, ok = false, result = confirm, error = BridgeErrorBody(BrowserBridgeOps.REQUIRES_CONFIRM, "Approve in the browser"))
        }
        val c = paired(channel)
        val r = assertIs<LiveCallResult.RemoteError>(c.callApprovalGated("browser", BrowserBridgeOps.PAGE_CLICK, clickParams))
        assertEquals(BrowserBridgeOps.REQUIRES_CONFIRM, r.category)
        assertEquals("c-owner-1", r.payload!!["confirmId"]!!.jsonPrimitive.content)
        assertEquals(BrowserBridgeOps.PAGE_CLICK, r.payload!!["op"]!!.jsonPrimitive.content)
        assertEquals(1, channel.sent.size, "must not auto-retry with a fabricated confirmId")
        assertTrue(channel.sent.single().contains(BrowserBridgeOps.PAGE_CLICK))
        assertTrue(channel.sent.single().contains("el-1"))
        assertFalse(channel.sent.single().contains("c-owner-1"))
    }

    @Test
    fun `click type and submit are refused on the owner-granted read path`() {
        val channel = echoing { response(it) }
        val c = paired(channel)
        for (op in BrowserBridgeOps.CONFIRM_GATED) {
            assertIs<LiveCallResult.Gated>(c.callOwnerGrantedRead("browser", op, clickParams), op)
        }
        assertTrue(channel.sent.isEmpty())
    }

    @Test
    fun `an unpaired browser is never contacted for page ops`() {
        val channel = echoing { response(it) }
        val store = InMemoryPairedNodeStore()
        val resolver = resolverOf(identity())
        val c = FleetMessengerController(store, resolver, PairedNodeGateway(store, client(channel, identity())), listOf(browser), NodeTrustVerifier(resolver), 1_000)
        assertIs<LiveCallResult.Untrusted>(c.callOwnerGrantedRead("browser", BrowserBridgeOps.PAGE_READ, readParams))
        assertIs<LiveCallResult.Untrusted>(c.callApprovalGated("browser", BrowserBridgeOps.PAGE_CLICK, clickParams))
        assertTrue(channel.sent.isEmpty())
    }

    @Test
    fun `navigate is owner-granted and click is approval-gated`() {
        val channel = echoing { response(it) }
        val c = paired(channel)
        assertIs<LiveCallResult.Success>(
            c.callOwnerGrantedRead("browser", BrowserBridgeOps.PAGE_NAVIGATE, buildJsonObject { put("url", JsonPrimitive("https://example.com")) }),
        )
        assertIs<LiveCallResult.Gated>(c.callApprovalGated("browser", BrowserBridgeOps.PAGE_NAVIGATE, buildJsonObject {}))
        assertIs<LiveCallResult.Success>(c.callApprovalGated("browser", BrowserBridgeOps.PAGE_CLICK, clickParams))
        assertEquals(2, channel.sent.size)
    }
}
