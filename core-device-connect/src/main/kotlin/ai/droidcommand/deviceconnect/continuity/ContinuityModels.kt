package ai.droidcommand.deviceconnect.continuity

import ai.droidcommand.deviceconnect.DeviceKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

/**
 * Direction of a Victorious Continuity capability grant.
 * Grants are strictly one-way: allowing [OUTBOUND] never implies [INBOUND], and vice versa.
 */
@Serializable
enum class ContinuityDirection(val label: String) {
    INBOUND("Inbound"),
    OUTBOUND("Outbound"),
}

/**
 * Capabilities evaluated by Victorious Continuity Phase 1 trust and pairing.
 *
 * Privileged capabilities ([ROOT], [SHELL], [SEND], [CAPTURE]) are explicitly listed so
 * callers and policy checks can reject them deterministically. They can never be granted
 * or inherited through Continuity pairing or grants.
 */
@Serializable
enum class ContinuityCapability(
    val displayName: String,
    val isPrivileged: Boolean = false,
) {
    FILES("Files"),
    SMS("SMS"),
    CLIPBOARD("Clipboard"),
    NOTIFICATIONS("Notifications"),
    TASKS("Tasks"),
    LINKS("Links & tabs"),
    ROOT("Root access", isPrivileged = true),
    SHELL("Shell commands", isPrivileged = true),
    SEND("Auto-sending messages", isPrivileged = true),
    CAPTURE("Screen, camera, or mic capture", isPrivileged = true),
    ;

    companion object {
        val shareable: List<ContinuityCapability> = entries.filterNot { it.isPrivileged }
        val privileged: List<ContinuityCapability> = entries.filter { it.isPrivileged }
    }
}

/**
 * Local-first transport path used by a paired peer.
 * Neither path requires a cloud relay or wireless debugging.
 */
@Serializable
enum class ContinuityTransportMode(val label: String) {
    DIRECT_LOCAL("Direct local"),
    LOCAL_MESH("Local mesh"),
}

/**
 * A paired (or previously paired and revoked) Continuity peer.
 * Pairing alone grants zero data access.
 */
@Serializable
data class ContinuityPeer(
    val peerId: String,
    val displayName: String,
    val kind: DeviceKind,
    val pairedAtMs: Long,
    val revokedAtMs: Long? = null,
    val reachable: Boolean = false,
    val transportMode: ContinuityTransportMode = ContinuityTransportMode.DIRECT_LOCAL,
) {
    val isPaired: Boolean get() = revokedAtMs == null
    val isRevoked: Boolean get() = revokedAtMs != null
}

/**
 * Explicit grant scoped to one peer, one direction, one shareable capability, and an optional expiry.
 */
@Serializable
data class ContinuityGrant(
    val grantId: String,
    val peerId: String,
    val direction: ContinuityDirection,
    val capability: ContinuityCapability,
    val grantedAtMs: Long,
    val expiresAtMs: Long? = null,
) {
    fun isExpiredAt(nowMs: Long): Boolean = expiresAtMs != null && nowMs >= expiresAtMs
}

@Serializable
enum class ContinuityRequestStatus {
    PENDING,
    COMPLETED,
    DENIED,
    INVALIDATED_BY_REVOCATION,
    EXPIRED,
}

/**
 * Redacted tracking record for an outstanding Continuity request.
 * Never stores payload content, phone numbers, OTPs, or secrets.
 */
@Serializable
data class ContinuityPendingRequest(
    val requestId: String,
    val peerId: String,
    val direction: ContinuityDirection,
    val capability: ContinuityCapability,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val status: ContinuityRequestStatus = ContinuityRequestStatus.PENDING,
)

@Serializable
enum class ContinuityDenyReason(val summary: String) {
    SHARING_DISABLED("Sharing is off"),
    PEER_NOT_PAIRED("Device is not paired"),
    PEER_REVOKED("Device was revoked"),
    PRIVILEGED_CAPABILITY_FORBIDDEN("Privileged access is never shared"),
    NO_GRANT("Not allowed for this direction"),
    GRANT_EXPIRED("Permission expired"),
    PEER_UNREACHABLE("Device is offline"),
    INVALID_EXPIRY("Expiry time is invalid"),
    REQUEST_INVALIDATED("Request was canceled after revoke"),
    REQUEST_EXPIRED("Request expired"),
    REQUEST_NOT_FOUND("Request not found"),
}

