package ai.droidcommand.communications

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Victorious Framework: the backend chain exactly as `CommunicationsModule.provideCommsBackend` builds it,
 * `SharedFolderBackend(ReviewedMediaBackend(CompositeBackend(VictorSMS with hand-off)))`, driven end to end. Each wrapper is
 * unit-tested against a fake; nothing else catches a wrapper that stops delegating, or a media capability that skips review.
 * Keep this construction in step with the module (it is compile-checked there, not run).
 */
class ProductionChainTest {
    private val uid = "c".repeat(32)
    private val recipient = "+15550100199"
    private val path = "content://com.android.externalstorage.documents/document/primary%3ADCIM%2Fpic.jpg"
    private val jpeg = byteArrayOf(-1, -40, -1, -39)
    private val ctx = BackendContext("com.victorious.bots", "bot1", "req-chain-01", "approved", null)

    private class Handoff : ArchiveChannel {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var status = "submitted"
        var reviewOutcome: String? = null

        override fun call(operation: String, params: JsonObject): ArchiveAnswer {
            calls.add(operation to params)
            return when (operation) {
                "message.draft.media_target" -> ArchiveAnswer.Ok(
                    buildJsonObject {
                        put("version", 1)
                        put("conversation", (params["conversation"] as? JsonPrimitive)?.content ?: "")
                        put("recipient", "+15550100199")
                        put("max_inline_bytes", 131072)
                    },
                )
                HandoffWire.FROM_ARCHIVE -> ArchiveAnswer.Ok(
                    buildJsonObject {
                        put("draftId", params.getValue("draftId").jsonPrimitive.content)
                        put("state", "received")
                    },
                )
                HandoffWire.STATUS -> ArchiveAnswer.Ok(
                    buildJsonObject {
                        put("draftId", params.getValue("draftId").jsonPrimitive.content)
                        put("state", status)
                        reviewOutcome?.let { put("review_outcome", it) }
                    },
                )
                else -> ArchiveAnswer.Refused("unsupported_operation", operation)
            }
        }
    }

    private val archive = FakeArchive()
    private val handoff = Handoff()
    private val gateway = object : MediaGateway {
        override fun open(normalizedPath: String): MediaGateway.Blob? = error("media is read as one bounded snapshot")

        override fun readPayload(normalizedPath: String, maxBytes: Int) = MediaGateway.Payload("pic.jpg", "image/jpeg", jpeg)
    }
    private val shares = FileShareEngine()
    private val chain: CommsBackend = SharedFolderBackend(
        ReviewedMediaBackend(CompositeBackend(mapOf(Owner.VICTORSMS to VictorSmsCommsBackend(archive, handoff = handoff))), handoff, shares, gateway),
        handoff,
        shares,
        gateway,
    )

    private fun shareFile() {
        shares.grant(ShareGrant("g1", ShareSubject(uid, "bot1", recipient), listOf(ShareScope.Item(path)), setOf(FileOp.SEND), requireApproval = true, createdAtMs = 1)).getOrThrow()
    }

    private fun json(r: BackendResult) = Json.parseToJsonElement(assertIs<BackendResult.Ok>(r).json).jsonObject

    @Test fun `a text draft and its status go to the hand-off, never to the archive reads, and never probe media`() {
        val d = json(chain.call("communications.create_draft", mapOf("conversation" to uid, "body" to "On my way"), ctx))
        assertEquals("awaiting_owner", d.getValue("state").jsonPrimitive.content)
        assertEquals(listOf(HandoffWire.FROM_ARCHIVE), handoff.calls.map { it.first })
        assertEquals(setOf("draftId", "conversation", "body"), handoff.calls.single().second.keys)
        val s = json(chain.call("communications.get_delivery_status", mapOf("message_id" to d.getValue("draft_id").jsonPrimitive.content), ctx))
        assertEquals("submitted", s.getValue("state").jsonPrimitive.content)
        assertEquals("false", s.getValue("delivery_confirmed").jsonPrimitive.content)
        assertTrue(archive.calls.none { it.first == HandoffWire.FROM_ARCHIVE || it.first == HandoffWire.STATUS }, "drafts never travel the read channel")
    }

