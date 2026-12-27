package ai.droidcommand.screen.supervised

/**
 * Pure checks that turn a claimed side effect plus a FRESH reading into a [StepOutcome]
 * (Pilot roadmap P0 item 2, second slice: launch, install, transfer and delivery claims).
 *
 * Rules shared by every function here:
 * - An executor failure is [StepOutcome.FAILED] whatever the reading says.
 * - A missing reading (null) is [StepOutcome.UNVERIFIED]; missing proof is never success.
 * - A reading that disagrees with the claim is [StepOutcome.FAILED].
 * - Nothing here performs or retries an action; the caller supplies readings it already took.
 */
object ResultEvidence {
    /** Package and profile observed in the foreground after a launch. */
    data class Foreground(val packageName: String, val profileId: Int)

    /** Install state read back from the package manager. */
    data class Installed(val packageName: String, val versionCode: Long)

    /** Destination file state read back after a transfer or download. */
    data class FileState(val path: String, val sizeBytes: Long, val sha256: String? = null)

    /** A delivery receipt reported by the receiving side. */
    data class Receipt(val messageId: String, val delivered: Boolean)

    fun launch(executed: Boolean, expectedPackage: String, expectedProfile: Int, observed: Foreground?): StepOutcome = when {
        !executed -> StepOutcome.FAILED
        observed == null -> StepOutcome.UNVERIFIED
        observed.packageName == expectedPackage && observed.profileId == expectedProfile -> StepOutcome.VERIFIED
        else -> StepOutcome.FAILED
    }

    fun install(executed: Boolean, expectedPackage: String, expectedVersionCode: Long?, observed: Installed?): StepOutcome = when {
        !executed -> StepOutcome.FAILED
        observed == null -> StepOutcome.UNVERIFIED
        observed.packageName != expectedPackage -> StepOutcome.FAILED
        expectedVersionCode != null && observed.versionCode != expectedVersionCode -> StepOutcome.FAILED
        else -> StepOutcome.VERIFIED
    }

    /**
     * Destination must match, and at least one of [expectedSizeBytes] / [expectedSha256] must be given and match;
     * with neither there is nothing to prove, so the result is [StepOutcome.UNVERIFIED].
     * A digest the reading did not compute is unverified, not a pass.
     */
    fun transfer(
        executed: Boolean,
        expectedPath: String,
        expectedSizeBytes: Long?,
        expectedSha256: String?,
        observed: FileState?,
    ): StepOutcome {
        if (!executed) return StepOutcome.FAILED
        if (observed == null) return StepOutcome.UNVERIFIED
        if (observed.path != expectedPath) return StepOutcome.FAILED
        if (expectedSizeBytes == null && expectedSha256 == null) return StepOutcome.UNVERIFIED
        if (expectedSizeBytes != null && observed.sizeBytes != expectedSizeBytes) return StepOutcome.FAILED
        if (expectedSha256 != null) {
            val got = observed.sha256 ?: return StepOutcome.UNVERIFIED
            if (!got.equals(expectedSha256, ignoreCase = true)) return StepOutcome.FAILED
        }
        return StepOutcome.VERIFIED
    }

    /**
     * A delivery claim needs a receipt for the same message id. No receipt yet stays [StepOutcome.UNVERIFIED]
     * (the receipt may simply be delayed); a receipt for another message is ignored as no proof; a receipt that
     * says not delivered is [StepOutcome.FAILED]. An unknown send is never resent to obtain evidence.
     */
    fun delivery(executed: Boolean, messageId: String, receipt: Receipt?): StepOutcome = when {
        !executed -> StepOutcome.FAILED
        receipt == null || receipt.messageId != messageId -> StepOutcome.UNVERIFIED
        receipt.delivered -> StepOutcome.VERIFIED
        else -> StepOutcome.FAILED
    }
}
