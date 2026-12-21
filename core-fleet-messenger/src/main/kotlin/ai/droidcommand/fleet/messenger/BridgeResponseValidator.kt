package ai.droidcommand.fleet.messenger

import ai.droidcommand.rootforge.BRIDGE_PROTOCOL_MAJOR
import ai.droidcommand.rootforge.BridgeResponse
import ai.droidcommand.rootforge.FailureKind
import ai.droidcommand.rootforge.RootForgeResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Checks a response against what was sent and what was paired, in the same order as
 * `RootForgeClient`: decode, protocol major, node identity, correlation id, `ok:false`, `ok:true`
 * without a result. The node id check comes before the request id check so a reply from a different
 * machine is reported as an identity problem, not a correlation glitch.
 *
 * [ReplyExpectation.ACK] is the fire-and-forget exception to the last step: `ok:true` with no
 * result is success (empty object). The node still has to pass every earlier check.
 */
internal object BridgeResponseValidator {
    fun validate(
        responseJson: String,
        node: PairedNode,
        requestId: String,
        expect: ReplyExpectation = ReplyExpectation.RESULT,
        fileManagerInstanceRead: String? = null,
    ): RootForgeResult<JsonObject> {
        if (responseJson.length > MessengerWire.MAX_RESPONSE_CHARS) {
            return RootForgeResult.Failure(FailureKind.MALFORMED_RESPONSE, "response exceeds ${MessengerWire.MAX_RESPONSE_CHARS} characters")
        }
        val response = runCatching { messengerJson.decodeFromString<BridgeResponse>(responseJson) }
            .getOrElse { return RootForgeResult.Failure(FailureKind.MALFORMED_RESPONSE, "response is not a valid bridge frame") }
        if (response.protocolMajor != BRIDGE_PROTOCOL_MAJOR) {
            return RootForgeResult.Failure(
                FailureKind.PROTOCOL_MISMATCH,
                "node speaks protocol ${response.protocolMajor}, client speaks $BRIDGE_PROTOCOL_MAJOR",
            )
        }
        // Only signed, package-targeted File Manager capability/status probes may
        // resolve a per-installation id from the catalog alias. Every addressed
        // command and every other node still requires an exact paired id.
        val instanceRead = FileManagerGrantDiscovery.isAlias(node) &&
            fileManagerInstanceRead != null && fileManagerInstanceRead in FileManagerGrantDiscovery.INSTANCE_READS
        val identityMatches = if (instanceRead) {
            response.nodeId?.let(FileManagerGrantDiscovery::isInstanceId) == true
        } else {
            response.nodeId == node.nodeId
        }
        if (!identityMatches) {
            return RootForgeResult.Failure(
                FailureKind.NODE_IDENTITY_MISMATCH,
                "response came from ${response.nodeId ?: "an unidentified node"}, expected ${node.nodeId}",
            )
        }
        if (response.requestId != requestId) {
            return RootForgeResult.Failure(FailureKind.MALFORMED_RESPONSE, "response does not correlate with the request")
        }
        if (!response.ok) {
            val err = response.error
            return RootForgeResult.Failure(
                FailureKind.REMOTE_ERROR,
                err?.message ?: "node reported an error",
                err?.category,
                remotePayload = response.result,
            )
        }
        val result = response.result
        if (instanceRead && fileManagerInstanceRead == FileManagerGrantDiscovery.CAPABILITIES) {
            val reported = result?.get("node_id") as? JsonPrimitive
            if (reported == null || !reported.isString || reported.content != response.nodeId) {
                return RootForgeResult.Failure(
                    FailureKind.NODE_IDENTITY_MISMATCH,
                    "File Manager capability identity does not match its reply",
                )
            }
        }
        return when {
            result != null -> RootForgeResult.Success(result)
            expect == ReplyExpectation.ACK -> RootForgeResult.Success(NodeOperations.EMPTY_PARAMETERS)
            else -> RootForgeResult.Failure(FailureKind.MALFORMED_RESPONSE, "ok response without a result")
        }
    }
}
