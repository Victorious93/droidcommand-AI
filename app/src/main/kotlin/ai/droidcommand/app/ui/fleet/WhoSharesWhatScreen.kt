package ai.droidcommand.app.ui.fleet

import ai.droidcommand.deviceconnect.continuity.ContinuityCapability
import ai.droidcommand.deviceconnect.continuity.ContinuityDirection
import ai.droidcommand.deviceconnect.continuity.PeerSharingRow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

private val ContinuityBg = Color(0xFF0B0F1A)
private val ContinuityCardBg = Color(0xFF121829)
private val ContinuityNeonCyan = Color(0xFF00E5FF)
private val ContinuityNeonMagenta = Color(0xFFFF2BD6)
private val ContinuityTextPrimary = Color(0xFFEAF2FF)
private val ContinuityTextMuted = Color(0xFF93A6C8)

@Composable
fun WhoSharesWhatScreen(
    viewModel: ContinuityViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    WhoSharesWhatContent(
        state = state,
        nowMs = System.currentTimeMillis(),
        onToggleSharing = viewModel::setSharingEnabled,
        onToggleGrant = { peerId, direction, capability ->
            viewModel.toggleGrant(peerId, direction, capability)
        },
        onRevokePeer = viewModel::revokePeer,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WhoSharesWhatContent(
    state: ContinuityUiState,
    nowMs: Long,
    onToggleSharing: (Boolean) -> Unit,
    onToggleGrant: (String, ContinuityDirection, ContinuityCapability) -> Unit,
    onRevokePeer: (String) -> Unit,
) {
    val snapshot = state.snapshot
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ContinuityBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("who_shares_what_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Who shares what",
            style = MaterialTheme.typography.headlineSmall,
            color = ContinuityNeonCyan,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Control what each paired phone or PC can share on your local network. " +
                "Pairing alone shares nothing. Root, shell, auto-sending, and capture are never shared.",
            style = MaterialTheme.typography.bodySmall,
            color = ContinuityTextMuted,
        )

        Surface(
            color = ContinuityCardBg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, ContinuityNeonCyan.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth().testTag("continuity_global_toggle"),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (snapshot.sharingEnabled) "Sharing is on" else "Sharing is off",
                        style = MaterialTheme.typography.titleMedium,
                        color = ContinuityTextPrimary,
                    )
                    Text(
                        text = if (snapshot.sharingEnabled) {
                            "Only explicitly allowed one-way permissions work."
                        } else {
                            "Standalone mode. All cross-device sharing is blocked."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ContinuityTextMuted,
                    )
                }
                Switch(
                    checked = snapshot.sharingEnabled,
                    onCheckedChange = onToggleSharing,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = ContinuityBg,
                        checkedTrackColor = ContinuityNeonCyan,
                    ),
                )
            }
        }

        state.notice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = ContinuityNeonCyan,
                modifier = Modifier.testTag("continuity_notice"),
            )
        }

        Text(
            text = "Paired devices",
            style = MaterialTheme.typography.titleSmall,
            color = ContinuityTextPrimary,
        )

        if (snapshot.peers.isEmpty()) {
            Surface(
                color = ContinuityCardBg,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, ContinuityTextMuted.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("No paired devices yet", color = ContinuityTextPrimary, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Pair a phone or PC from Connect a computer or another phone. Paired devices start with zero permissions.",
                        color = ContinuityTextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        } else {
            snapshot.peers.forEach { row ->
                PeerSharingCard(
                    row = row,
                    nowMs = nowMs,
                    onToggleGrant = onToggleGrant,
                    onRevokePeer = onRevokePeer,
                )
            }
        }

        Text(
            text = "Recent checks (redacted)",
            style = MaterialTheme.typography.titleSmall,
            color = ContinuityTextPrimary,
        )
        Surface(
            color = ContinuityCardBg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, ContinuityTextMuted.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth().testTag("continuity_audit_card"),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (snapshot.recentDecisions.isEmpty()) {
                    Text(
                        text = "No sharing checks recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ContinuityTextMuted,
                    )
                } else {
                    snapshot.recentDecisions.take(12).forEach { entry ->
                        Text(
                            text = ContinuityPresentation.decisionSummary(entry),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (entry.allowed == false) ContinuityNeonMagenta else ContinuityTextPrimary,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeerSharingCard(
    row: PeerSharingRow,
    nowMs: Long,
    onToggleGrant: (String, ContinuityDirection, ContinuityCapability) -> Unit,
    onRevokePeer: (String) -> Unit,
) {
    val borderColor = if (row.isPaired) {
        ContinuityNeonCyan.copy(alpha = 0.35f)
    } else {
        ContinuityNeonMagenta.copy(alpha = 0.45f)
    }
    Surface(
        color = ContinuityCardBg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth().testTag("continuity_peer_${row.peer.peerId}"),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${row.peer.displayName} (${ContinuityPresentation.deviceKindLabel(row.peer.kind)})",
                        style = MaterialTheme.typography.titleMedium,
                        color = ContinuityTextPrimary,
                    )
                    Text(
                        text = ContinuityPresentation.statusBadges(row).joinToString(" · ") +
                            " · ${row.peer.transportMode.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (row.isAuthorized) ContinuityNeonCyan else ContinuityTextMuted,
                    )
                }
                if (row.isPaired) {
                    OutlinedButton(
                        onClick = { onRevokePeer(row.peer.peerId) },
                        border = BorderStroke(1.dp, ContinuityNeonMagenta),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ContinuityNeonMagenta),
                        modifier = Modifier.testTag("continuity_revoke_${row.peer.peerId}"),
                    ) {
                        Text("Revoke")
                    }
                }
            }

            if (row.isPaired) {
                ContinuityDirection.entries.forEach { direction ->
                    Text(
                        text = "${direction.label} permissions",
                        style = MaterialTheme.typography.labelMedium,
                        color = ContinuityTextMuted,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ContinuityCapability.shareable.forEach { capability ->
                            val grant = row.activeGrants.firstOrNull {
                                it.direction == direction && it.capability == capability
                            }
                            val selected = grant != null
                            val label = if (grant != null) {
                                "${capability.displayName} (${ContinuityPresentation.expiryLabel(grant, nowMs)})"
                            } else {
                                capability.displayName
                            }
                            FilterChip(
                                selected = selected,
                                onClick = { onToggleGrant(row.peer.peerId, direction, capability) },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ContinuityNeonCyan.copy(alpha = 0.22f),
                                    selectedLabelColor = ContinuityNeonCyan,
                                    labelColor = ContinuityTextPrimary,
                                ),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                }
            } else {
                Text(
                    text = "Revoked. Reconnect to pair again with zero permissions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ContinuityNeonMagenta,
                )
            }
        }
    }
}
