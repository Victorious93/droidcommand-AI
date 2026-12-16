package ai.droidcommand.app.ui.share

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.system.Os
import android.system.OsConstants
import java.util.concurrent.atomic.AtomicBoolean

/** A stalled provider cannot queue further work or pin the preview UI. */
internal object SharedImageLoader {
    private const val DEADLINE_MS = 5_000L
    private val busy = AtomicBoolean(false)
    private val cancelling = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    class Job internal constructor(internal val signal: CancellationSignal = CancellationSignal()) {
        internal val cancelled = AtomicBoolean(false)

        fun cancel() {
            // Cancellation can issue IPC. Do not call it on the Activity's thread.
            if (cancelled.compareAndSet(false, true) && cancelling.compareAndSet(false, true)) {
                Thread({
                    try {
                        runCatching { signal.cancel() }
                    } finally {
                        cancelling.set(false)
                    }
                }, "shared-image-cancel").start()
            }
        }
    }

    /** Call only after the owner taps Reveal. Return null when the bounded worker is already occupied. */
    fun start(context: Context, offer: SharedImageOffer, completed: (Bitmap?) -> Unit): Job? {
        if (!busy.compareAndSet(false, true)) return null
        val job = Job()
        val timeout = Runnable {
            if (!job.cancelled.get()) {
                job.cancel()
                completed(null)
            }
        }
        main.postDelayed(timeout, DEADLINE_MS)
        val app = context.applicationContext
        Thread({
            val result = try {
                load(app, offer, job)
            } catch (_: Exception) {
                null
            } finally {
                busy.set(false)
            }
            main.post {
                main.removeCallbacks(timeout)
                if (job.cancelled.get()) result?.recycle() else completed(result)
            }
        }, "shared-image-read").start()
        return job
    }

    private fun load(context: Context, offer: SharedImageOffer, job: Job): Bitmap? {
        if (job.cancelled.get() || !hasGrant(context, offer)) return null
        val bytes = context.contentResolver.openTypedAssetFileDescriptor(offer.uri, offer.mime, null, job.signal)?.use { asset ->
            // Refuse pipes and sockets: a one-time share must not become a streaming data channel.
            if (job.cancelled.get() || !OsConstants.S_ISREG(Os.fstat(asset.fileDescriptor).st_mode)) return null
            asset.createInputStream().use { SharedImagePolicy.snapshot(it, job.cancelled::get) }
        } ?: return null
        if (!hasGrant(context, offer)) return null
        return decodeSharedImage(bytes, offer.mime, job.cancelled::get)
    }

    private fun hasGrant(context: Context, offer: SharedImageOffer): Boolean =
        context.checkUriPermission(offer.uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
}
