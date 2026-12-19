package app.homekeeper

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process

/**
 * TCL's own launcher, which can be switched off for this user and back on. It also draws the
 * Recents screen with gesture navigation, so Recents is gone while it is off.
 */
object TclLauncher {

    const val PACKAGE = "com.tcl.android.launcher"

    /** Null on a phone without it. */
    fun isDisabled(context: Context): Boolean? = try {
        context.packageManager.getApplicationEnabledSetting(PACKAGE) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
    } catch (e: IllegalArgumentException) {
        null
    }

    /** Returns a line for the user. Never disables it without another launcher to be Home. */
    suspend fun setDisabled(context: Context, disabled: Boolean): String {
        if (!Privileged.awaitReady(context)) return context.getString(R.string.tcl_no_shizuku)
        val user = Process.myUid() / 100_000
        if (disabled) {
            val target = Store(context).target
            if (target == null || target == PACKAGE) return context.getString(R.string.tcl_pick_other)
            val home = Privileged.run("cmd role add-role-holder --user $user android.app.role.HOME $target")
            if (home?.ok != true) return context.getString(R.string.tcl_failed, home?.output.orEmpty())
        }
        val verb = if (disabled) "disable-user" else "enable"
        val result = Privileged.run("pm $verb --user $user $PACKAGE")
        if (result?.ok != true) return context.getString(R.string.tcl_failed, result?.output.orEmpty())
        val line = context.getString(if (disabled) R.string.tcl_disabled else R.string.tcl_enabled)
        Store(context).log(line)
        return line
    }
}
