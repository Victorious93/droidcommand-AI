package ai.droidcommand.llm.local.broker

/**
 * Pure-JVM simulation of [ModelBroker]. No native code, no model files, no network, no sending.
 * Time only moves when [advanceTo] is called, so tests are deterministic.
 *
 * Memory model (simulated): the resident base model costs [baseModelMb]; a job adds its
 * [ModelJob.extraRamMb]; a heavy model costs [heavyModelMb] while its job runs. The broker never
 * plans to use more than the usable budget (budget minus headroom) and never more than the free
 * RAM the phone reports.
 */
class SimulatedModelBroker(
    private val phone: PhoneRamClass = PhoneRamClass.PHONE_4GB,
    initialSettings: AdvancedModelSettings = AdvancedModelSettings.defaults(),
    private val baseModelMb: Int = 500,
    private val heavyModelMb: Int = 400,
    startMs: Long = 0,
) : ModelBroker {
    override var settings: AdvancedModelSettings = initialSettings
        private set

    private class Entry(val job: ModelJob) {
        var state = JobState.QUEUED
        var quality = Quality.FULL
        var placement = Placement.ON_PHONE
        var adapter: String? = null
        var startedAtMs: Long? = null
        var endsAtMs: Long? = null
        var pendingSwitch: String? = null
        var switched = false
    }

    private var now = startMs
    private val entries = LinkedHashMap<String, Entry>()
    private val results = LinkedHashMap<String, JobResult>()
    private var running: Entry? = null
    private var baseLoaded = false
    private var heavyResident = false
    private var activeAdapter: String? = null
    private var lastBusyMs = startMs
    private var thermal = ThermalLevel.NORMAL
    private var freeRamMb = Int.MAX_VALUE
    private var pcPaired = false
    private var pcAvailable = false

    /** Event log for tests and debugging. */
    val events = mutableListOf<String>()

    override fun submit(job: ModelJob) {
        require(job.id !in entries) { "Duplicate job id" }
        require(job.estimatedRunMs >= 0) { "Run time cannot be negative" }
        if (job.deadlineClass == DeadlineClass.SCHEDULED) {
            requireNotNull(job.scheduledForMs) { "Scheduled jobs need a due time" }
        }
        entries[job.id] = Entry(job)
        events += "$now: queued ${job.id}"
        settle()
    }

    override fun advanceTo(nowMs: Long) {
        require(nowMs >= now) { "Time cannot go backwards" }
        while (true) {
            val next = nextEventMs() ?: break
            if (next > nowMs) break
            now = next
            settle()
        }
        now = nowMs
        settle()
    }

    override fun setThermal(level: ThermalLevel) {
        thermal = level
        events += "$now: thermal $level"
        settle()
    }

    override fun setFreeRamMb(mb: Int) {
        freeRamMb = mb
        settle()
    }

    override fun setPc(paired: Boolean, available: Boolean) {
        pcPaired = paired
        pcAvailable = available
        settle()
    }

    override fun switchTask(jobId: String, newTask: String) {
        entries[jobId]?.pendingSwitch = newTask
        settle()
    }

    override fun result(jobId: String): JobResult? = results[jobId]

    override fun snapshot(): BrokerSnapshot = BrokerSnapshot(
        nowMs = now,
        baseLoaded = baseLoaded,
        residentHeavyModels = if (heavyResident) 1 else 0,
        activeAdapter = activeAdapter,
        runningJobId = running?.job?.id,
        queuedJobIds = queued().map { it.job.id },
        usedRamMb = usedRamMb(),
        usableRamMb = usableMb(),
        thermal = thermal,
        pcPaired = pcPaired,
        pcAvailable = pcAvailable,
    )

    override fun updateSettings(settings: AdvancedModelSettings) {
        this.settings = settings
        settle()
    }

    override fun resetSettings() {
        updateSettings(settings.reset())
    }

    fun deadlineMs(job: ModelJob): Long = when (job.deadlineClass) {
        DeadlineClass.HARD -> job.submittedAtMs + settings.hardDeadlineSeconds * 1000L
        DeadlineClass.SOON -> job.submittedAtMs + settings.soonDeadlineSeconds * 1000L
        DeadlineClass.CAN_WAIT -> job.submittedAtMs + settings.canWaitDeadlineSeconds * 1000L
        // A scheduled job is due at its time and then gets the Hard window to finish.
        DeadlineClass.SCHEDULED -> (job.scheduledForMs ?: job.submittedAtMs) + settings.hardDeadlineSeconds * 1000L
    }

    private fun queued(): List<Entry> = entries.values.filter { it.state == JobState.QUEUED }

    private fun usableMb(): Int = minOf(settings.usableRamMb(phone), freeRamMb)

    private fun usedRamMb(): Int {
        var used = if (baseLoaded) baseModelMb else 0
        if (heavyResident) used += heavyModelMb
        running?.let { used += it.job.extraRamMb }
        return used
    }

    private fun watchdogLimitMs(job: ModelJob): Long =
        job.watchdogMs ?: (deadlineMs(job) - job.submittedAtMs).coerceAtLeast(1L)

    private fun nextEventMs(): Long? {
        val times = mutableListOf<Long>()
        running?.let { r ->
            r.endsAtMs?.let { times += it }
            r.startedAtMs?.let { times += it + watchdogLimitMs(r.job) }
        }
        for (e in queued()) {
            times += deadlineMs(e.job)
            e.job.scheduledForMs?.let { if (e.job.deadlineClass == DeadlineClass.SCHEDULED && it > now) times += it }
        }
        if (running == null && baseLoaded && queued().isEmpty()) {
            times += lastBusyMs + settings.idleUnloadSeconds * 1000L
        }
        return times.filter { it > now }.minOrNull()
    }

    private fun settle() {
        // 1. Finish or time out the running job.
        running?.let { r ->
            val started = r.startedAtMs ?: now
            val ends = r.endsAtMs
            if (ends != null && now >= ends && ends <= started + watchdogLimitMs(r.job)) {
                finish(r, JobState.DONE, r.quality, if (r.switched) "done after adapter switch" else "done")
            } else if (now >= started + watchdogLimitMs(r.job)) {
                finish(r, JobState.FALLBACK, Quality.TEMPLATE, "watchdog timeout, template fallback")
            }
        }
        // 2. Queued jobs whose deadline passed get a fallback instead of a late answer.
        for (e in queued()) {
            if (now >= deadlineMs(e.job)) {
                recordFallback(e, "deadline missed while waiting, template fallback")
            }
        }
        // 3. Mid-reply task switch: hot-swap the adapter, keep the base model, redo the reply as a draft.
        running?.let { r ->
            r.pendingSwitch?.let { t ->
                r.pendingSwitch = null
                r.adapter = t
                activeAdapter = t
                r.switched = true
                r.endsAtMs = now + r.job.estimatedRunMs
                events += "$now: adapter swap to $t for ${r.job.id}"
            }
        }
        // 4. Interrupts: only a requester on the allow-list may stop a running general job.
        //    The VictorSMS lane is never interrupted. The allow-list is empty by default.
        running?.let { r ->
            if (r.job.lane != Lane.VICTOR_SMS && settings.interruptAllowList.isNotEmpty()) {
                val interrupter = queued()
                    .filter { it.job.requester in settings.interruptAllowList && eligible(it) && !heldByHeat(it) }
                    .minWithOrNull(order())
                if (interrupter != null) {
                    finish(r, JobState.FALLBACK, Quality.TEMPLATE, "interrupted by allow-listed ${interrupter.job.id}")
                }
            }
        }
        // 5. Start the next job.
        if (running == null) {
            pickNext()?.let { start(it) }
        }
        // 6. Idle unload.
        if (running == null && baseLoaded && queued().isEmpty() &&
            now - lastBusyMs >= settings.idleUnloadSeconds * 1000L
        ) {
            baseLoaded = false
            activeAdapter = null
            events += "$now: idle unload"
        }
    }

    private fun eligible(e: Entry): Boolean {
        val due = e.job.scheduledForMs
        return !(e.job.deadlineClass == DeadlineClass.SCHEDULED && due != null && now < due)
    }

    private fun heldByHeat(e: Entry): Boolean =
        settings.thermalBackoff && thermal == ThermalLevel.HOT && e.job.heavy && e.job.lane != Lane.VICTOR_SMS

    private fun order(): Comparator<Entry> =
        compareBy<Entry> { deadlineMs(it.job) }.thenBy { it.job.submittedAtMs }.thenBy { it.job.id }

    private fun pickNext(): Entry? {
        val ready = queued().filter { eligible(it) && !heldByHeat(it) }
        if (ready.isEmpty()) return null
        if (settings.smsPriorityLock) {
            val sms = ready.filter { it.job.lane == Lane.VICTOR_SMS }
            if (sms.isNotEmpty()) return sms.sortedWith(order()).first()
        }
        return ready.sortedWith(order()).first()
    }

    private fun offloadAllowed(job: ModelJob): Boolean =
        settings.pcOffload == PcOffloadMode.OFF_UNTIL_PAIRED_THEN_BIG_JOBS &&
            pcPaired && pcAvailable && job.big && job.lane != Lane.VICTOR_SMS

    private fun start(e: Entry) {
        val job = e.job
        if (offloadAllowed(job)) {
            e.placement = Placement.PC
            e.state = JobState.RUNNING
            e.startedAtMs = now
            e.endsAtMs = now + job.estimatedRunMs
            running = e
            events += "$now: offloaded ${job.id} to PC"
            return
        }
        if (job.big && job.lane != Lane.VICTOR_SMS && pcPaired && !pcAvailable) {
            events += "$now: PC offload unavailable, ${job.id} stays on phone"
        }
        var quality = Quality.FULL
        if (settings.thermalBackoff) {
            quality = when (thermal) {
                ThermalLevel.NORMAL -> Quality.FULL
                ThermalLevel.WARM -> if (job.heavy) Quality.REDUCED else Quality.FULL
                ThermalLevel.HOT -> Quality.REDUCED
                ThermalLevel.CRITICAL -> Quality.TEMPLATE
            }
        }
        if (quality == Quality.TEMPLATE) {
            recordFallback(e, "thermal critical, template fallback")
            return
        }
        if (job.lane == Lane.VICTOR_SMS && settings.autoReply == AutoReplyMode.TEMPLATE_ONLY) {
            recordFallback(e, "template only")
            return
        }
        if (job.heavy && settings.maxHeavyModels < 1) {
            recordFallback(e, "heavy models disabled, template fallback")
            return
        }
        val heavyCost = if (job.heavy) heavyModelMb else 0
        val need = baseModelMb + job.extraRamMb + heavyCost
        if (need > usableMb()) {
            if (job.heavy && baseModelMb + job.extraRamMb <= usableMb()) {
                // Step down: skip the heavy model and use the base model with reduced quality.
                quality = Quality.REDUCED
                events += "$now: RAM step-down for ${job.id}"
            } else if (job.lane == Lane.VICTOR_SMS && baseModelMb <= usableMb()) {
                quality = Quality.REDUCED
                events += "$now: RAM step-down for SMS ${job.id}"
            } else {
                recordFallback(e, "not enough RAM, template fallback")
                return
            }
        }
        baseLoaded = true
        heavyResident = job.heavy && quality == Quality.FULL
        if (activeAdapter != job.task) {
            events += "$now: adapter swap ${activeAdapter ?: "none"} -> ${job.task}"
        }
        activeAdapter = job.task
        e.adapter = job.task
        e.quality = quality
        e.placement = Placement.ON_PHONE
        e.state = JobState.RUNNING
        e.startedAtMs = now
        e.endsAtMs = now + job.estimatedRunMs
        running = e
        events += "$now: started ${job.id} ($quality)"
    }

    private fun recordFallback(e: Entry, reason: String) {
        e.state = JobState.FALLBACK
        results[e.job.id] = JobResult(
            e.job.id, JobState.FALLBACK, Quality.TEMPLATE, Placement.ON_PHONE, null, null, now, reason,
            needsApproval = true,
        )
        events += "$now: $reason ${e.job.id}"
    }

    private fun finish(e: Entry, state: JobState, quality: Quality, reason: String) {
        e.state = state
        running = null
        heavyResident = false
        lastBusyMs = now
        results[e.job.id] = JobResult(
            e.job.id, state, if (state == JobState.FALLBACK) Quality.TEMPLATE else quality, e.placement,
            e.adapter, e.startedAtMs, now, reason, needsApproval = true,
        )
        events += "$now: finished ${e.job.id} $state"
    }
}
