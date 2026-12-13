@file:Suppress("ktlint:standard:property-naming")

package ai.droidcommand.systemsettings

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InMemoryBackupStore : BackupStore {
    val items = LinkedHashMap<String, TableBackup>()
    var failSave = false
    override fun list() = items.values.sortedByDescending { it.createdAt }
    override fun get(id: String) = items[id]
    override fun save(backup: TableBackup) {
        if (failSave) throw java.io.IOException("disk full")
        items[backup.id] = backup
    }
    override fun pruneAuto(table: SettingsTable, userId: Int, keep: Int): Int {
        val old = list().filter { it.reason == BackupReason.AUTO && it.table == table.wire && it.userId == userId }.drop(keep)
        old.forEach { items.remove(it.id) }
        return old.size
    }
}

class BackupTest {
    private var t = 10_000L
    private var n = 0

    private fun service(h: Harness, store: BackupStore = InMemoryBackupStore(), keepAuto: Int = 10) =
        BackupService(h.engine, store, { h.device }, { t++ }, { "bk-%08d".format(++n) }, keepAuto)

    @Test
    fun backupCopiesTheWholeTable() {
        val h = Harness()
        h.standard.put(G, "dca_a", "1")
        h.standard.put(G, "dca_b", "")
        h.standard.put(S, "dca_sys", "x")
        val store = InMemoryBackupStore()
        val r = service(h, store).backup(G, BackupReason.MANUAL)
        val b = assertIs<BackupResult.Saved>(r).backup
        assertEquals(mapOf("dca_a" to "1", "dca_b" to ""), b.entries)
        assertEquals("global", b.table)
        assertEquals(0, b.userId)
        assertEquals(1, store.items.size)
    }

    @Test
    fun backupReportsWhyItFailed() {
        val h = Harness()
        h.standard.failReads = null
        h.standard.state = BackendState.UNAVAILABLE
        val failed = assertIs<BackupResult.Failed>(service(h).backup(G, BackupReason.AUTO))
        assertTrue(failed.message.isNotBlank())
        val h2 = Harness()
        val store = InMemoryBackupStore().also { it.failSave = true }
        val f2 = assertIs<BackupResult.Failed>(service(h2, store).backup(G, BackupReason.AUTO))
        assertTrue(f2.message.contains("disk full"))
    }

    @Test
    fun autoBackupIsTakenOncePerTableBeforeTheFirstChange() {
        val h = Harness()
        h.standard.put(G, "dca_a", "1")
        val s = service(h)
        val first = s.ensureBackupsBeforeChange(setOf(G, S))
        assertEquals(2, first.size)
        assertTrue(first.all { it is BackupResult.Saved })
        assertTrue(s.ensureBackupsBeforeChange(setOf(G, S)).isEmpty(), "second change in the same session does not back up again")
        assertEquals(1, s.ensureBackupsBeforeChange(setOf(G, SEC)).size, "a table not yet backed up still gets one")
        assertEquals(3, s.list().size)
    }

    @Test
    fun aFailedAutoBackupIsTriedAgainOnTheNextChange() {
        val h = Harness()
        val store = InMemoryBackupStore().also { it.failSave = true }
        val s = service(h, store)
        assertIs<BackupResult.Failed>(s.ensureBackupsBeforeChange(setOf(G)).single())
        store.failSave = false
        assertIs<BackupResult.Saved>(s.ensureBackupsBeforeChange(setOf(G)).single())
    }

    @Test
    fun oldAutoBackupsArePrunedButManualOnesAreKept() {
        val h = Harness()
        val store = InMemoryBackupStore()
        val s = service(h, store, keepAuto = 2)
        repeat(4) { s.backup(G, BackupReason.AUTO) }
        s.backup(G, BackupReason.MANUAL)
        val all = store.list()
        assertEquals(2, all.count { it.reason == BackupReason.AUTO })
        assertEquals(1, all.count { it.reason == BackupReason.MANUAL })
    }

    @Test
    fun restorePlanListsOnlyDifferencesAndLeavesNewEntriesAlone() {
        val h = Harness()
        h.standard.put(G, "dca_keep", "same")
        h.standard.put(G, "dca_changed", "old")
        h.standard.put(G, "dca_deleted", "gone-later")
        val s = service(h)
        val b = assertIs<BackupResult.Saved>(s.backup(G, BackupReason.AUTO)).backup
        h.standard.put(G, "dca_changed", "new")
        h.standard.rows.remove(h.key(G, "dca_deleted").id)
        h.standard.put(G, "dca_added_later", "z")

        val ready = assertIs<BackupRestorePlan.Ready>(s.planRestore(b.id))
        val byName = ready.diff.changes.associate { it.key.name to it.proposed }
        assertEquals(mapOf<String, Proposed>("dca_changed" to Proposed.Put("old"), "dca_deleted" to Proposed.Put("gone-later")), byName)
        assertEquals(1, ready.diff.alreadyMatching)
        assertEquals(1, ready.diff.addedSince)
        assertEquals(RequestSource.UI, ready.request.source)
    }

