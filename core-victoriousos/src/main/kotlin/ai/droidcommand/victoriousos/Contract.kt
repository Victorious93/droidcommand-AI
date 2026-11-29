package ai.droidcommand.victoriousos

/** Binder / JSON contract v1, matching contract/aidl and Capability.CONTRACT_* in service-core. */
object Contract {
    const val MAJOR = 1
    const val MINOR = 0
    const val ACTION = "os.victorious.system.BIND"
    const val PERMISSION = "os.victorious.permission.BIND_SYSTEM"
    const val CLIENT_PACKAGE = "ai.droidcommand.app"

    /** Packed as (major << 16) | minor, same as IVictoriousSystem.getContractVersion(). */
    fun pack(major: Int = MAJOR, minor: Int = MINOR): Int = (major shl 16) or (minor and 0xFFFF)

    /** A different major is a hard incompatibility. A newer minor is additive and accepted. */
    fun compatible(packed: Int): Boolean = (packed ushr 16) == MAJOR
}

/**
 * Where a prompt is allowed to run. Must be chosen by the owner (or a saved preference they set);
 * DroidCommand-AI must never silently send a prompt, file, or conversation to another device or a cloud.
 */
enum class ExecutionTarget(val wire: String) {
    PHONE_LOCAL("phone_local"),
    PC_HOSTED("pc_hosted"),
    FLEET_WORKER("fleet_worker"),
    ;

    companion object {
        fun parse(wire: String?): ExecutionTarget? = entries.firstOrNull { it.wire == wire }
    }
}

enum class Initiator(val wire: String) {
    OWNER_UI("owner_ui"),
    AI_AGENT("ai_agent"),
    FLEET_COORDINATOR("fleet_coordinator"),
}

class ContractException(message: String) : IllegalArgumentException(message)
