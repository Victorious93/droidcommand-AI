package ai.droidcommand.app.termux

import ai.droidcommand.termux.ForegroundSessionRequest
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Opens a visible VictorSuite / Termux terminal session that runs one fixed script (RUN_COMMAND with
 * `RUN_COMMAND_BACKGROUND=false`). The owner watches it and types into it; nothing is read back into this app.
 *
 * Needs the RUN_COMMAND permission granted to this app and `allow-external-apps=true` in the terminal's
 * `~/.termux/termux.properties`, the same as every other RUN_COMMAND path here. NOT RUNTIME VERIFIED on a device.
 */
object ForegroundSessionLauncher {
    sealed class Outcome {
        object Started : Outcome()
        data class Failed(val reason: String) : Outcome()
    }

    fun toIntent(request: ForegroundSessionRequest): Intent = Intent(request.target.action).apply {
        component = ComponentName(request.target.packageName, request.target.serviceClass)
        putExtra(request.target.extraPath, request.path)
        putExtra(request.target.extraArguments, request.arguments.toTypedArray())
        putExtra(request.target.extraWorkdir, request.workdir)
        putExtra(request.target.extraBackground, false)
        putExtra(request.extraSessionAction, request.sessionAction)
        putExtra(request.target.extraCommandLabel, request.label)
    }

    fun launch(context: Context, request: ForegroundSessionRequest): Outcome {
        if (!AndroidPendingIntentRunCommandClient.isVictorSuiteInstalled(context)) {
            return Outcome.Failed("VictorSuite or Termux is not installed on this phone.")
        }
        if (!AndroidPendingIntentRunCommandClient.hasRunCommandPermission(context)) {
            return Outcome.Failed("Allow DroidCommand to run commands in VictorSuite first.")
        }
        return try {
            context.startForegroundService(toIntent(request))
            Outcome.Started
        } catch (e: SecurityException) {
            Outcome.Failed("VictorSuite refused the request: ${e.message ?: "permission denied"}.")
        } catch (e: Exception) {
            Outcome.Failed("Could not open the terminal: ${e.message ?: e.javaClass.simpleName}.")
        }
    }
}
