package ai.droidcommand.security

import ai.droidcommand.agent.memory.SensitiveContentClassifier
import java.time.Instant

enum class AuditEventType {
    ACCESS_GRANTED,
    ACCESS_DENIED,
    GRANT_ISSUED,
    GRANT_CONSUMED,
    GRANT_REVOKED,
    GRANT_DENIED,
    INITIATOR_DENIED,
    MODE_DENIED,
    SECRET_ACCESSED,
    SECRET_REVOKED,
    APPROVAL_APPROVED,
    APPROVAL_DENIED,
    APPROVAL_TIMED_OUT,
    APPROVAL_UNAVAILABLE,
    BOT_RUN_STARTED,
    BOT_PAUSED,
    BOT_RESUMED,
    BOT_MESSAGE_SENT,
    BOT_MESSAGE_DENIED,
    BOT_SANDBOX_CREATED,
    BOT_SANDBOX_COMMAND,
    BOT_SANDBOX_DELETED,
    SETTINGS_CHANGED,
    SETTINGS_RESTORED,
    SETTINGS_REFUSED,
    RUN_STOPPED,
    SELF_GRANT_REQUESTED,
    SELF_GRANT_DONE,
    SELF_GRANT_FAILED,
}

data class AuditEvent(
    val type: AuditEventType,
    val subject: String,
    val detail: String,
    val timestamp: Instant = Instant.now(),
)

/**
 * Records security-relevant decisions. [record] returns whether the event
 * was actually stored — a bounded implementation returns `false` once full
 * rather than silently evicting an older entry, so a caller can choose to
 * fail closed (deny the action it was about to log) instead of running a
 * sensitive/root action that would go unaudited.
 */
interface AuditLog {
    fun record(event: AuditEvent): Boolean
}

/** Strips password, token, OTP and financial shapes before an event is stored. */
internal fun AuditEvent.withoutSecrets(): AuditEvent = copy(
    subject = SensitiveContentClassifier.redactSecrets(subject),
    detail = SensitiveContentClassifier.redactSecrets(detail),
)

/**
 * In-memory, bounded audit trail. Deliberately fails closed at [capacity]
 * (refuses new entries) rather than evicting the oldest one — an audit
 * trail that silently drops old entries once full can hide exactly the
 * privileged action it exists to prove happened.
 */
class InMemoryAuditLog(private val capacity: Int = 10_000) : AuditLog {
    private val events = mutableListOf<AuditEvent>()

    @Synchronized
    override fun record(event: AuditEvent): Boolean {
        if (events.size >= capacity) return false
        events += event.withoutSecrets()
        return true
    }

    @Synchronized
    fun all(): List<AuditEvent> = events.toList()
}
