package ai.droidcommand.app.checkins

import ai.droidcommand.checkins.CheckInFire
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One scheduled check-in attempt. Notify-only: the runtime never attaches tools
 * or approval actions. COMPILES; never run on a device. Timing, Doze and battery
 * cost are unmeasured.
 */
class CheckInWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun checkInRuntime(): CheckInRuntime
    }

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID).orEmpty()
        if (id.isBlank()) return Result.success()
        val runtime = EntryPointAccessors.fromApplication(applicationContext, Deps::class.java).checkInRuntime()
        val outcome = withContext(Dispatchers.IO) { runtime.onWork(id, runAttemptCount) }
        return if (outcome is CheckInFire.Retry) Result.retry() else Result.success()
    }

    companion object {
        const val KEY_ID = "check_in_id"
        const val TAG = "scheduled-check-in"

        fun input(id: String) = workDataOf(KEY_ID to id)
    }
}
