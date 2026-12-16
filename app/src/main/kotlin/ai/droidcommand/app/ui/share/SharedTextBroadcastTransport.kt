package ai.droidcommand.app.ui.share

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner

/**
 * Private transport for already open activities. No component declaration, launch, persistence, action callback,
 * or app-level receiver. API 33+ only: never fall back to permission-based emulation of NOT_EXPORTED.
 */
internal object SharedTextBroadcastTransport {
    private const val REQUEST = ".shared_text_receive.REQUEST"
    private const val GRANT = ".shared_text_receive.GRANT"
    private const val OFFER = ".shared_text_receive.OFFER"
    private const val PREVIEW = "preview_nonce"
    private const val CHALLENGE = "challenge"
    private const val EXPIRY = "expires_at"
    private const val TEXT = "text"

    private fun checkMainThread() = check(Looper.myLooper() == Looper.getMainLooper())

    private fun ComponentActivity.resumed(): Boolean =
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && hasWindowFocus() && !isFinishing && !isDestroyed

    private class Wire(private val activity: ComponentActivity, private val receive: (Intent) -> Unit) {
        private val handler = Handler(Looper.getMainLooper())
        private var registered = false
        private var timeout: Runnable? = null
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (registered && intent.`package` == activity.packageName) receive(intent)
            }
        }

        fun matches(intent: Intent, type: String): Boolean = intent.action == activity.packageName + type

        fun register(vararg types: String): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || registered) return false
            val filter = IntentFilter().apply { types.forEach { addAction(activity.packageName + it) } }
            return runCatching {
                activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                registered = true
            }.isSuccess
        }

        fun send(type: String, fill: Intent.() -> Unit): Boolean = runCatching {
            val intent = Intent(activity.packageName + type).setPackage(activity.packageName).apply(fill)
            activity.sendBroadcast(intent)
        }.isSuccess

        fun expireAt(deadline: Long, onExpiry: () -> Unit) {
            timeout?.let(handler::removeCallbacks)
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) {
                onExpiry()
                return
            }
            timeout = Runnable { expireAt(deadline, onExpiry) }.also { handler.postDelayed(it, remaining) }
        }

        fun unregister() {
            if (!registered) return
            registered = false
            activity.unregisterReceiver(receiver)
        }

        fun clear() {
            timeout?.let(handler::removeCallbacks)
            timeout = null
            unregister()
        }
    }

    class Main(private val activity: ComponentActivity) : DefaultLifecycleObserver {
        private val lease = SharedTextReceiveLease.Main(SystemClock::elapsedRealtime)
        private val wire = Wire(activity, ::receive)

        init {
            checkMainThread()
            activity.lifecycle.addObserver(this)
        }

        /** Invoke only from the owner's explicit tap on the resumed main screen. */
        fun armFromOwnerTap(): Boolean {
            checkMainThread()
            if (!activity.resumed()) return false
            clear()
            val deadline = lease.arm(foreground = true) ?: return false
            if (!wire.register(REQUEST, OFFER)) {
                clear()
                return false
            }
            wire.expireAt(deadline, ::clear)
            return true
        }

        fun pending(): SharedTextReceiveLease.Receipt? {
            checkMainThread()
            return lease.pending(activity.resumed())
        }

        /** There is deliberately no callback that can execute an action when a broadcast is received. */
        fun consumeAfterOwnerConfirmation(receipt: SharedTextReceiveLease.Receipt): String? {
            checkMainThread()
            val text = lease.consume(receipt, activity.resumed()) ?: return null
            clear()
            return text
        }

        fun clear() {
            checkMainThread()
            lease.clear()
            wire.clear()
        }

        override fun onDestroy(owner: LifecycleOwner) {
            clear()
            owner.lifecycle.removeObserver(this)
        }

        private fun receive(intent: Intent) {
            when {
                wire.matches(intent, REQUEST) -> {
                    val request = runCatching {
                        SharedTextReceiveLease.Request(intent.getStringExtra(PREVIEW) ?: return, intent.getLongExtra(EXPIRY, -1))
                    }.getOrNull() ?: return
                    val grant = lease.challenge(request) ?: return
                    if (!wire.send(GRANT) { putGrant(grant) }) {
                        clear()
                        return
                    }
                    wire.expireAt(grant.expiresAt, ::clear)
                }
                wire.matches(intent, OFFER) -> {
                    val offer = runCatching {
                        SharedTextReceiveLease.Offer(intent.readGrant() ?: return, intent.getStringExtra(TEXT) ?: return)
                    }.getOrNull() ?: return
                    if (lease.stage(offer)) wire.unregister()
                }
            }
        }
    }

    class Preview(private val activity: ComponentActivity) : DefaultLifecycleObserver {
        private var lease: SharedTextReceiveLease.Preview? = null
        private var text: String? = null
        private val wire = Wire(activity, ::receive)

        init {
            checkMainThread()
            activity.lifecycle.addObserver(this)
        }

        /** Invoke only after the owner explicitly offers the exact visible preview text. True is not an ACK. */
        fun offerFromOwnerTap(visibleText: String): Boolean {
            checkMainThread()
            if (!activity.resumed() || lease != null || !SharedTextReceiveLease.eligibleText(visibleText)) return false
            clear()
            if (!wire.register(GRANT)) return false
            val preview = SharedTextReceiveLease.Preview(SystemClock::elapsedRealtime)
            val request = preview.request() ?: run {
                clear()
                return false
            }
            lease = preview
            text = visibleText
            if (!wire.send(REQUEST) {
                    putExtra(PREVIEW, request.previewNonce)
                    putExtra(EXPIRY, request.expiresAt)
                }
            ) {
                clear()
                return false
            }
            wire.expireAt(request.expiresAt, ::clear)
            return true
        }

        fun clear() {
            checkMainThread()
            lease?.close()
            lease = null
            text = null
            wire.clear()
        }

        override fun onStop(owner: LifecycleOwner) {
            clear()
        }

        override fun onDestroy(owner: LifecycleOwner) {
            clear()
            owner.lifecycle.removeObserver(this)
        }

        private fun receive(intent: Intent) {
            if (!activity.resumed() || !wire.matches(intent, GRANT)) return
            val grant = runCatching { intent.readGrant() }.getOrNull() ?: return
            val offer = lease?.offer(grant, text ?: return) ?: return
            clear()
            wire.send(OFFER) {
                putGrant(offer.grant)
                putExtra(TEXT, offer.text)
            }
        }
    }

    private fun Intent.putGrant(grant: SharedTextReceiveLease.Grant) {
        putExtra(PREVIEW, grant.previewNonce)
        putExtra(CHALLENGE, grant.challenge)
        putExtra(EXPIRY, grant.expiresAt)
    }

    private fun Intent.readGrant(): SharedTextReceiveLease.Grant? {
        val preview = getStringExtra(PREVIEW) ?: return null
        val challenge = getStringExtra(CHALLENGE) ?: return null
        return SharedTextReceiveLease.Grant(preview, challenge, getLongExtra(EXPIRY, -1))
    }
}
