package app.layby

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.addCallback
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** Phone screen: sign in to each service, send pages to the car, manage the list. */
class MainActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private lateinit var ui: PhoneUi
    private var carUi: CarUi? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        AdBlock.init(this)
        if (isOnCarDisplay()) { showCarScreen(); return }
        title = "mg3Yaz"
        window.decorView.post { CrashLog.showIfAny(this) }
        // Allow the "source about to expire" alerts, and start the background checks.
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        app.layby.tv.TvHealthWorker.schedule(this)
        ui = PhoneUi(this)
        list = ui.page()
    }

    override fun onResume() {
        super.onResume()
        if (carUi == null && Sites.isFirstRun(this)) { startActivity(Intent(this, ServicesActivity::class.java)); Sites.save(this, Sites.load(this)) }
        if (carUi == null) render()
        if (carUi == null) { showStatsNoticeOnce(); Stats.daily(this); Stats.flush(this) }
        if (carUi == null) Updates.check(this) { render() } // a quick look on GitHub, at most every 6 hours
    }

    /** Android Auto opens us on its own display; the phone screen is the default display. */
    private fun isOnCarDisplay(): Boolean {
        @Suppress("DEPRECATION")
        val d: Display? = if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay
        return d != null && d.displayId != Display.DEFAULT_DISPLAY
    }

    private fun showCarScreen() {
        supportActionBar?.hide()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ui = CarUi(this, withToolbar = true)
        carUi = ui
        CarController.activityUi = ui
        setContentView(ui)
        CarMedia.start(this)
        onBackPressedDispatcher.addCallback(this) { if (!ui.handleBack()) finish() }
    }

    override fun onDestroy() {
        carUi?.let { ui ->
            if (CarController.activityUi === ui) CarController.activityUi = null
            ui.web.destroy()
        }
        super.onDestroy()
    }

    private fun render() {
        list.removeAllViews()
        val u = ui
        list.addView(u.title("mg3Yaz", "Sign in once here: the car uses the same sign-ins."))

        // mg3Yaz: Deezer, screensaver, home buttons
        val mg = u.card()
        u.addRow(mg, u.row(u.icon(emoji = "⚙️", bg = 0xFFFF9A3C.toInt()), "Réglages mg3Yaz", "Deezer paroles, économiseur, Maison (Tuya / Home Assistant)",
            { startActivity(Intent(this, Mg3SettingsActivity::class.java)) }, u.chevron()))
        list.addView(mg, u.lp(4))

        // A new version is out
        Updates.available(this)?.let { up ->
            val card = u.card()
            u.addRow(card, u.row(u.icon(res = R.drawable.ms_update, bg = PhoneUi.GREEN), "mg3Yaz ${up.version} is out",
                "You have ${Updates.current(this)}." + (if (up.notes.isNotBlank()) "\n" + up.notes else ""), null))
            u.addRow(card, LinearLayout(this).apply {
                gravity = Gravity.END
                setPadding(u.dp(12), u.dp(4), u.dp(12), u.dp(10))
                addView(u.pill("Later", PhoneUi.MUTED) { Updates.dismiss(this@MainActivity); render() },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = u.dp(8) })
                addView(u.pill("What's new", PhoneUi.BLUE) { openLink(Updates.PAGE) },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = u.dp(8) })
                addView(u.pill("Download", PhoneUi.GREEN, filled = true) {
                    toast("Install it the same way as before (AA Enabler, UnknownAuto or KingInstaller) so Android Auto keeps showing mg3Yaz")
                    openLink(up.apkUrl)
                })
            })
            list.addView(card, u.lp(4))
        }

        // Live TV
        list.addView(u.section("Live TV"))
        val tvCard = u.card()
        val channels = app.layby.tv.TvRepo.channels.size
        u.addRow(tvCard, u.row(u.icon(bg = PhoneUi.ACCENT, res = R.drawable.ic_tv), "Watch Live TV",
            if (channels > 0) "$channels channels · guide, favourites, recordings" else "Your playlists, with automatic backups",
            { startActivity(Intent(this, app.layby.tv.PhoneLiveTvActivity::class.java)) }, u.chevron()))
        u.addRow(tvCard, u.row(u.icon(res = app.layby.R.drawable.ms_folder), "Sources & folders", "Playlists, backup order, expiry, folders",
            { startActivity(Intent(this, app.layby.tv.PhoneTvActivity::class.java)) }, u.chevron()))
        list.addView(tvCard)

        // Streaming services
        list.addView(u.section("Streaming services"))
        val svc = u.card()
        Sites.load(this).forEach { s ->
            u.addRow(svc, u.row(u.icon(url = Sites.iconUrl(s)), s.name, Site.baseHost(s.url), null,
                u.pill("Sign in", PhoneUi.BLUE) { openOnPhone(s) },
                u.pill("On car", PhoneUi.ACCENT, filled = true) {
                    val ok = CarController.openFromPhone(s.url, s.desktop)
                    toast(if (ok) "Opened on the car screen" else "Open mg3Yaz on the car screen first")
                }))
        }
        u.addRow(svc, u.row(u.icon(res = app.layby.R.drawable.ms_edit), "Edit streaming services", "Add, remove or reorder",
            { startActivity(Intent(this, ServicesActivity::class.java)) }, u.chevron()))
        list.addView(svc)

        // Sport
        list.addView(u.section("Sport"))
        val sp = u.card()
        val follows = Follows.all(this)
        u.addRow(sp, u.row(u.icon(res = app.layby.R.drawable.ms_stadium), "My teams",
            if (follows.isEmpty()) "Pick teams or competitions (football, F1, NBA…) to see their next game on the car" else follows.joinToString(" · ") { it.name },
            { startActivity(Intent(this, TeamsActivity::class.java)) }, u.chevron()))
        list.addView(sp)

        // Extras
        list.addView(u.section("Extras"))
        val ex = u.card()
        u.addRow(ex, u.row(u.icon(res = app.layby.R.drawable.ms_landscape, bg = 0xFF1F4E79.toInt()), "Screensaver", "Aerial videos, day or night by the clock",
            { startActivity(Intent(this, ScreensaverActivity::class.java)) },
            u.pill("Videos", PhoneUi.BLUE) { startActivity(Intent(this, ScreensaverSettingsActivity::class.java)) }))
        u.addRow(ex, u.row(u.icon(res = app.layby.R.drawable.ms_screen, bg = 0xFF00439C.toInt()),
            if (Mirror.isRunning) "Stop showing the phone on the car" else "Phone screen on the car",
            "Use the car display as a monitor for any phone app, e.g. game streaming with a Bluetooth controller (parked only)",
            {
                if (Mirror.isRunning) { Mirror.stop(); toast("Stopped showing the phone on the car screen"); render() }
                else Mirror.start(this)
            }, u.chevron()))
        val vidsOn = VideosView.hasAccess(this)
        u.addRow(ex, u.row(u.icon(res = app.layby.R.drawable.ms_video, bg = 0xFF00695C.toInt()), "Phone videos on the car",
            if (vidsOn) "On · the Phone videos tile plays the videos saved on this phone"
            else "Tap Allow so the Phone videos tile can show the videos saved on this phone",
            null,
            u.pill(if (vidsOn) "On" else "Allow", if (vidsOn) PhoneUi.GREEN else PhoneUi.BLUE, filled = vidsOn) {
                if (!vidsOn) {
                    // Asked before and refused: Android won't ask again, so open mg3Yaz's settings page instead.
                    val asked = Prefs.sp(this).getBoolean("asked_videos", false)
                    if (asked && !shouldShowRequestPermissionRationale(VideosView.PERMISSION)) {
                        toast("Allow Photos and videos for mg3Yaz here")
                        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
                    } else {
                        Prefs.sp(this).edit().putBoolean("asked_videos", true).apply()
                        requestPermissions(arrayOf(VideosView.PERMISSION), 8)
                    }
                }
            }))
        val nApps = PhoneApps.chosen(this).size
        u.addRow(ex, u.row(u.icon(res = app.layby.R.drawable.ms_apps, bg = 0xFF2E7D32.toInt()), "Phone apps on the car",
            if (nApps == 0) "Add any app from your phone as a tile on the car screen" else "$nApps app${if (nApps == 1) "" else "s"} on the car screen",
            { startActivity(Intent(this, PhoneAppsActivity::class.java)) }, u.chevron()))
        list.addView(ex)

        // Car screen
        list.addView(u.section("Car screen"))
        val car = u.card()
        val pct = (Prefs.carScale(this) * 100).toInt()
        u.addRow(car, u.row(u.icon(res = app.layby.R.drawable.ms_zoom), "Size: $pct%", "Applies the next time you connect to the car", null,
            u.pill("−", PhoneUi.BLUE) { changeScale(-0.1f) }, u.pill("+", PhoneUi.BLUE) { changeScale(0.1f) }))
        val moving = AmbientView.isOn(this)
        u.addRow(car, u.row(u.icon(res = app.layby.R.drawable.ms_landscape, bg = 0xFF2A2F6B.toInt()), "Moving background",
            "Soft waves of light behind the car's home screen", null,
            u.pill(if (moving) "On" else "Off", if (moving) PhoneUi.GREEN else PhoneUi.MUTED, filled = moving) {
                AmbientView.setOn(this, !moving); render()
            }))
        u.addRow(car, u.row(u.icon(res = app.layby.R.drawable.ms_order), "Car screen tiles", "Put the tiles in your order, hide the ones you don't use",
            { startActivity(Intent(this, TilesActivity::class.java)) }, u.chevron()))
        u.addRow(car, u.row(u.icon(res = app.layby.R.drawable.ms_clear), "Clear “Continue watching”", null, {
            WatchStore.all(this).forEach { WatchStore.remove(this, it.platform) }; toast("Cleared")
        }))
        list.addView(car)
        // Help
        list.addView(u.section("Just for fun"))
        val fun_ = u.card()
        u.addRow(fun_, u.row(u.icon(res = app.layby.R.drawable.ms_rocket, bg = 0xFF5A1050.toInt()), "Spaceship mode",
            "A glowing cockpit of speed, G-force, horizon, compass, altitude and more. Also a tile on the car. Tap the speed dial 3 times…",
            { startActivity(Intent(this, SpaceshipActivity::class.java)) }, u.chevron()))
        list.addView(fun_)
        list.addView(u.section("Help"))
        val help = u.card()
        u.addRow(help, u.row(u.icon(res = app.layby.R.drawable.ms_link, bg = PhoneUi.ACCENT), "Send links to the car",
            "In YouTube, a browser or any app, tap Share › mg3Yaz: the video opens on the car screen", null))
        u.addRow(help, u.row(u.icon(res = app.layby.R.drawable.ms_shield), "Help & settings",
            "Block ads, Spotify lyrics, Android Auto setup, report a problem, beta, backup", { startActivity(Intent(this, HelpActivity::class.java)) }, u.chevron()))
        list.addView(help)
        list.addView(u.note("In the car, the picture is hidden while the car is moving; sound keeps playing."))
    }

    /** Once, after the update that added statistics: say what's collected, with a way to turn it off. */
    private fun showStatsNoticeOnce() {
        if (Stats.noticeShown(this) || Sites.isFirstRun(this)) return
        AlertDialog.Builder(this)
            .setTitle("Anonymous usage statistics")
            .setMessage("To see which features are used and fix what breaks, mg3Yaz now sends anonymous statistics: " +
                "which features and built-in services are opened, how long it's used on the car, crashes, and the app, " +
                "Android and phone version.\n\nNever sent: web addresses, what you watch, playlists, sign-ins, what you type, " +
                "or your location. You can change this any time in Help & settings.")
            .setCancelable(false)
            .setPositiveButton("OK") { _, _ -> Stats.setNoticeShown(this); Stats.daily(this) }
            .setNegativeButton("Turn off") { _, _ -> Stats.setOn(this, false); Stats.setNoticeShown(this) }
            .setNeutralButton("Details") { _, _ -> openLink("https://github.com/macchinina/layby/blob/main/docs/PRIVACY.md"); }
            .show()
    }

    private fun openLink(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } catch (e: Exception) { toast("Open $url in your browser") }
    }

    private fun openOnPhone(s: Site) {
        startActivity(
            Intent(this, PhoneWebActivity::class.java)
                .putExtra("url", s.url).putExtra("desktop", s.desktop).putExtra("name", s.name)
        )
    }

    private fun changeScale(delta: Float) {
        Prefs.setCarScale(this, Prefs.carScale(this) + delta)
        render()
    }

    private fun text(t: String, size: Float) = TextView(this).apply { text = t; textSize = size; setPadding(0, dp(4), 0, dp(4)) }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
