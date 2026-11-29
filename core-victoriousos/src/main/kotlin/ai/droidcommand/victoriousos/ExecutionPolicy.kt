package ai.droidcommand.victoriousos

/**
 * Prompts stay on the phone unless the owner has explicitly chosen another target.
 * A missing or blank preference is Phone Local — never "the PC is on the LAN, so send it there".
 */
object ExecutionPolicy {
    fun resolve(selected: String?, ownerConfirmedOffDevice: Boolean = false): ExecutionTarget {
        val target = ExecutionTarget.parse(selected) ?: ExecutionTarget.PHONE_LOCAL
        if (target != ExecutionTarget.PHONE_LOCAL && !ownerConfirmedOffDevice) {
            throw ContractException("${target.wire} needs an explicit owner confirmation; prompts are not sent off this phone automatically")
        }
        return target
    }
}
