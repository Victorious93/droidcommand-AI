package ai.droidcommand.llm.pchost

import ai.droidcommand.llm.routing.InferencePolicy
import ai.droidcommand.remote.RequestCancellation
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
    fun expiredRouteMakesNoConnection() {
        latest = null
        assertNull(turn.complete("question", cancel))
        assertEquals(0, opened)
    }
}
