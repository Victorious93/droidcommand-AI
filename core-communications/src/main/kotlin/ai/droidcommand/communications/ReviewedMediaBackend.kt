package ai.droidcommand.communications

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.util.Base64

/** Only creates a VictorSMS review draft. No direct carrier submission or arbitrary recipient. */
class ReviewedMediaBackend(
    private val inner: CommsBackend,
    private val handoff: ArchiveChannel,
    private val shares: FileShareEngine,
    private val gateway: MediaGateway,
    private val clock: () -> Long = System::currentTimeMillis,
) : CommsBackend by inner {
    private var probeAt: Long? = null
    private var probeReason: String? = null

    @Synchronized
    override fun availability(capability: String): String? {
        if (capability !in MEDIA_CAPABILITIES) return inner.availability(capability)
        val now = clock()
        if (probeAt?.let { now - it in 0 until 30_000 } == true) return probeReason
        val result = (handoff.call(MEDIA_TARGET, JsonObject(emptyMap())) as? ArchiveAnswer.Ok)?.result
        val version = (result?.get("version") as? JsonPrimitive)?.intOrNull
        val limit = (result?.get("max_inline_bytes") as? JsonPrimitive)?.intOrNull
        probeReason = if (version == 1 && limit != null && limit > 0) null else "VictorSMS reviewed media handoff is unavailable. Check pairing, permissions and app version."
        probeAt = now
        return probeReason
    }

    override fun call(capability: String, args: Map<String, String>, ctx: BackendContext): BackendResult {
        if (capability !in MEDIA_CAPABILITIES) return inner.call(capability, args, ctx)
        val voice = capability == "communications.send_voice_message"
        val conversation = args["conversation"]?.takeIf { UID.matches(it) }
            ?: return BackendResult.Refused("share_needs_conversation", "Select a shared conversation.")
        if (args.containsKey("to")) return BackendResult.Refused("send_by_conversation", "A direct recipient override is not allowed.")
        if (!args["provider"].isNullOrBlank() && !args["provider"].equals("mms", ignoreCase = true)) {
            return BackendResult.Refused("unsupported_provider", "Reviewed media handoff supports carrier MMS only.")
        }
        if (voice && args.containsKey("text")) return BackendResult.Refused("not_supported", "Select an existing audio file. Speech synthesis is not connected.")
        val ref = args[if (voice) "audio_ref" else "attachment_ref"]
            ?: return BackendResult.Refused("bad_arguments", "Select a shared media file.")
        val path = ContentRefs.canonical(ref) ?: return BackendResult.Refused("unsupported_reference", "Use an owner-picked Android content reference.")
        val target = (handoff.call(MEDIA_TARGET, buildJsonObject { put("conversation", conversation) }) as? ArchiveAnswer.Ok)?.result
            ?: return BackendResult.Refused("recipient_unavailable", "VictorSMS could not verify the shared conversation recipient.")
        val recipient = (target["recipient"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?.takeIf { it.isNotBlank() && it.length <= 64 && it.none(Char::isISOControl) }
        val limit = (target["max_inline_bytes"] as? JsonPrimitive)?.intOrNull?.coerceAtMost(ReviewedMmsMedia.MAX_BYTES)
        if ((target["conversation"] as? JsonPrimitive)?.contentOrNull != conversation || recipient == null || limit == null || limit <= 0) {
            return BackendResult.Refused("recipient_unavailable", "VictorSMS did not return a valid media target.")
        }
        val request = ShareRequest(ShareSubject(conversation, ctx.botId, recipient), FileOp.SEND, path, recipient, Origin.BOT)
        fun allowed(): Boolean = when (shares.decide(request)) {
            is ShareDecision.Allow -> true
            is ShareDecision.NeedsApproval -> ctx.autonomy == "approved"
            is ShareDecision.Deny -> false
        }
        if (!allowed()) return BackendResult.Refused("file_not_shared", "Media access for this conversation requires an active file grant and any required approval.")
        val payload = gateway.readPayload(path, limit) ?: return BackendResult.Refused("attachment_unavailable", "The picked file is unreadable or exceeds the inline media limit.")
        val check = AttachmentValidator.validate(payload.name, payload.declaredMime, payload.bytes.take(512).toByteArray(), payload.bytes.size.toLong(), ReviewedMmsMedia.limits(limit))
        if (check !is AttachmentCheck.Ok || (voice && check.kind != MediaKind.AUDIO)) {
            return BackendResult.Refused("attachment_rejected", "The file is not supported media for this route.")
        }
        if (!allowed()) return BackendResult.Refused("file_not_shared", "File access changed during preparation.")
        val name = check.safeName.map { if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._ -") it else '_' }.joinToString("")
        val draftId = MediaDraftIds.of(ctx.caller, ctx.botId, ctx.requestId)
        val attachment = buildJsonObject {
            put("name", name)
            put("mime", check.mime)
            put("data_b64", Base64.getEncoder().encodeToString(payload.bytes))
        }
        val params = buildJsonObject {
            put("draftId", draftId)
            put("conversation", conversation)
            put("expected_recipient", recipient)
            put("channel", "mms")
            put("body", args["body"].orEmpty())
            put("attachments", JsonArray(listOf(attachment)))
        }
        // Provider IO can outlive the original recipient or negotiated size limit.
        val current = (handoff.call(MEDIA_TARGET, buildJsonObject { put("conversation", conversation) }) as? ArchiveAnswer.Ok)?.result
        val currentLimit = (current?.get("max_inline_bytes") as? JsonPrimitive)?.intOrNull
        if (current == null || current["conversation"] != JsonPrimitive(conversation) ||
            current["recipient"] != JsonPrimitive(recipient) || currentLimit == null || currentLimit < payload.bytes.size
        ) {
            return BackendResult.Refused("recipient_unavailable", "Media target changed or became unavailable. Review again.")
        }
        if (!allowed()) return BackendResult.Refused("file_not_shared", "File access changed during recipient verification.")
        return when (val answer = handoff.call(HandoffWire.FROM_ARCHIVE, params)) {
            is ArchiveAnswer.Ok -> {
                val state = (answer.result["state"] as? JsonPrimitive)?.contentOrNull
                val returned = (answer.result["draftId"] as? JsonPrimitive)?.contentOrNull
                if (returned != draftId || state !in STATES) return BackendResult.Uncertain("VictorSMS returned an unexpected draft receipt. Check its review inbox.")
                val receipt = buildJsonObject {
                    put("draft_id", draftId)
                    put("state", if (state == "received") "awaiting_owner" else state!!)
                    put("awaiting_owner", state == "received")
                    put("delivery_confirmed", false)
                }
                BackendResult.Ok(receipt.toString())
            }
            is ArchiveAnswer.Refused -> BackendResult.Refused(answer.code, "VictorSMS refused the media draft. Check the shared conversation and permissions.")
            else -> BackendResult.Uncertain("The media handoff outcome is unknown. Check VictorSMS before retrying.")
        }
    }

    private companion object {
        const val MEDIA_TARGET = "message.draft.media_target"
        val UID = Regex("[a-f0-9]{32}")
        val MEDIA_CAPABILITIES = MediaDraftIds.CAPABILITIES
        val STATES = setOf("received", "submitted", "declined", "failed", "unknown")
    }
}
