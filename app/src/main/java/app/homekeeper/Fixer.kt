package app.homekeeper

import android.content.Context
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Puts the chosen launcher back as Home. */
object Fixer {

    private const val ATTEMPTS = 3

    /** The phone may change Home again just after us: check again after this long. */
    private const val SETTLE_MS = 2_500L

    /** More restores than this in [WAR_WINDOW_MS] means something keeps fighting back: stop. */
    private const val WAR_LIMIT = 6
    private const val WAR_WINDOW_MS = 120_000L

    private val lock = Mutex()

    /** Returns a line for the user; [manual] runs even when paused and always answers. */
    suspend fun check(context: Context, manual: Boolean = false): String? = lock.withLock {
        val store = Store(context)
        val target = store.target ?: return if (manual) context.getString(R.string.result_no_target) else null
        val targetLabel = Homes.label(context, target)
        if (!manual && !store.enabled) return null

        val before = Homes.current(context)
        if (before != store.lastSeenHome) {
            store.lastSeenHome = before
            store.log(
                if (before == Homes.PAPER_MODE_HOME) context.getString(R.string.log_paper_mode)
                else context.getString(R.string.log_home_now, Homes.label(context, before)),
            )
        }
        if (before == target) return if (manual) context.getString(R.string.result_already, targetLabel) else null
        if (before == Homes.PAPER_MODE_HOME) return if (manual) context.getString(R.string.result_paper_mode) else null

        if (!manual && store.fixesSince(System.currentTimeMillis() - WAR_WINDOW_MS) >= WAR_LIMIT) {
            val line = context.getString(R.string.log_gave_up, WAR_LIMIT)
            store.log(line)
            return null
        }

        if (!Privileged.awaitReady(context)) {
            val line = context.getString(R.string.log_no_shizuku, targetLabel)
            store.log(line)
            Notifier.problem(context, targetLabel, context.getString(R.string.notify_shizuku))
            return line
        }

        val started = SystemClock.elapsedRealtime()
        val user = Process.myUid() / 100_000
        val beforeLabel = Homes.label(context, before)
        for (attempt in 1..ATTEMPTS) {
            val result = Privileged.run("cmd role add-role-holder --user $user android.app.role.HOME $target")
            if (result == null || !result.ok) {
                val reason = result?.output?.ifBlank { null } ?: "no answer from Shizuku"
                val line = context.getString(R.string.log_failed, targetLabel, reason)
                store.log(line)
                Notifier.problem(context, targetLabel, context.getString(R.string.notify_failed))
                return line
            }
            bringHomeForward(before, user)
            delay(SETTLE_MS)
            val now = Homes.current(context)
            if (now == target) {
                store.lastSeenHome = target
                store.recordFix()
                Notifier.clear(context)
                val seconds = (SystemClock.elapsedRealtime() - started - SETTLE_MS) / 1000.0
                val line = if (attempt == 1) context.getString(R.string.log_restored, targetLabel, beforeLabel, seconds)
                else context.getString(R.string.log_restored_retry, targetLabel, beforeLabel, seconds, attempt)
                store.log(line)
                return line
            }
            if (now == Homes.PAPER_MODE_HOME) return null
            store.log(context.getString(R.string.log_reverted, Homes.label(context, now)))
        }
        val line = context.getString(R.string.log_failed, targetLabel, "the phone changed it back $ATTEMPTS times")
        store.log(line)
        Notifier.problem(context, targetLabel, context.getString(R.string.notify_failed))
        return line
    }

    /** If the replaced launcher is on screen, show the restored one instead. */
    private suspend fun bringHomeForward(replaced: String?, user: Int) {
        if (replaced == null) return
        val top = Privileged.run("dumpsys activity activities | grep -m1 topResumedActivity") ?: return
        if (top.output.contains("$replaced/")) {
            Privileged.run("am start --user $user -a android.intent.action.MAIN -c android.intent.category.HOME")
        }
    }
}
