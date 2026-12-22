package ai.droidcommand.fleet.messenger

import ai.droidcommand.rootforge.BridgeErrorBody
import ai.droidcommand.rootforge.BridgeRequest
import ai.droidcommand.rootforge.FailureKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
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

    private val folderOp = ExternalNodeCatalog.FILE_MANAGER_FOLDER_LIST
    private val folderHandle = "fedcba98-7654-4321-8765-abcdef012345"
    private val rootArgs = JsonObject(scope + ("grantId" to JsonPrimitive(grant)))

    private fun Harness.list(args: JsonObject = rootArgs) =
        controller.callOwnerGrantedRead(spec.id, folderOp, args)

    private fun row(name: String = "Pictures", directory: Boolean = true): JsonObject = buildJsonObject {
        put("displayName", name)
        put("directory", directory)
        if (directory) put("folderHandle", folderHandle)
    }

    private fun folders(vararg rows: JsonObject, limited: Boolean = false) = buildJsonObject {
        put("entries", JsonArray(rows.toList()))
        put("limited", limited)
    }

    private fun folderSetup(payload: JsonObject = folders(row(), row("image.jpg", false))): Harness = setup {
        if (it.operation == spec.capabilitiesOperation) {
            normalReply(it)
        } else {
            response(it, nodeId = instance, result = payload)
        }
    }

    @Test
    fun `root and nested metadata read use a fresh signed probe and exact command`() {
        val expected = folders(row(), row("image.jpg", false))
        val h = folderSetup(expected)
        val nested = JsonObject(rootArgs + ("folderHandle" to JsonPrimitive(folderHandle)))
        for (args in listOf(rootArgs, nested)) {
            assertEquals(expected, assertIs<LiveCallResult.Success>(h.list(args)).payload)
            val (probe, command) = h.channel.sent.takeLast(2).map(::decodeRequest)
            assertEquals(spec.capabilitiesOperation, probe.operation)
            assertEquals("", probe.targetNodeId)
            assertEquals("remote.command", command.operation)
            assertEquals(instance, command.targetNodeId)
            assertEquals(JsonPrimitive(folderOp), command.parameters["actionRef"])
            assertEquals(args, command.parameters["args"])
            assertEquals(JsonPrimitive(false), command.parameters["destructive"])
        }
        assertEquals(4, h.channel.sent.size)
        assertEquals(spec.nodeId, h.store.all().single().nodeId)
    }

    @Test
    fun `only exact scoped opaque handles can request folder metadata`() {
        val h = folderSetup()
        for (args in listOf(
            scope,
            JsonObject(rootArgs + ("grantId" to JsonPrimitive("/sdcard"))),
            JsonObject(rootArgs + ("folderHandle" to JsonPrimitive("../secret"))),
            JsonObject(rootArgs + ("folderHandle" to JsonPrimitive(3))),
            JsonObject(rootArgs + ("folderHandle" to JsonNull)),
            JsonObject(rootArgs + ("path" to JsonPrimitive("/sdcard"))),
            JsonObject(rootArgs + ("conversationId" to JsonPrimitive(" "))),
        )) {
            assertIs<LiveCallResult.Gated>(h.list(args))
        }
        assertIs<LiveCallResult.Gated>(h.controller.runReadOnly(spec.id, folderOp))
        assertIs<LiveCallResult.Gated>(h.controller.callApprovalGated(spec.id, folderOp, rootArgs))
        assertTrue(h.channel.sent.isEmpty())
    }

    @Test
    fun `metadata schema refuses leaked paths bytes file handles and ambiguous entries`() {
        val malformed = listOf(
            JsonObject(folders() + ("path" to JsonPrimitive("/private"))),
            JsonObject(folders() + ("limited" to JsonPrimitive("false"))),
            folders(row("../secret")),
            folders(row("bad\\name")),
            folders(row("bad\u202ename")),
            folders(row("x".repeat(161))),
            folders(JsonObject(row() - "folderHandle")),
            folders(JsonObject(row() + ("folderHandle" to JsonPrimitive("not-a-handle")))),
            folders(JsonObject(row("file.jpg", false) + ("folderHandle" to JsonPrimitive(folderHandle)))),
            folders(JsonObject(row("file.jpg", false) + ("bytes" to JsonPrimitive("private")))),
            folders(JsonObject(row() + ("directory" to JsonPrimitive("true")))),
            folders(row(), row("Other")),
            folders(*Array(33) { row("file.jpg", false) }),
        )
        for (payload in malformed) {
            assertEquals(FailureKind.MALFORMED_RESPONSE, assertIs<LiveCallResult.Failed>(folderSetup(payload).list()).kind)
        }
        val duplicateNames = folders(row("file.jpg", false), row("file.jpg", false), limited = true)
        assertEquals(duplicateNames, assertIs<LiveCallResult.Success>(folderSetup(duplicateNames).list()).payload)
        assertEquals(folders(), assertIs<LiveCallResult.Success>(folderSetup(folders()).list()).payload)
    }

    @Test
    fun `folder reply is discarded when pairing is revoked and remote denial has no payload`() {
        lateinit var h: Harness
        h = setup {
            if (it.operation == spec.capabilitiesOperation) {
                normalReply(it)
            } else {
                h.store.unpair(spec.nodeId)
                response(it, nodeId = instance, result = folders(row()))
            }
        }
        assertIs<LiveCallResult.Untrusted>(h.list())
        val denied = setup {
            if (it.operation == spec.capabilitiesOperation) {
                normalReply(it)
            } else {
                response(
                    it, nodeId = instance, ok = false, result = folders(row()),
                    error = BridgeErrorBody("unauthorized", "grant revoked"),
                )
            }
        }
        val result = assertIs<LiveCallResult.RemoteError>(denied.list())
        assertEquals("unauthorized", result.category)
        assertEquals(null, result.payload)
    }

    @Test
    fun `file handles require explicit selection and cannot alias a folder`() {
        val args = JsonObject(rootArgs + ("selectAttachments" to JsonPrimitive(true)))
        val file = JsonObject(row("photo.jpg", false) + ("attachmentHandle" to JsonPrimitive(grant)))
        val result = folders(row(), file)
        assertEquals(result, assertIs<LiveCallResult.Success>(folderSetup(result).list(args)).payload)
        assertIs<LiveCallResult.Failed>(folderSetup(result).list())
        assertIs<LiveCallResult.Failed>(folderSetup().list(args))
        assertIs<LiveCallResult.Failed>(folderSetup(folders(file, file)).list(args))
        val alias = JsonObject(file + ("attachmentHandle" to JsonPrimitive(folderHandle)))
        assertIs<LiveCallResult.Failed>(folderSetup(folders(row(), alias)).list(args))
        val h = folderSetup()
        assertIs<LiveCallResult.Gated>(h.list(JsonObject(rootArgs + ("selectAttachments" to JsonPrimitive("true")))))
        assertTrue(h.channel.sent.isEmpty())
    }

    @Test
    fun `signer change during the addressed read suppresses selected file handles`() {
        lateinit var h: Harness
        val file = JsonObject(row("photo.jpg", false) + ("attachmentHandle" to JsonPrimitive(grant)))
        h = setup {
            if (it.operation == spec.capabilitiesOperation) {
                normalReply(it)
            } else {
                h.changeSigner(OTHER_CERT)
                response(it, nodeId = instance, result = folders(file))
            }
        }
        val args = JsonObject(rootArgs + ("selectAttachments" to JsonPrimitive(true)))
        assertIs<LiveCallResult.Untrusted>(h.list(args))
        assertEquals(2, h.channel.sent.size)
    }

    @Test
    fun `review requires exact scope and matching attachment handle`() {
        val review = ExternalNodeCatalog.FILE_MANAGER_REVIEW
        val args = JsonObject(rootArgs + ("attachmentHandle" to JsonPrimitive(folderHandle)))
        val payload = buildJsonObject {
            put("attachmentHandle", folderHandle)
            put("displayName", "photo.jpg")
            put("mime", "image/jpeg")
            put("data_b64", "/9j/")
        }
        val h = folderSetup(payload)
        assertIs<LiveCallResult.Gated>(h.controller.callOwnerGrantedRead(spec.id, review, rootArgs))
        assertIs<LiveCallResult.Gated>(h.controller.runReadOnly(spec.id, review))
        assertTrue(h.channel.sent.isEmpty())
        assertIs<LiveCallResult.Success>(h.controller.callOwnerGrantedRead(spec.id, review, args))
        assertEquals(args, decodeRequest(h.channel.sent.last()).parameters["args"])
        val wrong = JsonObject(payload + ("attachmentHandle" to JsonPrimitive(grant)))
        assertIs<LiveCallResult.Failed>(folderSetup(wrong).controller.callOwnerGrantedRead(spec.id, review, args))
    }
}
