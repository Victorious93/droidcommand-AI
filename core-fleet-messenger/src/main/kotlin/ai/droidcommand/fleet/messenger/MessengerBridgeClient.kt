package ai.droidcommand.fleet.messenger

import ai.droidcommand.rootforge.BridgeRequest
import ai.droidcommand.rootforge.FailureKind
import ai.droidcommand.rootforge.RootForgeResult
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Result of a bridge call; the same typed success/failure the SSH clients return. */
typealias BridgeResult<T> = RootForgeResult<T>

/**
 * A transport that carries one bridge operation to a paired EXTERNAL_NODE and returns the typed,
 * validated result. Mirrors the contract of the RootForge / Flash clients, but node-agnostic:
 * the paired node is an argument, nothing about a particular product is built in.
 *
 * Default [parameters] is empty. Mesh-style parameterless ops (`*.up`, `*.status`, …) reject a
 * non-empty object with error category `invalid_parameters`.
 */
interface ExternalNodeTransport {
    fun call(
        node: PairedNode,
        operation: String,
        parameters: JsonObject = NodeOperations.EMPTY_PARAMETERS,
        timeoutMs: Int = MessengerWire.DEFAULT_TIMEOUT_MS,
        expect: ReplyExpectation = ReplyExpectation.AUTO,
    ): BridgeResult<JsonObject>
}

/**
 * [ExternalNodeTransport] over the Android Messenger bridge. Order of events for every call,
 * matching the Mesh node's own enforcement order as closely as the controller can:
 *  1. identity: resolve the target package and require its signing certificate to be exactly the
 *     paired one ([FailureKind.UNTRUSTED_NODE] otherwise) — nothing is bound or sent before this
 *     passes. (On the node, caller identity is `Message.sendingUid`, **not**
 *     `Binder.getCallingUid()`, which on a Messenger Handler thread is the local process.)
 *  2. enable: pairing is the controller-side switch (empty store = nothing is contacted). The node's
 *     own external-control switch is independent and, if off, comes back as `REMOTE_ERROR` /
 *     `external_control_disabled`.
 *  3. envelope: serialize [BridgeRequest], send, wait up to `timeoutMs` + [MessengerWire.REPLY_GRACE_MS],
 *     validate (see [BridgeResponseValidator]).
 *
 * The connection is closed after the exchange; nothing is cached between calls. Fire-and-forget
 * `*.up` ops are [ReplyExpectation.ACK] (do not block expecting a result); poll the matching
 * `*.status` for the eventual outcome.
 */
class MessengerBridgeClient(
    private val trust: NodeTrustVerifier,
    private val channel: MessengerChannel,
    private val newRequestId: () -> String = { "dca-" + UUID.randomUUID().toString() },
) : ExternalNodeTransport {
    override fun call(
        node: PairedNode,
        operation: String,
        parameters: JsonObject,
        timeoutMs: Int,
        expect: ReplyExpectation,
    ): BridgeResult<JsonObject> {
        require(operation.isNotBlank()) { "operation must not be blank" }
        require(timeoutMs in 1..MessengerWire.MAX_TIMEOUT_MS) { "timeoutMs must be in 1..${MessengerWire.MAX_TIMEOUT_MS}" }

        val identity = when (val decision = trust.verify(node)) {
            is TrustDecision.Refused -> return RootForgeResult.Failure(FailureKind.UNTRUSTED_NODE, decision.reason)
            is TrustDecision.Trusted -> decision.identity
        }

        val instanceRead = FileManagerGrantDiscovery.isAlias(node) &&
            operation in FileManagerGrantDiscovery.INSTANCE_READS && parameters.isEmpty()
        val requestId = newRequestId()
        val requestJson = messengerJson.encodeToString(
            BridgeRequest(requestId = requestId, targetNodeId = if (instanceRead) "" else node.nodeId, operation = operation, timeoutMs = timeoutMs, parameters = parameters),
        )
        val replyJson = runCatching {
            channel.open(node, identity, timeoutMs.toLong()).getOrThrow().use { session ->
                session.exchange(requestJson, timeoutMs + MessengerWire.REPLY_GRACE_MS).getOrThrow()
            }
        }.getOrElse { return RootForgeResult.Failure(FailureKind.TRANSPORT, it.message ?: "transport failure") }
        return BridgeResponseValidator.validate(
            replyJson, node, requestId, NodeOperations.resolve(operation, expect),
            fileManagerInstanceRead = operation.takeIf { instanceRead },
        )
    }
}

/**
 * Looks nodes up by id in the [PairedNodeStore]. With nothing paired every call is refused with
 * [FailureKind.UNTRUSTED_NODE] and nothing is contacted, which is the shipped default.
 */
