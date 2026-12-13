package ai.droidcommand.checkins

import java.time.ZoneId

sealed class CheckInFire {
    data class Saved(val note: CheckInNote) : CheckInFire()

    /** Transient failure; WorkManager may retry this period with backoff. No history note yet. */
    data object Retry : CheckInFire()

    data object Skipped : CheckInFire()
}

/**
 * Owns check-in CRUD, the master on/off, WorkManager-shaped scheduling, and
 * one firing. While the master is off, no work is scheduled and existing work
 * is cancelled. A firing never chains into another run and never auto-approves.
 */
class CheckInCoordinator(
    private val store: CheckInStore,
    private val history: CheckInHistoryStore,
    private val queue: CheckInWorkQueue,
    private val ask: CheckInAsk,
    private val enabled: () -> Boolean,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val canNotify: () -> Boolean = { true },
) {
    private val lock = Any()
    private val inFlight = HashSet<String>()

    fun list(): List<CheckIn> = store.list()

    fun history(): List<CheckInNote> = history.list()

    fun note(id: String): CheckInNote? = history.get(id)

    fun create(prompt: String, schedule: CheckInSchedule): CheckInDraft {
        val draft = CheckInValidator.create(prompt, schedule, store.list().size, clock())
        val ok = draft as? CheckInDraft.Ok ?: return draft
        store.save(ok.checkIn)
        sync(ok.checkIn)
        return draft
    }

    fun update(id: String, prompt: String, schedule: CheckInSchedule, paused: Boolean): CheckInDraft {
        val existing = store.get(id) ?: return CheckInDraft.Invalid("That check-in is gone.")
        val draft = CheckInValidator.update(existing, prompt, schedule, paused)
        val ok = draft as? CheckInDraft.Ok ?: return draft
        store.save(ok.checkIn)
        sync(ok.checkIn)
        return draft
    }

    fun pause(id: String, paused: Boolean): CheckInDraft {
        val existing = store.get(id) ?: return CheckInDraft.Invalid("That check-in is gone.")
        return update(id, existing.prompt, existing.schedule, paused)
    }

    fun delete(id: String): Boolean {
        val removed = store.delete(id)
        queue.cancel(CheckInWorkNames.of(id))
        return removed
    }

    /** Master toggle. Off cancels every scheduled run; on reschedules unpaused check-ins. */
    fun applyMaster(on: Boolean) {
        if (!on) {
            queue.cancelAll()
            return
        }
        store.list().forEach { sync(it) }
    }

    fun syncAll() {
        if (!enabled()) {
            queue.cancelAll()
            return
        }
        store.list().forEach { sync(it) }
    }

    /**
     * One WorkManager attempt. [attempt] is WorkManager's runAttemptCount (0 on the first try).
     * Provider-not-configured is saved and not retried. Other failures retry until
     * [CheckInLimits.MAX_ATTEMPTS], then a failure note is saved.
     */
    fun fire(checkInId: String, attempt: Int): CheckInFire {
        if (!enabled()) {
            queue.cancelAll()
            return CheckInFire.Skipped
        }
        val checkIn = store.get(checkInId)
        if (checkIn == null || checkIn.paused) {
            queue.cancel(CheckInWorkNames.of(checkInId))
            return CheckInFire.Skipped
        }
        synchronized(lock) {
            if (!inFlight.add(checkInId)) return CheckInFire.Skipped
        }
        try {
            if (CheckInToolPolicy.allowed.isNotEmpty()) {
                return saveFailure(checkIn, "Check-ins cannot run with tools enabled.")
            }
            val outcome = try {
                ask.complete(CheckInPrompt.wrap(checkIn.prompt))
            } catch (e: Exception) {
                CheckInLlmOutcome.Failed(e.message ?: e.javaClass.simpleName)
            }
            return when (outcome) {
                is CheckInLlmOutcome.Text -> saveSuccess(checkIn, outcome.reply)
                is CheckInLlmOutcome.NotConfigured -> saveFailure(checkIn, outcome.message)
                is CheckInLlmOutcome.Failed -> {
                    if (attempt + 1 >= CheckInLimits.MAX_ATTEMPTS) {
                        saveFailure(checkIn, outcome.message)
                    } else {
                        CheckInFire.Retry
                    }
                }
            }
        } finally {
            synchronized(lock) { inFlight.remove(checkInId) }
        }
    }

    private fun sync(checkIn: CheckIn) {
        val name = CheckInWorkNames.of(checkIn.id)
        if (!enabled() || checkIn.paused) {
            queue.cancel(name)
            return
        }
        queue.upsert(CheckInWorkPlanner.spec(checkIn, clock(), zone()))
    }

    private fun saveSuccess(checkIn: CheckIn, text: String): CheckInFire {
        val notice = if (canNotify()) null else NOTIFICATIONS_OFF_NOTICE
        val note = CheckInNote(
            id = CheckInValidator.newId(),
            checkInId = checkIn.id,
            prompt = checkIn.prompt,
            atMillis = clock(),
            ok = true,
            text = text,
            notice = notice,
        )
        history.add(note)
        return CheckInFire.Saved(note)
    }

    private fun saveFailure(checkIn: CheckIn, message: String): CheckInFire {
        val note = CheckInNote(
            id = CheckInValidator.newId(),
            checkInId = checkIn.id,
            prompt = checkIn.prompt,
            atMillis = clock(),
            ok = false,
            text = message,
        )
        history.add(note)
        return CheckInFire.Saved(note)
    }

    companion object {
        const val NOTIFICATIONS_OFF_NOTICE =
            "Notifications are off, so this result was saved here only."
    }
}
