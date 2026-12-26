package ai.droidcommand.security

/**
 * Single cancellation path for Pilot, supervised phone control, MCP phone-control steps,
 * notification Stop, floating Stop, optional local voice stop, and the opt-in double
 * Volume Down gesture.
 *
 * Stop reasons recorded here are labels for the control the owner used. They never include
 * screen text, typed field values, or other sensitive content.
 *
 * Outstanding remote or companion work is kept until the owner acknowledges it. A settings
 * restore cannot turn the Volume Down gesture on (that switch lives in
 * [ai.droidcommand.config.AssistantCapability] and is forced off on restore).
 */
enum class StopSource {
    ON_SCREEN,
    NOTIFICATION,
    FLOATING,
    VOICE,
    VOLUME_DOWN,
}

data class OutstandingRemoteWork(
    val id: String,
    val kind: String,
    val summary: String,
)

data class StopRecord(
    val runId: String,
    val subject: String,
    val source: StopSource,
    val reason: String,
    val outstandingRemote: List<OutstandingRemoteWork>,
)

data class KeyCaptureStatus(
    val available: Boolean,
    val unavailableReason: String = "",
) {
    companion object {
        val AVAILABLE = KeyCaptureStatus(available = true)

        val SERVICE_OFF = KeyCaptureStatus(
            available = false,
            unavailableReason = "Volume Down emergency stop needs DroidCommand screen control in Accessibility. Use the on-screen Stop button.",
        )

        val GESTURE_OFF = KeyCaptureStatus(
            available = false,
            unavailableReason = "Double Volume Down emergency stop is off. Turn it on under Advanced → Built-in features, or use the on-screen Stop button.",
        )
    }
}

class EmergencyStop(
    private val auditLog: AuditLog? = null,
    private val activity: ((StopRecord) -> Unit)? = null,
) {
    private val lock = Any()
    private val runs = linkedMapOf<String, String>()
    private val remote = linkedMapOf<String, OutstandingRemoteWork>()
    private val cancelHooks = mutableListOf<() -> Unit>()
    private val listeners = mutableListOf<(StopRecord) -> Unit>()

    @Volatile
    private var lastStop: StopRecord? = null

    @Volatile
    private var keyCapture: KeyCaptureStatus = KeyCaptureStatus.SERVICE_OFF

    fun beginRun(runId: String, subject: String = "run") {
        require(runId.isNotBlank()) { "runId must not be blank" }
        synchronized(lock) {
            runs[runId] = subject.take(40)
        }
    }

    fun endRun(runId: String) {
        synchronized(lock) { runs.remove(runId) }
    }

    fun activeRunIds(): Set<String> = synchronized(lock) { runs.keys.toSet() }

    fun hasActiveRun(): Boolean = synchronized(lock) { runs.isNotEmpty() }

    fun stillThisRun(runId: String): Boolean = synchronized(lock) { runId in runs }

    /** Recheck the active run id just before dispatch. False means this action must not run. */
    fun allowDispatch(runId: String): Boolean = stillThisRun(runId)

    /** Late model replies after stop or a new run id are discarded. */
    fun acceptModelReply(runId: String): Boolean = stillThisRun(runId)

    fun isStopped(): Boolean = synchronized(lock) { runs.isEmpty() && lastStop != null }

    fun lastStop(): StopRecord? = lastStop

    fun keyCapture(): KeyCaptureStatus = keyCapture

    fun setKeyCapture(status: KeyCaptureStatus) {
        keyCapture = status
    }

    fun registerRemoteWork(work: OutstandingRemoteWork) {
        if (work.id.isBlank()) return
        synchronized(lock) {
            remote[work.id] = work.copy(summary = sanitizeRemoteSummary(work.kind))
        }
    }

    fun acknowledgeRemote(id: String) {
        synchronized(lock) { remote.remove(id) }
    }

    fun acknowledgeAllRemote() {
        synchronized(lock) { remote.clear() }
    }

    fun unacknowledgedRemote(): List<OutstandingRemoteWork> = synchronized(lock) { remote.values.toList() }

    fun addCancelHook(hook: () -> Unit) {
        synchronized(lock) { cancelHooks += hook }
    }

    fun addListener(listener: (StopRecord) -> Unit) {
        synchronized(lock) { listeners += listener }
    }

    fun removeListener(listener: (StopRecord) -> Unit) {
        synchronized(lock) { listeners -= listener }
    }

    /**
     * Optional local voice stop. Matching phrases during an active run go through [stop]
     * as [StopSource.VOICE]. Off-run phrases are ignored so ordinary voice commands keep working.
     * The spoken text is never stored.
     */
    fun considerVoiceStop(phrase: String): Boolean {
        if (!hasActiveRun()) return false
        if (!VoiceEmergencyStop.matches(phrase)) return false
        return stop(StopSource.VOICE)
    }

    /**
     * Cancels every active run, pending approvals (via cancel hooks), and queued dispatches.
     * Returns false when nothing was running. Only the [source] label is recorded, so screen
     * text cannot land in the audit trail.
     */
    fun stop(source: StopSource): Boolean {
        val record: StopRecord
        val hooks: List<() -> Unit>
        val notify: List<(StopRecord) -> Unit>
        synchronized(lock) {
            if (runs.isEmpty()) return false
            val runId = runs.keys.last()
            val subject = runs.values.last()
            val outstanding = remote.values.toList()
            runs.clear()
            record = StopRecord(
                runId = runId,
                subject = subject,
                source = source,
                reason = reasonFor(source),
                outstandingRemote = outstanding,
            )
            lastStop = record
            hooks = cancelHooks.toList()
            notify = listeners.toList()
        }
        auditLog?.record(AuditEvent(AuditEventType.RUN_STOPPED, record.subject, record.reason))
        activity?.invoke(record)
        hooks.forEach { runCatching { it() } }
        notify.forEach { runCatching { it(record) } }
        return true
    }

    companion object {
        fun reasonFor(source: StopSource): String = when (source) {
            StopSource.ON_SCREEN -> "Owner stopped (on-screen Stop)"
            StopSource.NOTIFICATION -> "Owner stopped (notification Stop)"
            StopSource.FLOATING -> "Owner stopped (floating Stop)"
            StopSource.VOICE -> "Owner stopped (voice)"
            StopSource.VOLUME_DOWN -> "Owner stopped (volume down)"
        }

        /** Kind only. Free-text summaries are dropped so screen text and secrets cannot land here. */
        fun sanitizeRemoteSummary(kind: String): String =
            kind.replace('\n', ' ').take(40).ifBlank { "Remote work" }
    }
}
