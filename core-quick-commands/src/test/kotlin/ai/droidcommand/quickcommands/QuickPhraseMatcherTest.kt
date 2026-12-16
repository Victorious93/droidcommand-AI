package ai.droidcommand.quickcommands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuickPhraseMatcherTest {
    private fun id(phrase: String): String? = QuickPhraseMatcher.match(phrase)?.action?.id

    @Test
    fun `flashlight turns on and off from common phrasings`() {
        listOf(
            "turn on the flashlight",
            "Turn on flashlight",
            "please turn on the flashlight",
            "flashlight on",
            "torch on",
            "switch on the torch",
            "enable the flashlight",
            "put the flashlight on",
        ).forEach { phrase ->
            assertEquals(QuickActions.FLASHLIGHT_ON.id, id(phrase), phrase)
        }
        listOf(
            "turn off the flashlight",
            "flashlight off",
            "torch off",
            "disable the flashlight",
            "switch the torch off",
        ).forEach { phrase ->
            assertEquals(QuickActions.FLASHLIGHT_OFF.id, id(phrase), phrase)
        }
    }

    @Test
    fun `battery status matches including apostrophes`() {
        listOf(
            "what's my battery",
            "whats my battery",
            "what is my battery",
            "battery",
            "battery level",
            "how much battery",
            "check battery",
            "show the battery percent",
        ).forEach { phrase ->
            assertEquals(QuickActions.BATTERY_STATUS.id, id(phrase), phrase)
        }
    }

    @Test
    fun `volume up down and mute`() {
        assertEquals(QuickActions.VOLUME_UP.id, id("volume up"))
        assertEquals(QuickActions.VOLUME_UP.id, id("turn up the volume"))
        assertEquals(QuickActions.VOLUME_UP.id, id("louder"))
        assertEquals(QuickActions.VOLUME_DOWN.id, id("volume down"))
        assertEquals(QuickActions.VOLUME_DOWN.id, id("turn the volume down"))
        assertEquals(QuickActions.VOLUME_DOWN.id, id("quieter"))
        assertEquals(QuickActions.VOLUME_MUTE.id, id("mute"))
        assertEquals(QuickActions.VOLUME_MUTE.id, id("mute volume"))
        assertEquals(QuickActions.VOLUME_MUTE.id, id("silence media"))
    }

    @Test
    fun `open camera clock and calculator`() {
        assertEquals(QuickActions.OPEN_CAMERA.id, id("open the camera"))
        assertEquals(QuickActions.OPEN_CAMERA.id, id("open camera"))
        assertEquals(QuickActions.OPEN_CAMERA.id, id("camera"))
        assertEquals(QuickActions.OPEN_CLOCK.id, id("open the clock"))
        assertEquals(QuickActions.OPEN_CLOCK.id, id("open alarms"))
        assertEquals(QuickActions.OPEN_CALCULATOR.id, id("open the calculator"))
        assertEquals(QuickActions.OPEN_CALCULATOR.id, id("launch calc"))
        assertFalse(QuickPhraseMatcher.refuses("open the calculator"))
    }

    @Test
    fun `do not disturb on and off`() {
        assertEquals(QuickActions.DND_ON.id, id("turn on Do Not Disturb"))
        assertEquals(QuickActions.DND_ON.id, id("dnd"))
        assertEquals(QuickActions.DND_ON.id, id("enable dnd"))
        assertEquals(QuickActions.DND_ON.id, id("do not disturb on"))
        assertEquals(QuickActions.DND_OFF.id, id("turn off Do Not Disturb"))
        assertEquals(QuickActions.DND_OFF.id, id("dnd off"))
        assertEquals(QuickActions.DND_OFF.id, id("disable dnd"))
    }

    @Test
    fun `alarm times parse 12 hour and 24 hour`() {
        fun alarm(phrase: String, hour: Int, minute: Int) {
            val match = assertNotNull(QuickPhraseMatcher.match(phrase), phrase)
            assertEquals(QuickActions.SET_ALARM.id, match.action.id, phrase)
            assertEquals(hour.toString(), match.arguments["hour"], phrase)
            assertEquals(minute.toString(), match.arguments["minute"], phrase)
        }
        alarm("set an alarm for 7", 7, 0)
        alarm("set alarm for 7am", 7, 0)
        alarm("set an alarm for 7:30", 7, 30)
        alarm("set alarm at 7pm", 19, 0)
        alarm("wake me at 7", 7, 0)
        alarm("set alarm for 0", 0, 0)
        alarm("set alarm for 19", 19, 0)
        alarm("set an alarm for 12pm", 12, 0)
        alarm("set an alarm for 12am", 0, 0)
    }

    @Test
    fun `near misses must not match`() {
        listOf(
            "volume",
            "set alarm",
            "set an alarm",
            "wake me",
            "send a text",
            "text mom",
            "call mom",
            "dial 911",
            "turn on wifi",
            "turn on wi-fi",
            "turn on bluetooth",
            "turn on airplane mode",
            "pay my bill",
            "send money",
            "wipe the phone",
            "root my phone",
            "increase brightness",
            "open victoryped",
            "open victorlink64",
            "open match victorious",
            "open zombies",
            "email bob",
            "buy something",
            "flashlight and then send sms",
            "what's the wifi password",
            "set alarm for 24",
            "set alarm for 7:60",
            "set alarm for 13am",
            "",
            "   ",
        ).forEach { phrase ->
            assertNull(QuickPhraseMatcher.match(phrase), phrase)
        }
        assertTrue(QuickPhraseMatcher.refuses("send a text"))
        assertTrue(QuickPhraseMatcher.refuses("open victoryped"))
        assertFalse(QuickPhraseMatcher.refuses("power left"))
    }

    @Test
    fun `rule matches are tagged as rules not a model`() {
        val match = assertNotNull(QuickPhraseMatcher.match("volume down"))
        assertEquals(QuickMatchSource.RULES, match.source)
        assertEquals("volume down", match.phrase)
    }
}
