package ai.droidcommand.screen.supervised

import java.util.concurrent.atomic.AtomicBoolean

/** Shared by local proposals, replay and MCP. Refuse competing actions instead of queuing stale approvals. */
class PhoneStepExecutor(
    private val access: PhoneScreenAccess,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    private val busy = AtomicBoolean()

    fun execute(
        pending: PendingStep,
        automatic: Boolean = false,
        settleMs: Long = 0,
        stillAllowed: () -> Boolean,
    ): PerformResult {
        if (!busy.compareAndSet(false, true)) return PerformResult.Failed("Another step is running.")
        try {
            fun live() = stillAllowed() && nowMs() - pending.proposedAtMs in 0..SupervisedLimits.STEP_TIMEOUT_MS
            if (!live()) return stopped()
            val before = pending.observation
            val backend = access.forStep() ?: return PerformResult.Failed(access.unavailableMessage())
            val deadline = nowMs() + settleMs
            var reading = backend.capture()
            while (reading is CaptureResult.Ok && ExcludedPackages.isOwnApp(reading.observation.packageName) &&
                reading.observation.packageName != before.packageName && nowMs() < deadline
            ) {
                sleep(100)
                if (!live()) return stopped()
                reading = backend.capture()
            }
            val fresh = (reading as? CaptureResult.Ok)?.observation ?: return changed()
            if (before.packageName.isBlank() || fresh.packageName != before.packageName ||
                fresh.windowId != before.windowId || before.truncated || fresh.truncated
            ) {
                return changed()
            }
            val action = pending.action
            HandBackDetector.inspectAction(action, before)?.let { return PerformResult.Failed(it.reason) }
            if (action is PhoneAction.WaitForElement) {
                if (automatic || !live()) return stopped()
                return waitForElement(action, backend, fresh, ::live)
            }
            // Check context too: a recycled row can present the same button for a different recipient.
            if (action !is PhoneAction.OpenApp && before.elements != fresh.elements) return changed()
            when (action) {
                is PhoneAction.Tap -> {
                    val el = fresh.element(action.elementId) ?: return changed()
                    if (el.packageName != fresh.packageName || el.centerX != action.x || el.centerY != action.y ||
                        el.bounds.isBlank() || el.centerX <= 0 || el.centerY <= 0 ||
                        el.text.isBlank() && el.contentDescription.isBlank() && el.resourceId.isBlank()
                    ) {
                        return changed()
                    }
                }
                is PhoneAction.Type -> if (fresh.focusedField() == null) return changed()
                is PhoneAction.Done, is PhoneAction.HandBack -> return stopped()
                else -> Unit
            }
            HandBackDetector.inspectAction(action, fresh)?.let { return PerformResult.Failed(it.reason) }
            if (automatic) {
                if (action !is PhoneAction.Scroll || StepRiskClassifier.grade(action, fresh).risk != StepRisk.LOW || !live()) return stopped()
                return backend.scrollAutomatically(action, fresh, ::live)
            }
            if (!live()) return stopped()
            return backend.performChecked(action, fresh)
        } finally {
            busy.set(false)
        }
    }

    private fun waitForElement(
        action: PhoneAction.WaitForElement,
        backend: PhoneScreenAccess,
        first: ScreenObservation,
        live: () -> Boolean,
    ): PerformResult {
        val started = nowMs()
        var current = first
        for (attempt in 0..20) {
            if (!live()) return stopped()
            if (nowMs() - started !in 0..5_000L) break
            if (current.packageName != first.packageName || current.windowId != first.windowId ||
                current.truncated || HandBackDetector.inspectAction(action, current) != null
            ) {
                return changed()
            }
            if (current.elements.any {
                    it.packageName == first.packageName && !it.editable && !it.password &&
                        (it.text == action.label || it.contentDescription == action.label)
                }
            ) {
                return PerformResult.Ok("Element appeared.")
            }
            if (attempt == 20) break
            sleep(250)
            if (!live()) return stopped()
            current = (backend.capture() as? CaptureResult.Ok)?.observation ?: return changed()
        }
        return PerformResult.Failed("The element did not appear in time.")
    }

    private fun changed() = PerformResult.Failed("The screen or target changed. Read the screen again.")
    private fun stopped() = PerformResult.Failed("The step expired or control was stopped.")
}
