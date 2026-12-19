package app.homekeeper

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads no window content; its one action is pressing Home when another launcher's Home screen
 * stays in front after the restore. Android keeps an enabled accessibility service
 * running, and TCL's paper-mode cleaner (com.tct.onetouchbooster) skips apps that have one instead
 * of force-stopping them. Two signals start a check: a launcher's window coming up, and the
 * settings TCL writes around a Home change.
 */
class KeeperService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Conflated: a burst of events while a check runs leads to exactly one more check.
    private val checks = Channel<Unit>(Channel.CONFLATED)

    private var launchers: Set<String> = emptySet()
    private var homeActivities: Map<String, String> = emptyMap()

    /** Set when the trigger may have put another launcher on screen: then also check the front. */
    private val checkFront = AtomicBoolean(true)

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            checkFront.set(true)
            checks.trySend(Unit)
        }
    }

    /** Read again before each check: started during paper mode, the service may not see every launcher yet. */
    private fun readLaunchers() {
        homeActivities = Homes.homeActivities(this)
        launchers = homeActivities.values.toSet() + Homes.PAPER_MODE_HOME
    }

    private var bubble: Bubble? = null

    /** TCL's paper-mode switch: the value its hardware key writes, and follows from the shell too. */
    private val paperObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = showBubble()
    }

    private fun showBubble() {
        val paper = runCatching { Settings.Secure.getInt(contentResolver, PAPER_SWITCH, 0) == 1 }.getOrDefault(false)
        runCatching { bubble?.show(paper) }.onFailure { Log.w(TAG, "bubble failed", it) }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        readLaunchers()
        instance = this
        watched().forEach { contentResolver.registerContentObserver(it, false, observer) }
        bubble = Bubble(this) {
            scope.launch {
                if (Privileged.awaitReady(applicationContext)) Privileged.run("settings put secure $PAPER_SWITCH 0")
            }
        }
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(PAPER_SWITCH), false, paperObserver)
        showBubble()
        scope.launch {
            for (ignored in checks) {
                runCatching { readLaunchers() }
                runCatching { Fixer.check(applicationContext) }
                val front = checkFront.getAndSet(false)
                Log.i(TAG, "check done, front check: $front")
                if (front) runCatching { keepTargetInFront() }.onFailure { Log.w(TAG, "front check failed", it) }
            }
        }
        scope.launch { if (Privileged.awaitReady(applicationContext)) lockInRecents(applicationContext) }
        Store.bump()
        checks.trySend(Unit)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in launchers) return
        if (pkg != Store(this).target) checkFront.set(true)
        checks.trySend(Unit)
    }

    /**
     * TCL opens its own launcher after leaving paper mode, often after the restore already
     * happened: the right app is Home but the wrong one is on screen, and window events do not
     * say so reliably. Asks the system which activity is on top, a few times over some seconds,
     * and presses Home while it is another launcher's Home screen (never its Recents screen).
     */
    private suspend fun keepTargetInFront() {
        for (wait in FRONT_CHECKS_MS) {
            delay(wait)
            val store = Store(this)
            val target = store.target ?: return
            val home = Homes.current(this)
            val top = topActivity()
            Log.i(TAG, "front check: home=$home target=$target top=$top")
            if (!store.enabled || home != target) return
            if (top == null || top.first == target) continue
            if (homeActivities[top.second] != top.first) continue
            val pressed = performGlobalAction(GLOBAL_ACTION_HOME)
            Log.i(TAG, "pressed Home: $pressed")
            // Fallback: the shell's HOME intent resolves to the target, now the default.
            if (pressed || Privileged.run("am start -a android.intent.action.MAIN -c android.intent.category.HOME")?.ok == true) {
                store.log(getString(R.string.log_brought_forward, Homes.label(this, target)))
                return
            }
        }
    }

    /** Package and full class name of the focused app's activity, read through the shell. */
    private suspend fun topActivity(): Pair<String, String>? {
        // The phone's own display only: a virtual one can be listed first, with nothing focused.
        val line = Privileged.run("dumpsys window | sed -n '/Display: mDisplayId=0 /,\$p' | grep -m1 mFocusedApp=")
            ?.output ?: return null
        val match = TOP_ACTIVITY.find(line) ?: return null
        val pkg = match.groupValues[1]
        val cls = match.groupValues[2].let { if (it.startsWith(".")) pkg + it else it }
        return pkg to cls
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        contentResolver.unregisterContentObserver(observer)
        contentResolver.unregisterContentObserver(paperObserver)
        runCatching { bubble?.show(false) }
        scope.cancel()
        Store.bump()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "HomeKeeper"
        private const val PAPER_SWITCH = "TSWT_state"

        /** Gaps between front checks: TCL starts its launcher up to a few seconds after the switch. */
        private val FRONT_CHECKS_MS = longArrayOf(300, 700, 1_000, 1_500, 2_500)
        private val TOP_ACTIVITY = Regex("""u\d+ ([\w.]+)/([\w.$]+)""")

        @Volatile
        var instance: KeeperService? = null
            private set

        private fun watched() = listOf(
            Settings.Secure.getUriFor("tct_ink_mode_paper_activated"),
            Settings.System.getUriFor("last_default_launcher"),
            Settings.Global.getUriFor("record_last_mode_change"),
        )

        fun component(context: Context) = ComponentName(context, KeeperService::class.java)

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val mine = component(context)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == mine }
        }

        /**
         * TCL's power saver stops "black" apps while the screen is off (NormalPowerSaveManager
         * "stop black app", which unbinds this service until the app is opened again), and its
         * paper-mode cleaner force-stops apps, which also turns the service off. Apps locked in
         * Recents are left alone by both; the lock is this System setting, a list of packages.
         */
        private const val RECENTS_LOCKED = "recents_task_locked_state"

        fun isLockedInRecents(context: Context): Boolean =
            Settings.System.getString(context.contentResolver, RECENTS_LOCKED)
                ?.split(',')?.contains(context.packageName) == true

        suspend fun lockInRecents(context: Context): Boolean {
            if (isLockedInRecents(context)) return true
            val current = Settings.System.getString(context.contentResolver, RECENTS_LOCKED)
                ?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
            val list = (current + context.packageName).distinct().joinToString(",")
            return Privileged.run("settings put system $RECENTS_LOCKED '$list'")?.ok == true
        }

        /** Turns the service on through Shizuku, keeping the services already on. */
        suspend fun enableWithShell(context: Context): Boolean {
            val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.split(':')?.filter { it.isNotBlank() } ?: emptyList()
            val list = (current + component(context).flattenToString()).distinct().joinToString(":")
            val first = Privileged.run("settings put secure enabled_accessibility_services '$list'")
            val second = Privileged.run("settings put secure accessibility_enabled 1")
            return first?.ok == true && second?.ok == true
        }
    }
}
