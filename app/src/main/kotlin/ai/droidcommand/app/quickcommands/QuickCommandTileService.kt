package ai.droidcommand.app.quickcommands

import ai.droidcommand.app.MainActivity
import ai.droidcommand.app.shortcuts.QuickAction
import ai.droidcommand.config.FileAssistantCapabilitySettingsStore
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Optional Quick Settings tile. Tapping it only opens Chat's quick-command bar.
 * It never runs an action and never listens to the microphone.
 */
class QuickCommandTileService : TileService() {
    override fun onStartListening() {
        val on = FileAssistantCapabilitySettingsStore(
            filesDir.toPath().resolve("assistant-capabilities.settings"),
        ).load().quickOfflineCommandsEnabled
        qsTile?.apply {
            state = if (on) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
            label = "Quick command"
            contentDescription = "Open the quick offline command bar"
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = QuickAction.CHAT.intentAction
            putExtra(QuickCommandInbox.EXTRA, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
