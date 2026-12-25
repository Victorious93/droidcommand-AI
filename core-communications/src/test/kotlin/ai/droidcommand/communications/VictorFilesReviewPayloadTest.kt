package ai.droidcommand.communications

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class VictorFilesReviewPayloadTest {
    private val handle = "01234567-89ab-cdef-0123-456789abcdef"
    private val name = "Picture.png"

    // Synthetic signature-bearing bytes; not a real renderable image.
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    private fun reply(
        bytes: ByteArray = png,
        selected: String = handle,
        displayName: String = name,
        mime: String = "image/png",
    ) = buildJsonObject {
        put("attachmentHandle", selected)
        put("displayName", displayName)
        put("mime", mime)
        put("data_b64", Base64.getEncoder().encodeToString(bytes))
    }

    private fun decode(payload: JsonObject = reply(), limit: Int = 128 * 1024, expectedName: String = name, expectedHandle: String = handle) =
        VictorFilesReviewPayload.decode(payload, expectedHandle, expectedName, limit)

    @Test fun `exact selected snapshot is decoded with centrally sniffed media type`() {
        val result = assertNotNull(decode())
        assertEquals(name, result.safeName)
        assertEquals("image/png", result.mime)
        assertEquals(MediaKind.IMAGE, result.kind)
        assertContentEquals(png, result.bytes)
    }

    @Test fun `foreign handle changed name and invalid expected selection refuse content`() {
        assertNull(decode(reply(selected = "11234567-89ab-cdef-0123-456789abcdef")))
        assertNull(decode(reply(displayName = "Other.png")))
        assertNull(decode(expectedHandle = "provider-file"))
        for (bad in listOf("../Picture.png", "C:\\Picture.png", ".", "bad\u0000.png", "bad\u202e.png")) {
            assertNull(decode(reply(displayName = bad), expectedName = bad))
        }
    }

    @Test fun `exact reply fields and string types are required`() {
        val original = reply()
        assertNull(decode(JsonObject(original + ("uri" to JsonPrimitive("content://private")))))
        for (field in original.keys) {
            assertNull(decode(JsonObject(original - field)))
            assertNull(decode(JsonObject(original + (field to JsonPrimitive(1)))))
        }
    }

    @Test fun `base64 must be canonical bounded and nonempty`() {
        for (bad in listOf("", "AQI", "AQI=\n", "AQ*=", "AR==", "_w==")) {
            assertNull(decode(JsonObject(reply() + ("data_b64" to JsonPrimitive(bad)))))
        }
        // Same decoded PNG signature, but nonzero unused padding bits are not canonical.
        assertNull(decode(JsonObject(reply() + ("data_b64" to JsonPrimitive("iVBORw0KGgp=")))))
        assertNull(decode(reply(bytes = byteArrayOf())))
        assertNull(decode(limit = 0))
        assertNull(decode(limit = -1))
        assertNull(decode(limit = png.size - 1))
        assertContentEquals(png, assertNotNull(decode(limit = png.size)).bytes)
        val exact = png.copyOf(128 * 1024)
        assertContentEquals(exact, assertNotNull(decode(reply(bytes = exact), limit = Int.MAX_VALUE)).bytes)
        assertNull(decode(reply(bytes = exact.copyOf(exact.size + 1)), limit = Int.MAX_VALUE))
    }

    @Test fun `unsupported or mismatched media and dangerous names fail central validation`() {
        assertNull(decode(reply(mime = "image/jpeg")))
        assertNull(decode(reply(bytes = "MZ".toByteArray())))
        assertNull(decode(reply(bytes = "%PDF-1.7".toByteArray(), mime = "application/pdf")))
        assertNull(decode(reply(displayName = "payload.apk.png"), expectedName = "payload.apk.png"))
        val generic = assertNotNull(decode(reply(mime = "application/octet-stream")))
        assertEquals("image/png", generic.mime)
    }

    @Test fun `voice result retains the sniffed audio kind without sending`() {
        val amr = "#!AMR\n".toByteArray()
        val result = assertNotNull(decode(reply(bytes = amr, displayName = "Voice.amr", mime = "audio/amr"), expectedName = "Voice.amr"))
        assertEquals(MediaKind.AUDIO, result.kind)
        assertEquals("audio/amr", result.mime)
        assertContentEquals(amr, result.bytes)
    }

    private val scope = OwnerMediaReview.Scope("bot", "a".repeat(32), "grant", handle, name, "5550100", 4096)

    @Test
    fun ownerDraftIsSingleUseAndBoundToRecipient() {
        val ticket = assertNotNull(OwnerMediaReview.bind(scope, reply()))
        val params = assertNotNull(ticket.consume(scope, reply()))
        assertEquals(JsonPrimitive(ticket.draftId), params["draftId"])
        assertEquals(JsonPrimitive(scope.recipient), params["expected_recipient"])
        assertNull(ticket.consume(scope, reply()))
    }

    @Test
    fun staleOrChangedReviewCannotCreateDraft() {
        var now = 100L
        fun bind() = assertNotNull(OwnerMediaReview.bind(scope, reply()) { now })
        assertNull(bind().consume(scope.copy(recipient = "5550101"), reply()))
        assertNull(bind().consume(scope.copy(grant = "other"), reply()))
        assertNull(bind().consume(scope.copy(limit = 2048), reply()))
        assertNull(bind().consume(scope, reply(bytes = png + byteArrayOf(1))))
        val expired = bind()
        now += 60_000
        assertNull(expired.consume(scope, reply()))
    }

    @Test
    fun expiryDuringPreparationDiscardsDraftAndConsumesTicket() {
        var reads = 0
        val ticket = assertNotNull(
            OwnerMediaReview.bind(scope, reply()) {
                when (++reads) {
                    1 -> 0L
                    2 -> 59_999L
                    else -> 60_000L
                }
            },
        )
        assertNull(ticket.consume(scope, reply()))
        assertEquals(3, reads)
        assertNull(ticket.consume(scope, reply()))
    }

    @Test
    fun reviewWindowIncludesElapsedTimeWhileSuspended() {
        var elapsed = 100L
        val ticket = assertNotNull(OwnerMediaReview.bind(scope, reply()) { elapsed })
        elapsed += 90_000L
        assertNull(ticket.consume(scope, reply()))
        val next = assertNotNull(OwnerMediaReview.bind(scope, reply()) { elapsed })
        elapsed += 59_999L
        assertNotNull(next.consume(scope, reply()))
    }

    @Test
    fun restartWithRotatedHandlesOnlyLooksUpOriginalDraft() {
        val dir = java.nio.file.Files.createTempDirectory("owner-review").toFile()
        try {
            val first = assertNotNull(OwnerMediaReview.bind(scope, reply()))
            val original = OwnerDraftReservations(dir)
            assertEquals(OwnerDraftReservations.Attempt(first.draftId, true), original.reserve(first))
            val nextHandle = "11111111-2222-3333-4444-555555555555"
            val next = assertNotNull(OwnerMediaReview.bind(scope.copy(grant = "new", handle = nextHandle), reply(selected = nextHandle)))
            val restored = OwnerDraftReservations(dir)
            assertEquals(OwnerDraftReservations.Attempt(first.draftId, false), restored.reserve(next))
            assertEquals(true, restored.release(next, first.draftId))
            assertEquals(OwnerDraftReservations.Attempt(next.draftId, true), restored.reserve(next))
            assertEquals(false, original.release(first, first.draftId))
            assertEquals(OwnerDraftReservations.Attempt(next.draftId, false), restored.reserve(first))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptedReservationBlocksRecreationAndOtherConversationsRemainIndependent() {
        val dir = java.nio.file.Files.createTempDirectory("owner-review").toFile()
        try {
            val review = assertNotNull(OwnerMediaReview.bind(scope, reply()))
            val store = OwnerDraftReservations(dir)
            assertNotNull(store.reserve(review))
            dir.listFiles()!!.single().writeText("partial")
            assertNull(OwnerDraftReservations(dir).reserve(review))
            val other = assertNotNull(OwnerMediaReview.bind(scope.copy(conversation = "b".repeat(32)), reply()))
            assertEquals(true, store.reserve(other)?.create)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun statusOnlyCannotCreateEvenIfReservationDisappears() {
        val dir = java.nio.file.Files.createTempDirectory("status-only").toFile()
        try {
            val review = assertNotNull(OwnerMediaReview.bind(scope, reply()))
            val store = OwnerDraftReservations(dir)
            assertNull(store.reserve(review, statusOnly = true))
            assertEquals(false, store.pending(review))
            val prior = assertNotNull(store.reserve(review))
            assertEquals(true, store.pending(review))
            assertEquals(OwnerDraftReservations.Attempt(prior.id, false), store.reserve(review, statusOnly = true))
            assertEquals(true, store.release(review, prior.id))
            assertNull(store.reserve(review, statusOnly = true))
            assertEquals(0, dir.listFiles()!!.size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
