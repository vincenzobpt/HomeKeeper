package app.homekeeper

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.lang.reflect.Method

enum class ShizukuState { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }

data class ShellResult(val code: Int, val output: String) {
    val ok get() = code == 0
}

/**
 * Shell commands through Shizuku's server. Not through a Shizuku user service: starting one needs
 * the Shizuku manager app, and TCL's paper-mode cleaner force-stops it ("provider is null").
 */
object Privileged {

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val TAG = "HomeKeeper"
    private const val REQUEST_CODE = 41

    private val mutableState = MutableStateFlow(ShizukuState.NOT_RUNNING)
    val state: StateFlow<ShizukuState> = mutableState

    private lateinit var app: Context
    private var listening = false

    // Private in API 13 but kept by the library; the one way that needs only the server.
    private val newProcess: Method by lazy {
        Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDead = Shizuku.OnBinderDeadListener { refresh() }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    @Synchronized
    fun init(context: Context) {
        app = context.applicationContext
        if (!listening) {
            listening = true
            Shizuku.addBinderReceivedListenerSticky(binderReceived)
            Shizuku.addBinderDeadListener(binderDead)
            Shizuku.addRequestPermissionResultListener(permissionResult)
        }
        refresh()
    }

    fun refresh() {
        val running = try {
            Shizuku.pingBinder() && !Shizuku.isPreV11()
        } catch (t: Throwable) {
            false
        }
        mutableState.value = when {
            !running -> if (isInstalled()) ShizukuState.NOT_RUNNING else ShizukuState.NOT_INSTALLED
            granted() -> ShizukuState.READY
            else -> ShizukuState.NO_PERMISSION
        }
    }

    fun requestPermission() {
        refresh()
        if (state.value != ShizukuState.NO_PERMISSION) return
        try {
            Shizuku.requestPermission(REQUEST_CODE)
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku permission request failed", t)
        }
    }

    /** Shizuku's binder can arrive a moment after the process starts: wait for it. */
    suspend fun awaitReady(context: Context, timeoutMs: Long = 5_000L): Boolean {
        init(context)
        if (state.value == ShizukuState.READY) return true
        if (state.value == ShizukuState.NOT_INSTALLED) return false
        withTimeoutOrNull(timeoutMs) {
            state.first { it == ShizukuState.READY || it == ShizukuState.NO_PERMISSION }
        }
        return state.value == ShizukuState.READY
    }

    /** Runs `sh -c command` as the shell; null when Shizuku does not answer. */
    suspend fun run(command: String): ShellResult? = withContext(Dispatchers.IO) {
        refresh()
        if (state.value != ShizukuState.READY) return@withContext null
        try {
            val process = newProcess.invoke(null, arrayOf("sh", "-c", "$command 2>&1"), null, null) as Process
            // The output ends when the command does, so waitFor returns at once.
            val output = process.inputStream.bufferedReader().readText()
            ShellResult(process.waitFor(), output.trim())
        } catch (t: Throwable) {
            Log.w(TAG, "Shell command failed: $command", t)
            null
        }
    }

    private fun granted() = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    private fun isInstalled() = try {
        app.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}
