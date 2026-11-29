package ai.droidcommand.communications

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SharedFolderBackendTest {
    private val uid = "a".repeat(32)
    private val recipient = "+15550100142"
    private val root = "content://com.android.externalstorage.documents/tree/primary%3ADCIM%2FShared"
    private val child = "$root/document/primary%3ADCIM%2FShared%2Fphoto.jpg"
    private val outsider = "$root/document/primary%3ADCIM%2FPrivate%2Fsecret.jpg"
    private val nested = "$root/document/primary%3ADCIM%2FShared%2FNested%2Fsecret.jpg"
    private val context = BackendContext("caller", "bot", "request-1234", "approved", "approval")
    private val args = mapOf("conversation" to uid, "folder_ref" to root)
    private val cap = "communications.list_shared_files"

    private inner class Channel : ArchiveChannel {
        var contact = recipient

        override fun call(operation: String, params: JsonObject): ArchiveAnswer =
            ArchiveAnswer.Ok(
                buildJsonObject {
                    put("conversation", params.getValue("conversation"))
                    put("recipient", contact)
                },
            )
    }

    private inner class Gateway(private val onList: () -> Unit = {}) : MediaGateway {
        var reads = 0

        override fun open(normalizedPath: String): MediaGateway.Blob? = error("Metadata listing must not open bytes")

        override fun listChildren(treeRef: String, limit: Int): MediaGateway.Listing {
            assertEquals(root, treeRef)
            reads++
            onList()
            return MediaGateway.Listing(
                listOf(child, outsider, nested).map { MediaGateway.Entry(it, it.substringAfterLast("%2F"), "image/jpeg", 4L, false) },
                false,
            )
        }
    }

    private fun engine() = FileShareEngine().also {
        it.grant(
            ShareGrant(
                "grant", ShareSubject(uid, "bot", recipient), listOf(ShareScope.Tree(root)),
                setOf(FileOp.BROWSE), allowedRecipients = setOf(recipient), createdAtMs = 1,
            ),
        ).getOrThrow()
    }

    @Test fun `root discovery and child listing never disclose outside or nested entries`() {
        val g = Gateway()
        val backend = SharedFolderBackend(FakeBackend(), Channel(), engine(), g)
        val roots = assertIs<BackendResult.Ok>(backend.call(cap, mapOf("conversation" to uid), context))
        assertTrue(roots.json.contains(root))
        assertEquals(0, g.reads)
        val listing = assertIs<BackendResult.Ok>(backend.call(cap, args, context))
        assertTrue(listing.json.contains(child))
        assertTrue(!listing.json.contains("secret"))
        assertTrue(listing.json.contains("\"truncated\":true"))
        assertEquals(1, g.reads)
        assertTrue(Json.parseToJsonElement(listing.json) is JsonObject)
    }

    @Test fun `wrong bot conversation contact or unapproved request never queries provider`() {
        val channel = Channel()
        val g = Gateway()
        val backend = SharedFolderBackend(FakeBackend(), channel, engine(), g)
        assertIs<BackendResult.Refused>(backend.call(cap, args, context.copy(autonomy = "auto")))
        assertIs<BackendResult.Refused>(backend.call(cap, args, context.copy(botId = "other")))
        assertIs<BackendResult.Refused>(backend.call(cap, args + ("conversation" to "b".repeat(32)), context))
        assertIs<BackendResult.Refused>(backend.call(cap, args + ("folder_ref" to "/sdcard"), context))
        channel.contact = "+15550100143"
        assertIs<BackendResult.Refused>(backend.call(cap, args, context))
        assertEquals(0, g.reads)
    }

    @Test fun `revocation while listing refuses the result`() {
        val shares = engine()
        val g = Gateway { shares.revoke("grant") }
        val backend = SharedFolderBackend(FakeBackend(), Channel(), shares, g)
        assertIs<BackendResult.Refused>(backend.call(cap, args, context))
        assertEquals(1, g.reads)
    }

    @Test fun `catalog requires a distinct permission and approval every time`() {
        val c = requireNotNull(CommsCatalog.get(cap))
        assertEquals(setOf(CommsPermission.BROWSE_SHARED_FILES), c.permissions)
        assertEquals(Approval.OWNER_EVERY_TIME, c.approval)
    }
}
