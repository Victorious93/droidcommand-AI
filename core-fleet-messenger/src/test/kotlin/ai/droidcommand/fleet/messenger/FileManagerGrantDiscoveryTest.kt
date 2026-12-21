package ai.droidcommand.fleet.messenger

import ai.droidcommand.rootforge.BridgeErrorBody
import ai.droidcommand.rootforge.BridgeRequest
import ai.droidcommand.rootforge.FailureKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FileManagerGrantDiscoveryTest {
    private val spec = ExternalNodeCatalog.FILE_MANAGER
    private val op = ExternalNodeCatalog.FILE_MANAGER_GRANT_DISCOVERY
    private val instance = "fm-" + "a".repeat(32)
    private val otherInstance = "fm-" + "b".repeat(32)
    private val grant = "01234567-89ab-4def-8123-456789abcdef"
    private val scope = buildJsonObject {
        put("botId", "bot-1")
        put("conversationId", "conversation-1")
    }

    private fun caps(id: String = instance, enabled: Boolean = true) = buildJsonObject {
        put("node_id", id)
        put("enabled", enabled)
    }

    private fun grants(vararg ids: String) = buildJsonObject {
        put("grantIds", JsonArray(ids.map { JsonPrimitive(it) }))
    }

    private fun normalReply(request: BridgeRequest): String =
        response(
            request,
            nodeId = instance,
            result = if (request.operation == spec.capabilitiesOperation) caps() else grants(grant),
        )

    private class Harness(
        val controller: FleetMessengerController,
        val channel: FakeChannel,
        val store: InMemoryPairedNodeStore,
        val changeSigner: (String) -> Unit,
    )

    private fun setup(
        pair: Boolean = true,
        reply: (BridgeRequest) -> String = ::normalReply,
    ): Harness {
        val channel = echoing(reply)
        val store = InMemoryPairedNodeStore()
        var signer = CERT
        val resolver = PackageIdentityResolver { pkg ->
            if (pkg == spec.primaryPackage) identity(signer) else null
        }
        var counter = 0
        val transport = MessengerBridgeClient(NodeTrustVerifier(resolver), channel) { "test-${++counter}" }
        val controller = FleetMessengerController(store, resolver, PairedNodeGateway(store, transport), timeoutMs = 1_000)
        if (pair) assertIs<PairingResult.Paired>(controller.pair(spec.id))
        return Harness(controller, channel, store) { signer = it }
    }

    private fun Harness.discover(args: JsonObject = scope) =
        controller.callOwnerGrantedRead(spec.id, op, args)

    @Test
    fun `pinned probe resolves actual instance then addresses only the scoped read`() {
        val h = setup()
        val before = System.currentTimeMillis()
        val result = assertIs<LiveCallResult.Success>(h.discover())
        assertEquals(grants(grant), result.payload)
        val requests = h.channel.sent.map(::decodeRequest)
        assertEquals(2, requests.size)
        assertEquals("", requests[0].targetNodeId)
        assertEquals(spec.capabilitiesOperation, requests[0].operation)
        assertTrue(requests[0].parameters.isEmpty())
        val command = requests[1]
        assertEquals(instance, command.targetNodeId)
        assertEquals("remote.command", command.operation)
        assertNotEquals(requests[0].requestId, command.requestId)
        val envelope = command.parameters
        assertEquals(JsonPrimitive(instance), envelope["targetNodeRef"])
        assertEquals(JsonPrimitive(op), envelope["actionRef"])
        assertEquals(scope, envelope["args"])
        assertEquals(JsonPrimitive(false), envelope["destructive"])
        assertEquals(JsonPrimitive(30_000), envelope["ttlMs"])
        assertTrue((envelope.getValue("nonce") as JsonPrimitive).content.matches(Regex("[0-9a-f]{32}")))
        assertTrue((envelope.getValue("timestampMs") as JsonPrimitive).content.toLong() in before..System.currentTimeMillis())
        assertEquals(spec.nodeId, h.store.all().single().nodeId)
        assertEquals(2, h.channel.closed)

        assertIs<LiveCallResult.Success>(h.discover())
        assertNotEquals(envelope["nonce"], decodeRequest(h.channel.sent.last()).parameters["nonce"])
    }

    @Test
    fun `empty array means no live grant and is not a transport failure`() {
        val h = setup {
            if (it.operation == spec.capabilitiesOperation) {
                normalReply(it)
            } else {
                response(it, nodeId = instance, result = grants())
            }
        }
        assertEquals(grants(), assertIs<LiveCallResult.Success>(h.discover()).payload)
    }

    @Test
    fun `wrong path wrong scope and non-read operations send nothing`() {
        val h = setup()
        for (args in listOf(
            JsonObject(emptyMap()),
            JsonObject(scope + ("extra" to JsonPrimitive("bad"))),
            JsonObject(scope + ("botId" to JsonPrimitive(1))),
            JsonObject(scope + ("conversationId" to JsonPrimitive(" "))),
            JsonObject(scope + ("botId" to JsonPrimitive("x".repeat(129)))),
        )) {
            assertIs<LiveCallResult.Gated>(h.discover(args))
        }
        assertIs<LiveCallResult.Gated>(h.controller.runReadOnly(spec.id, op))
        assertIs<LiveCallResult.Gated>(h.controller.callApprovalGated(spec.id, op, scope))
        assertIs<LiveCallResult.Gated>(h.controller.callOwnerGrantedRead(spec.id, "remote.command", scope))
        assertIs<LiveCallResult.Gated>(h.controller.callOwnerGrantedRead(spec.id, "macro.run", scope))
        assertTrue(h.channel.sent.isEmpty())
    }

    @Test
    fun `unpaired wrong package and changed cert never open channel`() {
        val h = setup(pair = false)
        assertIs<LiveCallResult.Untrusted>(h.discover())
        assertIs<PairingResult.Paired>(h.controller.pair(spec.id))
        h.changeSigner(OTHER_CERT)
        assertIs<LiveCallResult.Untrusted>(h.discover())
        h.changeSigner(CERT)
        h.store.unpair(spec.nodeId)
        h.store.pair(PairedNode.of(PKG, spec.nodeId, CERT))
        assertIs<LiveCallResult.Untrusted>(h.discover())
        assertEquals(0, h.channel.opens)
    }

    @Test
    fun `capabilities with a different or invalid instance cannot authorize command`() {
        for ((sender, advertised) in listOf(instance to otherInstance, "file-manager" to instance, "mesh-" + "a".repeat(32) to instance)) {
            val h = setup { response(it, nodeId = sender, result = caps(advertised)) }
            assertEquals(FailureKind.NODE_IDENTITY_MISMATCH, assertIs<LiveCallResult.Failed>(h.discover()).kind)
            assertEquals(1, h.channel.sent.size)
        }
    }

    @Test
    fun `disabled peer or swapped signer between calls prevents command`() {
        val disabled = setup { response(it, nodeId = instance, result = caps(enabled = false)) }
        assertEquals("external_control_disabled", assertIs<LiveCallResult.RemoteError>(disabled.discover()).category)
        assertEquals(1, disabled.channel.sent.size)

        lateinit var h: Harness
        h = setup { request ->
            h.changeSigner(OTHER_CERT)
            normalReply(request)
        }
        assertIs<LiveCallResult.Untrusted>(h.discover())
        assertEquals(1, h.channel.sent.size)
    }

    @Test
    fun `unpair during probe or during read does not return grants`() {
        for (revokeOnProbe in listOf(true, false)) {
            lateinit var h: Harness
            h = setup { request ->
                if ((request.operation == spec.capabilitiesOperation) == revokeOnProbe) h.store.unpair(spec.nodeId)
                normalReply(request)
            }
            assertIs<LiveCallResult.Untrusted>(h.discover())
            assertEquals(if (revokeOnProbe) 1 else 2, h.channel.sent.size)
        }
    }

    @Test
    fun `second response must preserve instance and correlation`() {
        val wrongNode = setup {
            if (it.operation == spec.capabilitiesOperation) {
                normalReply(it)
            } else {
                response(it, nodeId = otherInstance, result = grants(grant))
            }
        }
        assertEquals(FailureKind.NODE_IDENTITY_MISMATCH, assertIs<LiveCallResult.Failed>(wrongNode.discover()).kind)
        val replayed = setup {
            if (it.operation == spec.capabilitiesOperation) {
                normalReply(it)
            } else {
                response(it, nodeId = instance, requestId = "test-1", result = grants(grant))
            }
        }
        assertEquals(FailureKind.MALFORMED_RESPONSE, assertIs<LiveCallResult.Failed>(replayed.discover()).kind)
    }

    @Test
    fun `invalid grant data and extra content are rejected without exposure`() {
        val malformed = listOf(
            grants("not-a-uuid"),
            grants(grant, grant),
            JsonObject(grants(grant) + ("path" to JsonPrimitive("/private"))),
            buildJsonObject { put("grantIds", "not-an-array") },
            grants(*Array(129) { grant }),
        )
        for (payload in malformed) {
            val h = setup {
                if (it.operation == spec.capabilitiesOperation) {
                    normalReply(it)
                } else {
                    response(it, nodeId = instance, result = payload)
                }
            }
            assertEquals(FailureKind.MALFORMED_RESPONSE, assertIs<LiveCallResult.Failed>(h.discover()).kind)
        }
    }

    @Test
    fun `peer permission denied remains remote error with no remote payload`() {
        val h = setup {
            if (it.operation == spec.capabilitiesOperation) {
                normalReply(it)
            } else {
                response(
                    it, nodeId = instance, ok = false, result = grants(grant),
                    error = BridgeErrorBody("unauthorized", "caller not pinned"),
                )
            }
        }
        val failure = assertIs<LiveCallResult.RemoteError>(h.discover())
        assertEquals("unauthorized", failure.category)
        assertEquals(null, failure.payload)
    }

    @Test
    fun `status uses package-targeted probe only for actual File Manager alias`() {
        val h = setup()
        assertIs<LiveCallResult.Success>(h.controller.refreshStatus(spec.id))
        assertEquals("", decodeRequest(h.channel.sent.single()).targetNodeId)

        val fake = echoing { response(it, nodeId = instance, result = caps()) }
        val otherNode = PairedNode.of(PKG, spec.nodeId, CERT)
        val failure = assertIs<ai.droidcommand.rootforge.RootForgeResult.Failure>(
            client(fake).call(otherNode, spec.capabilitiesOperation),
        )
        assertEquals(FailureKind.NODE_IDENTITY_MISMATCH, failure.kind)
        assertEquals(spec.nodeId, decodeRequest(fake.sent.single()).targetNodeId)
    }
}
