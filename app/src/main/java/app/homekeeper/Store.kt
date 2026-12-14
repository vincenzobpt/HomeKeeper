package app.homekeeper

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class LogEntry(val time: Long, val text: String)

/** Settings and the activity log, in one SharedPreferences file. */
class Store(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("homekeeper", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) {
            prefs.edit { putBoolean(KEY_ENABLED, value) }
            bump()
        }

    var target: String?
        get() = prefs.getString(KEY_TARGET, null)
        set(value) {
            prefs.edit { putString(KEY_TARGET, value) }
            bump()
        }

    /** The Home seen at the last check, so the log notes each change once. */
    var lastSeenHome: String?
        get() = prefs.getString(KEY_LAST_SEEN, null)
        set(value) = prefs.edit { putString(KEY_LAST_SEEN, value) }

    fun log(text: String) = synchronized(LOCK) {
        val line = "${System.currentTimeMillis()}|${text.replace('\n', ' ')}"
        val kept = (listOf(line) + rawLog()).take(MAX_LOG)
        prefs.edit { putString(KEY_LOG, kept.joinToString("\n")) }
        bump()
    }

    fun entries(): List<LogEntry> = synchronized(LOCK) {
        rawLog().mapNotNull { line ->
            val split = line.indexOf('|')
            val time = line.substring(0, split.coerceAtLeast(0)).toLongOrNull() ?: return@mapNotNull null
            LogEntry(time, line.substring(split + 1))
        }
    }

    fun clearLog() {
        synchronized(LOCK) { prefs.edit { remove(KEY_LOG) } }
        bump()
    }

    fun recordFix() = synchronized(LOCK) {
        val now = System.currentTimeMillis()
        val kept = (listOf(now) + fixTimes()).take(20)
        prefs.edit { putString(KEY_FIXES, kept.joinToString(",")) }
    }

    fun fixesSince(time: Long): Int = synchronized(LOCK) { fixTimes().count { it >= time } }

    private fun rawLog(): List<String> =
        prefs.getString(KEY_LOG, null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()

    private fun fixTimes(): List<Long> =
        prefs.getString(KEY_FIXES, null)?.split(',')?.mapNotNull { it.toLongOrNull() } ?: emptyList()

    companion object {
        private const val KEY_ENABLED = "enabled"
        private const val KEY_TARGET = "target"
        private const val KEY_LAST_SEEN = "last_seen_home"
        private const val KEY_LOG = "log"
        private const val KEY_FIXES = "fixes"
        private const val MAX_LOG = 40
        private val LOCK = Any()

        private val mutableChanges = MutableStateFlow(0)

        /** Ticks on every change, so the screen re-reads. */
        val changes: StateFlow<Int> = mutableChanges

        fun bump() = mutableChanges.update { it + 1 }
    }
}
