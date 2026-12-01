package ai.droidcommand.app.automation

import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** What is known about one step of one run, keyed by its idempotency key. */
enum class VictorTaskerStepState {
    /** An attempt began and no outcome was recorded (for example the app died). Never repeated automatically. */
    STARTED,
    SUCCEEDED,
    FAILED,

    /** The time limit passed. The tool may still have run after approval, so it is never repeated automatically. */
    TIMED_OUT,
    CANCELLED,
}

/**
 * Idempotency ledger: one entry per `runId:stepIndex`. A step whose key is already SUCCEEDED is skipped instead of run
 * again, and one that is STARTED, TIMED_OUT or CANCELLED is refused because it might already have run. Only FAILED (the
 * tool reported failure) may be attempted again under the same key.
 */
interface VictorTaskerRunLedger {
    fun state(key: String): VictorTaskerStepState?

    /** Returns false when the state could not be recorded; the runner then refuses to run the step. */
    fun record(key: String, state: VictorTaskerStepState): Boolean

    companion object {
        fun key(runId: String, stepIndex: Int): String = "$runId:$stepIndex"
    }
}

class InMemoryRunLedger : VictorTaskerRunLedger {
    private val states = LinkedHashMap<String, VictorTaskerStepState>()

    @Synchronized override fun state(key: String): VictorTaskerStepState? = states[key]

    @Synchronized override fun record(key: String, state: VictorTaskerStepState): Boolean {
        states[key] = state
        return true
    }
}

/** App-private, bounded ledger file (most recent [maxEntries] keys), written atomically. */
class FileRunLedger(private val directory: File, private val maxEntries: Int = 1_000) : VictorTaskerRunLedger {
    private val file get() = File(directory, FILE_NAME)

    // One process-wide lock: the Automation screen and the fleet worker each hold their own instance on the same file.
    override fun state(key: String): VictorTaskerStepState? = synchronized(FILE_LOCK) { load()[key] }

    override fun record(key: String, state: VictorTaskerStepState): Boolean = synchronized(FILE_LOCK) { recordLocked(key, state) }

    private fun recordLocked(key: String, state: VictorTaskerStepState): Boolean = runCatching {
        val entries = load()
        entries.remove(key)
        entries[key] = state
        while (entries.size > maxEntries) entries.remove(entries.keys.first())
        writeAtomically(directory, FILE_NAME, entries.entries.joinToString("") { (k, v) -> URLEncoder.encode(k, UTF8) + "\t" + v.name + "\n" })
    }.isSuccess

    private fun load(): LinkedHashMap<String, VictorTaskerStepState> {
        val result = LinkedHashMap<String, VictorTaskerStepState>()
        if (!file.isFile) return result
        file.readLines().forEach { line ->
            val parts = line.split("\t")
            if (parts.size != 2) return@forEach
            val key = runCatching { URLDecoder.decode(parts[0], UTF8) }.getOrNull() ?: return@forEach
            val state = VictorTaskerStepState.entries.firstOrNull { it.name == parts[1] } ?: return@forEach
            result[key] = state
        }
        return result
    }

    companion object {
        const val FILE_NAME = "victortasker-run-ledger.txt"
    }
}

/**
 * One audit record. [detail] is a short reason (at most 200 characters of a failure or refusal reason); successful
 * command output is never recorded, so private results stay out of the log.
 */
data class VictorTaskerStepAudit(
    val atMillis: Long,
    val runId: String,
    val workflowId: String,
    val stepNumber: Int,
    val stepLabel: String,
    val attempt: Int,
    val event: Event,
    val detail: String = "",
) {
    enum class Event { STARTED, SUCCEEDED, FAILED, REFUSED, RETRYING, SKIPPED_CONDITION, SKIPPED_ALREADY_DONE, NOT_REPEATED, TIMED_OUT, CANCELLED, RUN_FINISHED }
}

interface VictorTaskerAuditSink {
    /** Returns false when the record could not be stored; the runner then refuses to start a step. */
    fun record(entry: VictorTaskerStepAudit): Boolean

    object None : VictorTaskerAuditSink {
        override fun record(entry: VictorTaskerStepAudit): Boolean = true
    }
}

class InMemoryAuditSink : VictorTaskerAuditSink {
    val entries = mutableListOf<VictorTaskerStepAudit>()

    @Synchronized override fun record(entry: VictorTaskerStepAudit): Boolean {
        entries += entry
        return true
    }
}

/** App-private, bounded audit file (most recent [maxEntries] records), one tab-separated record per line. */
class FileAuditSink(private val directory: File, private val maxEntries: Int = 500) : VictorTaskerAuditSink {
    override fun record(entry: VictorTaskerStepAudit): Boolean = synchronized(FILE_LOCK) { recordLocked(entry) }

    private fun recordLocked(entry: VictorTaskerStepAudit): Boolean = runCatching {
        val lines = recentLines().toMutableList()
        lines += encode(entry)
        val kept = lines.takeLast(maxEntries)
        writeAtomically(directory, FILE_NAME, kept.joinToString("") { it + "\n" })
    }.isSuccess

    fun recent(limit: Int = 50): List<VictorTaskerStepAudit> = synchronized(FILE_LOCK) { recentLines().takeLast(limit).mapNotNull(::decode) }

    private fun recentLines(): List<String> {
        val file = File(directory, FILE_NAME)
        return if (file.isFile) file.readLines().filter { it.isNotBlank() } else emptyList()
    }

    companion object {
        const val FILE_NAME = "victortasker-audit.txt"

        fun encode(e: VictorTaskerStepAudit): String = listOf(
            e.atMillis.toString(), e.runId, e.workflowId, e.stepNumber.toString(), e.stepLabel, e.attempt.toString(), e.event.name, e.detail,
        ).joinToString("\t") { URLEncoder.encode(it, UTF8) }

        fun decode(line: String): VictorTaskerStepAudit? = runCatching {
            val f = line.split("\t").map { URLDecoder.decode(it, UTF8) }
            if (f.size != 8) return null
            VictorTaskerStepAudit(f[0].toLong(), f[1], f[2], f[3].toInt(), f[4], f[5].toInt(), VictorTaskerStepAudit.Event.valueOf(f[6]), f[7])
        }.getOrNull()
    }
}

private val UTF8 = Charsets.UTF_8.name()

private val FILE_LOCK = Any()

private fun writeAtomically(directory: File, name: String, text: String) {
    check(directory.isDirectory || directory.mkdirs()) { "Cannot create automation directory" }
    val target = File(directory, name)
    val temporary = File(directory, "$name.tmp")
    try {
        temporary.writeText(text)
        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } finally {
        temporary.delete()
    }
}
