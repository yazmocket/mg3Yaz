package app.layby

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Help & settings: setting mg3Yaz up for Android Auto (with a check of how it was installed), reporting a
 * problem with the details we need, beta versions, and backing up / restoring your settings.
 */
class HelpActivity : AppCompatActivity() {
    private companion object { const val KOFI = "https://ko-fi.com/macchinina" }
    private lateinit var ui: PhoneUi
    private lateinit var page: android.widget.LinearLayout

    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) toast(if (Backup.export(this, uri)) "Settings saved" else "Couldn't save the backup")
    }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirmRestore(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Help & settings"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        ui = PhoneUi(this)
        page = ui.page()
        render()
    }

    // Back from Android's notification-access screen: show the new On/Off
    override fun onResume() { super.onResume(); render() }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun render() {
        page.removeAllViews()
        val u = ui

        // ---- Settings ----
        page.addView(u.section("Settings"))
        val st = u.card()
        val lyricsOn = NowPlaying.hasAccess(this)
        u.addRow(st, u.row(u.icon(res = R.drawable.ms_lyrics, bg = 0xFF1DB954.toInt()), "Spotify lyrics on the car",
            if (lyricsOn) "On · the Spotify tile shows lyrics in time with the song"
            else "Tap to allow “notification access”, so mg3Yaz can follow what Spotify plays",
            { if (!NowPlaying.openAccessSettings(this)) toast("Open Settings › Notifications › Notification access") },
            u.pill(if (lyricsOn) "On" else "Off", if (lyricsOn) PhoneUi.GREEN else PhoneUi.MUTED, filled = lyricsOn) {
                if (!NowPlaying.openAccessSettings(this)) toast("Open Settings › Notifications › Notification access")
            }))
        u.addRow(st, u.row(u.icon(res = R.drawable.ms_shield, bg = 0xFF455A64.toInt()), "Block ads and trackers on websites",
            if (AdBlock.enabled) "On · uses a public list of ad and tracking sites" else "Off · some sites may look different when on",
            null,
            u.pill(if (AdBlock.enabled) "On" else "Off", if (AdBlock.enabled) PhoneUi.GREEN else PhoneUi.MUTED, filled = AdBlock.enabled) {
                val on = !AdBlock.enabled
                if (on) toast("Downloading the block list…")
                AdBlock.setEnabled(this, on) { ok ->
                    if (on && !ok) toast("Couldn't download the block list. Check the connection and try again.")
                    else if (on) toast("Ad blocking on (${AdBlock.count()} sites)")
                    render()
                }
                render()
            }))
        page.addView(st)

        // ---- Setting up ----
        page.addView(u.section("Set up mg3Yaz for Android Auto"))
        val inst = Diagnostics.installer(this)
        val okInstall = Diagnostics.installerLooksOk(inst)
        val check = u.card()
        u.addRow(check, u.row(u.icon(res = R.drawable.ms_shield, bg = if (okInstall) PhoneUi.GREEN else PhoneUi.RED),
            if (okInstall) "Installed the right way" else "Android Auto may hide mg3Yaz",
            if (okInstall) "Installed by ${Diagnostics.installerName(inst)}. Android Auto should list mg3Yaz."
            else "Installed by ${Diagnostics.installerName(inst)}. Android Auto only lists apps that look like they came from Google Play: reinstall with one of the apps in step 1."))
        page.addView(check)
        val steps = u.card()
        listOf(
            "1. Install with the right app" to "Use AA Enabler, UnknownAuto or KingInstaller to install the mg3Yaz APK. Installing it by tapping the file isn't enough: Android Auto hides it.",
            "2. Turn on unknown sources" to "Android Auto settings › tap Version 10 times › ⋮ › Developer settings › Unknown sources: on.",
            "3. Still not on the car?" to "Uninstall mg3Yaz, clear Android Auto's storage (Settings › Apps › Android Auto › Storage › Clear cache), then install again with step 1.",
            "\"Android could not parse this APK\"" to "The file was incomplete or the wrong one. Download it again, wait until it's finished (about 8 MB), and pick it from Downloads.",
            "Sound but no picture?" to "mg3Yaz draws with Android Auto's own screen, so it works on Android 15 and 16. If the screen stays black, open mg3Yaz on the phone once, then reconnect the car.",
            "Picture hidden while driving" to "That's on purpose: the picture only shows when the car is parked. Sound and the steering-wheel buttons keep working.",
        ).forEach { (t, d) -> u.addRow(steps, u.row(null, t, d)) }
        page.addView(steps)

        // ---- Problems ----
        page.addView(u.section("Something not working?"))
        val rep = u.card()
        u.addRow(rep, u.row(u.icon(res = R.drawable.ms_web, bg = PhoneUi.BLUE), "Report a problem",
            "Opens a GitHub issue with your mg3Yaz version, phone, Android and browser details filled in. Add what happened and a screenshot.",
            { openLink(Diagnostics.reportUrl(this)) }, u.chevron()))
        page.addView(rep)

        // ---- Updates ----
        page.addView(u.section("Updates"))
        val up = u.card()
        val beta = Updates.beta(this)
        u.addRow(up, u.row(u.icon(res = R.drawable.ms_update, bg = 0xFF8E44AD.toInt()), "Beta versions",
            if (beta) "On · you get test versions first. They can have bugs: report them with the button above."
            else "Off · you only get finished versions", null,
            u.pill(if (beta) "On" else "Off", if (beta) PhoneUi.GREEN else PhoneUi.MUTED, filled = beta) {
                Updates.setBeta(this, !beta)
                Updates.check(this, force = true) { toast("mg3Yaz ${it.version} is available") }
                render()
            }))
        u.addRow(up, u.row(u.icon(res = R.drawable.ms_order), "All versions", "Release notes and downloads on GitHub",
            { openLink(Updates.ALL_PAGE) }, u.chevron()))
        page.addView(up)

        // ---- Backup ----
        page.addView(u.section("Backup"))
        val bk = u.card()
        u.addRow(bk, u.row(u.icon(res = R.drawable.ms_folder), "Back up my settings",
            "Services, tiles, teams, TV sources and the rest, in one file. Sign-ins aren't included.",
            { saveBackup.launch("mg3Yaz-settings.zip") }, u.chevron()))
        u.addRow(bk, u.row(u.icon(res = R.drawable.ms_folder), "Restore settings", "From a backup file. mg3Yaz restarts afterwards.",
            { openBackup.launch(arrayOf("application/zip", "application/octet-stream")) }, u.chevron()))
        page.addView(bk)
        // ---- About ----
        page.addView(u.section("About"))
        val about = u.card()
        u.addRow(about, u.row(u.icon(res = R.drawable.ms_favorite, bg = 0xFFFF5E5B.toInt()), "Free, no ads",
            "mg3Yaz is free, with no ads of its own and no advertising tracking. It sends anonymous usage statistics (which features are used, " +
            "never what you watch or anything personal) that you can turn off below. " +
            "If you'd like to say thanks, you can buy me a coffee.",
            { openLink(KOFI) }, u.pill("Buy me a coffee", PhoneUi.ACCENT, filled = true) { openLink(KOFI) }))
        val on = Stats.isOn(this)
        u.addRow(about, u.row(u.icon(res = R.drawable.ms_shield, bg = 0xFF455A64.toInt()), "Anonymous usage statistics",
            if (on) "On · which features and built-in services are used, car sessions, crashes, versions. No web addresses, titles, sign-ins or location."
            else "Off · nothing is sent", null,
            u.pill(if (on) "On" else "Off", if (on) PhoneUi.GREEN else PhoneUi.MUTED, filled = on) {
                Stats.setOn(this, !on); Stats.setNoticeShown(this); render()
            }))
        u.addRow(about, u.row(u.icon(res = R.drawable.ms_web), "Privacy details", "Exactly what is and isn't collected",
            { openLink("https://github.com/macchinina/layby/blob/main/docs/PRIVACY.md") }, u.chevron()))
        page.addView(about)
        page.addView(u.note("mg3Yaz ${Updates.current(this)} · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}"))
    }

    private fun confirmRestore(uri: Uri) {
        AlertDialog.Builder(this).setTitle("Restore these settings?")
            .setMessage("Your current settings are replaced by the ones in the file. Sign-ins stay as they are.")
            .setPositiveButton("Restore") { _, _ ->
                if (Backup.import(this, uri)) {
                    toast("Restored. mg3Yaz is restarting…")
                    Backup.restart(this)
                } else toast("That file isn't a mg3Yaz backup")
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun openLink(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { toast("Open $url in your browser") }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}

/** Details for "Report a problem" and the install check. */
object Diagnostics {
    private const val NEW_ISSUE = "https://github.com/macchinina/layby/issues/new"

    fun installer(c: Context): String? = try {
        if (Build.VERSION.SDK_INT >= 30) c.packageManager.getInstallSourceInfo(c.packageName).installingPackageName
        else @Suppress("DEPRECATION") c.packageManager.getInstallerPackageName(c.packageName)
    } catch (e: Exception) { null }

    /** Android Auto lists sideloaded apps only when they look installed by Google Play (what AA Enabler & co. do). */
    fun installerLooksOk(pkg: String?) = pkg == "com.android.vending" || pkg == "com.google.android.feedback"

    fun installerName(pkg: String?) = when (pkg) {
        null -> "an unknown app"
        "com.android.vending" -> "Google Play (as Android Auto expects)"
        "com.google.android.packageinstaller", "com.android.packageinstaller" -> "Android's file installer"
        else -> pkg
    }

    private fun versionOf(c: Context, pkg: String) = try { c.packageManager.getPackageInfo(pkg, 0).versionName ?: "?" } catch (e: Exception) { "not installed" }

    fun webViewVersion(): String = try {
        if (Build.VERSION.SDK_INT >= 26) android.webkit.WebView.getCurrentWebViewPackage()?.versionName ?: "?" else "?"
    } catch (e: Exception) { "?" }

    fun text(c: Context): String = buildString {
        appendLine("- mg3Yaz: ${Updates.current(c)}${if (Updates.beta(c)) " (beta versions on)" else ""}")
        appendLine("- Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("- Android Auto: ${versionOf(c, "com.google.android.projection.gearhead")}")
        appendLine("- Browser engine (WebView): ${webViewVersion()}")
        appendLine("- Installed by: ${installerName(installer(c))}")
        appendLine("- Services: ${Sites.load(c).joinToString { it.name + if (it.desktop) " (computer)" else " (phone)" }.ifBlank { "none" }}")
        CrashLog.last(c)?.let { appendLine("- Last crash: ${it.lines().firstOrNull()?.take(200)}") }
    }

    fun reportUrl(c: Context): String {
        val body = "**What happened?**\n\n\n**What did you expect?**\n\n\n**Screenshots** (drag them here)\n\n\n**Details** (filled in by mg3Yaz)\n" + text(c)
        return Uri.parse(NEW_ISSUE).buildUpon()
            .appendQueryParameter("title", "")
            .appendQueryParameter("body", body)
            .build().toString()
    }
}

/** Backup of every setting file as one zip. Sign-ins (cookies) live elsewhere and stay out. */
object Backup {
    private fun dir(c: Context) = File(c.applicationInfo.dataDir, "shared_prefs")

    /** mg3Yaz's own settings only: not the update check, nor files Android's browser or Google libraries keep. */
    private fun keep(name: String) = name.endsWith(".xml") && name != "updates.xml" &&
        !name.startsWith("WebView") && !name.startsWith("com.google") && !name.startsWith("androidx")

    fun export(c: Context, uri: Uri): Boolean = try {
        c.contentResolver.openOutputStream(uri)!!.use { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("layby-backup.txt")); zip.write("mg3Yaz ${Updates.current(c)}".toByteArray()); zip.closeEntry()
                dir(c).listFiles { f -> keep(f.name) }?.forEach { f ->
                    zip.putNextEntry(ZipEntry("prefs/" + f.name)); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
                }
            }
        }
        true
    } catch (e: Exception) { false }

    fun import(c: Context, uri: Uri): Boolean = try {
        val files = HashMap<String, ByteArray>()
        var marked = false
        c.contentResolver.openInputStream(uri)!!.use { inp ->
            ZipInputStream(inp).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.name == "layby-backup.txt") marked = true
                    val name = e.name.removePrefix("prefs/")
                    // Only plain setting files: no folders, no "../" tricks.
                    if (e.name.startsWith("prefs/") && keep(name) && '/' !in name && !name.startsWith(".")) files[name] = zip.readBytes()
                }
            }
        }
        if (!marked || files.isEmpty()) false else {
            dir(c).mkdirs()
            files.forEach { (n, b) -> File(dir(c), n).writeBytes(b) }
            true
        }
    } catch (e: Exception) { false }

    /** Settings are kept in memory while mg3Yaz runs: start it again so it reads the restored files. */
    fun restart(c: Context) {
        // Ask Android to open mg3Yaz's home screen, then end this process: Android starts a fresh one for it.
        val i = c.packageManager.getLaunchIntentForPackage(c.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        c.startActivity(i)
        Runtime.getRuntime().exit(0)
    }
}
