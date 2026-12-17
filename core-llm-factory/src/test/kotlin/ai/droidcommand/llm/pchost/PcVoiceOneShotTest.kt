package ai.droidcommand.llm.pchost

import ai.droidcommand.llm.routing.InferencePolicy
import ai.droidcommand.remote.RequestCancellation
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcVoiceOneShotTest {
    private val address = PcHostAddress("https://pc.example.test:8443", "pc.example.test", true)
    private val target = PcHostTarget(PcHostKind.OLLAMA, address, "fixture-model", PcModelLocation.SERVER_LOCAL)
    private val pin = PcVoicePrivateBinding("a".repeat(64), "route-a")
    private val approved = PcVoiceRoute("selection-a", InferencePolicy.PC_ONLY, target, pin, PcModelLocation.SERVER_LOCAL)
    private val cancel = RequestCancellation()
    private var latest: PcVoiceRoute? = approved
    private var measured: Pair<PcHostTarget, PcVoicePrivateBinding>? = target to pin
    private var opened = 0
    private var reads = 0
    private var posts = 0
    private var closed = false
    private var onRead: () -> Unit = {}
    private var respond: () -> String = { "answer" }

    private val turn = PcVoiceOneShot(
        approvedRoute = approved,
        currentRoute = { latest },
        openWithoutCredentials = {
            opened++
            object : PcVoiceOneShotChannel {
                override fun verifiedPeer() = measured

                override fun postReviewedText(text: String, bearer: String): String {
                    posts++
                    assertFalse(closed)
                    assertEquals("question", text)
                    assertEquals("fixture-key", bearer)
                    return respond()
                }

                override fun close() {
                    closed = true
                }
            }
        },
        readBearer = {
            reads++
            onRead()
            "fixture-key"
        },
    )

    @Test
    fun successfulTurnConsumesTheOneAttempt() {
        assertEquals("answer", turn.complete("question", cancel))
        assertNull(turn.complete("question", cancel))
        assertEquals(1, opened)
        assertEquals(1, reads)
        assertEquals(1, posts)
        assertTrue(closed)
    }

    @Test
    fun changedTargetCannotObtainCredential() {
        measured = target.copy(model = "other") to pin
        assertNull(turn.complete("question", cancel))
        assertEquals(1, opened)
        assertEquals(0, reads)
        assertTrue(closed)
    }

    @Test
    fun changedPinDuringCredentialLookupCannotPost() {
        onRead = { measured = target to pin.copy(privatePathId = "route-b") }
        assertNull(turn.complete("question", cancel))
        assertEquals(1, reads)
        assertEquals(0, posts)
        assertTrue(closed)
    }

    @Test
    fun lostResponseDoesNotReplay() {
        respond = { throw IOException("fixture disconnected") }
        assertNull(turn.complete("question", cancel))
        assertNull(turn.complete("question", cancel))
        assertEquals(1, opened)
        assertEquals(1, posts)
        assertTrue(closed)
    }

    @Test
    fun cancelledPostClosesAndSuppressesLateText() {
        respond = {
            cancel.cancel()
            assertTrue(closed)
            "late answer"
        }
        assertNull(turn.complete("question", cancel))
        assertEquals(1, posts)
        assertTrue(closed)
    }

    @Test
    fun jsonChannelPostsOnlyReviewedTextForThePinnedModel() {
        val exchange = JsonExchange(200, """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"answer"}}]}""")
        assertEquals("answer", withJson(exchange).complete("question", cancel))
        assertTrue(exchange.request.contains("\"model\":\"fixture-model\""))
        assertTrue(exchange.request.contains("\"content\":\"question\""))
        assertEquals(1, exchange.postCount)
        assertTrue(exchange.closed)
    }

    @Test
    fun rejectionDoesNotReadTheBodyOrReplay() {
        for (status in listOf(307, 401, 408, 421, 503)) {
            val exchange = JsonExchange(status, "unused")
            val call = withJson(exchange)
            assertNull(call.complete("question", cancel))
            assertNull(call.complete("question", cancel))
            assertEquals(1, exchange.postCount)
            assertEquals(0, exchange.bytesRead)
            assertTrue(exchange.closed)
        }
    }

    @Test
    fun oversizedReplyStopsAfterTheFirstExcessByte() {
        val limit = PcVoiceChatJson.MAX_REPLY_BYTES
        val exchange = JsonExchange(200, "x".repeat(limit * 2))
        assertNull(withJson(exchange).complete("question", cancel))
        assertEquals(limit + 1, exchange.bytesRead)
        assertTrue(exchange.closed)
    }

    private fun withJson(exchange: JsonExchange) = PcVoiceOneShot(
        approvedRoute = approved,
        currentRoute = { latest },
        openWithoutCredentials = { PcVoiceJsonChannel(exchange) },
        readBearer = { "fixture-key" },
    )

    private inner class JsonExchange(private val status: Int, private val response: String) : PcVoiceChatExchange {
        var request = ""
        var bytesRead = 0
        var postCount = 0
        var closed = false

        override fun verifiedPeer() = measured

        override fun postOnce(body: ByteArray, bearer: String): PcVoiceChatReply {
            postCount++
            assertEquals("fixture-key", bearer)
            request = body.decodeToString()
            val stream = object : ByteArrayInputStream(response.encodeToByteArray()) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    super.read(buffer, offset, length).also { if (it > 0) bytesRead += it }
            }
            return PcVoiceChatReply(status, stream)
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun expiredRouteMakesNoConnection() {
        latest = null
        assertNull(turn.complete("question", cancel))
        assertEquals(0, opened)
    }
}
