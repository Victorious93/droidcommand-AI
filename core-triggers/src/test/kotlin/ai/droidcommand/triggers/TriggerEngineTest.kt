package ai.droidcommand.triggers

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TriggerEngineTest {
    private var now = 1_000_000L
    private var on = true
    private val store = InMemoryTriggerStore()
    private val engine = TriggerEngine(store, enabled = { on }, clock = { now })

    private fun sms(text: String = "Your code is 1234", pkg: String = MESSAGES, ongoing: Boolean = false) =
        TriggerEvent.NotificationPosted(pkg, "Bank", text, ongoing, now)

    private fun add(condition: TriggerCondition, action: TriggerAction, name: String = "Rule"): TriggerRule =
        (engine.create(name, condition, action) as TriggerDraft.Ok).rule

    @Test
    fun masterOffFiresNothing() {
        add(TriggerCondition.NotificationFrom(MESSAGES), TriggerAction.SpeakNotification)
        on = false
        assertTrue(engine.onEvent(sms()).isEmpty())
    }

    @Test
    fun harmlessQuickCommandRunsWithoutAskingOnlyWhenTicked() {
        add(TriggerCondition.PowerChange(connected = true), TriggerAction.QuickCommand("flashlight_off", runWithoutAsking = true))
        add(TriggerCondition.PowerChange(connected = true), TriggerAction.QuickCommand("volume_down"))
        val out = engine.onEvent(TriggerEvent.Power(connected = true, atMillis = now))
        assertEquals(2, out.size)
        assertIs<TriggerOutcome.RunQuick>(out[0])
        assertIs<TriggerOutcome.OfferQuick>(out[1])
    }

    @Test
    fun confirmAlwaysActionIsNeverRunWithoutATap() {
        val rule = add(TriggerCondition.PowerChange(connected = false), TriggerAction.QuickCommand("dnd_on", runWithoutAsking = true))
        assertEquals(false, (rule.action as TriggerAction.QuickCommand).runWithoutAsking)
        val out = engine.onEvent(TriggerEvent.Power(connected = false, atMillis = now))
        assertIs<TriggerOutcome.OfferQuick>(out.single())
    }

    @Test
    fun appLaunchIsOfferedEvenWhenTicked() {
        val rule = add(TriggerCondition.PowerChange(connected = true), TriggerAction.QuickCommand("open_camera", runWithoutAsking = true))
        assertEquals(false, (rule.action as TriggerAction.QuickCommand).runWithoutAsking)
        assertIs<TriggerOutcome.OfferQuick>(engine.onEvent(TriggerEvent.Power(connected = true, atMillis = now)).single())
    }

    @Test
    fun containsMatchesTitleOrTextCaseInsensitive() {
        add(TriggerCondition.NotificationFrom(MESSAGES, contains = "CODE"), TriggerAction.SpeakNotification)
        val spoken = engine.onEvent(sms()).single()
        assertIs<TriggerOutcome.Speak>(spoken)
        assertEquals("Bank. Your code is 1234", spoken.text)
        now += TriggerLimits.COOLDOWN_MS
        assertTrue(engine.onEvent(sms("Lunch?")).isEmpty())
    }

    @Test
    fun ownExcludedAndOngoingNotificationsAreIgnored() {
        add(TriggerCondition.NotificationFrom(MESSAGES), TriggerAction.SpeakNotification)
        assertTrue(engine.onEvent(sms(ongoing = true)).isEmpty())
        assertTrue(engine.onEvent(sms(pkg = TriggerValidator.OWN_PACKAGE)).isEmpty())
        assertTrue(engine.onEvent(sms(pkg = "com.victorious.zombie")).isEmpty())
    }

    @Test
    fun cannotWatchOwnOrExcludedApp() {
        assertIs<TriggerDraft.Invalid>(engine.create("x", TriggerCondition.NotificationFrom(TriggerValidator.OWN_PACKAGE), TriggerAction.SpeakNotification))
        assertIs<TriggerDraft.Invalid>(engine.create("x", TriggerCondition.NotificationFrom("com.victorious.match"), TriggerAction.SpeakNotification))
        assertIs<TriggerDraft.Invalid>(engine.create("x", TriggerCondition.NotificationFrom("not a package"), TriggerAction.SpeakNotification))
    }

    @Test
    fun rejectsUnknownActionsAndBadCombos() {
        assertIs<TriggerDraft.Invalid>(engine.create("x", TriggerCondition.PowerChange(true), TriggerAction.QuickCommand("send_sms", true)))
        assertIs<TriggerDraft.Invalid>(engine.create("x", TriggerCondition.PowerChange(true), TriggerAction.SpeakNotification))
        assertIs<TriggerDraft.Invalid>(engine.create("x", TriggerCondition.PowerChange(true), TriggerAction.OfferPhoneTask(" ")))
        assertIs<TriggerDraft.Invalid>(engine.create("x", TriggerCondition.PowerChange(true), TriggerAction.OfferPhoneTask("open VictorOps Zombies")))
        assertIs<TriggerDraft.Invalid>(engine.create(" ", TriggerCondition.PowerChange(true), TriggerAction.QuickCommand("battery_status")))
    }

    @Test
    fun cooldownThenDailyCap() {
        add(TriggerCondition.NotificationFrom(MESSAGES), TriggerAction.OfferPhoneTask("Open my bank app"))
        assertEquals(1, engine.onEvent(sms()).size)
        now += 1_000
        assertTrue(engine.onEvent(sms()).isEmpty())
        repeat(TriggerLimits.MAX_FIRINGS_PER_RULE_PER_DAY - 1) {
            now += TriggerLimits.COOLDOWN_MS
            assertEquals(1, engine.onEvent(sms()).size)
        }
        now += TriggerLimits.COOLDOWN_MS
        assertTrue(engine.onEvent(sms()).isEmpty())
        now += 86_400_000L
        assertEquals(1, engine.onEvent(sms()).size)
    }

    @Test
    fun oneEventFiresAtMostThreeRules() {
        repeat(5) { add(TriggerCondition.PowerChange(true), TriggerAction.QuickCommand("battery_status"), name = "r$it") }
        assertEquals(TriggerLimits.MAX_RULES_PER_EVENT, engine.onEvent(TriggerEvent.Power(true, now)).size)
    }

    @Test
    fun hourlyCapAcrossAllRules() {
        repeat(TriggerLimits.MAX_RULES) { add(TriggerCondition.NotificationFrom("com.app$it.x"), TriggerAction.QuickCommand("battery_status"), name = "r$it") }
        var fired = 0
        repeat(TriggerLimits.MAX_RULES) { i ->
            repeat(3) {
                fired += engine.onEvent(sms(pkg = "com.app$i.x")).size
                now += 1
            }
            now += TriggerLimits.COOLDOWN_MS
        }
        assertTrue(fired <= TriggerLimits.MAX_FIRINGS_PER_HOUR, "fired $fired")
    }

    @Test
    fun pausedRuleDoesNotFireAndRuleCapHolds() {
        val rule = add(TriggerCondition.PowerChange(true), TriggerAction.QuickCommand("battery_status"))
        engine.pause(rule.id, true)
        assertTrue(engine.onEvent(TriggerEvent.Power(true, now)).isEmpty())
        repeat(TriggerLimits.MAX_RULES - 1) { add(TriggerCondition.PowerChange(false), TriggerAction.QuickCommand("battery_status")) }
        assertIs<TriggerDraft.Invalid>(engine.create("one too many", TriggerCondition.PowerChange(false), TriggerAction.QuickCommand("battery_status")))
    }

    @Test
    fun historyNeverHoldsNotificationText() {
        add(TriggerCondition.NotificationFrom(MESSAGES), TriggerAction.SpeakNotification)
        engine.onEvent(sms("secret 998877"))
        assertTrue(engine.history().none { "998877" in it.detail || "998877" in it.ruleName })
        engine.applyMaster(false)
        assertTrue(engine.history().isEmpty())
    }

    @Test
    fun fileStoreRoundTripsAndDropsTamperedRules() {
        val file = Files.createTempDirectory("trig").resolve("t.txt")
        val fileStore = FileTriggerStore(file)
        val fileEngine = TriggerEngine(fileStore, enabled = { true }, clock = { now })
        fileEngine.create("Code\nreader", TriggerCondition.NotificationFrom(MESSAGES, "code"), TriggerAction.SpeakNotification)
        fileEngine.create("Plugged", TriggerCondition.PowerChange(true), TriggerAction.QuickCommand("flashlight_on", true))
        fileEngine.create("Task", TriggerCondition.PowerChange(false), TriggerAction.OfferPhoneTask("Open the news\nand read"))
        val reloaded = FileTriggerStore(file).list()
        assertEquals(fileStore.list(), reloaded)
        assertEquals(3, reloaded.size)
        // Hand-edited file tries to make DND run without asking and watch an excluded app.
        Files.writeString(
            file,
            Files.readString(file) +
                "\n%%\nid=evil1\nname=x\ncreated=1\nwhen=power\nconnected=true\ndo=quick\naction=dnd_on\nnoAsk=true" +
                "\n%%\nid=evil2\nname=y\ncreated=1\nwhen=notification\npackage=com.victorious.zombie\ndo=speak",
        )
        val after = FileTriggerStore(file).list()
        assertEquals(4, after.size)
        val dnd = after.first { it.id == "evil1" }.action as TriggerAction.QuickCommand
        assertEquals(false, dnd.runWithoutAsking)
    }

    private companion object {
        const val MESSAGES = "com.google.android.apps.messaging"
    }
}
