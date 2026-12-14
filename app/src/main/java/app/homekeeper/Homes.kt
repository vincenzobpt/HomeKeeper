package app.homekeeper

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable

data class HomeApp(val packageName: String, val label: String, val icon: Drawable?)

/** The launchers on the phone and which one is Home right now. */
object Homes {

    /** TCL's paper-mode Home: the phone sets it on purpose, so it is never replaced. */
    const val PAPER_MODE_HOME = "com.tct.book"

    /** Answers the HOME intent but is not a launcher anyone picks. */
    private val NOT_LAUNCHERS = setOf("com.android.settings", PAPER_MODE_HOME)

    /** Launchers that are never offered as the default choice on first run. */
    val STOCK_LAUNCHERS = setOf("com.tcl.android.launcher", "com.tct.simplelauncher")

    private fun homeIntent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    /** Activity class name to package, for every Home screen a launcher offers. */
    fun homeActivities(context: Context): Map<String, String> =
        context.packageManager.queryIntentActivities(homeIntent(), 0)
            .map { it.activityInfo }
            .filter { it.packageName !in NOT_LAUNCHERS }
            .associate { it.name to it.packageName }

    /** The package of the default Home, or null when none is set. */
    fun current(context: Context): String? =
        context.packageManager
            .resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
            ?.takeIf { it != "android" }

    fun installed(context: Context): List<HomeApp> {
        val pm = context.packageManager
        return pm.queryIntentActivities(homeIntent(), 0)
            .map { it.activityInfo.applicationInfo }
            .filter { it.packageName !in NOT_LAUNCHERS && it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .map { HomeApp(it.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
            .sortedBy { it.label.lowercase() }
    }

    fun label(context: Context, packageName: String?): String {
        if (packageName == null) return "none"
        return try {
            val pm = context.packageManager
            pm.getApplicationInfo(packageName, 0).loadLabel(pm).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            packageName
        }
    }
}
