package app.layby

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/** Saves the error when the app crashes, and shows it the next time the app opens (so it can be sent to fix it). */
object CrashLog {
    private var installed = false

    fun install(c: Context) {
        if (installed) return
        installed = true
        val app = c.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            save(app, e, "thread ${t.name}")
            previous?.uncaughtException(t, e)
        }
    }

    fun save(c: Context, e: Throwable, where: String) {
        try {
            val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
            val v = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName } catch (x: Exception) { "?" }
            File(c.filesDir, "last_crash.txt").writeText("mg3Yaz $v · $where\n\n$sw")
        } catch (x: Exception) { }
    }

    /** The last crash we know about (shown or not), for "Report a problem". */
    fun last(c: Context): String? = listOf("last_crash.txt", "last_crash_seen.txt").map { File(c.filesDir, it) }
        .firstOrNull { it.exists() }?.let { try { it.readText().lines().getOrNull(2)?.let { l -> it.readText().lines().first() + " · " + l } } catch (e: Exception) { null } }

    /** If the last run crashed, show what happened. */
    fun showIfAny(a: Activity) {
        val f = File(a.filesDir, "last_crash.txt")
        if (!f.exists()) return
        val text = try { f.readText() } catch (e: Exception) { return }
        // Anonymous crash count: only the error's type and the first line of where it happened.
        Stats.track(a, "crash", mapOf("error" to text.lines().drop(2).firstOrNull()?.substringBefore(':')?.take(120),
            "at" to text.lines().firstOrNull { it.trim().startsWith("at app.") }?.trim()?.take(160)))
        // Keep a copy for "Report a problem", then don't show it again.
        try { f.copyTo(File(a.filesDir, "last_crash_seen.txt"), overwrite = true) } catch (e: Exception) {}
        f.delete()
        val tv = TextView(a).apply { setText(text.take(6000)); textSize = 11f; setTextIsSelectable(true); setPadding(40, 20, 40, 20) }
        AlertDialog.Builder(a)
            .setTitle("mg3Yaz s'est fermée la dernière fois")
            .setMessage(null)
            .setView(ScrollView(a).apply { addView(tv) })
            .setPositiveButton("Copier l'erreur") { _, _ ->
                a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mg3Yaz error", text))
            }
            .setNegativeButton("Fermer", null)
            .show()
    }
}
