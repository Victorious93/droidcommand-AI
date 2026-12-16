package ai.droidcommand.quickcommands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuickActionsTest {
    @Test
    fun `allow-list is fixed and every id is unique`() {
        assertEquals(12, QuickActions.all.size)
        assertEquals(QuickActions.all.map { it.id }.toSet().size, QuickActions.all.size)
        QuickActions.all.forEach { spec ->
            assertTrue(spec.id.isNotBlank(), spec.label)
            assertTrue(spec.label.isNotBlank(), spec.id)
            assertTrue(spec.whatItDoes.isNotBlank(), spec.id)
            assertEquals(spec, QuickActions.byId[spec.id])
        }
    }

    @Test
    fun `harmless actions may skip later confirms and confirm-always actions may not`() {
        val harmless = setOf(
            QuickActions.FLASHLIGHT_ON.id,
            QuickActions.FLASHLIGHT_OFF.id,
            QuickActions.BATTERY_STATUS.id,
            QuickActions.VOLUME_UP.id,
            QuickActions.VOLUME_DOWN.id,
            QuickActions.VOLUME_MUTE.id,
            QuickActions.OPEN_CAMERA.id,
            QuickActions.OPEN_CLOCK.id,
            QuickActions.OPEN_CALCULATOR.id,
        )
        val always = setOf(QuickActions.SET_ALARM.id, QuickActions.DND_ON.id, QuickActions.DND_OFF.id)
        assertEquals(harmless, QuickActions.harmlessIds())
        harmless.forEach { id ->
            val spec = QuickActions.byId.getValue(id)
            assertEquals(QuickRisk.HARMLESS, spec.risk)
            assertTrue(spec.allowsSkip)
        }
        always.forEach { id ->
            val spec = QuickActions.byId.getValue(id)
            assertEquals(QuickRisk.CONFIRM_ALWAYS, spec.risk)
            assertFalse(spec.allowsSkip)
        }
        assertEquals(harmless.size + always.size, QuickActions.all.size)
    }

    @Test
    fun `messaging calls payments wifi and excluded apps are never in the list`() {
        val blob = QuickActions.all.joinToString(" ") { it.id + " " + it.label.lowercase() }
        listOf("sms", "message", "call", "dial", "pay", "wifi", "bluetooth", "victoryped", "victorlink", "zombie", "match").forEach { word ->
            assertFalse(word in blob, word)
        }
        QuickActions.neverAllowedNames.forEach { name ->
            assertFalse(name in QuickActions.byId, name)
        }
        ExcludedQuickLaunch.packages.forEach { pkg ->
            assertTrue(ExcludedQuickLaunch.isExcludedPackage(pkg))
            assertTrue(ExcludedQuickLaunch.isExcludedPackage(pkg.uppercase()))
        }
        assertTrue(ExcludedQuickLaunch.namesPhrase("open victoryped please"))
        assertFalse(ExcludedQuickLaunch.namesPhrase("open the camera"))
    }

    @Test
    fun `confirm text names the action and any alarm time`() {
        val flashlight = QuickMatch(QuickActions.FLASHLIGHT_ON, source = QuickMatchSource.RULES, phrase = "x")
        assertTrue(flashlight.confirmText().contains("flashlight", ignoreCase = true))
        val alarm = QuickMatch(
            QuickActions.SET_ALARM,
            arguments = mapOf("hour" to "7", "minute" to "0"),
            source = QuickMatchSource.RULES,
            phrase = "x",
        )
        val text = alarm.confirmText()
        assertTrue(text.contains("alarm", ignoreCase = true))
        assertTrue("7" in text)
    }
}
