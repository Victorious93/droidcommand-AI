package ai.droidcommand.app

import ai.droidcommand.app.activity.ActivityNotifier
import ai.droidcommand.app.checkins.CheckInRuntime
import ai.droidcommand.app.deviceconnect.DeviceConnectRuntime
import ai.droidcommand.app.fleet.AndroidFleetThemeClient
import ai.droidcommand.communications.CommunicationsAgentTools
import ai.droidcommand.shizuku.ShizukuManager
import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import javax.inject.Provider

/** Entry point for Hilt's generated dependency graph — see [ai.droidcommand.app.di.AppModule]. */
@HiltAndroidApp
class DroidCommandApplication : Application() {
    @Inject
    lateinit var shizukuManager: Provider<ShizukuManager>

    @Inject
    lateinit var fleetThemeClient: Provider<AndroidFleetThemeClient>

    @Inject
    lateinit var deviceConnectRuntime: Provider<DeviceConnectRuntime>

    @Inject
    lateinit var activityNotifier: Provider<ActivityNotifier>

    @Inject
    lateinit var communicationsAgentTools: Provider<CommunicationsAgentTools>

    @Inject
    lateinit var checkIns: Provider<CheckInRuntime>

    override fun onCreate() {
        super.onCreate()
        // Hilt supplies lazy providers. This display-only process must not start the regular runtime.
        if (Application.getProcessName() == "$packageName:share_preview") return
        // Listeners only — never request permission or run a privileged command at start.
        shizukuManager.get().start()
        // Reader only: query VictorLaunch's theme provider and watch for live updates.
        fleetThemeClient.get().start()
        // Listener stays down unless the owner left "keep waiting" on.
        deviceConnectRuntime.get().startIfKeptOn()
        // Listener only: tells the owner when a run is waiting on them while the app is in the background.
        activityNotifier.get().start()
        // Registers the communications tools only if the owner switched them on; off by default, so a fresh install offers none.
        communicationsAgentTools.get().apply()
        // Cancels leftover WorkManager jobs when the switch is off; otherwise reschedules unpaused check-ins.
        checkIns.get().start()
    }
}
