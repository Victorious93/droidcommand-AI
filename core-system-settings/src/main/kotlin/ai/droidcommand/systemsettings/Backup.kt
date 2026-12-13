package ai.droidcommand.systemsettings

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

// Victorious Framework: whole-table backups for the System Settings editor.
//
// The change journal already records the exact old value of every entry this app writes. A table backup is a second, simpler safety net: a
// plain JSON copy of a whole table (System, Secure or Global) taken BEFORE the first change, so the owner can see and put back every value
// that differs. Restoring goes through the same engine as every other change (preview with old and new value, owner confirmation, journal,
// readback), so a restore is itself recorded and can be undone. Independent implementation; no third-party code.

enum class BackupReason { AUTO, MANUAL }

/** One saved copy of a settings table. [entries] maps a setting name to its value at [createdAt] (epoch ms). */
@Serializable
data class TableBackup(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val id: String,
    val createdAt: Long,
    val reason: BackupReason,
    /** [SettingsTable.wire]. */
    val table: String,
    val userId: Int,
    /** Plain-language phone summary, for the owner's eyes only. */
    val device: String,
    /** True when some rows could not be listed (for example a value that spans lines), so this copy may be incomplete. */
    val partial: Boolean,
    val entries: Map<String, String>,
) {
    val settingsTable: SettingsTable? get() = SettingsTable.fromWire(table)

    companion object {
        const val FORMAT = "victorious-system-settings-table-backup"
        const val VERSION = 1
        const val MAX_ENTRIES = 20_000
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}

object BackupCodec {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = false
        encodeDefaults = true
    }

    fun encode(b: TableBackup): String = json.encodeToString(TableBackup.serializer(), b)

    /** Null when the text is not a valid backup this app understands. Never throws. */
    fun decode(text: String): TableBackup? {
        if (text.length > TableBackup.MAX_BYTES) return null
        val b = try {
            json.decodeFromString(TableBackup.serializer(), text)
        } catch (_: SerializationException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (b.format != TableBackup.FORMAT || b.version != TableBackup.VERSION) return null
        if (b.settingsTable == null || b.userId < 0 || b.entries.size > TableBackup.MAX_ENTRIES) return null
        if (!BackupStore.ID.matches(b.id)) return null
        return b
    }
}

interface BackupStore {
    /** Newest first. */
    fun list(): List<TableBackup>
    fun get(id: String): TableBackup?

    /** Throws when the backup could not be saved. */
    fun save(backup: TableBackup)

    /** Removes all but the newest [keep] AUTO backups of [table] for [userId]. Manual backups are never removed. Returns how many were removed. */
    fun pruneAuto(table: SettingsTable, userId: Int, keep: Int): Int

    companion object {
        val ID = Regex("^[A-Za-z0-9-]{8,64}$")
    }
}

class FileBackupStore(private val directory: Path) : BackupStore {
    init {
        Files.createDirectories(directory)
    }

    @Synchronized
    override fun list(): List<TableBackup> = Files.newDirectoryStream(directory, "backup-*.json").use { s ->
        s.mapNotNull { f -> BackupCodec.decode(f.readUtf8()) }.sortedByDescending { it.createdAt }
    }

    @Synchronized
    override fun get(id: String): TableBackup? =
        if (!BackupStore.ID.matches(id)) null else fileFor(id).takeIf { Files.isRegularFile(it) }?.let { BackupCodec.decode(it.readUtf8()) }

    @Synchronized
    override fun save(backup: TableBackup) {
        val tmp = directory.resolve(".tmp-${backup.id}")
        tmp.writeUtf8(BackupCodec.encode(backup))
        Files.move(tmp, fileFor(backup.id), StandardCopyOption.REPLACE_EXISTING)
    }

    @Synchronized
    override fun pruneAuto(table: SettingsTable, userId: Int, keep: Int): Int {
        val old = list().filter { it.reason == BackupReason.AUTO && it.table == table.wire && it.userId == userId }.drop(keep.coerceAtLeast(1))
        return old.count { Files.deleteIfExists(fileFor(it.id)) }
    }

    private fun fileFor(id: String): Path {
        require(BackupStore.ID.matches(id)) { "bad backup id" }
        return directory.resolve("backup-$id.json")
    }
}

sealed interface BackupResult {
    data class Saved(val backup: TableBackup) : BackupResult
    data class Failed(val table: SettingsTable, val message: String) : BackupResult
}

/** What putting a backup back would change. Nothing here has been written. */
data class BackupRestoreDiff(
    val backup: TableBackup,
    /** Entries whose current value differs from the backup (or are missing now). Each one becomes a "put" in the preview. */
    val changes: List<Change>,
    val alreadyMatching: Int,
    /** High-impact entries are never restored in bulk: restore them one at a time in the Advanced tab. */
    val skippedHighImpact: List<String>,
    /** Names or values that cannot be written back exactly (odd characters, line breaks, very long). */
    val skippedUnwritable: List<String>,
    /** Entries that exist now but were not in the backup. They are left alone. */
    val addedSince: Int,
    /** The current table could not be listed completely, so some differences may be missing. */
    val currentPartial: Boolean,
)

sealed interface BackupRestorePlan {
    data class Ready(val diff: BackupRestoreDiff, val request: ChangeRequest) : BackupRestorePlan
    data class NothingToRestore(val diff: BackupRestoreDiff) : BackupRestorePlan
    data class Failed(val message: String) : BackupRestorePlan
}

/**
 * Takes, lists and restores table backups. Writes only through [SystemSettingsEngine], never directly: a restore is previewed with old and
 * new values, needs the owner's confirmation, is journaled and read back.
 */
class BackupService(
    private val engine: SystemSettingsEngine,
    private val store: BackupStore,
    private val device: () -> DeviceContext,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val keepAuto: Int = KEEP_AUTO,
) {
    private val autoDone = HashSet<String>()

    fun list(): List<TableBackup> = try {
        store.list()
    } catch (_: java.io.IOException) {
        emptyList()
    }

    /** Saves a copy of [table] for the user this app runs as. */
    fun backup(table: SettingsTable, reason: BackupReason): BackupResult {
        val dev = device()
        val userId = if (table.deviceWide) SettingKey.DEVICE_USER else dev.userId
        return when (val listing = engine.list(table, userId)) {
            is SystemSettingsEngine.Listing.Failed -> BackupResult.Failed(table, listing.failure.message)
            is SystemSettingsEngine.Listing.Rows -> {
                if (listing.rows.size > TableBackup.MAX_ENTRIES) {
                    return BackupResult.Failed(table, "The table has more than ${TableBackup.MAX_ENTRIES} entries.")
                }
                val b = TableBackup(
                    id = newId(), createdAt = clock(), reason = reason, table = table.wire, userId = userId, device = dev.summary,
                    partial = listing.partial, entries = listing.rows.associate { it.key.name to it.value },
                )
                try {
                    store.save(b)
                    if (reason == BackupReason.AUTO) runCatching { store.pruneAuto(table, userId, keepAuto) }
                    BackupResult.Saved(b)
                } catch (e: java.io.IOException) {
                    BackupResult.Failed(table, "The backup file could not be written (${e.message ?: "I/O error"}).")
                }
            }
        }
    }

    /**
     * Call right before the owner's confirmed write. Saves one AUTO backup per table the first time that table is about to change in this
     * app session. A table that could not be saved is tried again on the next change. Returns one result per table that needed one.
     */
    fun ensureBackupsBeforeChange(tables: Set<SettingsTable>): List<BackupResult> {
        val out = mutableListOf<BackupResult>()
        for (t in tables.sortedBy { it.ordinal }) {
            val first = synchronized(autoDone) { t.wire !in autoDone }
            if (!first) continue
            val r = backup(t, BackupReason.AUTO)
            if (r is BackupResult.Saved) synchronized(autoDone) { autoDone += t.wire }
            out += r
        }
        return out
    }

    /** Compares a backup with the phone right now. Reads only. */
    fun planRestore(backupId: String): BackupRestorePlan {
        val b = store.get(backupId) ?: return BackupRestorePlan.Failed("That backup could not be read.")
        val table = b.settingsTable ?: return BackupRestorePlan.Failed("That backup is for an unknown table.")
        val rows = when (val listing = engine.list(table, b.userId)) {
            is SystemSettingsEngine.Listing.Failed -> return BackupRestorePlan.Failed("The current ${table.wire} table cannot be read: ${listing.failure.message}")
            is SystemSettingsEngine.Listing.Rows -> listing
        }
        val now = rows.rows.associate { it.key.name to it.value }
        val changes = mutableListOf<Change>()
        val highImpact = mutableListOf<String>()
        val unwritable = mutableListOf<String>()
        var same = 0
        for ((name, value) in b.entries.toSortedMap()) {
            val key = SettingKey.parse(table, name, b.userId)
            if (key == null || SettingsCommands.valueProblem(value) != null) {
                unwritable += name
                continue
            }
            if (SettingsRisk.classify(key) == RiskClass.HIGH_IMPACT) {
                highImpact += name
                continue
            }
            if (now[name] == value) same++ else changes += Change(key, Proposed.Put(value))
        }
        val diff = BackupRestoreDiff(b, changes, same, highImpact, unwritable, now.keys.count { it !in b.entries }, rows.partial)
        if (changes.isEmpty()) return BackupRestorePlan.NothingToRestore(diff)
        val label = "Restore ${table.wire} backup from ${describeTime(b.createdAt)}"
        // The owner reviews every old and new value in the confirmation preview, so entries this app has no notes on are marked as reviewed.
        val request = ChangeRequest(label, changes, RequestSource.UI, manualReview = changes.map { it.key.id }.toSet())
        return BackupRestorePlan.Ready(diff, request)
    }

    companion object {
        const val KEEP_AUTO = 10

        /** Local date and time, for labels. */
        fun describeTime(epochMs: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(epochMs))
    }
}

/** One Android system property, as printed by getprop. Read-only: this app has no way to set one. */
data class AndroidProperty(val name: String, val value: String)

object AndroidProperties {
    private val START = Regex("^\\[([^\\]]+)\\]: \\[(.*)$")

    /** Parses `getprop` output (`[name]: [value]`, values may span lines). Lines that do not fit are ignored. Sorted by name. */
    fun parse(text: String, maxEntries: Int = 5_000): List<AndroidProperty> {
        val out = ArrayList<AndroidProperty>()
        var name: String? = null
        val buf = StringBuilder()
        for (line in text.lineSequence()) {
            if (out.size >= maxEntries) break
            if (name == null) {
                val m = START.matchEntire(line) ?: continue
                val rest = m.groupValues[2]
                if (rest.endsWith("]")) {
                    out += AndroidProperty(m.groupValues[1], rest.dropLast(1))
                } else {
                    name = m.groupValues[1]
                    buf.setLength(0)
                    buf.append(rest)
                }
            } else {
                buf.append('\n')
                if (line.endsWith("]")) {
                    buf.append(line.dropLast(1))
                    out += AndroidProperty(name, buf.toString())
                    name = null
                } else {
                    buf.append(line)
                }
            }
        }
        return out.sortedBy { it.name }
    }
}
