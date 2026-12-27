package ai.droidcommand.app.ui.models

import ai.droidcommand.llm.local.broker.AdvancedModelSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedModelSettingsTextTest {
    @Test
    fun defaultLinesShowSafeDefaults() {
        val lines = AdvancedModelSettingsText.lines(AdvancedModelSettings.defaults())
        assertEquals("VictorSMS priority lock: On", lines[0])
        assertEquals("Interrupt allow-list: Empty", lines[1])
        assertTrue(lines.any { it.contains("1200 MB on 4 GB phones, 800 MB on 3 GB phones") })
        assertTrue(lines.any { it.contains("20%") && it.contains("960 MB on 4 GB, 640 MB on 3 GB") })
        assertTrue(lines.any { it == "Unload idle model after: 90 s" })
        assertTrue(lines.any { it.contains("Off until a PC is paired, then big jobs only") })
        assertTrue(lines.any { it.contains("Draft for approval, never auto-sent") })
        assertTrue(lines.any { it.contains("Hard 2 min, Soon 15 min, Can wait 2 h, Scheduled") })
        assertTrue(lines.any { it.startsWith("Shared base model: Not picked yet") })
        assertTrue(lines.none { it.contains("Don") })
    }

    @Test
    fun resetTextMatchesDefaults() {
        val changed = AdvancedModelSettings.defaults().copy(smsPriorityLock = false)
        assertEquals(
            AdvancedModelSettingsText.lines(AdvancedModelSettings.defaults()),
            AdvancedModelSettingsText.lines(changed.reset()),
        )
    }
}
