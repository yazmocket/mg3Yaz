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
        title = "Your services"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        ui = PhoneUi(this)
        val page = ui.page()
        if (Sites.isFirstRun(this)) page.addView(ui.title("Welcome to mg3Yaz", "Pick the services you use. They become tiles on the car screen. You can change this any time."))
        search = EditText(this).apply {
            hint = "Search services, e.g. Netflix or RaiPlay"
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
                Site.baseHost(s.url) + if (s.desktop) " · computer version" else " · phone version", { options(i, s) },
                u.pill("↑", PhoneUi.BLUE) { move(i, -1) }.apply { alpha = if (i > 0) 1f else 0.3f },
                u.pill("↓", PhoneUi.BLUE) { move(i, 1) }.apply { alpha = if (i < mine.size - 1) 1f else 0.3f },
                u.pill("✕", PhoneUi.RED) { confirmRemove(i, s) }))
        }
        if (mine.isEmpty() && q.isEmpty()) u.addRow(card, u.row(u.icon(res = app.layby.R.drawable.ms_add), "Nothing here yet", "Add services from the list below"))
        if (card.childCount > 0) { col.addView(u.section("Your services")); col.addView(card) }
        if (mine.isNotEmpty() && q.isEmpty()) col.addView(u.note("Tap a service for its settings: computer or phone version, and Reset sign-in."))

        Sites.catalog(this).forEach { g ->
            val available = g.sites.filter { c -> mine.none { it.matches(c.url) } && hit(c) }
            found += available.size
            if (available.isEmpty()) return@forEach
            col.addView(u.section("Add · ${g.title}"))
            val gc = u.card()
            available.forEach { s ->
                u.addRow(gc, u.row(u.icon(url = Sites.iconUrl(s)), s.name, Site.baseHost(s.url), null,
                    u.pill("Add", PhoneUi.ACCENT, filled = true) { Sites.save(this, Sites.load(this) + s); render() }))
            }
            col.addView(gc)
        }

        if (q.isNotEmpty() && found == 0)
            col.addView(u.note("No service called “$query” in the list. You can add it as a website below."))

        col.addView(u.section("Something else"))
        val other = u.card()
        u.addRow(other, u.row(u.icon(res = app.layby.R.drawable.ms_web), "Add any website", "Any web player or site you use, e.g. your Jellyfin or Emby server", { addOwn(query) }, u.chevron()))
        u.addRow(other, u.row(u.icon(res = app.layby.R.drawable.ms_clear), "Clear my list", null, {
            AlertDialog.Builder(this).setTitle("Remove all services?")
                .setMessage("Your sign-ins stay; only the tiles are removed.")
                .setPositiveButton("Remove all") { _, _ -> Sites.save(this, emptyList()); render() }
                .setNegativeButton("Cancel", null).show()
        }, u.chevron()))
        col.addView(other)
        col.addView(u.note("mg3Yaz opens each service's own website, like a browser bookmark. It isn't affiliated with any of them. " +
            "Some services limit picture quality inside apps, and a few refuse to play there at all."))
        if (first) {
            col.addView(u.space(16))
            col.addView(u.bigButton("Done") {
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
        AlertDialog.Builder(this).setTitle("Remove ${s.name}?")
            .setMessage("You can add it back any time from this screen.")
            .setPositiveButton("Remove") { _, _ ->
                Sites.save(this, Sites.load(this).toMutableList().also { if (i in it.indices) it.removeAt(i) }); render()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun addOwn(prefill: String = "") {
        val name = EditText(this).apply { hint = "Name (e.g. My TV)"; setText(prefill) }
        val url = EditText(this).apply { hint = "Web address (e.g. example.com)" }
        val desktop = CheckBox(this).apply { text = "Use the computer version of the site"; isChecked = true }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0)
            addView(name); addView(url); addView(desktop)
        }
        AlertDialog.Builder(this).setTitle("Add a website").setView(box)
            .setPositiveButton("Add") { _, _ ->
                val n = name.text.toString().trim(); val u = url.text.toString().trim()
                if (n.isNotEmpty() && u.isNotEmpty()) { Sites.save(this, Sites.load(this) + Sites.newSite(this, n, u, desktop.isChecked)); render() }
            }
            .setNegativeButton("Cancel", null).show()
    }

    /** Per-service settings: computer/phone version and a clean sign-in reset. */
    private fun options(i: Int, s: Site) {
        val desktop = CheckBox(this).apply {
            text = "Use the computer version of the site"; isChecked = s.desktop
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0)
            addView(desktop)
            addView(ui.note("If a service stops playing after a few seconds or says your session expired, " +
                "try switching this off, then use Reset sign-in and sign in again."))
        }
        AlertDialog.Builder(this).setTitle(s.name).setView(box)
            .setPositiveButton("Save") { _, _ ->
                if (desktop.isChecked != s.desktop) {
                    val l = Sites.load(this).toMutableList()
                    if (i in l.indices) { l[i] = l[i].copy(desktop = desktop.isChecked); Sites.save(this, l) }
                }
                render()
            }
            .setNeutralButton("Reset sign-in") { _, _ -> confirmReset(s) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun confirmReset(s: Site) {
        AlertDialog.Builder(this).setTitle("Reset ${s.name} sign-in?")
            .setMessage("This signs you out of ${s.name} in mg3Yaz and clears its saved data. Other services are not affected. " +
                "Afterwards tap Sign in on the home screen to sign in again.")
            .setPositiveButton("Reset") { _, _ ->
                resetSignIn(s.host)
                Toast.makeText(this, "${s.name} signed out. Sign in again from the home screen.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Cancel", null).show()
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
