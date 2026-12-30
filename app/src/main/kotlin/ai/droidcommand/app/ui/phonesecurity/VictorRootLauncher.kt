package ai.droidcommand.app.ui.phonesecurity

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Opens victorRoot's main screen, where its Firewall tab blocks chosen apps with root. An explicit launch of its one
 * exported activity: no extras, no data and no command go with it, and nothing is asked of victorRoot. Returns false
 * when victorRoot isn't installed.
 */
internal object VictorRootLauncher {
    const val PACKAGE = "com.victorious.victorroot"
    const val ACTIVITY = "com.victorious.victorroot.MainActivity"

    fun intent(): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(ComponentName(PACKAGE, ACTIVITY))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun open(context: Context): Boolean = try {
        context.startActivity(intent())
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
