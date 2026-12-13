package ai.droidcommand.app.checkins

import ai.droidcommand.checkins.CheckInWorkNames
import ai.droidcommand.checkins.CheckInWorkQueue
import ai.droidcommand.checkins.CheckInWorkSpec
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android WorkManager adapter. Timing is approximate (Doze, battery saver).
 * No exact-alarm permission. Unique work per check-in so an edit replaces the
 * previous schedule and a toggle-off cancel is one cancelUniqueWork / cancelAll.
 */
@Singleton
class CheckInWorkScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) : CheckInWorkQueue {
    private val workManager get() = WorkManager.getInstance(context)

    override fun upsert(spec: CheckInWorkSpec) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(spec.requiresBatteryNotLow)
            .build()
        val request = PeriodicWorkRequestBuilder<CheckInWorker>(spec.intervalHours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInitialDelay(spec.initialDelayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .setInputData(CheckInWorker.input(CheckInWorkNames.idFrom(spec.uniqueName)))
            .addTag(CheckInWorker.TAG)
            .build()
        workManager.enqueueUniquePeriodicWork(spec.uniqueName, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    override fun cancel(uniqueName: String) {
        workManager.cancelUniqueWork(uniqueName)
    }

    override fun cancelAll() {
        workManager.cancelAllWorkByTag(CheckInWorker.TAG)
    }

    override fun scheduledNames(): Set<String> = emptySet()

    private companion object {
        const val BACKOFF_MINUTES = 10L
    }
}
