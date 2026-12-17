package ai.droidcommand.app.supervised.agent

import ai.droidcommand.screen.agentbridge.OwnerAnswer
import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The owner's Allow / Deny for a coding agent's session or step. Shows the agent's self-reported name, what it asks,
 * and (for a step) the app it would act in. Touches are dropped while another window covers the buttons, Back is a
 * Deny, and the screen closes by itself when its request ends (answered, or timed out with nothing run).
 *
 * The Allow and Deny buttons sit at the top, under the title, so they are on screen without scrolling.
 */
class AgentApprovalActivity : Activity() {
    private var requestId: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val watch = object : Runnable {
        override fun run() {
            val id = requestId
            if (id == null || AgentApprovals.request(id) == null) {
                finish()
                return
            }
            handler.postDelayed(this, WATCH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        requestId = intent.getStringExtra(EXTRA_ID)
        val request = requestId?.let { AgentApprovals.request(it) }
        if (request == null) {
            finish()
            return
        }
        title = request.title
        val pad = (24 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(
            TextView(this).apply {
                text = request.title
                textSize = 20f
                setTypeface(typeface, Typeface.BOLD)
            },
        )
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, pad / 2, 0, pad / 2)
        }
        row.addView(button("Deny", OwnerAnswer.DENIED))
        row.addView(button("Allow", OwnerAnswer.ALLOWED))
        root.addView(row)
        root.addView(
            TextView(this).apply {
                text = request.body
                textSize = 16f
            },
        )
        request.target?.let { pkg ->
            root.addView(
                TextView(this).apply {
                    text = "In: $pkg"
                    textSize = 14f
                    setPadding(0, pad / 2, 0, 0)
                },
            )
        }
        root.addView(
            TextView(this).apply {
                text = "Nothing happens unless you tap Allow. Deny, Back, or no answer runs nothing."
                textSize = 13f
                setPadding(0, pad / 2, 0, 0)
            },
        )
        setContentView(ScrollView(this).apply { addView(root) })
        handler.postDelayed(watch, WATCH_MS)
    }

    private fun button(label: String, answer: OwnerAnswer) = Button(this).apply {
        text = label
        filterTouchesWhenObscured = true
        setOnClickListener {
            requestId?.let { AgentApprovals.decide(it, answer) }
            finish()
        }
    }

    @Deprecated("Back is a Deny")
    override fun onBackPressed() {
        requestId?.let { AgentApprovals.decide(it, OwnerAnswer.DENIED) }
        super.onBackPressed()
    }

    override fun onDestroy() {
        handler.removeCallbacks(watch)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ID = "agent_approval_id"
        private const val WATCH_MS = 500L
    }
}
