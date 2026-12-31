package ai.droidcommand.app.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PanelRequestTest {
    @Test
    fun boundsSingleTurnAndNeverOffersTools() {
        assertNull(panelRequest("  "))
        assertNull(panelRequest("x".repeat(2001)))
        val request = requireNotNull(panelRequest("x".repeat(2000)))
        assertTrue(request.tools.isEmpty())
        assertEquals(1, request.messages.size)
        assertEquals(384, request.maxOutputTokens)
    }
}
