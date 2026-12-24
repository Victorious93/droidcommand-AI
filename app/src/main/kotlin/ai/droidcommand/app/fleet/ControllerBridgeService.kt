package ai.droidcommand.app.fleet

import ai.droidcommand.remotecontrol.ControllerStatusBridge
import ai.droidcommand.remotecontrol.RemoteStatusTray
import ai.droidcommand.remotecontrol.ReplayGuard
import ai.droidcommand.security.SigningCertSha256
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Inbound controller bridge, `ai.droidcommand.app.action.BRIDGE` (EXTERNAL_NODE Appendix A).
 *
 * Read-only: VictorLaunch binds it to pull the status tray (`node.status.get`) and
 * `capabilities.get`. Nothing else is answered. The caller is identified only by
 * [Message.sendingUid]: it must map to exactly one package, and that package's signing
 * certificate must match a pin in [ControllerStatusBridge] (VictorLaunch's debug key, held
 * in its CI secrets). Everything after identity is the JVM-tested [ControllerStatusBridge].
 */
@AndroidEntryPoint
class ControllerBridgeService : Service() {
    @Inject lateinit var tray: RemoteStatusTray

    @Inject lateinit var replayGuard: ReplayGuard

    private lateinit var thread: HandlerThread
    private lateinit var messenger: Messenger
    private val bridge by lazy { ControllerStatusBridge(tray, replayGuard) }

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("controller-bridge").also { it.start() }
        messenger = Messenger(
            Handler(thread.looper) { msg ->
                handle(msg)
                true
            },
        )
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        thread.quitSafely()
        super.onDestroy()
    }

    private fun handle(msg: Message) {
        val replyTo = msg.replyTo ?: return
        if (msg.what != MSG_REQUEST) return
        val uid = msg.sendingUid
        val packages = packageManager.getPackagesForUid(uid)?.toList().orEmpty()
        val pkg = packages.singleOrNull()
        val certs = pkg?.let { name ->
            AndroidSigningCertObserver(this).certificateBytes(name).map { SigningCertSha256.fromCertificateBytes(it).canonical }
        }.orEmpty()
        val answer = runCatching { bridge.handle(pkg, certs, msg.data?.getString(KEY_REQUEST)) }
            .getOrElse { """{"protocol_major":1,"ok":false,"error":{"category":"internal","message":"bridge error"}}""" }
        val out = Message.obtain(null, MSG_RESPONSE)
        out.data = Bundle().apply { putString(KEY_RESPONSE, answer) }
        runCatching { replyTo.send(out) }
    }

    companion object {
        const val MSG_REQUEST = 1
        const val MSG_RESPONSE = 2
        const val KEY_REQUEST = "request"
        const val KEY_RESPONSE = "response"
    }
}
