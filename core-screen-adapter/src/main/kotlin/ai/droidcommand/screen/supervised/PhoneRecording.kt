package ai.droidcommand.screen.supervised

/**
 * A saved supervised-phone-control run. Replay uses these steps with no model:
 * each tap is matched against a fresh screen dump, never by stored coordinates
 * alone. Passwords, OTPs and card numbers are not stored.
 */
data class PhoneRecording(
    val id: String,
    val name: String,
    val goal: String,
    val createdAtMs: Long,
    val sourceRunId: String,
    val enabled: Boolean,
    val imported: Boolean,
    val steps: List<RecordedStep>,
    val version: Int = RecordingCodec.VERSION,
) {
    fun summary(): String = "$name (${steps.size} steps)"
}

enum class RecordedKind {
    TAP,
    TYPE,
    SCROLL,
    BACK,
    HOME,
    OPEN_APP,
    ;

    fun wire(): String = when (this) {
        TAP -> "tap"
        TYPE -> "type"
        SCROLL -> "scroll"
        BACK -> "back"
        HOME -> "home"
        OPEN_APP -> "open_app"
    }

    companion object {
        fun parse(raw: String): RecordedKind? = when (raw.trim().lowercase()) {
            "tap", "click" -> TAP
            "type", "input", "enter_text" -> TYPE
            "scroll", "swipe" -> SCROLL
            "back" -> BACK
            "home" -> HOME
            "open_app", "launch", "open" -> OPEN_APP
            else -> null
        }
    }
}

/**
 * On-screen identity for a tap. [bounds] is stored for people to read and as a
 * last-resort tie-breaker when several elements share the same id/text. Replay
 * never taps using bounds or coordinates by themselves.
 */
data class RecordedTarget(
    val label: String,
    val text: String,
    val contentDescription: String,
    val resourceId: String,
    val className: String,
    val packageName: String,
    val bounds: String,
) {
    fun hasIdentity(): Boolean =
        resourceId.isNotBlank() || text.isNotBlank() ||
            contentDescription.isNotBlank() || label.isNotBlank()

    fun describe(): String {
        val visible = label.ifBlank { text }.ifBlank { contentDescription }
            .ifBlank { resourceId.substringAfterLast('/') }
        return visible.ifBlank { className.substringAfterLast('.') }.ifBlank { "element" }
    }

    companion object {
        fun from(element: LabeledElement): RecordedTarget = RecordedTarget(
            label = element.displayLabel(),
            text = element.text,
            contentDescription = element.contentDescription,
            resourceId = element.resourceId,
            className = element.className,
            packageName = element.packageName,
            bounds = element.bounds,
        )
    }
}

data class RecordedStep(
    val index: Int,
    val kind: RecordedKind,
    val reason: String,
    val target: RecordedTarget? = null,
    val text: String? = null,
    val direction: ScrollDirection? = null,
    val packageName: String? = null,
    val beforeThumb: String = "",
    val afterThumb: String = "",
    /** Optional check on the screen after this step ran. Null keeps old behavior. */
    val expect: ExpectedResult? = null,
) {
    fun summary(): String = baseSummary() + expectSuffix()

    private fun expectSuffix(): String {
        val e = expect ?: return ""
        return " (then check: " + e.describe() + ")"
    }

    private fun baseSummary(): String = when (kind) {
        RecordedKind.TAP -> "Tap ${target?.describe() ?: "(missing)"}: $reason"
        RecordedKind.TYPE -> "Type ${text?.length ?: 0} characters: $reason"
        RecordedKind.SCROLL -> "Scroll ${direction?.name?.lowercase() ?: "?"}: $reason"
        RecordedKind.BACK -> "Back: $reason"
        RecordedKind.HOME -> "Home: $reason"
        RecordedKind.OPEN_APP -> "Open ${packageName.orEmpty()}: $reason"
    }

    fun toAction(matched: LabeledElement? = null): PhoneAction? = when (kind) {
        RecordedKind.TAP -> {
            val el = matched ?: return null
            PhoneAction.Tap(el.id, el.centerX, el.centerY, reason)
        }
        RecordedKind.TYPE -> PhoneAction.Type(text.orEmpty(), reason)
        RecordedKind.SCROLL -> {
            val dir = direction ?: return null
            PhoneAction.Scroll(dir, reason)
        }
        RecordedKind.BACK -> PhoneAction.Back(reason)
        RecordedKind.HOME -> PhoneAction.Home(reason)
        RecordedKind.OPEN_APP -> {
            val pkg = packageName?.trim().orEmpty()
            if (pkg.isEmpty()) null else PhoneAction.OpenApp(pkg, reason)
        }
    }
}

