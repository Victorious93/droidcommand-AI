package ai.droidcommand.app.ui.fleet

import ai.droidcommand.deviceconnect.DeviceKind
import ai.droidcommand.deviceconnect.continuity.ContinuityAuditAction
import ai.droidcommand.deviceconnect.continuity.ContinuityAuditEntry
import ai.droidcommand.deviceconnect.continuity.ContinuityCapability
import ai.droidcommand.deviceconnect.continuity.ContinuityDirection
import ai.droidcommand.deviceconnect.continuity.ContinuityGrant
import ai.droidcommand.deviceconnect.continuity.ContinuityTrustManager
import ai.droidcommand.deviceconnect.continuity.PeerSharingRow
import ai.droidcommand.deviceconnect.continuity.WhoSharesWhatSnapshot
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class ContinuityUiState(
    val snapshot: WhoSharesWhatSnapshot = WhoSharesWhatSnapshot(
        sharingEnabled = false,
        peers = emptyList(),
        recentDecisions = emptyList(),
    ),
    val notice: String? = null,
)

internal object ContinuityPresentation {
    const val DEFAULT_GRANT_TTL_MS = 24 * 60 * 60_000L

    fun deviceKindLabel(kind: DeviceKind): String = when (kind) {
        DeviceKind.PHONE -> "Phone"
        DeviceKind.PC -> "PC"
    }

    fun statusBadges(row: PeerSharingRow): List<String> = buildList {
        add(if (row.isPaired) "Paired" else "Revoked")
        if (row.isPaired) {
            add(if (row.isReachable) "Reachable" else "Offline")
            add(if (row.isAuthorized) "Authorized" else "No access")
        }
    }

    fun expiryLabel(grant: ContinuityGrant, nowMs: Long): String {
        val expiresAt = grant.expiresAtMs ?: return "No expiry"
        val remainingMs = expiresAt - nowMs
        if (remainingMs <= 0L) return "Expired"
        val minutes = remainingMs / 60_000L
        return when {
            minutes < 1L -> "Expires in <1m"
            minutes < 60L -> "Expires in ${minutes}m"
            else -> {
                val hours = minutes / 60L
                "Expires in ${hours}h"
            }
        }
    }

    fun decisionSummary(entry: ContinuityAuditEntry): String {
        val direction = entry.direction
        val capability = entry.capability
        val target = buildString {
            append(entry.peerAlias)
            if (direction != null && capability != null) {
                append(" · ")
                append(direction.label)
                append(" ")
                append(capability.displayName)
            }
        }
        val outcome = when (entry.action) {
            ContinuityAuditAction.CHECK_ALLOWED -> "Allowed"
            ContinuityAuditAction.CHECK_DENIED -> "Blocked"
            ContinuityAuditAction.PEER_PAIRED -> "Paired (no access yet)"
            ContinuityAuditAction.PEER_RECONNECTED -> "Reconnected (no access yet)"
            ContinuityAuditAction.PEER_REVOKED -> "Revoked"
            ContinuityAuditAction.GRANT_ADDED -> "Permission added"
            ContinuityAuditAction.GRANT_REMOVED -> "Permission removed"
            ContinuityAuditAction.GRANT_REJECTED -> "Blocked privileged permission"
            ContinuityAuditAction.SHARING_TOGGLED -> if (entry.allowed == true) "Sharing turned on" else "Sharing turned off"
            ContinuityAuditAction.REQUEST_QUEUED -> "Request waiting"
            ContinuityAuditAction.REQUEST_INVALIDATED -> "Pending requests canceled"
            ContinuityAuditAction.REQUEST_COMPLETED -> "Request finished"
        }
        return "$target — $outcome (${entry.reason})"
    }
}

@HiltViewModel
class ContinuityViewModel @Inject constructor(
    private val manager: ContinuityTrustManager,
) : ViewModel() {
    private val mutable = MutableStateFlow(ContinuityUiState(snapshot = manager.whoSharesWhat()))
    val state: StateFlow<ContinuityUiState> = mutable.asStateFlow()

    fun refresh(notice: String? = null) {
        mutable.update {
            it.copy(
                snapshot = manager.whoSharesWhat(),
                notice = notice ?: it.notice,
            )
        }
    }

    fun setSharingEnabled(enabled: Boolean) {
        manager.setSharingEnabled(enabled)
        val message = if (enabled) {
            "Sharing is on. Only devices with active permissions can share."
        } else {
            "Sharing is off. This app keeps working standalone."
        }
        refresh(message)
    }

    fun toggleGrant(
        peerId: String,
        direction: ContinuityDirection,
        capability: ContinuityCapability,
        ttlMs: Long? = ContinuityPresentation.DEFAULT_GRANT_TTL_MS,
    ) {
        val active = manager.activeGrantsFor(peerId).any {
            it.direction == direction && it.capability == capability
        }
        val notice = if (active) {
            manager.revokeGrant(peerId, direction, capability)
            "Removed ${direction.label.lowercase()} ${capability.displayName} permission."
        } else {
            val result = manager.grant(peerId, direction, capability, ttlMs = ttlMs)
            if (result.granted) {
                "Allowed ${direction.label.lowercase()} ${capability.displayName}."
            } else {
                result.reason?.summary ?: "Could not add permission."
            }
        }
        refresh(notice)
    }

    fun revokePeer(peerId: String) {
        val result = manager.revokePeer(peerId)
        val notice = if (result.revoked) {
            "Revoked device. Cleared ${result.removedGrantCount} permission(s) and canceled ${result.invalidatedRequestCount} pending request(s)."
        } else {
            "Device was not found."
        }
        refresh(notice)
    }
}
