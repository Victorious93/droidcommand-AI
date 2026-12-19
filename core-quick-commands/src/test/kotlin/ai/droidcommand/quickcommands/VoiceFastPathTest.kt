package ai.droidcommand.quickcommands

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VoiceFastPathTest {
    private val skips = InMemoryQuickSkipStore()
    private val engine = QuickCommandEngine(
        skipStore = skips,
        receipts = InMemoryQuickCommandReceiptStore(),
        audit = QuickCommandAudit { _, _, _ -> true },
        runner = QuickActionRunner { QuickRunResult(true, "ok") },
        enabled = { true },
        localAsk = object : QuickCommandLocalAsk {
            override fun available() = true
            override fun ask(system: String, user: String): String = error("fast path must never ask the local model")
        },
    )
    private val fixed = ZonedDateTime.of(2026, 12, 18, 21, 5, 0, 0, ZoneId.of("America/New_York"))

    private fun route(text: String, quick: Boolean = true) =
        VoiceFastPath.route(text, quick, engine::decide, now = { fixed }, locale = Locale.US)

    @Test
    fun answersTimeAndDateWithoutTheAi() {
        assertEquals(FastPathRoute.Answer("It's 9:05 PM."), route("What time is it?"))
        assertEquals(FastPathRoute.Answer("It's 9:05 PM."), route("hey what's the time please"))
        assertEquals(FastPathRoute.Answer("It's Friday, December 18."), route("What's today's date"))
        // Works even with quick commands off: it changes nothing on the phone.
        assertIs<FastPathRoute.Answer>(route("what day is it", quick = false))
    }

    @Test
    fun harmlessCommandNeedsATapUntilOwnerSkipsIt() {
        val first = route("turn on the flashlight")
        assertIs<FastPathRoute.Confirm>(first)
        assertEquals("Turn on this phone's flashlight? Tap Do it.", first.spoken)
        skips.remember(QuickActions.FLASHLIGHT_ON.id)
        val second = route("turn on the flashlight")
        assertIs<FastPathRoute.RunNow>(second)
        assertEquals(QuickActions.FLASHLIGHT_ON, second.decision.match.action)
    }

    @Test
    fun confirmAlwaysActionNeverRunsHandsFree() {
        skips.remember(QuickActions.DND_ON.id) // ignored: not harmless
        assertIs<FastPathRoute.Confirm>(route("turn on do not disturb"))
    }

    @Test
    fun quickOffOrUnknownOrForbiddenGoesToTheAi() {
        assertEquals(FastPathRoute.NotFast, route("turn on the flashlight", quick = false))
        assertEquals(FastPathRoute.NotFast, route("what is the capital of France"))
        assertEquals(FastPathRoute.NotFast, route("text mom the time"))
        assertEquals(FastPathRoute.NotFast, route("call the time service"))
        assertEquals(FastPathRoute.NotFast, route("   "))
        assertEquals(FastPathRoute.NotFast, route("time ".repeat(60)))
    }

    @Test
    fun nearMissTimeQuestionsAreNotAnsweredLocally() {
        assertTrue(route("what time is it in Tokyo") is FastPathRoute.NotFast)
        assertTrue(route("time for a story") is FastPathRoute.NotFast)
    }
}
