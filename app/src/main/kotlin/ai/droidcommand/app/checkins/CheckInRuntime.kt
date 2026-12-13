package ai.droidcommand.app.checkins

import ai.droidcommand.checkins.CheckInCoordinator
import ai.droidcommand.checkins.CheckInFire
import ai.droidcommand.checkins.FileCheckInHistoryStore
import ai.droidcommand.checkins.FileCheckInStore
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App-facing check-in service: persistence, WorkManager, notify-only results.
 * While the Settings switch is off, no work is scheduled. Never run on a device.
 */
@Singleton
class CheckInRuntime @Inject constructor(
    @ApplicationContext context: Context,
    ask: CheckInAskImpl,
    queue: CheckInWorkScheduler,
    private val capabilities: AssistantCapabilitySettingsStore,
    private val notifier: CheckInNotifier,
) {
    val coordinator: CheckInCoordinator = CheckInCoordinator(
        store = FileCheckInStore(context.filesDir.toPath().resolve("check-ins.txt")),
        history = FileCheckInHistoryStore(context.filesDir.toPath().resolve("check-in-history.txt")),
        queue = queue,
        ask = ask,
        enabled = { capabilities.load().scheduledCheckInsEnabled },
        canNotify = { notifier.canNotify() },
    )

    fun start() {
        // WorkManager may not be initialised in some JVM / Robolectric launches.
        runCatching { coordinator.syncAll() }
    }

    fun applyMaster(on: Boolean) {
        coordinator.applyMaster(on)
    }

    fun onWork(checkInId: String, attempt: Int): CheckInFire {
        val result = coordinator.fire(checkInId, attempt)
        if (result is CheckInFire.Saved) notifier.show(result.note)
        return result
    }
}
