package ai.droidcommand.llm.pchost

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties

/** Last result of a local PC metadata check, not a live VictorLinux job. */
enum class PcSessionStatus(val id: String) {
    CONNECTED("connected"),
    DISCONNECTED("disconnected"),
    ;

    companion object {
        fun byId(id: String?): PcSessionStatus =
            entries.firstOrNull { it.id == id } ?: DISCONNECTED
    }
}

/**
 * A read-only snapshot of one authorized private-host session. Opening it must never start a
 * job or send a turn: [PcHostSessionDirectory.inspect] only returns this record.
 *
 * [stale] is true when the last check could not reach the host. The host, saved model selection,
 * last-check status and check time are what screens show.
 */
data class AuthorizedPcSession(
    val id: String,
    val host: String,
    // Historical storage name: the local model selection, not the model reported by a run.
    val reportedModel: String,
    val status: PcSessionStatus,
    val lastUpdateMillis: Long,
) {
    val stale: Boolean get() = status == PcSessionStatus.DISCONNECTED
}

/** Read-only list and inspect of authorized PC sessions. No gateway and no device-control path. */
interface PcHostSessionDirectory {
    fun list(): List<AuthorizedPcSession>

    /** Local snapshot only. Never sends a turn, starts a job, or opens a connection. */
    fun inspect(id: String): AuthorizedPcSession?

    fun recordFromCheck(report: PcHostCheckReport, nowMillis: Long)

    fun revokeHost(host: String)

    fun clear()
}

class InMemoryPcHostSessionDirectory : PcHostSessionDirectory {
    private val lock = Any()
    private val sessions = LinkedHashMap<String, AuthorizedPcSession>()

    /** Tests assert inspect/list never increment this. */
    var jobsStarted: Int = 0
        private set

    /** Tests assert inspect/list never increment this. */
    var turnsSent: Int = 0
        private set

    override fun list(): List<AuthorizedPcSession> = synchronized(lock) { sessions.values.toList() }

    override fun inspect(id: String): AuthorizedPcSession? = synchronized(lock) { sessions[id] }

    override fun recordFromCheck(report: PcHostCheckReport, nowMillis: Long) {
        val host = report.host.trim()
        if (host.isBlank()) return
        synchronized(lock) {
            applyCheckLocked(host, report, nowMillis)
        }
    }

    override fun revokeHost(host: String) {
        val key = host.trim()
        if (key.isBlank()) return
        synchronized(lock) {
            sessions.keys.filter { sessions.getValue(it).host == key }.forEach(sessions::remove)
        }
    }

    override fun clear() {
        synchronized(lock) { sessions.clear() }
    }

    internal fun put(session: AuthorizedPcSession) {
        if (session.host.isBlank() || session.id.isBlank()) return
        synchronized(lock) { sessions[session.id] = session }
    }

    private fun applyCheckLocked(host: String, report: PcHostCheckReport, nowMillis: Long) {
        val id = idFor(host)
        val existing = sessions[id]
        when {
            report.authorization.state == PcCheckState.FAILED ||
                report.certificate.state == PcCheckState.FAILED -> sessions.remove(id)
            report.reachability.state == PcCheckState.FAILED -> {
                if (existing != null) {
                    sessions[id] = existing.copy(status = PcSessionStatus.DISCONNECTED, lastUpdateMillis = nowMillis)
                }
            }
            report.reachability.state == PcCheckState.OK && report.authorization.state == PcCheckState.OK -> {
                val model = report.chosenModel.ifBlank {
                    existing?.reportedModel.orEmpty()
                }
                sessions[id] = AuthorizedPcSession(
                    id = id,
                    host = host,
                    reportedModel = model,
                    status = PcSessionStatus.CONNECTED,
                    lastUpdateMillis = nowMillis,
                )
            }
        }
    }

    companion object {
        fun idFor(host: String): String = host.trim()
    }
}

/**
 * One properties file of last-known authorized sessions. Missing or unreadable content is an
 * empty list. No keys, tokens or passwords are stored.
 */
class FilePcHostSessionDirectory(private val file: Path) : PcHostSessionDirectory {
    private val memory = InMemoryPcHostSessionDirectory()
    private val lock = Any()

    init {
        synchronized(lock) { loadLocked() }
    }

    override fun list(): List<AuthorizedPcSession> = synchronized(lock) { memory.list() }

    override fun inspect(id: String): AuthorizedPcSession? = synchronized(lock) { memory.inspect(id) }

    override fun recordFromCheck(report: PcHostCheckReport, nowMillis: Long) {
        synchronized(lock) {
            memory.recordFromCheck(report, nowMillis)
            persistLocked()
        }
    }

    override fun revokeHost(host: String) {
        synchronized(lock) {
            memory.revokeHost(host)
            persistLocked()
        }
    }

    override fun clear() {
        synchronized(lock) {
            memory.clear()
            persistLocked()
        }
    }

    private fun loadLocked() {
        memory.clear()
        if (!Files.isRegularFile(file)) return
        val props = Properties()
        runCatching { Files.newBufferedReader(file).use(props::load) }.onFailure { return }
        val count = props.getProperty("count")?.toIntOrNull() ?: 0
        if (count <= 0) return
        for (i in 0 until count) {
            val host = props.getProperty("$i.host")?.takeIf { it.isNotBlank() } ?: continue
            memory.put(
                AuthorizedPcSession(
                    id = props.getProperty("$i.id")?.ifBlank { null } ?: InMemoryPcHostSessionDirectory.idFor(host),
                    host = host,
                    reportedModel = props.getProperty("$i.model").orEmpty(),
                    status = PcSessionStatus.byId(props.getProperty("$i.status")),
                    lastUpdateMillis = props.getProperty("$i.updated")?.toLongOrNull() ?: 0L,
                ),
            )
        }
    }

    private fun persistLocked() {
        val listed = memory.list()
        val props = Properties()
        props.setProperty("count", listed.size.toString())
        listed.forEachIndexed { i, session ->
            props.setProperty("$i.id", session.id)
            props.setProperty("$i.host", session.host)
            props.setProperty("$i.model", session.reportedModel)
            props.setProperty("$i.status", session.status.id)
            props.setProperty("$i.updated", session.lastUpdateMillis.toString())
        }
        file.parent?.let(Files::createDirectories)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        Files.newBufferedWriter(tmp).use { props.store(it, "droidcommand Talk to PC sessions") }
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
