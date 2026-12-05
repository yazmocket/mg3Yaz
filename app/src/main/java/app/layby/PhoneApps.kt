package app.layby

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable

/**
 * Apps from the phone that the user put on the car screen as tiles. Tapping one opens the app on the phone
 * and shows the phone screen on the car display (parked use only).
 */
object PhoneApps {
    private const val KEY = "phone_apps"

    class App(val pkg: String, val label: String, val icon: Drawable?)

    fun chosen(c: Context): List<String> =
        Prefs.sp(c).getString(KEY, "")!!.split(',').filter { it.isNotBlank() }

    fun save(c: Context, pkgs: List<String>) = Prefs.sp(c).edit().putString(KEY, pkgs.distinct().joinToString(",")).apply()

    fun add(c: Context, pkg: String) = save(c, chosen(c) + pkg)
    fun remove(c: Context, pkg: String) = save(c, chosen(c) - pkg)

    /** Every app with a launcher icon, except mg3Yaz itself, sorted by name. */
    fun installed(c: Context): List<App> {
        val pm = c.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != c.packageName }
            .mapNotNull { info(c, it) }
            .sortedBy { it.label.lowercase() }
    }

    /** The chosen apps that are still installed, in the order they were added. */
    fun chosenApps(c: Context): List<App> = chosen(c).mapNotNull { info(c, it) }

    fun info(c: Context, pkg: String): App? = try {
        val pm = c.packageManager
        val ai = pm.getApplicationInfo(pkg, 0)
        App(pkg, pm.getApplicationLabel(ai).toString(), pm.getApplicationIcon(ai))
    } catch (e: PackageManager.NameNotFoundException) { null }

    fun launch(c: Context, pkg: String): Boolean = try {
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: Exception) { false }
}
