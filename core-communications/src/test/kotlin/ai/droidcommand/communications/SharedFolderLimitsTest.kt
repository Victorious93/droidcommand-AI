package ai.droidcommand.communications

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Limit, truncation, name-sanitising and recipient-scoping rules of [SharedFolderBackend] that the main test does not pin. */
class SharedFolderLimitsTest {
    private val uid = "a".repeat(32)
    private val recipient = "+15550100142"
    private val root = "content://com.android.externalstorage.documents/tree/primary%3ADCIM%2FShared"
    private val context = BackendContext("caller", "bot", "request-1234", "approved", "approval")
    private val cap = "communications.list_shared_files"

    private class Channel(private val contact: String) : ArchiveChannel {
        override fun call(operation: String, params: JsonObject): ArchiveAnswer = ArchiveAnswer.Ok(
            buildJsonObject {
                put("conversation", params.getValue("conversation"))
                put("recipient", contact)
            },
        )
    }

    private class Gateway(private val listing: MediaGateway.Listing) : MediaGateway {
        var lastLimit = -1
        override fun open(normalizedPath: String): MediaGateway.Blob? = error("Metadata listing must not open bytes")
        override fun listChildren(treeRef: String, limit: Int): MediaGateway.Listing {
            lastLimit = limit
            return listing
        }
    }

    private fun file(name: String) = "$root/document/primary%3ADCIM%2FShared%2F$name"

    private fun engine(allowed: Set<String>? = setOf(recipient)) = FileShareEngine().also {
        it.grant(
            ShareGrant(
                "grant", ShareSubject(uid, "bot", recipient), listOf(ShareScope.Tree(root, false)),
                setOf(FileOp.BROWSE), allowedRecipients = allowed, createdAtMs = 1,
            ),
        ).getOrThrow()
    }

    private fun backend(listing: MediaGateway.Listing, shares: FileShareEngine = engine(), contact: String = recipient) =
        SharedFolderBackend(FakeBackend(), Channel(contact), shares, Gateway(listing))

    private fun entries(json: String): JsonArray = Json.parseToJsonElement(json).jsonObject.getValue("entries") as JsonArray

    @Test fun `limit outside 1 to 20 or not a number is refused before any provider call`() {
        val gateway = Gateway(MediaGateway.Listing(emptyList(), false))
        val b = SharedFolderBackend(FakeBackend(), Channel(recipient), engine(), gateway)
        for (bad in listOf("0", "-1", "21", "abc", "")) {
            val r = assertIs<BackendResult.Refused>(b.call(cap, mapOf("conversation" to uid, "folder_ref" to root, "limit" to bad), context))
            assertEquals("invalid_limit", r.code)
        }
        assertEquals(-1, gateway.lastLimit)
    }

    @Test fun `a valid limit is passed to the provider and the default is 20`() {
        val gateway = Gateway(MediaGateway.Listing(emptyList(), false))
        val b = SharedFolderBackend(FakeBackend(), Channel(recipient), engine(), gateway)
        assertIs<BackendResult.Ok>(b.call(cap, mapOf("conversation" to uid, "folder_ref" to root, "limit" to "5"), context))
        assertEquals(5, gateway.lastLimit)
        assertIs<BackendResult.Ok>(b.call(cap, mapOf("conversation" to uid, "folder_ref" to root), context))
        assertEquals(20, gateway.lastLimit)
    }

    @Test fun `a malformed conversation id is refused`() {
        val b = backend(MediaGateway.Listing(emptyList(), false))
        val r = assertIs<BackendResult.Refused>(b.call(cap, mapOf("conversation" to "not-a-uid", "folder_ref" to root), context))
        assertEquals("invalid_conversation", r.code)
    }

    @Test fun `provider returning more entries than the limit is a failure not a listing`() {
        val many = (1..3).map { MediaGateway.Entry(file("f$it.jpg"), "f$it.jpg", "image/jpeg", 1L, false) }
        val b = backend(MediaGateway.Listing(many, false))
        assertIs<BackendResult.Failed>(b.call(cap, mapOf("conversation" to uid, "folder_ref" to root, "limit" to "2"), context))
    }

    @Test fun `provider truncation is reported and duplicate refs appear once`() {
        val dup = MediaGateway.Entry(file("a.jpg"), "a.jpg", "image/jpeg", 1L, false)
        val b = backend(MediaGateway.Listing(listOf(dup, dup), true))
        val ok = assertIs<BackendResult.Ok>(b.call(cap, mapOf("conversation" to uid, "folder_ref" to root), context))
        assertEquals(1, entries(ok.json).size)
        assertTrue((Json.parseToJsonElement(ok.json).jsonObject.getValue("truncated") as JsonPrimitive).boolean)
    }

    @Test fun `names lose control characters and are cut to 100, negative sizes and long mimes are bounded`() {
        val name = "a\u0000b\nc" + "x".repeat(200)
        val e = MediaGateway.Entry(file("a.jpg"), name, "m".repeat(300), -5L, false)
        val ok = assertIs<BackendResult.Ok>(backend(MediaGateway.Listing(listOf(e), false)).call(cap, mapOf("conversation" to uid, "folder_ref" to root), context))
        val obj = entries(ok.json).single().jsonObject
        val shown = (obj.getValue("name") as JsonPrimitive).content
        assertEquals(100, shown.length)
        assertTrue(shown.none(Char::isISOControl))
        assertTrue(shown.startsWith("abc"))
        assertEquals(100, (obj.getValue("mime") as JsonPrimitive).content.length)
        assertTrue("size" !in obj)
    }

    @Test fun `a grant limited to another recipient exposes no roots and no listing`() {
        val shares = engine(allowed = setOf("+15550100999"))
        val gateway = Gateway(MediaGateway.Listing(emptyList(), false))
        val b = SharedFolderBackend(FakeBackend(), Channel(recipient), shares, gateway)
        val roots = assertIs<BackendResult.Ok>(b.call(cap, mapOf("conversation" to uid), context))
        assertEquals(0, entries(roots.json).size)
        assertIs<BackendResult.Refused>(b.call(cap, mapOf("conversation" to uid, "folder_ref" to root), context))
        assertEquals(-1, gateway.lastLimit)
    }

    @Test fun `other capabilities are delegated to the inner backend untouched`() {
        val inner = FakeBackend()
        val b = SharedFolderBackend(inner, Channel(recipient), engine(), Gateway(MediaGateway.Listing(emptyList(), false)))
        assertIs<BackendResult.Ok>(b.call("communications.read_conversation", mapOf("conversation" to uid), context))
        assertEquals("communications.read_conversation", inner.calls.single().first)
    }
}
