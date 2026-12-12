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
        Prefs.migrate(this)
        AdBlock.init(this)
        if (isOnCarDisplay()) { showCarScreen(); return }
        title = "CockpitYaz"
        window.decorView.post { CrashLog.showIfAny(this) }
        ui = PhoneUi(this)
        list = ui.page()
    }

    override fun onResume() {
        super.onResume()
        if (carUi == null && Sites.isFirstRun(this)) { startActivity(Intent(this, ServicesActivity::class.java)); Sites.save(this, Sites.load(this)) }
        if (carUi == null) render()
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
        list.addView(u.title("CockpitYaz", "Connecte-toi ici une seule fois : la voiture garde les mêmes comptes."))

        // On the car
        list.addView(u.section("Sur la voiture"))
        val car = u.card()
        u.addRow(car, u.row(u.icon(emoji = "⚙️", bg = PhoneUi.ACCENT), "Réglages CockpitYaz",
            "Deezer et paroles, économiseur, Maison, poste fixe",
            { startActivity(Intent(this, Mg3SettingsActivity::class.java)) }, u.chevron()))
        val pct = (Prefs.carScale(this) * 100).toInt()
        u.addRow(car, u.row(u.icon(emoji = "🔍"), "Taille des pages : $pct %", "Pris en compte au prochain branchement", null,
            u.pill("−", PhoneUi.BLUE) { changeScale(-0.1f) }, u.pill("+", PhoneUi.BLUE) { changeScale(0.1f) }))
        list.addView(car)

        // Services
        list.addView(u.section("Mes services"))
        val svc = u.card()
        val sites = Sites.load(this)
        if (sites.isEmpty()) u.addRow(svc, u.row(null, "Aucun service pour l'instant", "Ajoute YouTube, Netflix, TikTok, des podcasts…"))
        sites.forEach { s ->
            u.addRow(svc, u.row(u.icon(url = Sites.iconUrl(s)), s.name, Site.baseHost(s.url), null,
                u.pill("Se connecter", PhoneUi.BLUE) { openOnPhone(s) },
                u.pill("Envoyer", PhoneUi.ACCENT, filled = true) {
                    val ok = CarController.openFromPhone(s.url, s.desktop)
                    toast(if (ok) "Ouvert sur l'écran de la voiture" else "Ouvre d'abord CockpitYaz sur l'écran de la voiture")
                }))
        }
        u.addRow(svc, u.row(u.icon(emoji = "＋"), "Ajouter ou retirer des services", "Ou n'importe quel site web",
            { startActivity(Intent(this, ServicesActivity::class.java)) }, u.chevron()))
        list.addView(svc)

        list.addView(u.note("Dans YouTube ou le navigateur, Partager › CockpitYaz ouvre la vidéo sur la voiture. En roulant, l'image se cache et le son continue."))
    }

    private fun openLink(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } catch (e: Exception) { toast("Ouvre $url dans ton navigateur") }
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
