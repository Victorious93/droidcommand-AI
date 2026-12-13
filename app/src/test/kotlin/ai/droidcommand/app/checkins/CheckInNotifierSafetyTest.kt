package ai.droidcommand.app.checkins

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins notify-only: the notification source must open the app to the result and
 * must not add reply/approve action buttons. Reads the Kotlin file so this runs
 * on the JVM without a device.
 */
class CheckInNotifierSafetyTest {
    private val moduleDir: File = listOf(File("."), File("app")).first {
        File(it, "src/main/kotlin/ai/droidcommand/app/checkins/CheckInNotifier.kt").isFile
    }
    private val source = File(moduleDir, "src/main/kotlin/ai/droidcommand/app/checkins/CheckInNotifier.kt").readText()

    @Test
    fun `the notification has a tap target and no action buttons`() {
        assertTrue(source.contains("setContentIntent"))
        assertTrue(source.contains("EXTRA_NOTE_ID"))
        assertTrue(source.contains("ACTION_OPEN"))
        assertFalse(source.contains("addAction"))
        assertFalse(source.contains("setFullScreenIntent"))
        assertFalse(source.contains("RemoteInput"))
    }
}
