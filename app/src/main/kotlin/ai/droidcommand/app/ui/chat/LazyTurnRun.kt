package ai.droidcommand.app.ui.chat

import ai.droidcommand.activity.ActivityActor
import ai.droidcommand.activity.ActivityLog
import ai.droidcommand.activity.ActivityRun

/**
 * One chat turn's Activity run that only starts when it is first asked for (Victorious Framework, 2026-12-22; plan
 * R3 step 3). A chat assistant's turn is opened with [open]; the tool runner asks for [current] at each tool call, so
 * a turn that never calls a tool leaves nothing on the Activity screen. [end] closes the turn and, if a run was
 * started, ends it once. Thread-safe: the model calls tools on its own thread.
 */
internal class LazyTurnRun {
    private val lock = Any()
    private var actor: ActivityActor? = null
    private var log: ActivityLog? = null
    private var run: ActivityRun? = null

    /** Starts a turn for [actor] (null: this turn records nothing). Any run left from an earlier turn is dropped, not ended. */
    fun open(actor: ActivityActor?, log: ActivityLog) = synchronized(lock) {
        this.actor = actor
        this.log = log
        run = null
    }

    /** The turn's run, started now if this is the first ask; null between turns or when the turn records nothing. */
    fun current(): ActivityRun? = synchronized(lock) {
        val a = actor
        val l = log
        if (a == null || l == null) {
            null
        } else {
            run ?: ActivityRun.start(a, "Working on a message", l).also { run = it }
        }
    }

    /** Closes the turn; [finish] gets the run if one was started. A failure in [finish] is swallowed. */
    fun end(finish: (ActivityRun) -> Unit) {
        val started = synchronized(lock) {
            actor = null
            log = null
            run.also { run = null }
        }
        started?.let { runCatching { finish(it) } }
    }
}
