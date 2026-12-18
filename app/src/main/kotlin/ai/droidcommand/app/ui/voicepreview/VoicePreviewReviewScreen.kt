package ai.droidcommand.app.ui.voicepreview

import ai.droidcommand.voice.VoicePreviewDecision
import ai.droidcommand.voice.VoicePreviewPhase
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

private val NeonBackground = Color(0xFF0B0F1A)
private val NeonCyan = Color(0xFF00E5FF)
private val NeonMagenta = Color(0xFFFF2BD6)
private val NeonText = Color(0xFFE8F0FC)
private val NeonMuted = Color(0xFF8FA3C2)

/**
 * Review screen for a listen-only voice preview of one reply draft: listen, then Decline, Regenerate or Approve.
 * Approving is a local note only; nothing is sent and the draft stays a draft. A preview expires after
 * [ai.droidcommand.voice.VoicePreviewReview.DEFAULT_TTL_MS]; an expired preview is shown as expired and cannot be
 * played or approved until it is regenerated.
 */
@Composable
fun VoicePreviewReviewScreen(
    draftId: String,
    onBack: () -> Unit,
    vm: VoicePreviewReviewViewModel = hiltViewModel(),
) {
    val ui by vm.ui.collectAsState()
    LaunchedEffect(draftId) { vm.open(draftId) }
    DisposableEffect(Unit) { onDispose { vm.stopPlayback() } }

    Column(
        Modifier
            .fillMaxSize()
            .background(NeonBackground)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = onBack) { Text("‹ Back to drafts", color = NeonCyan) }
        Text("Voice preview review", color = NeonCyan, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            "Listen to how this reply draft sounds in the on-device neural voice. Nothing here sends anything.",
            color = NeonMuted,
        )

        val unavailable = ui.unavailable
        val review = ui.review
        if (unavailable != null) {
            Card { Text(unavailable, color = NeonMagenta) }
            return@Column
        }
        if (review == null) {
            Text("Loading draft…", color = NeonMuted)
            return@Column
        }

        Card {
            Text("Draft text", color = NeonCyan, fontWeight = FontWeight.Bold)
            Text(review.binding.transcript, color = NeonText)
        }
        Card {
            Text("Bound to", color = NeonCyan, fontWeight = FontWeight.Bold)
            Text("Conversation: ${review.binding.conversation}", color = NeonText)
            Text("Actor: ${review.binding.actor}", color = NeonText)
            Text("Recipient: ${review.binding.recipient ?: "not verified"}", color = NeonText)
        }
        Card {
            Text("Preview", color = NeonCyan, fontWeight = FontWeight.Bold)
            when {
                ui.generating -> Text("Generating the voice preview…", color = NeonMuted)
                review.phase == VoicePreviewPhase.READY -> {
                    val seconds = ui.durationMs?.let { "%.1f s".format(it / 1000.0) } ?: "?"
                    Text("Ready · $seconds · ${review.preview?.sizeBytes ?: 0} bytes · id ${ui.fingerprint ?: "?"}", color = NeonText)
                    Button(
                        onClick = { if (ui.playing) vm.stopPlayback() else vm.play() },
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = NeonBackground),
                    ) { Text(if (ui.playing) "Stop" else "▶ Listen") }
                }
                review.phase == VoicePreviewPhase.EXPIRED -> Text("Expired. This voice preview is no longer valid. Tap Regenerate to make a new one.", color = NeonMagenta)
                ui.revoked -> Text("No preview. Drafts are switched off for this conversation.", color = NeonMagenta)
                else -> Text(if (review.phase == VoicePreviewPhase.FAILED) "No preview." else "No preview yet.", color = NeonMuted)
            }
            review.message?.let { Text(it, color = NeonMuted) }
        }

        val hasPreview = review.phase == VoicePreviewPhase.READY && !ui.generating && !ui.revoked
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = vm::decline, enabled = hasPreview && review.decision != VoicePreviewDecision.DECLINED) {
                Text("Decline", color = NeonMagenta)
            }
            OutlinedButton(onClick = vm::regenerate, enabled = !ui.generating) {
                Text("Regenerate", color = NeonCyan)
            }
            Button(
                onClick = vm::approve,
                enabled = hasPreview && review.decision == VoicePreviewDecision.NONE,
                colors = ButtonDefaults.buttonColors(containerColor = NeonMagenta, contentColor = NeonBackground),
            ) { Text("Approve") }
        }
        Text(
            when {
                review.phase == VoicePreviewPhase.EXPIRED -> "Status: expired"
                review.decision == VoicePreviewDecision.APPROVED -> "Status: approved (local review only)"
                review.decision == VoicePreviewDecision.DECLINED -> "Status: declined"
                else -> "Status: not decided"
            },
            color = NeonText,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "Approve only records that you liked this preview. It does not send, and it does not hand anything to VictorSMS. " +
                "To send the text draft, use “Review in VictorSMS”, where you confirm it yourself.",
            color = NeonMuted,
        )
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, NeonCyan.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}