object RecordingCapture {
    fun fromApproved(
        pending: PendingStep,
        beforeThumb: String,
        afterThumb: String,
    ): RecordedStep? {
        val action = pending.action
        val obs = pending.observation
        return when (action) {
            is PhoneAction.Tap -> {
                val el = obs.element(action.elementId) ?: return null
                RecordedStep(
                    index = pending.index,
                    kind = RecordedKind.TAP,
                    reason = action.reason,
                    target = RecordedTarget.from(el),
                    beforeThumb = beforeThumb,
                    afterThumb = afterThumb,
                )
            }
            is PhoneAction.Type -> {
                if (SecretRedaction.mustOmit(action.text, obs)) return null
                RecordedStep(
                    index = pending.index,
                    kind = RecordedKind.TYPE,
                    reason = action.reason,
                    text = action.text,
                    beforeThumb = beforeThumb,
                    afterThumb = afterThumb,
                )
            }
            is PhoneAction.Scroll -> RecordedStep(
                index = pending.index,
                kind = RecordedKind.SCROLL,
                reason = action.reason,
                direction = action.direction,
                beforeThumb = beforeThumb,
                afterThumb = afterThumb,
            )
            is PhoneAction.Back -> RecordedStep(
                index = pending.index,
                kind = RecordedKind.BACK,
                reason = action.reason,
                beforeThumb = beforeThumb,
                afterThumb = afterThumb,
            )
            is PhoneAction.Home -> RecordedStep(
                index = pending.index,
                kind = RecordedKind.HOME,
                reason = action.reason,
                beforeThumb = beforeThumb,
                afterThumb = afterThumb,
            )
            is PhoneAction.OpenApp -> RecordedStep(
                index = pending.index,
                kind = RecordedKind.OPEN_APP,
                reason = action.reason,
                packageName = action.packageName,
                beforeThumb = beforeThumb,
                afterThumb = afterThumb,
            )
            is PhoneAction.Done, is PhoneAction.HandBack -> null
        }
    }
}

/**
 * Optional expected result for the screen **after** a recorded step ran.
 * At least one of [label], [text], [contentDescription], [resourceId],
 * [packageName] must be set. A mismatch always stops replay (fail closed);
 * [onMismatch] may only be "stop". Secrets are never stored here.
 */
data class ExpectedResult(
    val label: String = "",
    val text: String = "",
    val contentDescription: String = "",
    val resourceId: String = "",
    val packageName: String = "",
    val onMismatch: String = STOP,
) {
    fun hasCheck(): Boolean =
        label.isNotBlank() || text.isNotBlank() || contentDescription.isNotBlank() ||
            resourceId.isNotBlank() || packageName.isNotBlank()

    fun hasElementCheck(): Boolean =
        label.isNotBlank() || text.isNotBlank() || contentDescription.isNotBlank() ||
            resourceId.isNotBlank()

    /** Short description for the step list, with secret shapes masked. */
    fun describe(): String {
        val visible = label.ifBlank { text }.ifBlank { contentDescription }
            .ifBlank { resourceId.substringAfterLast('/') }
            .ifBlank { packageName }
        return SecretRedaction.redactText(visible).ifBlank { "screen" }
    }

    companion object {
        const val STOP = "stop"
    }
}