data class ContinuityDecision(
    val allowed: Boolean,
    val peerId: String,
    val peerAlias: String,
    val direction: ContinuityDirection,
    val capability: ContinuityCapability,
    val reason: ContinuityDenyReason?,
    val timestampMs: Long,
)

data class ContinuityGrantResult(
    val granted: Boolean,
    val grant: ContinuityGrant? = null,
    val reason: ContinuityDenyReason? = null,
)

data class RevokePeerResult(
    val revoked: Boolean,
    val removedGrantCount: Int,
    val invalidatedRequestCount: Int,
)

data class CompleteRequestResult(
    val completed: Boolean,
    val reason: ContinuityDenyReason? = null,
)

@Serializable
enum class ContinuityAuditAction {
    CHECK_ALLOWED,
    CHECK_DENIED,
    PEER_PAIRED,
    PEER_RECONNECTED,
    PEER_REVOKED,
    GRANT_ADDED,
    GRANT_REMOVED,
    GRANT_REJECTED,
    SHARING_TOGGLED,
    REQUEST_QUEUED,
    REQUEST_INVALIDATED,
    REQUEST_COMPLETED,
}

/**
 * Redacted Continuity decision and lifecycle record.
 * Contains only peer id/alias, action, direction, capability, allow/deny, safe reason code, and timestamp.
 * Never holds message text, file contents, phone numbers, OTPs, or secrets.
 */
@Serializable
data class ContinuityAuditEntry(
    val timestampMs: Long,
    val peerId: String,
    val peerAlias: String,
    val action: ContinuityAuditAction,
    val direction: ContinuityDirection? = null,
    val capability: ContinuityCapability? = null,
    val allowed: Boolean? = null,
    val reason: String,
)

/**
 * Read model for the "Who shares what" view.
 * Distinguishes paired, reachable, and authorized state for every peer.
 */
data class PeerSharingRow(
    val peer: ContinuityPeer,
    val isPaired: Boolean,
    val isReachable: Boolean,
    val isAuthorized: Boolean,
    val activeGrants: List<ContinuityGrant>,
    val pendingRequestCount: Int,
)

data class WhoSharesWhatSnapshot(
    val sharingEnabled: Boolean,
    val peers: List<PeerSharingRow>,
    val recentDecisions: List<ContinuityAuditEntry>,
)

@Serializable
data class ContinuitySnapshot(
    val sharingEnabled: Boolean = false,
    val peers: List<ContinuityPeer> = emptyList(),
    val grants: List<ContinuityGrant> = emptyList(),
    val pendingRequests: List<ContinuityPendingRequest> = emptyList(),
    val auditLog: List<ContinuityAuditEntry> = emptyList(),
)

interface ContinuityStore {
    fun load(): ContinuitySnapshot
    fun save(snapshot: ContinuitySnapshot)
}

class InMemoryContinuityStore(
    initial: ContinuitySnapshot = ContinuitySnapshot(),
) : ContinuityStore {
    private var snapshot: ContinuitySnapshot = initial

    @Synchronized
    override fun load(): ContinuitySnapshot = snapshot

    @Synchronized
    override fun save(snapshot: ContinuitySnapshot) {
        this.snapshot = snapshot
    }
}

object ContinuityCodec {
    const val STORE_ID = "continuity.trust.snapshot"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(snapshot: ContinuitySnapshot): String = json.encodeToString(snapshot)

    fun decode(raw: String): ContinuitySnapshot? =
        runCatching { json.decodeFromString<ContinuitySnapshot>(raw) }.getOrNull()
}

class FileContinuityStore(private val path: Path) : ContinuityStore {
    @Synchronized
    override fun load(): ContinuitySnapshot {
        if (!Files.exists(path)) return ContinuitySnapshot()
        val raw = runCatching { Files.readString(path) }.getOrNull() ?: return ContinuitySnapshot()
        return ContinuityCodec.decode(raw) ?: ContinuitySnapshot()
    }

    @Synchronized
    override fun save(snapshot: ContinuitySnapshot) {
        path.parent?.let { Files.createDirectories(it) }
        Files.writeString(path, ContinuityCodec.encode(snapshot))
    }
}