    @Test
    fun restoreGoesThroughTheEngineConfirmationJournalAndReadback() {
        val h = Harness()
        h.standard.put(G, "dca_changed", "old")
        val s = service(h)
        val b = assertIs<BackupResult.Saved>(s.backup(G, BackupReason.AUTO)).backup
        h.standard.put(G, "dca_changed", "new")
        val ready = assertIs<BackupRestorePlan.Ready>(s.planRestore(b.id))

        val plan = h.engine.plan(ready.request)
        assertTrue(plan.executable, plan.blockers.joinToString { it.message })
        assertEquals(Snapshot.Present("new"), plan.entries.single().current)
        // No confirmation, or a confirmation of some other preview: nothing is written.
        assertIs<ApplyResult.Rejected>(h.engine.apply(ready.request, Confirmation.None))
        assertIs<ApplyResult.PlanChanged>(h.engine.apply(ready.request, Confirmation.UserConfirmed("stale-digest")))
        assertEquals("new", h.standard.get(G, "dca_changed"))
        // Confirmed preview: written, read back, recorded.
        val result = assertIs<ApplyResult.Finished>(h.engine.apply(ready.request, Confirmation.UserConfirmed(plan.digest)))
        assertEquals(OperationStatus.COMPLETED, result.operation.status)
        assertEquals("old", h.standard.get(G, "dca_changed"))
        assertEquals(Snapshot.Present("new"), result.operation.entries.single().previous)
    }

    @Test
    fun highImpactAndUnwritableEntriesAreSkippedNotWritten() {
        val h = Harness()
        h.standard.put(SEC, "enabled_accessibility_services", "a/b")
        h.standard.put(SEC, "dca_multiline", "line1\nline2")
        h.standard.put(SEC, "dca_ok", "1")
        val s = service(h)
        val b = assertIs<BackupResult.Saved>(s.backup(SEC, BackupReason.AUTO)).backup
        h.standard.put(SEC, "enabled_accessibility_services", "evil/svc")
        h.standard.put(SEC, "dca_multiline", "other")
        h.standard.put(SEC, "dca_ok", "2")
        val ready = assertIs<BackupRestorePlan.Ready>(s.planRestore(b.id))
        assertEquals(listOf("dca_ok"), ready.diff.changes.map { it.key.name })
        assertEquals(listOf("enabled_accessibility_services"), ready.diff.skippedHighImpact)
        assertEquals(listOf("dca_multiline"), ready.diff.skippedUnwritable)
    }

    @Test
    fun nothingToRestoreWhenTheTableStillMatches() {
        val h = Harness()
        h.standard.put(G, "dca_a", "1")
        val s = service(h)
        val b = assertIs<BackupResult.Saved>(s.backup(G, BackupReason.MANUAL)).backup
        assertIs<BackupRestorePlan.NothingToRestore>(s.planRestore(b.id))
    }

    @Test
    fun restorePlanFailsCleanlyForAMissingBackupOrUnreadableTable() {
        val h = Harness()
        val s = service(h)
        assertIs<BackupRestorePlan.Failed>(s.planRestore("bk-99999999"))
        val b = assertIs<BackupResult.Saved>(s.backup(G, BackupReason.MANUAL)).backup
        h.standard.state = BackendState.UNAVAILABLE
        assertIs<BackupRestorePlan.Failed>(s.planRestore(b.id))
    }

    @Test
    fun codecRoundTripsAndRejectsBadFiles() {
        val b = TableBackup(id = "bk-00000001", createdAt = 5, reason = BackupReason.MANUAL, table = "secure", userId = 0, device = "Acme", partial = false, entries = mapOf("a" to "b", "e" to ""))
        assertEquals(b, BackupCodec.decode(BackupCodec.encode(b)))
        assertNull(BackupCodec.decode("not json"))
        assertNull(BackupCodec.decode(BackupCodec.encode(b).replace("secure", "nope")))
        assertNull(BackupCodec.decode(BackupCodec.encode(b).replace(TableBackup.FORMAT, "other")))
        assertNull(BackupCodec.decode(BackupCodec.encode(b).replace("bk-00000001", "../evil")))
        assertNull(BackupCodec.decode(BackupCodec.encode(b).replace("\"version\": 1", "\"version\": 2")))
    }

    @Test
    fun fileStoreSavesListsAndSurvivesJunkFiles() {
        val dir = Files.createTempDirectory("bk")
        val store = FileBackupStore(dir)
        val a = TableBackup(id = "bk-00000001", createdAt = 1, reason = BackupReason.AUTO, table = "global", userId = 0, device = "d", partial = false, entries = mapOf("x" to "1"))
        val b = a.copy(id = "bk-00000002", createdAt = 2)
        store.save(a)
        store.save(b)
        Files.write(dir.resolve("backup-junk.json"), "{}".toByteArray())
        assertEquals(listOf("bk-00000002", "bk-00000001"), store.list().map { it.id })
        assertEquals(a, store.get("bk-00000001"))
        assertNull(store.get("../../etc/passwd"))
        assertEquals(1, store.pruneAuto(SettingsTable.GLOBAL, 0, 1))
        assertEquals(listOf("bk-00000002"), store.list().map { it.id })
        assertNotNull(store.get("bk-00000002"))
    }

    @Test
    fun getpropOutputIsParsedIncludingMultilineValues() {
        val text = """
            [ro.build.version.release]: [14]
            [ro.product.model]: [Pixel 8]
            [persist.empty]: []
            [weird.multi]: [line one
            line two]
            garbage line
            [a.first]: [1]
        """.trimIndent()
        val p = AndroidProperties.parse(text)
        assertEquals(listOf("a.first", "persist.empty", "ro.build.version.release", "ro.product.model", "weird.multi"), p.map { it.name })
        assertEquals("", p.first { it.name == "persist.empty" }.value)
        assertEquals("line one\nline two", p.first { it.name == "weird.multi" }.value)
        assertEquals("Pixel 8", p.first { it.name == "ro.product.model" }.value)
        assertEquals(2, AndroidProperties.parse(text, maxEntries = 2).size)
    }
}