    @Test fun `VictorBots can queue once and read a decline with draft and read permissions only`() {
        val rig = Rig(withModel = false, backendOverride = chain)
        val text = "  Synthetic Fleet marker.\nSecond line."
        val args = mapOf("conversation" to uid, "body" to text)
        val requestId = "vb-0123456789abcdef01234567"
        val draftId = "dca-$requestId"
        val draft = "communications.create_draft"
        val status = "communications.get_delivery_status"
        val statusArgs = mapOf("message_id" to draftId)
        val draftGrant = rig.grant(Rig.APP, CommsPermission.CREATE_DRAFTS)
        val readGrant = rig.grant(Rig.APP, CommsPermission.READ_MESSAGES)

        val queued = rig.call(draft, args, rid = requestId, expires = rig.now + 120_000, minV = 1)
        assertEquals("completed", queued.state)
        assertEquals(requestId, queued.getValue("request_id").jsonPrimitive.content)
        val result = queued.getValue("result").jsonObject
        assertEquals(draftId, result.getValue("draft_id").jsonPrimitive.content)
        assertEquals(JsonPrimitive(false), result.getValue("sent"))
        assertEquals(JsonPrimitive(true), result.getValue("awaiting_owner"))
        assertEquals("awaiting_owner", result.getValue("state").jsonPrimitive.content)
        val frame = handoff.calls.single()
        assertEquals(HandoffWire.FROM_ARCHIVE, frame.first)
        assertEquals(
            buildJsonObject {
                put("draftId", draftId)
                put("conversation", uid)
                put("body", text)
            },
            frame.second,
        )

        assertEquals(queued, rig.call(draft, args, rid = requestId, expires = rig.now + 120_000, minV = 1))
        assertEquals(1, handoff.calls.size)
        assertEquals("not_granted", rig.call("communications.send_sms", args).code)
        assertEquals(1, handoff.calls.size)

        handoff.status = "declined" // Simulate only the owner's local Decline in the receiving app.
        handoff.reviewOutcome = "owner_declined"
        val statusRequestId = "vb-status-0123456789abcdef"
        val checked = rig.call(status, statusArgs, rid = statusRequestId)
        assertEquals("completed", checked.state)
        val checkedResult = checked.getValue("result").jsonObject
        assertEquals(draftId, checkedResult.getValue("draft_id").jsonPrimitive.content)
        assertEquals("declined", checkedResult.getValue("state").jsonPrimitive.content)
        assertEquals("owner_declined", checkedResult.getValue("review_outcome").jsonPrimitive.content)
        assertEquals(JsonPrimitive(false), checkedResult.getValue("delivery_confirmed"))
        assertEquals(listOf(HandoffWire.FROM_ARCHIVE, HandoffWire.STATUS), handoff.calls.map { it.first })
        assertEquals(setOf("draftId"), handoff.calls.last().second.keys)
        assertEquals(checked, rig.receipt(statusRequestId))
        assertEquals(checked, rig.call(status, statusArgs, rid = statusRequestId))
        assertEquals(2, handoff.calls.size)

        rig.grants.revoke(readGrant.id)
        rig.grants.revoke(draftGrant.id)
        assertEquals("not_granted", rig.call(status, statusArgs).code)
        assertEquals("not_granted", rig.receipt(statusRequestId).code)
        assertEquals("not_granted", rig.call(status, statusArgs, rid = statusRequestId).code)
        assertEquals("not_granted", rig.call(draft, args).code)
        assertEquals(2, handoff.calls.size)
        assertTrue(rig.approvals.pending().isEmpty())
        assertTrue(rig.model.prompts.isEmpty())
    }

    @Test fun `a read capability passes through both wrappers to the archive channel`() {
        archive.answer = { _, _ -> ArchiveAnswer.Ok(buildJsonObject { put("conversations", kotlinx.serialization.json.JsonArray(emptyList())) }) }
        assertIs<BackendResult.Ok>(chain.call("communications.list_conversations", emptyMap(), ctx))
        assertTrue(archive.calls.any { it.first == ArchiveWire.LIST })
        assertTrue(handoff.calls.isEmpty(), "reads never use the approval-gated channel")
    }

    @Test fun `an MMS with a shared file becomes one review draft with the verified recipient, and nothing else is sent`() {
        shareFile()
        val r = json(chain.call("communications.send_mms", mapOf("conversation" to uid, "attachment_ref" to path, "body" to "pic"), ctx))
        assertEquals("awaiting_owner", r.getValue("state").jsonPrimitive.content)
        assertEquals("false", r.getValue("delivery_confirmed").jsonPrimitive.content)
        assertEquals(listOf("message.draft.media_target", "message.draft.media_target", HandoffWire.FROM_ARCHIVE), handoff.calls.map { it.first })
        assertEquals(handoff.calls.first().second, handoff.calls[1].second)
        val draft = handoff.calls.last().second
        assertEquals("mms", draft.getValue("channel").jsonPrimitive.content)
        assertEquals(recipient, draft.getValue("expected_recipient").jsonPrimitive.content)
        assertEquals(1, draft.getValue("attachments").jsonArray.size)
        assertTrue(archive.calls.none { it.first == HandoffWire.FROM_ARCHIVE })
    }

    @Test fun `no media capability can skip the review hand-off or the file grant`() {
        for (cap in listOf("communications.send_mms", "communications.send_attachment", "communications.send_voice_message")) {
            val ref = if (cap.endsWith("voice_message")) "audio_ref" else "attachment_ref"
            val unshared = chain.call(cap, mapOf("conversation" to uid, ref to path), ctx)
            assertIs<BackendResult.Refused>(unshared, "$cap without a grant")
            assertEquals("file_not_shared", unshared.code, cap)
            val toNumber = chain.call(cap, mapOf("to" to "+15550100000", "conversation" to uid, ref to path), ctx)
            assertEquals("send_by_conversation", assertIs<BackendResult.Refused>(toNumber, "$cap with a number").code, cap)
        }
        assertTrue(handoff.calls.none { it.first == HandoffWire.FROM_ARCHIVE }, "nothing was handed over without a grant")
        assertTrue(archive.calls.isEmpty(), "and the carrier path in the inner backend was never reached")
    }

    @Test fun `availability follows the right probe for each capability and leaves unrelated ones alone`() {
        assertNull(chain.availability("communications.create_draft"), "text hand-off follows the archive pairing")
        assertNull(chain.availability("communications.send_mms"), "media follows the media_target probe")
        assertNull(chain.availability("communications.list_shared_files"))
        assertTrue(chain.availability("communications.get_style_profile")!!.contains("not connected"), "VictorBots is not connected and says so")
        handoff.calls.clear()
        archive.caps = ArchiveAnswer.Unavailable("VictorSMS is not paired.")
        // Probe results are cached by the connector, so use a fresh chain for the unpaired case.
        val fresh = SharedFolderBackend(
            ReviewedMediaBackend(CompositeBackend(mapOf(Owner.VICTORSMS to VictorSmsCommsBackend(archive, handoff = handoff))), handoff, shares, gateway),
            handoff, shares, gateway,
        )
        assertEquals("VictorSMS is not paired.", fresh.availability("communications.create_draft"))
    }
}
