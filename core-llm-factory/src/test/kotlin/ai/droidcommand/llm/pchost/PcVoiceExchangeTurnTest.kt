package ai.droidcommand.llm.pchost

import ai.droidcommand.llm.routing.InferencePolicy
import ai.droidcommand.remote.RequestCancellation
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcVoiceExchangeTurnTest {
    private val address = PcHostAddress("https://pc.example.test:8443", "pc.example.test", true)
    private val target = PcHostTarget(PcHostKind.OLLAMA, address, "fixture-model", PcModelLocation.SERVER_LOCAL)
    private val binding = PcVoicePrivateBinding("a".repeat(64), "fixture-path")
    private val approved = PcVoiceRoute("fixture", InferencePolicy.PC_ONLY, target, binding, PcModelLocation.SERVER_LOCAL)
    private val cancel = RequestCancellation()
    private var latest: PcVoiceRoute? = approved
    private var peer: Pair<PcHostTarget, PcVoicePrivateBinding>? = target to binding
    private var reads = 0
    private var writes = 0
    private var closed = false
    private var onRead: () -> Unit = {}
    private val reply = """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"answer"}}]}"""

    private fun fixture(
        duplicate: Boolean = false,
        skip: Boolean = false,
        onPost: () -> Unit = {},
    ) = PcVoiceExchangeTurn(approved, { latest }, {
        object : PcVoiceAuthenticatedExchange {
            override fun postOnce(
                body: ByteArray,
                authorize: (measure: () -> Pair<PcHostTarget, PcVoicePrivateBinding>?) -> String?,
            ): PcVoiceChatReply? {
                if (!skip) {
                    val token = authorize { peer } ?: return null
                    assertEquals("fixture-token", token)
                    if (duplicate) assertNull(authorize { peer })
                    assertTrue(body.decodeToString().contains("question"))
                    writes++
                    onPost()
                }
                return PcVoiceChatReply(200, ByteArrayInputStream(reply.encodeToByteArray()))
            }

            override fun close() {
                closed = true
            }
        }
    }, {
        reads++
        onRead()
        "fixture-token"
    })

    @Test
    fun matchingExchangeMayReadOnlyOnce() {
        val turn = fixture()
        assertEquals("answer", turn.complete("question", cancel))
        assertNull(turn.complete("question", cancel))
        assertEquals(1, reads)
        assertEquals(1, writes)
        assertTrue(closed)
    }

    @Test
    fun unverifiedExchangeCannotRead() {
        peer = target to binding.copy(privatePathId = "different")
        assertNull(fixture().complete("question", cancel))
        assertEquals(0, reads)
        assertEquals(0, writes)
    }

    @Test
    fun endDuringLookupClosesAndWithholdsBearer() {
        onRead = { cancel.cancel() }
        assertNull(fixture().complete("question", cancel))
        assertTrue(closed)
        assertEquals(1, reads)
        assertEquals(0, writes)
    }

    @Test
    fun lostPeerDuringLookupWithholdsBearer() {
        onRead = { peer = null }
        assertNull(fixture().complete("question", cancel))
        assertEquals(1, reads)
        assertEquals(0, writes)
    }

    @Test
    fun duplicateCallbackCannotReadAgainOrProduceAcceptedReply() {
        assertNull(fixture(duplicate = true).complete("question", cancel))
        assertEquals(1, reads)
        assertTrue(closed)
    }

    @Test
    fun missingAuthorizationAndLateRepliesAreIgnored() {
        assertNull(fixture(skip = true).complete("question", cancel))
        assertEquals(0, reads)
        assertNull(fixture(onPost = { latest = null }).complete("question", cancel))
        assertEquals(1, writes)
    }
}
