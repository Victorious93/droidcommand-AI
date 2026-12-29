package ai.droidcommand.llm.local.broker

/**
 * Model broker contract for running small task models on low-RAM phones with VictorSMS always first.
 *
 * Rules the broker keeps:
 * - one resident base model; tasks switch by hot-swapping a small LoRA adapter
 * - a RAM budget with headroom; never more than one heavy model
 * - idle unload after the configured idle time
 * - thermal back-off and step-down degradation (full, then reduced, then template)
 * - a reserved VictorSMS lane with a priority lock and an interrupt allow-list
 * - deadline classes scheduled earliest-deadline-first, a watchdog, and a template or draft fallback
 * - PC offload off until a PC is paired, then big jobs only; the SMS lane always keeps an on-phone fallback
 * - replies are drafts for approval; nothing here sends a message
 */
enum class Lane { VICTOR_SMS, GENERAL }

enum class DeadlineClass { HARD, SOON, CAN_WAIT, SCHEDULED }

enum class ThermalLevel { NORMAL, WARM, HOT, CRITICAL }

/** How much work a job is allowed to do after degradation. */
enum class Quality { FULL, REDUCED, TEMPLATE }

enum class JobState { QUEUED, RUNNING, DONE, FALLBACK, REJECTED }

enum class Placement { ON_PHONE, PC }

data class ModelJob(
    val id: String,
    val lane: Lane,
    /** Task adapter name, for example `sms-reply`, `urgency`, `file-category`. */
    val task: String,
    /** Who asked, matched against the interrupt allow-list. */
    val requester: String,
    val deadlineClass: DeadlineClass,
    val submittedAtMs: Long,
    /** Only for [DeadlineClass.SCHEDULED]: when the job is due. It then has the Hard window to finish. */
    val scheduledForMs: Long? = null,
    val estimatedRunMs: Long,
    val heavy: Boolean = false,
    val big: Boolean = false,
    /** Extra RAM the job needs on top of the resident base model, in MB. */
    val extraRamMb: Int = 0,
    /** Watchdog limit for this job. Defaults to its deadline window. */
    val watchdogMs: Long? = null,
)

data class JobResult(
    val jobId: String,
    val state: JobState,
    val quality: Quality,
    val placement: Placement,
    val adapter: String?,
    val startedAtMs: Long?,
    val finishedAtMs: Long,
    val reason: String,
    /** SMS replies and drafts always need the owner's approval. Nothing is sent. */
    val needsApproval: Boolean,
    val sent: Boolean = false,
)

data class BrokerSnapshot(
    val nowMs: Long,
    val baseLoaded: Boolean,
    val residentHeavyModels: Int,
    val activeAdapter: String?,
    val runningJobId: String?,
    val queuedJobIds: List<String>,
    val usedRamMb: Int,
    val usableRamMb: Int,
    val thermal: ThermalLevel,
    val pcPaired: Boolean,
    val pcAvailable: Boolean,
)

interface ModelBroker {
    val settings: AdvancedModelSettings

    fun submit(job: ModelJob)

    /** Move simulated time forward to [nowMs], finishing, starting and unloading work as the rules require. */
    fun advanceTo(nowMs: Long)

    fun setThermal(level: ThermalLevel)

    /** RAM free on the phone outside the broker's own use, in MB. */
    fun setFreeRamMb(mb: Int)

    fun setPc(paired: Boolean, available: Boolean)

    /** Ask the running job to switch to another task adapter mid-reply. */
    fun switchTask(jobId: String, newTask: String)

    fun result(jobId: String): JobResult?

    fun snapshot(): BrokerSnapshot

    fun updateSettings(settings: AdvancedModelSettings)

    fun resetSettings()
}