class PairedNodeGateway(
    private val store: PairedNodeStore,
    private val transport: ExternalNodeTransport,
) {
    fun pairedNodes(): List<PairedNode> = store.all()

    fun call(
        nodeId: String,
        operation: String,
        parameters: JsonObject = NodeOperations.EMPTY_PARAMETERS,
        timeoutMs: Int = MessengerWire.DEFAULT_TIMEOUT_MS,
        expect: ReplyExpectation = ReplyExpectation.AUTO,
    ): BridgeResult<JsonObject> {
        val node = store.find(nodeId)
            ?: return RootForgeResult.Failure(FailureKind.UNTRUSTED_NODE, "node $nodeId is not paired")
        return transport.call(node, operation, parameters, timeoutMs, expect)
    }

    /**
     * Resolve a signed local File Manager instance before an exact-scope read.
     * No discovered identity or grant ID is persisted; every read starts afresh.
     */
    internal fun scopedFileManagerRead(
        operation: String,
        parameters: JsonObject,
        timeoutMs: Int,
    ): BridgeResult<JsonObject> {
        require(FileManagerGrantDiscovery.validArguments(operation, parameters))
        val alias = ExternalNodeCatalog.FILE_MANAGER.nodeId
        val node = store.find(alias)?.takeIf(FileManagerGrantDiscovery::isAlias)
            ?: return RootForgeResult.Failure(FailureKind.UNTRUSTED_NODE, "File Manager is not paired")
        val capabilities = transport.call(
            node, FileManagerGrantDiscovery.CAPABILITIES, NodeOperations.EMPTY_PARAMETERS,
            timeoutMs, ReplyExpectation.RESULT,
        )
        val data = when (capabilities) {
            is RootForgeResult.Success -> capabilities.value
            is RootForgeResult.Failure -> return capabilities.copy(remotePayload = null)
        }
        val instanceId = FileManagerGrantDiscovery.instanceId(data)
            ?: return RootForgeResult.Failure(FailureKind.NODE_IDENTITY_MISMATCH, "Invalid File Manager instance identity")
        when (FileManagerGrantDiscovery.enabled(data)) {
            false -> return RootForgeResult.Failure(
                FailureKind.REMOTE_ERROR, "File Manager external control is off", "external_control_disabled",
            )
            null -> return RootForgeResult.Failure(FailureKind.MALFORMED_RESPONSE, "Missing File Manager enable state")
            true -> Unit
        }
        // A concurrent unpair / replacement while the probe was in flight must
        // not authorize a subsequent read. The second call also rechecks the signer.
        if (store.find(alias) != node) {
            return RootForgeResult.Failure(FailureKind.UNTRUSTED_NODE, "File Manager pairing changed")
        }
        val addressedNode = node.copy(nodeId = instanceId)
        val reply = transport.call(
            addressedNode, "remote.command", FileManagerGrantDiscovery.envelope(instanceId, operation, parameters),
            timeoutMs, ReplyExpectation.RESULT,
        )
        if (store.find(alias) != node) {
            return RootForgeResult.Failure(FailureKind.UNTRUSTED_NODE, "File Manager pairing changed")
        }
        return when (reply) {
            is RootForgeResult.Success -> if (operation == ExternalNodeCatalog.FILE_MANAGER_GRANT_DISCOVERY) {
                FileManagerGrantDiscovery.validateGrants(reply.value)
            } else if (operation == ExternalNodeCatalog.FILE_MANAGER_REVIEW) {
                FileManagerGrantDiscovery.validateReview(reply.value, parameters)
            } else {
                FileManagerGrantDiscovery.validateFolders(reply.value, "selectAttachments" in parameters)
            }
            is RootForgeResult.Failure -> reply.copy(remotePayload = null)
        }
    }

    /**
     * Fire-and-forget (`*.up`): empty parameters, [ReplyExpectation.ACK]. Does not wait for the
     * eventual result — call [pollStatus] with the same operation (or its `*.status` name).
     */
    fun fireAndForget(
        nodeId: String,
        operation: String,
        timeoutMs: Int = MessengerWire.DEFAULT_TIMEOUT_MS,
    ): BridgeResult<JsonObject> = call(nodeId, operation, NodeOperations.EMPTY_PARAMETERS, timeoutMs, ReplyExpectation.ACK)

    /**
     * Read the eventual result of a fire-and-forget op. Pass `mesh.up` or `mesh.status`; empty
     * parameters; [ReplyExpectation.RESULT].
     */
    fun pollStatus(
        nodeId: String,
        operation: String,
        timeoutMs: Int = MessengerWire.DEFAULT_TIMEOUT_MS,
    ): BridgeResult<JsonObject> {
        val statusOp = if (NodeOperations.isFireAndForget(operation)) NodeOperations.statusOperation(operation) else operation
        return call(nodeId, statusOp, NodeOperations.EMPTY_PARAMETERS, timeoutMs, ReplyExpectation.RESULT)
    }
}
