package ai.droidcommand.app.supervised.agent

import ai.droidcommand.screen.agentbridge.DockCable
import ai.droidcommand.screen.agentbridge.DockPanel
import ai.droidcommand.shizuku.PrivilegedResult
import ai.droidcommand.shizuku.PrivilegedShell
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import android.provider.Settings
import androidx.core.content.ContextCompat

private const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"

/**
 * Reads the dock cable from the battery and USB system broadcasts. No permission is needed. The USB broadcast is not
 * part of the public SDK, and this has not been checked on a phone; if it is missing, dock mode refuses (fails closed).
 */
internal fun readDockCable(context: Context): DockCable {
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val usb = context.registerReceiver(null, IntentFilter(ACTION_USB_STATE))
    val wireless = runCatching {
        Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) != 0
    }.getOrDefault(false)
    return DockCable(
        powered = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
        computerLink = usb?.getBooleanExtra("configured", false) == true,
        wirelessDebugging = wireless,
    )
}

/**
 * The panel and stay-awake half of dock mode, through Shizuku. Without Shizuku both report false and the screen
 * follows the phone's own timeout. The owner's stay-awake setting is saved first and put back on [release]; what was
 * changed is remembered across restarts so a killed app can still undo it.
 */
internal class AndroidDockPanel(
    private val context: Context,
    private val shell: PrivilegedShell,
    private val prefs: SharedPreferences,
) : DockPanel {
    override val dark: Boolean get() = prefs.getBoolean(KEY_DARK, false)

    override val awake: Boolean get() = prefs.contains(KEY_PREVIOUS_STAY_ON)

    override fun setPanel(on: Boolean): Boolean {
        if (!shell.isAvailable()) return false
        val ok = shell.setDisplayPower(on).succeeded()
        if (ok) prefs.edit().putBoolean(KEY_DARK, !on).commit()
        return ok
    }

    override fun stayAwake(): Boolean {
        if (!shell.isAvailable()) return false
        val first = !awake
        if (first) {
            val previous = Settings.Global.getInt(context.contentResolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0)
            prefs.edit().putInt(KEY_PREVIOUS_STAY_ON, previous).commit()
        }
        val ok = putStayOn(ON_ANY_POWER)
        // Nothing changed, so there is nothing to undo and a screen timing out is not the owner's power button.
        if (!ok && first) prefs.edit().remove(KEY_PREVIOUS_STAY_ON).commit()
        return ok
    }

    override fun release() {
        if (!awake || !shell.isAvailable()) return
        if (putStayOn(prefs.getInt(KEY_PREVIOUS_STAY_ON, 0))) prefs.edit().remove(KEY_PREVIOUS_STAY_ON).commit()
    }

    private fun putStayOn(value: Int): Boolean = shell.exec(
        listOf("/system/bin/settings", "put", "global", Settings.Global.STAY_ON_WHILE_PLUGGED_IN, value.toString()),
        COMMAND_TIMEOUT_MS,
    ).succeeded()

    private fun PrivilegedResult.succeeded() = this is PrivilegedResult.Success && exitCode == 0 && !timedOut

    private companion object {
        const val KEY_DARK = "dock_panel_dark"
        const val KEY_PREVIOUS_STAY_ON = "dock_previous_stay_on"
        const val COMMAND_TIMEOUT_MS = 10_000L

        /** AC, USB and wireless: every value of `stay_on_while_plugged_in` that means "while charging". */
        const val ON_ANY_POWER =
            BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB or BatteryManager.BATTERY_PLUGGED_WIRELESS
    }
}

/**
 * Watches for the cable changing and for the phone going to sleep while dock mode is on. The screen going off while
 * the phone is being kept awake means the owner pressed the power button.
 */
internal class DockWatcher(
    private val context: Context,
    private val onCableChanged: () -> Unit,
    private val onScreenOff: () -> Unit,
    private val onScreenOn: () -> Unit,
) {
    private var receiver: BroadcastReceiver? = null

    @Synchronized
    fun start() {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> onScreenOff()
                    Intent.ACTION_SCREEN_ON -> onScreenOn()
                    else -> onCableChanged()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(ACTION_USB_STATE)
        }
        ContextCompat.registerReceiver(context, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiver = r
    }

    @Synchronized
    fun stop() {
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
    }
}
