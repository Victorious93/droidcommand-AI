package ai.droidcommand.quickcommands

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuickSkipStoreTest {
    @Test
    fun `file store round-trips harmless skips and never keeps dnd`() {
        val file = Files.createTempDirectory("quick-skip").resolve("skips.txt")
        val first = FileQuickSkipStore(file)
        first.remember(QuickActions.VOLUME_UP.id)
        first.remember(QuickActions.DND_ON.id)
        assertEquals(setOf(QuickActions.VOLUME_UP.id), first.remembered())
        val second = FileQuickSkipStore(file)
        assertTrue(second.skips(QuickActions.VOLUME_UP.id))
        assertFalse(second.skips(QuickActions.DND_ON.id))
        second.clear()
        assertTrue(FileQuickSkipStore(file).remembered().isEmpty())
    }
}
