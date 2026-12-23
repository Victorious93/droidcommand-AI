package ai.droidcommand.communications

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReviewedMediaBackendTest {
    private val uid = "a".repeat(32)
    private val other = "b".repeat(32)
    private val recipient = "+15550100142"
    private val path = "content://com.android.externalstorage.documents/document/primary%3ADCIM%2Fphoto.jpg"
    private val jpeg = byteArrayOf(-1, -40, -1, -39)
    private val ctx = BackendContext("caller", "bot", "request-1234", "approved", "approval")
    private val args = mapOf("conversation" to uid, "attachment_ref" to path)

    private inner class Channel : ArchiveChannel {
        val drafts = mutableListOf<JsonObject>()
        var limit = 131072
        var target = uid
        var contact = recipient
        var unavailable = false

        override fun call(operation: String, params: JsonObject): ArchiveAnswer = when (operation) {
            "message.draft.media_target" -> ArchiveAnswer.Ok(
                buildJsonObject {
                    put("version", 1)
                    put("conversation", target)
                    put("recipient", contact)
                    put("max_inline_bytes", limit)
                },
            )
            HandoffWire.FROM_ARCHIVE -> {
                drafts.add(params)
                if (unavailable) {
                    ArchiveAnswer.Unavailable("timeout")
                } else {
                    val receipt = buildJsonObject {
                        put("draftId", params.getValue("draftId"))
                        put("state", "received")
                    }
                    ArchiveAnswer.Ok(receipt)
                }
            }
            else -> error("Unexpected operation")
        }
    }

    private inner class Gateway(private val onRead: () -> Unit = {}) : MediaGateway {
        var reads = 0
        var payload = MediaGateway.Payload("photo.jpg", "image/jpeg", jpeg)

        override fun open(normalizedPath: String): MediaGateway.Blob? = error("Must read a single bounded snapshot")

        override fun readPayload(normalizedPath: String, maxBytes: Int): MediaGateway.Payload {
            assertEquals(path, normalizedPath)
            assertEquals(131072, maxBytes)
            reads++
            onRead()
            return payload
        }
    }

    private fun engine(approval: Boolean = true) = FileShareEngine().also {
        it.grant(
            ShareGrant(
                "grant", ShareSubject(uid, "bot", recipient), listOf(ShareScope.Item(path)),
                setOf(FileOp.SEND), requireApproval = approval, createdAtMs = 1,
            ),
        ).getOrThrow()
    }

    @Test fun `draft carries only approved bytes and resolved recipient`() {
        val channel = Channel()
        val gateway = Gateway()
        val backend = ReviewedMediaBackend(FakeBackend(), channel, engine(), gateway)
        assertNull(backend.availability("communications.send_mms"))
        val result = assertIs<BackendResult.Ok>(backend.call("communications.send_mms", args, ctx))
        val draft = channel.drafts.single()
        assertEquals(MediaDraftIds.of(ctx.caller, ctx.botId, ctx.requestId), draft.getValue("draftId").jsonPrimitive.content)
        assertEquals(recipient, draft.getValue("expected_recipient").jsonPrimitive.content)
        assertEquals(uid, draft.getValue("conversation").jsonPrimitive.content)
        val media = draft.getValue("attachments").jsonArray.single().jsonObject
        assertEquals(Base64.getEncoder().encodeToString(jpeg), media.getValue("data_b64").jsonPrimitive.content)
        assertTrue("attachment_ref" !in draft && "to" !in draft)
        assertEquals("awaiting_owner", Json.parseToJsonElement(result.json).jsonObject.getValue("state").jsonPrimitive.content)
        assertEquals(1, gateway.reads)
    }

    @Test fun `wrong conversation recipient or bot cannot read bytes`() {
        val channel = Channel()
        val gateway = Gateway()
        val backend = ReviewedMediaBackend(FakeBackend(), channel, engine(), gateway)
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args + ("conversation" to other), ctx))
        channel.contact = "+15550100143"
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args, ctx))
        channel.contact = recipient
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args, ctx.copy(botId = "other")))
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args, ctx.copy(autonomy = "auto")))
        assertEquals(0, gateway.reads)
        assertTrue(channel.drafts.isEmpty())
    }

    @Test fun `revocation during read prevents transfer`() {
        val shares = engine()
        val channel = Channel()
        val gateway = Gateway { shares.revoke("grant") }
        val backend = ReviewedMediaBackend(FakeBackend(), channel, shares, gateway)
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args, ctx))
        assertEquals(1, gateway.reads)
        assertTrue(channel.drafts.isEmpty())
    }

    @Test fun `oversize unsupported media and direct recipients are refused`() {
        val channel = Channel()
        val gateway = Gateway()
        val backend = ReviewedMediaBackend(FakeBackend(), channel, engine(), gateway)
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args + ("to" to recipient), ctx))
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args + ("provider" to "textnow"), ctx))
        assertEquals(0, gateway.reads)
        gateway.payload = MediaGateway.Payload("photo.jpg", "image/jpeg", jpeg + ByteArray(131072))
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args, ctx))
        gateway.payload = MediaGateway.Payload("photo.jpg", "image/jpeg", jpeg)
        assertIs<BackendResult.Refused>(
            backend.call("communications.send_voice_message", mapOf("conversation" to uid, "audio_ref" to path), ctx),
        )
        assertTrue(channel.drafts.isEmpty())
    }

    @Test fun `lost acknowledgement does not claim success or retry`() {
        val channel = Channel().also { it.unavailable = true }
        val backend = ReviewedMediaBackend(FakeBackend(), channel, engine(), Gateway())
        assertIs<BackendResult.Uncertain>(backend.call("communications.send_mms", args, ctx))
        assertEquals(1, channel.drafts.size)
    }

    @Test fun `recipient change during read prevents draft handoff`() {
        val channel = Channel()
        val gateway = Gateway { channel.contact = "+15550100999" }
        val backend = ReviewedMediaBackend(FakeBackend(), channel, engine(), gateway)
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args, ctx))
        assertEquals(1, gateway.reads)
        assertTrue(channel.drafts.isEmpty())
    }

    @Test fun `reduced inline allowance during read prevents draft handoff`() {
        val channel = Channel()
        val gateway = Gateway { channel.limit = jpeg.size - 1 }
        val backend = ReviewedMediaBackend(FakeBackend(), channel, engine(), gateway)
        assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args, ctx))
        assertEquals(1, gateway.reads)
        assertTrue(channel.drafts.isEmpty())
    }

    @Test fun `grant revoked during final target lookup prevents media transfer`() {
        val shares = engine()
        val channel = Channel()
        val gateway = Gateway()
        var lookups = 0
        val peer = object : ArchiveChannel {
            override fun call(operation: String, params: JsonObject): ArchiveAnswer {
                val answer = channel.call(operation, params)
                if (operation == "message.draft.media_target" && ++lookups == 2) shares.revoke("grant")
                return answer
            }
        }
        val backend = ReviewedMediaBackend(FakeBackend(), peer, shares, gateway)
        val result = assertIs<BackendResult.Refused>(backend.call("communications.send_mms", args, ctx))
        assertEquals("file_not_shared", result.code)
        assertEquals(2, lookups)
        assertEquals(1, gateway.reads)
        assertTrue(channel.drafts.isEmpty())
    }
}
