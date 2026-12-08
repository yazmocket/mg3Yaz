package app.layby

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.Toast
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * Choose which streaming services appear as tiles (phone and car), and in which order.
 * Also the welcome screen on first start: nothing is preset.
 */
class ServicesActivity : AppCompatActivity() {
    private lateinit var col: LinearLayout
    private lateinit var ui: PhoneUi
    private lateinit var search: EditText
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Mes services"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        ui = PhoneUi(this)
        val page = ui.page()
        if (Sites.isFirstRun(this)) page.addView(ui.title("Bienvenue", "Choisis les services que tu utilises : ils deviennent des tuiles sur l'écran de la voiture. Tu pourras changer ça quand tu veux."))
        search = EditText(this).apply {
            hint = "Rechercher, par ex. Netflix ou TikTok"
            setSingleLine(); imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextColor(PhoneUi.TEXT); setHintTextColor(PhoneUi.MUTED); textSize = 16f
            background = ui.rounded(PhoneUi.CARD, 14, PhoneUi.LINE)
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: Editable?) { query = e?.toString()?.trim().orEmpty(); render() }
            })
        }
        page.addView(search, ui.lp(8))
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(col, ui.lp(0))
        render()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun render() {
        col.removeAllViews()
        val u = ui
        val mine = Sites.load(this)
        val first = Sites.isFirstRun(this)

        val q = query.lowercase()
        fun hit(s: Site) = q.isEmpty() || s.name.lowercase().contains(q) || s.url.lowercase().contains(q)
        var found = 0

        val card = u.card()
        mine.forEachIndexed { i, s ->
            if (!hit(s)) return@forEachIndexed
            found++
            u.addRow(card, u.row(u.icon(url = Sites.iconUrl(s)), s.name,
                Site.baseHost(s.url) + if (s.desktop) " · version ordinateur" else " · version mobile", { options(i, s) },
                u.pill("↑", PhoneUi.BLUE) { move(i, -1) }.apply { alpha = if (i > 0) 1f else 0.3f },
                u.pill("↓", PhoneUi.BLUE) { move(i, 1) }.apply { alpha = if (i < mine.size - 1) 1f else 0.3f },
                u.pill("✕", PhoneUi.RED) { confirmRemove(i, s) }))
        }
        if (mine.isEmpty() && q.isEmpty()) u.addRow(card, u.row(u.icon(res = app.layby.R.drawable.ms_add), "Aucun service pour l'instant", "Ajoute-les depuis la liste en dessous"))
        if (card.childCount > 0) { col.addView(u.section("Mes services")); col.addView(card) }
        if (mine.isNotEmpty() && q.isEmpty()) col.addView(u.note("Touche un service pour ses réglages : version ordinateur ou mobile, et déconnexion."))

        Sites.catalog(this).forEach { g ->
            val available = g.sites.filter { c -> mine.none { it.matches(c.url) } && hit(c) }
            found += available.size
            if (available.isEmpty()) return@forEach
            col.addView(u.section(g.title))
            val gc = u.card()
            available.forEach { s ->
                u.addRow(gc, u.row(u.icon(url = Sites.iconUrl(s)), s.name, Site.baseHost(s.url), null,
                    u.pill("Ajouter", PhoneUi.ACCENT, filled = true) { Sites.save(this, Sites.load(this) + s); render() }))
            }
            col.addView(gc)
        }

        if (q.isNotEmpty() && found == 0)
            col.addView(u.note("Aucun service « $query » dans la liste. Tu peux l'ajouter comme site web juste en dessous."))

        col.addView(u.section("Autre chose"))
        val other = u.card()
        u.addRow(other, u.row(u.icon(res = app.layby.R.drawable.ms_web), "Ajouter un site web", "N'importe quel lecteur ou site, par ex. ton serveur Jellyfin ou Plex", { addOwn(query) }, u.chevron()))
        u.addRow(other, u.row(u.icon(res = app.layby.R.drawable.ms_clear), "Vider ma liste", null, {
            AlertDialog.Builder(this).setTitle("Retirer tous les services ?")
                .setMessage("Tes connexions sont gardées, seules les tuiles disparaissent.")
                .setPositiveButton("Tout retirer") { _, _ -> Sites.save(this, emptyList()); render() }
                .setNegativeButton("Annuler", null).show()
        }, u.chevron()))
        col.addView(other)
        col.addView(u.note("CockpitYaz ouvre le site web de chaque service, comme un favori. Certains limitent la qualité d'image dans les applis, et quelques-uns refusent de lire."))
        if (first) {
            col.addView(u.space(16))
            col.addView(u.bigButton("Terminé") {
                if (Sites.isFirstRun(this)) Sites.save(this, Sites.load(this))
                finish()
            })
        }
    }

    private fun move(i: Int, d: Int) {
        val l = Sites.load(this).toMutableList()
        val j = i + d
        if (j !in l.indices) return
        val t = l[i]; l[i] = l[j]; l[j] = t
        Sites.save(this, l); render()
    }

    private fun confirmRemove(i: Int, s: Site) {
        AlertDialog.Builder(this).setTitle("Retirer ${s.name} ?")
            .setMessage("Tu pourras le remettre quand tu veux depuis cet écran.")
            .setPositiveButton("Retirer") { _, _ ->
                Sites.save(this, Sites.load(this).toMutableList().also { if (i in it.indices) it.removeAt(i) }); render()
            }
            .setNegativeButton("Annuler", null).show()
    }

    private fun addOwn(prefill: String = "") {
        val name = EditText(this).apply { hint = "Nom (par ex. Ma télé)"; setText(prefill) }
        val url = EditText(this).apply { hint = "Adresse web (par ex. exemple.com)" }
        val desktop = CheckBox(this).apply { text = "Utiliser la version ordinateur du site"; isChecked = true }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0)
            addView(name); addView(url); addView(desktop)
        }
        AlertDialog.Builder(this).setTitle("Ajouter un site web").setView(box)
            .setPositiveButton("Ajouter") { _, _ ->
                val n = name.text.toString().trim(); val u = url.text.toString().trim()
                if (n.isNotEmpty() && u.isNotEmpty()) { Sites.save(this, Sites.load(this) + Sites.newSite(this, n, u, desktop.isChecked)); render() }
            }
            .setNegativeButton("Annuler", null).show()
    }

    /** Per-service settings: computer/phone version and a clean sign-in reset. */
    private fun options(i: Int, s: Site) {
        val desktop = CheckBox(this).apply {
            text = "Utiliser la version ordinateur du site"; isChecked = s.desktop
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0)
            addView(desktop)
            addView(ui.note("Si un service s'arrête après quelques secondes ou dit que ta session a expiré, décoche cette case, puis touche Se déconnecter et reconnecte-toi."))
        }
        AlertDialog.Builder(this).setTitle(s.name).setView(box)
            .setPositiveButton("Enregistrer") { _, _ ->
                if (desktop.isChecked != s.desktop) {
                    val l = Sites.load(this).toMutableList()
                    if (i in l.indices) { l[i] = l[i].copy(desktop = desktop.isChecked); Sites.save(this, l) }
                }
                render()
            }
            .setNeutralButton("Se déconnecter") { _, _ -> confirmReset(s) }
            .setNegativeButton("Annuler", null).show()
    }

    private fun confirmReset(s: Site) {
        AlertDialog.Builder(this).setTitle("Se déconnecter de ${s.name} ?")
            .setMessage("Tu seras déconnecté de ${s.name} dans CockpitYaz et ses données seront effacées. Les autres services ne changent pas. Ensuite, touche Se connecter sur l'écran d'accueil.")
            .setPositiveButton("Se déconnecter") { _, _ ->
                resetSignIn(s.host)
                Toast.makeText(this, "Déconnecté de ${s.name}. Reconnecte-toi depuis l'écran d'accueil.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Annuler", null).show()
    }

    /** Expire every cookie of this service's domain and delete its site storage (like "clear browsing data" for one site). */
    private fun resetSignIn(host: String) {
        if (host.isEmpty()) return
        val cm = CookieManager.getInstance()
        val hosts = listOf(host, "www.$host", "m.$host", "accounts.$host", "auth.$host", "login.$host")
        val past = "Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0"
        for (h in hosts) {
            val url = "https://$h"
            val names = cm.getCookie(url)?.split(";")?.mapNotNull { it.substringBefore('=').trim().takeIf { n -> n.isNotEmpty() } } ?: continue
            for (n in names.distinct()) {
                for (path in listOf("/", "")) {
                    val p = if (path.isEmpty()) "" else "; Path=$path"
                    cm.setCookie(url, "$n=; $past$p")
                    cm.setCookie(url, "$n=; $past$p; Domain=.$host")
                    cm.setCookie(url, "$n=; $past$p; Domain=$h")
                }
            }
        }
        cm.flush()
        val ws = WebStorage.getInstance()
        for (h in hosts) { ws.deleteOrigin("https://$h"); ws.deleteOrigin("http://$h") }
    }
}
