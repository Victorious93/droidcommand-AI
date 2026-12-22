package ai.droidcommand.app.ui.communications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FolderPageTest {
    private val shares = FolderPage("bot", "conversation")
    private val root = shares.copy(grant = "grant")

    @Test
    fun backPreservesScopeAndDropsOnlyLastHandle() {
        val child = root.copy(trail = listOf("a" to "Photos"))
        val nested = child.copy(trail = child.trail + ("b" to "Photos"))
        assertEquals(child, nested.parent())
        assertEquals(root, child.parent())
    }

    @Test
    fun leavingRootClearsGrantBeforeChangingScope() {
        assertEquals(shares, root.parent())
        assertNull(shares.parent())
    }
}
