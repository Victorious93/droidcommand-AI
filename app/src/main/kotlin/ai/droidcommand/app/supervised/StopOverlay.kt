package ai.droidcommand.app.supervised

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * Big floating Stop button shown over other apps while a trusted-autonomy run is going (inspired by Handy AI's
 * Stop button; no source read or copied).
 *
 * It is an accessibility overlay ([WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY]) added through the
 * connected [DcaAccessibilityService], so it needs no "Display over other apps" permission. When the service is
 * not connected nothing is shown and the in-app Stop button still works. The overlay belongs to this app's
 * package, so [ai.droidcommand.screen.supervised.HandBackDetector] refuses any model step that targets it.
 *
 * Never run on a device or emulator in this repo (compiled only).
 */
object StopOverlay {
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var view: View? = null

    @Volatile private var attached = false

    fun available(): Boolean = attached && view?.context === DcaAccessibilityService.current && view != null

    fun show(onStop: () -> Unit) {
        main.post {
            if (view != null) return@post
            val service = DcaAccessibilityService.current ?: return@post
            val wm = service.getSystemService(WindowManager::class.java) ?: return@post
            val density = service.resources.displayMetrics.density
            val button = TextView(service).apply {
                text = "STOP"
                textSize = 18f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                contentDescription = "Stop DroidCommand phone control"
                val pad = (16 * density).toInt()
                setPadding(pad * 2, pad, pad * 2, pad)
                background = GradientDrawable().apply {
                    cornerRadius = 32 * density
                    setColor(Color.rgb(0xC6, 0x28, 0x28))
                }
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        if (view === v) attached = true
                    }

                    override fun onViewDetachedFromWindow(v: View) {
                        if (view === v) {
                            attached = false
                            view = null
                            onStop()
                        }
                    }
                })
                setOnClickListener {
                    hide()
                    onStop()
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                x = (16 * density).toInt()
                y = (96 * density).toInt()
            }
            view = button
            runCatching { wm.addView(button, params) }.onFailure {
                attached = false
                view = null
            }
        }
    }

    fun hide() {
        attached = false
        main.post {
            val current = view ?: return@post
            view = null
            attached = false
            val wm = current.context.getSystemService(WindowManager::class.java)
            runCatching { wm?.removeView(current) }
        }
    }
}
