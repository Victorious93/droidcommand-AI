package ai.droidcommand.app.ui.models

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

class NightSchoolSnapshotTest {
    private val id = "a".repeat(32)
    private val row = """{"version":"$id","train":30,"exam":10,"base_loss":2.9,"adapter_loss":2.8}"""
    private val report = """{"active":"$id","versions_newest_first":[$row]}"""

    private fun parse(text: String) = NightSchoolSnapshot.read(text.byteInputStream())

    @Test
    fun readsExportAndEmptyHistory() {
        val snapshot = parse(report)
        assertEquals(id, snapshot.active)
        assertEquals(TrainingVersion(id, 30, 10, 2.9, 2.8), snapshot.versions.single())
        assertNull(parse("""{"active":null,"versions_newest_first":[]}""").active)
    }

    @Test
    fun rejectsPrivateFieldsBadNumbersAndAmbiguousVersions() {
        listOf(
            report.replace("30", "-1"),
            report.replace("2.9", "1e999"),
            report.replace("2.8", "\"2.8\""),
            report.replace(row, "$row,$row"),
            report.replaceFirst(id, "b".repeat(32)),
            report.replace(id, "private name"),
            report.replace("\"train\"", "\"reply\":\"secret\",\"train\""),
            report + " ".repeat(65536),
            "{}",
        ).forEach { assertFails { parse(it) } }
    }
}
