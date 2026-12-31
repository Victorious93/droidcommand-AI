package ai.droidcommand.app.shortcuts

import android.content.Intent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AssistEntryTest {
    @Test
    fun assistOpensChatAndLeavesExistingShortcutsIntact() {
        assertEquals(QuickAction.CHAT, QuickAction.fromIntentAction(Intent.ACTION_ASSIST))
        QuickAction.entries.forEach { assertEquals(it, QuickAction.fromIntentAction(it.intentAction)) }
        assertNull(QuickAction.fromIntentAction(null))
        assertNull(QuickAction.fromIntentAction(Intent.ACTION_VOICE_COMMAND))
    }
}
