package ai.droidcommand.deviceconnect.continuity

import ai.droidcommand.deviceconnect.DeviceKind
import java.util.UUID

/**
 * Victorious Continuity Phase 1 trust, pairing, and source-side grant enforcement.
 *
 * Core invariants:
 * - Standalone mode: sharing starts OFF ([ContinuitySnapshot.sharingEnabled] = false); when off,
 *   all Continuity checks fail closed without affecting standalone app operation.
 * - Pairing alone grants zero data access.
 * - Grants are scoped by peer, direction (one-way), capability, and optional expiry.
 * - Privileged capabilities (root, shell, auto-send, capture) are never granted or inherited.
 * - Revoking one peer immediately clears its grants and invalidates its outstanding requests
 *   without touching any other peer; reconnecting starts clean with zero grants and cannot
 *   replay pre-revocation requests.
 * - Local-first path: supports direct phone-to-phone sharing even when the PC is offline,
 *   with no cloud relay and no wireless debugging required.
 * - Every decision writes a redacted audit entry with no payloads, numbers, OTPs, or secrets.
 */
class ContinuityTrustManager(
    private val store: ContinuityStore = InMemoryContinuityStore(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxAuditEntries: Int = DEFAULT_MAX_AUDIT_ENTRIES,
) {
    @Synchronized
    fun isSharingEnabled(): Boolean = store.load().sharingEnabled

    @Synchronized
    fun setSharingEnabled(enabled: Boolean) {
        val now = clock()
        val current = store.load()
        if (current.sharingEnabled == enabled) return
        val updated = current.copy(
            sharingEnabled = enabled,
            auditLog = appendAudit(
                current.auditLog,
                ContinuityAuditEntry(
                    timestampMs = now,
                    peerId = LOCAL_ACTOR_ID,
                    peerAlias = LOCAL_ACTOR_ALIAS,
                    action = ContinuityAuditAction.SHARING_TOGGLED,
                    allowed = enabled,
                    reason = if (enabled) "sharing_enabled" else "sharing_disabled",
                ),
            ),
        )
        store.save(updated)
    }

    /**
     * Pairs a new peer or reconnects a previously revoked peer.
     * Pairing never grants capabilities automatically and never restores pre-revocation grants.
     */
    @Synchronized
    fun pairPeer(
        peerId: String,
        displayName: String,
        kind: DeviceKind,
        transportMode: ContinuityTransportMode = ContinuityTransportMode.DIRECT_LOCAL,
        reachable: Boolean = true,
    ): ContinuityPeer {
        val cleanId = peerId.trim()
        require(cleanId.isNotEmpty()) { "peerId must not be blank" }
        val cleanName = sanitizeAlias(displayName, fallback = cleanId)
        val now = clock()
        val current = store.load()
        val previous = current.peers.firstOrNull { it.peerId == cleanId }
        val wasRevoked = previous?.isRevoked == true
        val peer = ContinuityPeer(
            peerId = cleanId,
            displayName = cleanName,
            kind = kind,
            pairedAtMs = now,
            revokedAtMs = null,
            reachable = reachable,
            transportMode = transportMode,
        )
        val remainingPeers = current.peers.filterNot { it.peerId == cleanId } + peer
        // Pairing or reconnecting always starts with zero grants for this peer.
        val remainingGrants = current.grants.filterNot { it.peerId == cleanId }
        val auditAction = if (wasRevoked) {
            ContinuityAuditAction.PEER_RECONNECTED
        } else {
            ContinuityAuditAction.PEER_PAIRED
        }
        val auditReason = if (wasRevoked) {
            "reconnected_zero_grants"
        } else {
            "paired_zero_grants"
        }
        store.save(
            current.copy(
                peers = remainingPeers,
                grants = remainingGrants,
                auditLog = appendAudit(
                    current.auditLog,
                    ContinuityAuditEntry(
                        timestampMs = now,
                        peerId = cleanId,
                        peerAlias = cleanName,
                        action = auditAction,
                        reason = auditReason,
                    ),
                ),
            ),
        )
        return peer
    }

    @Synchronized
    fun setPeerReachable(peerId: String, reachable: Boolean) {
        val current = store.load()
        val updatedPeers = current.peers.map { peer ->
            if (peer.peerId == peerId && peer.isPaired) {
                peer.copy(reachable = reachable)
            } else {
                peer
            }
        }
        if (updatedPeers != current.peers) {
            store.save(current.copy(peers = updatedPeers))
        }
    }

    @Synchronized
    fun grant(
        peerId: String,
        direction: ContinuityDirection,
        capability: ContinuityCapability,
        ttlMs: Long? = null,
        expiresAtMs: Long? = null,
    ): ContinuityGrantResult {
        val now = clock()
        val current = store.load()
        val peer = current.peers.firstOrNull { it.peerId == peerId }
        val alias = peer?.displayName ?: sanitizeAlias(peerId, fallback = peerId)

        if (capability.isPrivileged) {
            store.save(
                current.copy(
                    auditLog = appendAudit(
                        current.auditLog,
                        ContinuityAuditEntry(
                            timestampMs = now,
                            peerId = peerId,
                            peerAlias = alias,
                            action = ContinuityAuditAction.GRANT_REJECTED,
                            direction = direction,
                            capability = capability,
                            allowed = false,
                            reason = ContinuityDenyReason.PRIVILEGED_CAPABILITY_FORBIDDEN.name,
                        ),
                    ),
                ),
            )
            return ContinuityGrantResult(
                granted = false,
                reason = ContinuityDenyReason.PRIVILEGED_CAPABILITY_FORBIDDEN,
            )
        }

        if (peer == null) {
            return ContinuityGrantResult(granted = false, reason = ContinuityDenyReason.PEER_NOT_PAIRED)
        }
        if (peer.isRevoked) {
            return ContinuityGrantResult(granted = false, reason = ContinuityDenyReason.PEER_REVOKED)
        }

        val resolvedExpiry = when {
            expiresAtMs != null -> expiresAtMs
            ttlMs != null -> {
                if (ttlMs <= 0L) {
                    return ContinuityGrantResult(granted = false, reason = ContinuityDenyReason.INVALID_EXPIRY)
                }
                now + ttlMs
            }
            else -> null
        }
        if (resolvedExpiry != null && resolvedExpiry <= now) {
            return ContinuityGrantResult(granted = false, reason = ContinuityDenyReason.INVALID_EXPIRY)
        }

        val grant = ContinuityGrant(
            grantId = UUID.randomUUID().toString(),
            peerId = peerId,
            direction = direction,
            capability = capability,
            grantedAtMs = now,
            expiresAtMs = resolvedExpiry,
        )
        val updatedGrants = current.grants.filterNot {
            it.peerId == peerId && it.direction == direction && it.capability == capability
        } + grant

        store.save(
            current.copy(
                grants = updatedGrants,
                auditLog = appendAudit(
                    current.auditLog,
                    ContinuityAuditEntry(
                        timestampMs = now,
                        peerId = peerId,
                        peerAlias = alias,
                        action = ContinuityAuditAction.GRANT_ADDED,
                        direction = direction,
                        capability = capability,
                        allowed = true,
                        reason = if (resolvedExpiry != null) "grant_added_expiring" else "grant_added",
                    ),
                ),
            ),
        )
        return ContinuityGrantResult(granted = true, grant = grant)
    }

    @Synchronized
    fun revokeGrant(
        peerId: String,
        direction: ContinuityDirection,
        capability: ContinuityCapability,
    ): Boolean {
        val now = clock()
        val current = store.load()
        val remaining = current.grants.filterNot {
            it.peerId == peerId && it.direction == direction && it.capability == capability
        }
        if (remaining.size == current.grants.size) return false
        val alias = current.peers.firstOrNull { it.peerId == peerId }?.displayName ?: peerId
        store.save(
            current.copy(
                grants = remaining,
                auditLog = appendAudit(
                    current.auditLog,
                    ContinuityAuditEntry(
                        timestampMs = now,
                        peerId = peerId,
                        peerAlias = alias,
                        action = ContinuityAuditAction.GRANT_REMOVED,
                        direction = direction,
                        capability = capability,
                        allowed = false,
                        reason = "grant_removed",
                    ),
                ),
            ),
        )
        return true
    }

    /**
     * Immediately revokes one peer: clears all of its grants and invalidates every pending
     * request for that peer, while leaving every other paired peer completely untouched.
     */
    @Synchronized
    fun revokePeer(peerId: String): RevokePeerResult {
        val now = clock()
        val current = store.load()
        val peer = current.peers.firstOrNull { it.peerId == peerId }
            ?: return RevokePeerResult(revoked = false, removedGrantCount = 0, invalidatedRequestCount = 0)

        val updatedPeers = current.peers.map {
            if (it.peerId == peerId) it.copy(revokedAtMs = now, reachable = false) else it
        }
        val removedGrantCount = current.grants.count { it.peerId == peerId }
        val remainingGrants = current.grants.filterNot { it.peerId == peerId }

        var invalidatedCount = 0
        val updatedRequests = current.pendingRequests.map { req ->
            if (req.peerId == peerId && req.status == ContinuityRequestStatus.PENDING) {
                invalidatedCount += 1
                req.copy(status = ContinuityRequestStatus.INVALIDATED_BY_REVOCATION)
            } else {
                req
            }
        }

        var nextAudit = appendAudit(
            current.auditLog,
            ContinuityAuditEntry(
                timestampMs = now,
                peerId = peerId,
                peerAlias = peer.displayName,
                action = ContinuityAuditAction.PEER_REVOKED,
                allowed = false,
                reason = "peer_revoked",
            ),
        )
        if (invalidatedCount > 0) {
            nextAudit = appendAudit(
                nextAudit,
                ContinuityAuditEntry(
                    timestampMs = now,
                    peerId = peerId,
                    peerAlias = peer.displayName,
                    action = ContinuityAuditAction.REQUEST_INVALIDATED,
                    allowed = false,
                    reason = "invalidated_pending_requests:$invalidatedCount",
                ),
            )
        }

        store.save(
            current.copy(
                peers = updatedPeers,
                grants = remainingGrants,
                pendingRequests = updatedRequests,
                auditLog = nextAudit,
            ),
        )
        return RevokePeerResult(
            revoked = true,
            removedGrantCount = removedGrantCount,
            invalidatedRequestCount = invalidatedCount,
        )
    }

    /**
     * Tracks an outstanding Continuity request for a paired peer.
     * Stores redacted metadata only (no payload content).
     */
    @Synchronized
    fun enqueueRequest(
        requestId: String,
        peerId: String,
        direction: ContinuityDirection,
        capability: ContinuityCapability,
        ttlMs: Long = DEFAULT_REQUEST_TTL_MS,
    ): ContinuityPendingRequest? {
        if (capability.isPrivileged || ttlMs <= 0L) return null
        val now = clock()
        val current = store.load()
        val peer = current.peers.firstOrNull { it.peerId == peerId && it.isPaired } ?: return null
        val request = ContinuityPendingRequest(
            requestId = requestId.trim(),
            peerId = peerId,
            direction = direction,
            capability = capability,
            createdAtMs = now,
            expiresAtMs = now + ttlMs,
            status = ContinuityRequestStatus.PENDING,
        )
        val updatedRequests = current.pendingRequests.filterNot { it.requestId == request.requestId } + request
        store.save(
            current.copy(
                pendingRequests = updatedRequests,
                auditLog = appendAudit(
                    current.auditLog,
                    ContinuityAuditEntry(
                        timestampMs = now,
                        peerId = peerId,
                        peerAlias = peer.displayName,
                        action = ContinuityAuditAction.REQUEST_QUEUED,
                        direction = direction,
                        capability = capability,
                        reason = "request_queued",
                    ),
                ),
            ),
        )
        return request
    }

    /**
     * Attempts to complete a tracked request. Refuses any request that was invalidated by
     * revocation, expired, or no longer authorized — even if the peer later reconnected.
     */
    @Synchronized
    fun completeRequest(
        requestId: String,
        requireReachable: Boolean = false,
    ): CompleteRequestResult {
        val now = clock()
        val current = store.load()
        val request = current.pendingRequests.firstOrNull { it.requestId == requestId }
            ?: return CompleteRequestResult(completed = false, reason = ContinuityDenyReason.REQUEST_NOT_FOUND)

        if (request.status == ContinuityRequestStatus.INVALIDATED_BY_REVOCATION) {
            return CompleteRequestResult(completed = false, reason = ContinuityDenyReason.REQUEST_INVALIDATED)
        }
        if (request.status != ContinuityRequestStatus.PENDING) {
            return CompleteRequestResult(completed = false, reason = ContinuityDenyReason.REQUEST_INVALIDATED)
        }
        if (now >= request.expiresAtMs) {
            val expired = current.pendingRequests.map {
                if (it.requestId == requestId) it.copy(status = ContinuityRequestStatus.EXPIRED) else it
            }
            store.save(current.copy(pendingRequests = expired))
            return CompleteRequestResult(completed = false, reason = ContinuityDenyReason.REQUEST_EXPIRED)
        }

        val decision = authorize(
            peerId = request.peerId,
            direction = request.direction,
            capability = request.capability,
            requireReachable = requireReachable,
        )
        if (!decision.allowed) {
            return CompleteRequestResult(completed = false, reason = decision.reason)
        }

        val refreshed = store.load()
        val updatedRequests = refreshed.pendingRequests.map {
            if (it.requestId == requestId) it.copy(status = ContinuityRequestStatus.COMPLETED) else it
        }
        val alias = refreshed.peers.firstOrNull { it.peerId == request.peerId }?.displayName ?: request.peerId
        store.save(
            refreshed.copy(
                pendingRequests = updatedRequests,
                auditLog = appendAudit(
                    refreshed.auditLog,
                    ContinuityAuditEntry(
                        timestampMs = now,
                        peerId = request.peerId,
                        peerAlias = alias,
                        action = ContinuityAuditAction.REQUEST_COMPLETED,
                        direction = request.direction,
                        capability = request.capability,
                        allowed = true,
                        reason = "request_completed",
                    ),
                ),
            ),
        )
        return CompleteRequestResult(completed = true)
    }

    @Synchronized
    fun getRequest(requestId: String): ContinuityPendingRequest? =
        store.load().pendingRequests.firstOrNull { it.requestId == requestId }

    /**
     * Source-side authorization check enforced before any Continuity data crosses a peer link.
     * Always fails closed and appends a redacted decision record.
     */
    @Synchronized
    fun authorize(
        peerId: String,
        direction: ContinuityDirection,
        capability: ContinuityCapability,
        requireReachable: Boolean = false,
    ): ContinuityDecision {
        val now = clock()
        val current = store.load()
        val peer = current.peers.firstOrNull { it.peerId == peerId }
        val alias = peer?.displayName ?: sanitizeAlias(peerId, fallback = peerId)

        val denyReason: ContinuityDenyReason? = when {
            capability.isPrivileged -> ContinuityDenyReason.PRIVILEGED_CAPABILITY_FORBIDDEN
            !current.sharingEnabled -> ContinuityDenyReason.SHARING_DISABLED
            peer == null -> ContinuityDenyReason.PEER_NOT_PAIRED
            peer.isRevoked -> ContinuityDenyReason.PEER_REVOKED
            requireReachable && !peer.reachable -> ContinuityDenyReason.PEER_UNREACHABLE
            else -> {
                val matchingGrant = current.grants.firstOrNull {
                    it.peerId == peerId && it.direction == direction && it.capability == capability
                }
                when {
                    matchingGrant == null -> ContinuityDenyReason.NO_GRANT
                    matchingGrant.isExpiredAt(now) -> ContinuityDenyReason.GRANT_EXPIRED
                    else -> null
                }
            }
        }

        val allowed = denyReason == null
        val decision = ContinuityDecision(
            allowed = allowed,
            peerId = peerId,
            peerAlias = alias,
            direction = direction,
            capability = capability,
            reason = denyReason,
            timestampMs = now,
        )
        val entry = ContinuityAuditEntry(
            timestampMs = now,
            peerId = peerId,
            peerAlias = alias,
            action = if (allowed) ContinuityAuditAction.CHECK_ALLOWED else ContinuityAuditAction.CHECK_DENIED,
            direction = direction,
            capability = capability,
            allowed = allowed,
            reason = denyReason?.name ?: "ALLOWED",
        )
        store.save(current.copy(auditLog = appendAudit(current.auditLog, entry)))
        return decision
    }

    @Synchronized
    fun activeGrantsFor(peerId: String): List<ContinuityGrant> {
        val now = clock()
        val current = store.load()
        val peer = current.peers.firstOrNull { it.peerId == peerId } ?: return emptyList()
        if (peer.isRevoked) return emptyList()
        return current.grants.filter { it.peerId == peerId && !it.isExpiredAt(now) }
    }

    @Synchronized
    fun auditLog(): List<ContinuityAuditEntry> = store.load().auditLog

    /**
     * Produces the "Who shares what" UI snapshot distinguishing paired, reachable, and authorized
     * status for simultaneous phone and PC sessions.
     */
    @Synchronized
    fun whoSharesWhat(): WhoSharesWhatSnapshot {
        val now = clock()
        val current = store.load()
        val rows = current.peers
            .sortedWith(compareByDescending<ContinuityPeer> { it.isPaired }.thenBy { it.displayName.lowercase() })
            .map { peer ->
                val activeGrants = if (peer.isPaired) {
                    current.grants.filter { it.peerId == peer.peerId && !it.isExpiredAt(now) }
                } else {
                    emptyList()
                }
                val pendingCount = current.pendingRequests.count {
                    it.peerId == peer.peerId &&
                        it.status == ContinuityRequestStatus.PENDING &&
                        now < it.expiresAtMs
                }
                PeerSharingRow(
                    peer = peer,
                    isPaired = peer.isPaired,
                    isReachable = peer.isPaired && peer.reachable,
                    isAuthorized = current.sharingEnabled && peer.isPaired && activeGrants.isNotEmpty(),
                    activeGrants = activeGrants,
                    pendingRequestCount = pendingCount,
                )
            }
        return WhoSharesWhatSnapshot(
            sharingEnabled = current.sharingEnabled,
            peers = rows,
            recentDecisions = current.auditLog.asReversed(),
        )
    }

    private fun appendAudit(
        existing: List<ContinuityAuditEntry>,
        entry: ContinuityAuditEntry,
    ): List<ContinuityAuditEntry> {
        val combined = existing + entry
        return if (combined.size > maxAuditEntries) {
            combined.takeLast(maxAuditEntries)
        } else {
            combined
        }
    }

    companion object {
        const val DEFAULT_MAX_AUDIT_ENTRIES = 200
        const val DEFAULT_REQUEST_TTL_MS = 5 * 60_000L
        private const val LOCAL_ACTOR_ID = "local-device"
        private const val LOCAL_ACTOR_ALIAS = "This device"
        private const val MAX_ALIAS_CHARS = 48

        private fun sanitizeAlias(raw: String, fallback: String): String {
            val cleaned = raw.trim().replace(Regex("[\r\n\t]+"), " ").take(MAX_ALIAS_CHARS)
            return cleaned.ifEmpty { fallback.take(MAX_ALIAS_CHARS) }
        }
    }
}
