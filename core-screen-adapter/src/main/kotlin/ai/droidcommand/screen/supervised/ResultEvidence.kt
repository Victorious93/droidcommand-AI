package ai.droidcommand.screen.supervised

/**
 * Pure checks that turn a claimed side effect plus a FRESH reading into a [StepOutcome]
 * (Pilot roadmap P0 item 2: launch, install, transfer and delivery claims in the second slice; settings read-back and
 * value-and-unit claims in the third).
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

    /** A setting read back from the device after a change; [key] names what was read. */
    data class SettingState(val key: String, val value: String)

    /** A value read from a field on screen or from a service, with the field it came from and its unit, if any. */
    data class Reading(val field: String, val value: String, val unit: String? = null)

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

    /**
     * A settings change is proven only by reading the same setting back. A reading of a different key is not proof
     * (the field asked for was not read), so it stays [StepOutcome.UNVERIFIED]; the same key with another value is
     * [StepOutcome.FAILED]. Values compare after trimming and collapsing runs of whitespace, exactly otherwise.
     */
    fun setting(executed: Boolean, key: String, expectedValue: String, observed: SettingState?): StepOutcome = when {
        !executed -> StepOutcome.FAILED
        observed == null || observed.key != key -> StepOutcome.UNVERIFIED
        sameValue(observed.value, expectedValue) -> StepOutcome.VERIFIED
        else -> StepOutcome.FAILED
    }

    /**
     * A claimed value is checked against a fresh reading of the relevant field AND unit. A reading of another field
     * is no proof ([StepOutcome.UNVERIFIED]); so is a reading in another unit, because no conversion is attempted
     * here (5 km is not shown to equal 3 mi, nor to differ from it). A claim with a unit and a reading with none,
     * or the reverse, also stays unverified. Same field and unit with another value is [StepOutcome.FAILED].
     * Numbers compare by value ("5" equals "5.0"); anything else compares as trimmed text.
     */
    fun value(executed: Boolean, field: String, expectedValue: String, expectedUnit: String?, observed: Reading?): StepOutcome = when {
        !executed -> StepOutcome.FAILED
        observed == null || observed.field != field -> StepOutcome.UNVERIFIED
        !sameUnit(observed.unit, expectedUnit) -> StepOutcome.UNVERIFIED
        sameValue(observed.value, expectedValue) -> StepOutcome.VERIFIED
        else -> StepOutcome.FAILED
    }

    private fun sameUnit(a: String?, b: String?): Boolean = a?.trim().orEmpty() == b?.trim().orEmpty()

    private fun sameValue(a: String, b: String): Boolean {
        val x = a.trim()
        val y = b.trim()
        val nx = x.toBigDecimalOrNull()
        val ny = y.toBigDecimalOrNull()
        if (nx != null && ny != null) return nx.compareTo(ny) == 0
        return x.replace(Regex("\\s+"), " ") == y.replace(Regex("\\s+"), " ")
    }
}
