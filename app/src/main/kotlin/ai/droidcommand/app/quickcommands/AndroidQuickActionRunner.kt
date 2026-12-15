package ai.droidcommand.app.quickcommands

import ai.droidcommand.quickcommands.ExcludedQuickLaunch
import ai.droidcommand.quickcommands.QuickActionRunner
import ai.droidcommand.quickcommands.QuickActions
import ai.droidcommand.quickcommands.QuickMatch
import ai.droidcommand.quickcommands.QuickRunResult
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Runs one allow-listed action on this phone. Never talks to the network. Never run on a device in this change. */
@Singleton
class AndroidQuickActionRunner @Inject constructor(
    @ApplicationContext private val context: Context,
) : QuickActionRunner {
    override fun run(match: QuickMatch): QuickRunResult = when (match.action.id) {
        QuickActions.FLASHLIGHT_ON.id -> flashlight(true)
        QuickActions.FLASHLIGHT_OFF.id -> flashlight(false)
        QuickActions.BATTERY_STATUS.id -> battery()
        QuickActions.VOLUME_UP.id -> volume(AudioManager.ADJUST_RAISE, "Volume up one step.")
        QuickActions.VOLUME_DOWN.id -> volume(AudioManager.ADJUST_LOWER, "Volume down one step.")
        QuickActions.VOLUME_MUTE.id -> volume(AudioManager.ADJUST_MUTE, "Media volume muted.")
        QuickActions.OPEN_CAMERA.id -> launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "camera")
        QuickActions.OPEN_CLOCK.id -> launch(Intent(AlarmClock.ACTION_SHOW_ALARMS), "clock")
        QuickActions.OPEN_CALCULATOR.id ->
            launch(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR), "calculator")
        QuickActions.SET_ALARM.id -> setAlarm(match)
        QuickActions.DND_ON.id -> dnd(NotificationManager.INTERRUPTION_FILTER_NONE, "Do Not Disturb is on.")
        QuickActions.DND_OFF.id -> dnd(NotificationManager.INTERRUPTION_FILTER_ALL, "Do Not Disturb is off.")
        else -> QuickRunResult(false, "That command is not on the list.")
    }

    private fun flashlight(on: Boolean): QuickRunResult {
        val cameras = context.getSystemService(CameraManager::class.java)
            ?: return QuickRunResult(false, "This phone has no flashlight service.")
        val id = cameras.cameraIdList.firstOrNull { cameraId ->
            cameras.getCameraCharacteristics(cameraId).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return QuickRunResult(false, "This phone has no flashlight.")
        return try {
            cameras.setTorchMode(id, on)
            QuickRunResult(true, if (on) "Flashlight on." else "Flashlight off.")
        } catch (_: SecurityException) {
            QuickRunResult(false, "Allow camera access to use the flashlight.")
        } catch (_: Exception) {
            QuickRunResult(false, "The flashlight could not be changed.")
        }
    }

    private fun battery(): QuickRunResult {
        val manager = context.getSystemService(BatteryManager::class.java)
            ?: return QuickRunResult(false, "Battery level is not available.")
        val percent = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (percent < 0) return QuickRunResult(false, "Battery level is not available.")
        return QuickRunResult(true, "Battery is $percent percent.")
    }

    private fun volume(direction: Int, ok: String): QuickRunResult {
        val audio = context.getSystemService(AudioManager::class.java)
            ?: return QuickRunResult(false, "Volume could not be changed.")
        return try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            QuickRunResult(true, ok)
        } catch (_: Exception) {
            QuickRunResult(false, "Volume could not be changed.")
        }
    }

    private fun setAlarm(match: QuickMatch): QuickRunResult {
        val hour = match.arguments["hour"]?.toIntOrNull()
            ?: return QuickRunResult(false, "That alarm time is not valid.")
        val minute = match.arguments["minute"]?.toIntOrNull() ?: 0
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "DroidCommand")
        return launch(intent, "clock to set an alarm")
    }

    private fun dnd(filter: Int, ok: String): QuickRunResult {
        val notifications = context.getSystemService(NotificationManager::class.java)
            ?: return QuickRunResult(false, "Do Not Disturb is not available.")
        if (!notifications.isNotificationPolicyAccessGranted) {
            return QuickRunResult(false, "Allow Do Not Disturb access in Android settings first.")
        }
        return try {
            notifications.setInterruptionFilter(filter)
            QuickRunResult(true, ok)
        } catch (_: SecurityException) {
            QuickRunResult(false, "Allow Do Not Disturb access in Android settings first.")
        } catch (_: Exception) {
            QuickRunResult(false, "Do Not Disturb could not be changed.")
        }
    }

    private fun launch(intent: Intent, label: String): QuickRunResult {
        val ready = Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pkg = context.packageManager.resolveActivity(ready, 0)?.activityInfo?.packageName
        if (pkg != null && ExcludedQuickLaunch.isExcludedPackage(pkg)) {
            return QuickRunResult(false, "That app is not allowed.")
        }
        return try {
            context.startActivity(ready)
            QuickRunResult(true, "Opened $label.")
        } catch (_: ActivityNotFoundException) {
            QuickRunResult(false, "No $label app is installed.")
        } catch (_: SecurityException) {
            QuickRunResult(false, "This phone blocked opening $label.")
        }
    }
}
