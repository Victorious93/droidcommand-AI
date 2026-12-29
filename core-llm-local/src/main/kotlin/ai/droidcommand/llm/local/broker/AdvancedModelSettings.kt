package ai.droidcommand.llm.local.broker

/**
 * Advanced settings for the on-phone small-model broker (Models, then Advanced).
 *
 * Safe defaults: VictorSMS priority lock on, interrupt allow-list empty (the owner defines it later),
 * RAM budget about 1.2 GB on 4 GB phones and about 800 MB on 3 GB phones, 20% headroom, at most one
 * heavy model, idle unload after 90 s, thermal back-off on, PC offload off until a PC is paired and
 * then big jobs only, text replies drafted for approval (never auto-sent), deadlines 2 min / 15 min / 2 h.
 *
 * The shared base model (Qwen3 0.6B or 0.8B) stays unset until a phone test picks one.
 */
enum class PhoneRamClass(val totalRamMb: Int) {
    PHONE_3GB(3072),
    PHONE_4GB(4096),
}

enum class PcOffloadMode {
    /** Off until a PC is paired; after pairing only big jobs may go to the PC. */
    OFF_UNTIL_PAIRED_THEN_BIG_JOBS,

    /** Never use the PC. */
    OFF,
}

enum class AutoReplyMode {
    /** The model writes a draft; the owner approves before anything is sent. */
    DRAFT_FOR_APPROVAL,

    /** The model is not used for replies; a saved template is offered instead. */
    TEMPLATE_ONLY,
}

enum class BaseModelChoice(val id: String) {
    QWEN3_0_6B("qwen3-0.6b"),
    QWEN3_0_8B("qwen3-0.8b"),
}

data class AdvancedModelSettings(
    val smsPriorityLock: Boolean = true,
    val interruptAllowList: Set<String> = emptySet(),
    val ramBudgetMb4Gb: Int = 1200,
    val ramBudgetMb3Gb: Int = 800,
    val headroomPercent: Int = 20,
    val maxHeavyModels: Int = 1,
    val idleUnloadSeconds: Int = 90,
    val thermalBackoff: Boolean = true,
    val pcOffload: PcOffloadMode = PcOffloadMode.OFF_UNTIL_PAIRED_THEN_BIG_JOBS,
    val autoReply: AutoReplyMode = AutoReplyMode.DRAFT_FOR_APPROVAL,
    val hardDeadlineSeconds: Int = 120,
    val soonDeadlineSeconds: Int = 900,
    val canWaitDeadlineSeconds: Int = 7200,
    val baseModel: BaseModelChoice? = null,
) {
    init {
        require(ramBudgetMb4Gb > 0 && ramBudgetMb3Gb > 0) { "RAM budgets must be positive" }
        require(headroomPercent in 0..90) { "Headroom must be between 0 and 90 percent" }
        require(maxHeavyModels in 0..1) { "At most one heavy model is allowed" }
        require(idleUnloadSeconds > 0) { "Idle unload must be positive" }
        require(hardDeadlineSeconds > 0 && soonDeadlineSeconds > 0 && canWaitDeadlineSeconds > 0) {
            "Deadlines must be positive"
        }
    }

    fun ramBudgetMb(phone: PhoneRamClass): Int =
        when (phone) {
            PhoneRamClass.PHONE_3GB -> ramBudgetMb3Gb
            PhoneRamClass.PHONE_4GB -> ramBudgetMb4Gb
        }

    /** Budget left for models after keeping the headroom free. */
    fun usableRamMb(phone: PhoneRamClass): Int = ramBudgetMb(phone) * (100 - headroomPercent) / 100

    /** Back to the safe defaults. */
    fun reset(): AdvancedModelSettings = defaults()

    companion object {
        fun defaults(): AdvancedModelSettings = AdvancedModelSettings()
    }
}
