package app.layby

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/** Phone settings for mg3Yaz's own car screens: Deezer, screensaver, home buttons. */
class Mg3SettingsActivity : AppCompatActivity() {
    private lateinit var ui: PhoneUi
    private lateinit var list: LinearLayout

    private val pickWall = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            Prefs.sp(this).edit().putString("dash_wall", uri.toString()).apply()
            toast("Fond d'écran enregistré")
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Réglages CockpitYaz"
        ui = PhoneUi(this)
        list = ui.page()
    }

    override fun onResume() { super.onResume(); render() }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun hasLocation() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun hasAlways() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Position: first "while using", then "all the time" (Android Auto uses mg3Yaz while its phone screen is closed). */
    private fun locationPill() = when {
        !hasLocation() -> ui.pill("Autoriser", PhoneUi.ACCENT, filled = true) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 11)
        }
        !hasAlways() -> ui.pill("Toujours autoriser", PhoneUi.ACCENT, filled = true) {
            toast("Choisis « Toujours autoriser » pour CockpitYaz")
            requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 12)
        }
        else -> ui.status("OK", PhoneUi.GREEN)
    }

    private fun render() {
        val u = ui
        list.removeAllViews()
        list.addView(u.title("CockpitYaz", "Ce qui s'affiche sur l'écran de la voiture"))

        // Video sites
        list.addView(u.section("Sites vidéo"))
        val sites = u.card()
        u.addRow(sites, u.row(u.icon(emoji = "📺"), "Choisir les sites", Sites.load(this).joinToString(" · ") { it.name }.ifBlank { "Aucun pour l'instant" },
            { startActivity(Intent(this, ServicesActivity::class.java)) }, u.chevron()))
        list.addView(sites)

        // Speed: what decides whether the picture shows
        list.addView(u.section("Image à l'arrêt, son en roulant"))
        val sp = u.card()
        val carSpeed = "com.google.android.gms.permission.CAR_SPEED"
        val hasSpeed = ContextCompat.checkSelfPermission(this, carSpeed) == PackageManager.PERMISSION_GRANTED
        u.addRow(sp, u.row(u.icon(emoji = "🚗"), "Vitesse de la voiture",
            if (hasSpeed) "Autorisée : l'image s'affiche dès que la voiture est arrêtée" else "À autoriser : sans elle, CockpitYaz ne sait pas si tu roules", null,
            if (hasSpeed) u.status("OK", PhoneUi.GREEN) else u.pill("Autoriser", PhoneUi.ACCENT, filled = true) { requestPermissions(arrayOf(carSpeed), 13) }))
        list.addView(sp)

        // Fixed post
        list.addView(u.section("Poste fixe"))
        val fx = u.card()
        val fixed = FixedSpot.isOn(this)
        u.addRow(fx, u.row(u.icon(emoji = "🏠"), "Mode poste fixe",
            "Pour un écran Android Auto qui n'est pas dans une voiture (ex. un poste de garde) : l'image s'affiche tout de suite et reste affichée. Dans une vraie voiture, qui donne sa vitesse, c'est la vitesse qui décide.",
            null, u.pill(if (fixed) "Activé" else "Désactivé", if (fixed) PhoneUi.GREEN else PhoneUi.MUTED, filled = fixed) {
                FixedSpot.setOn(this, !fixed)
                toast(if (!fixed) "Poste fixe activé (pris en compte au prochain branchement)" else "Poste fixe désactivé")
                render()
            }))
        list.addView(fx)

        // Claude, voice assistant on the car
        list.addView(u.section("Claude, assistant vocal"))
        val cl = u.card()
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        u.addRow(cl, u.row(u.icon(emoji = "✳", bg = 0xFFC8643C.toInt()), "Clé Anthropic",
            if (ClaudeAssistant.hasKey(this)) "Enregistrée sur ce téléphone" else "À créer sur console.anthropic.com (payé à l'usage, séparé de l'abonnement Claude)",
            { val f = field("Colle ta clé ici", ClaudeAssistant.key(this), secret = true)
              AlertDialog.Builder(this).setTitle("Clé Anthropic").setView(box(f))
                  .setMessage("Elle reste sur ce téléphone et sert seulement à poser tes questions à Claude depuis la voiture.")
                  .setPositiveButton("Enregistrer") { _, _ -> ClaudeAssistant.setKey(this, f.text.toString()); render() }
                  .setNegativeButton("Annuler", null).show() }, u.chevron()))
        val spent = ClaudeAssistant.spentUsd(this)
        u.addRow(cl, u.row(u.icon(emoji = "💶"), "Dépensé : %.3f \$ sur %.0f \$".format(spent, ClaudeAssistant.LIMIT_USD),
            if (ClaudeAssistant.blocked(this)) "Limite atteinte : la tuile Claude est grisée" else "Au-delà (un peu moins d'1 €), la tuile Claude se grise",
            null, u.pill("Remettre à zéro", PhoneUi.MUTED) { ClaudeAssistant.resetSpent(this); render() }))
        u.addRow(cl, u.row(u.icon(emoji = "🎤"), "Micro", if (mic) "Autorisé" else "Pour parler à Claude dans la voiture", null,
            if (mic) u.status("OK", PhoneUi.GREEN) else u.pill("Autoriser", PhoneUi.ACCENT, filled = true) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 14) }))
        list.addView(cl)

        // Podcasts (native lists on the car, sound only while driving)
        list.addView(u.section("Podcasts"))
        val pc = u.card()
        Podcasts.subscriptions(this).forEach { sh ->
            u.addRow(pc, u.row(u.icon(url = sh.image, emoji = "🎙"), sh.title, sh.author, null,
                u.pill("Retirer", PhoneUi.MUTED) { Podcasts.unsubscribe(this, sh.feed); render() }))
        }
        u.addRow(pc, u.row(u.icon(emoji = "＋", bg = PhoneUi.ACCENT), "Ajouter un podcast", "Recherche par nom, par ex. « Affaires sensibles »",
            { searchPodcast() }, u.chevron()))
        list.addView(pc)

        // Télé (IPTV): Yaz's own source, the channels as lists on the car (sound only while driving)
        list.addView(u.section("Télé (IPTV)"))
        val tvc = u.card()
        fun masked(v: String) = if (v.isBlank()) "Non renseigné" else "•".repeat(minOf(v.length, 8))
        u.addRow(tvc, u.row(u.icon(emoji = "📺"), "Lien M3U", Iptv.m3u(this).ifBlank { "Non renseigné" },
            { ask("Lien de la liste M3U", Iptv.m3u(this), "https://…/liste.m3u") { Iptv.set(this, "iptv_m3u", it); render() } }, u.chevron()))
        u.addRow(tvc, u.row(u.icon(emoji = "🛰"), "Xtream : serveur", Iptv.server(this).ifBlank { "Non renseigné" },
            { ask("Serveur Xtream", Iptv.server(this), "http://serveur:port") { Iptv.set(this, "iptv_xt_server", it); render() } }, u.chevron()))
        u.addRow(tvc, u.row(u.icon(emoji = "👤"), "Xtream : utilisateur", Iptv.user(this).ifBlank { "Non renseigné" },
            { ask("Utilisateur Xtream", Iptv.user(this), "") { Iptv.set(this, "iptv_xt_user", it); render() } }, u.chevron()))
        u.addRow(tvc, u.row(u.icon(emoji = "🔑"), "Xtream : mot de passe", masked(Iptv.pass(this)),
            { ask("Mot de passe Xtream", "", "") { Iptv.set(this, "iptv_xt_pass", it); render() } }, u.chevron()))
        u.addRow(tvc, u.row(null, "Les chaînes s'affichent dans la tuile Télé de la voiture",
            "La même source que dans Zen IPTV. Image à l'arrêt, son seul en roulant."))
        list.addView(tvc)

        // Deezer
        list.addView(u.section("Deezer avec paroles"))
        val dz = u.card()
        val access = NowPlaying.hasAccess(this)
        u.addRow(dz, u.row(u.icon(emoji = "🎵", bg = 0xFFA238FF.toInt()), "Accès aux notifications",
            if (access) "Activé : CockpitYaz suit ce que joue Deezer" else "À activer pour suivre Deezer et afficher les paroles", null,
            if (access) u.status("OK", PhoneUi.GREEN) else u.pill("Activer", PhoneUi.BLUE, filled = true) { NowPlaying.openAccessSettings(this) }))
        if (!Deezer.isInstalled(this)) u.addRow(dz, u.row(null, "Deezer n'est pas installé", "Installe Deezer depuis le Play Store"))
        list.addView(dz)

        // Screensaver
        list.addView(u.section("Écran d'accueil de la voiture"))
        val sv = u.card()
        val wall = DashboardView.wallpaper(this)
        u.addRow(sv, u.row(u.icon(emoji = "🖼️"), "Fond d'écran", if (wall != null) "Ton image" else "Ciel de nuit par défaut", null,
            u.pill("Choisir", PhoneUi.BLUE) { pickWall.launch(arrayOf("image/*")) },
            *(if (wall != null) arrayOf(u.pill("Retirer", PhoneUi.MUTED) { Prefs.sp(this).edit().remove("dash_wall").apply(); render() }) else emptyArray())))
        u.addRow(sv, u.row(u.icon(emoji = "📍"), "Localisation",
            if (hasAlways()) "Autorisée : météo, boussole et position" else "Pour la météo, la boussole, la position et le poste fixe. Choisis « Toujours autoriser »", null,
            locationPill()))
        u.addRow(sv, u.row(u.icon(emoji = "🌿"), "Phrase du jour", "Une nouvelle phrase zen à chaque fois que tu montes dans la voiture : « ${Zen.preview(this)} »"))
        list.addView(sv)

        // Home
        list.addView(u.section("Maison (Home Assistant / Tuya)"))
        val hm = u.card()
        u.addRow(hm, u.row(u.icon(emoji = "🏡"), "Home Assistant", if (SmartHome.hasHa(this)) SmartHome.haUrl(this) else "Adresse + jeton longue durée",
            { editHa() }, u.chevron()))
        u.addRow(hm, u.row(u.icon(emoji = "🔌"), "Tuya (cloud)", if (SmartHome.hasTuya(this)) "Configuré · maison ${SmartHome.tuyaHome(this)}" else "Access ID, Secret, région, ID de la maison",
            { editTuya() }, u.chevron()))
        val favs = SmartHome.favourites(this)
        u.addRow(hm, u.row(u.icon(emoji = "⭐"), "Boutons sur l'écran d'accueil",
            if (favs.isEmpty()) "Choisis jusqu'à 6 scènes" else favs.joinToString(" · ") { it.name },
            { pickFavourites() }, u.chevron()))
        list.addView(hm)
        list.addView(u.note("Sur la voiture, la tuile « Maison » montre toutes les scènes. Tuya : seules les scènes « Appuyer pour exécuter » se lancent à distance."))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }

    // ---------- dialogs ----------

    private fun field(hint: String, value: String, secret: Boolean = false) = EditText(this).apply {
        this.hint = hint; setText(value); setSingleLine()
        if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    private fun box(vararg fields: EditText) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0)
        fields.forEach { addView(it) }
    }

    private fun ask(title: String, value: String, hint: String, onOk: (String) -> Unit) {
        val f = field(hint, value)
        AlertDialog.Builder(this).setTitle(title).setView(FrameLayout(this).apply { addView(box(f)) })
            .setPositiveButton("OK") { _, _ -> onOk(f.text.toString()) }
            .setNegativeButton("Annuler", null).show()
    }

    private fun editHa() {
        val url = field("http://192.168.1.x:8123", SmartHome.haUrl(this))
        val tok = field("Jeton d'accès longue durée", SmartHome.haToken(this), secret = true)
        AlertDialog.Builder(this).setTitle("Home Assistant")
            .setMessage("Jeton : Home Assistant → ton profil → Sécurité → Jetons d'accès longue durée.\nDepuis la voiture, l'adresse doit être joignable (par ex. via Nabu Casa ou un accès distant).")
            .setView(box(url, tok))
            .setPositiveButton("Tester et enregistrer") { _, _ ->
                SmartHome.set(this, "ha_url", url.text.toString())
                SmartHome.set(this, "ha_token", tok.text.toString())
                test()
            }
            .setNegativeButton("Annuler", null).show()
    }

    private val regions = arrayOf(
        "Europe" to "https://openapi.tuyaeu.com", "Europe de l'Ouest" to "https://openapi-weaz.tuyaeu.com",
        "Amérique" to "https://openapi.tuyaus.com", "Chine" to "https://openapi.tuyacn.com", "Inde" to "https://openapi.tuyain.com",
    )

    private fun editTuya() {
        val id = field("Access ID / Client ID", SmartHome.tuyaId(this))
        val sec = field("Access Secret / Client Secret", SmartHome.tuyaSecret(this), secret = true)
        val home = field("ID de la maison (home_id)", SmartHome.tuyaHome(this))
        var endpoint = SmartHome.tuyaEndpoint(this)
        AlertDialog.Builder(this).setTitle("Tuya cloud")
            .setMessage("Sur platform.tuya.com : crée un projet Cloud, relie ton appli Smart Life / Tuya (Devices → Link App Account) et copie l'Access ID et le Secret. L'ID de la maison est dans Devices → la maison liée.\n\nRégion actuelle : ${regions.firstOrNull { it.second == endpoint }?.first ?: endpoint}")
            .setView(box(id, sec, home))
            .setNeutralButton("Région…") { _, _ ->
                AlertDialog.Builder(this).setTitle("Centre de données")
                    .setItems(regions.map { it.first }.toTypedArray()) { _, i ->
                        endpoint = regions[i].second
                        SmartHome.set(this, "tuya_endpoint", endpoint)
                        SmartHome.set(this, "tuya_id", id.text.toString()); SmartHome.set(this, "tuya_secret", sec.text.toString()); SmartHome.set(this, "tuya_home", home.text.toString())
                        editTuya()
                    }.show()
            }
            .setPositiveButton("Tester et enregistrer") { _, _ ->
                SmartHome.set(this, "tuya_id", id.text.toString())
                SmartHome.set(this, "tuya_secret", sec.text.toString())
                SmartHome.set(this, "tuya_home", home.text.toString())
                test()
            }
            .setNegativeButton("Annuler", null).show()
    }

    private fun test() {
        render()
        toast("Test en cours…")
        Net.io.execute {
            val r = runCatching { SmartHome.list(this) }
            Net.main.post {
                r.onSuccess { toast("✓ ${it.size} scène(s) trouvée(s)") }
                r.onFailure { AlertDialog.Builder(this).setTitle("Ça ne marche pas encore").setMessage(it.message ?: "Erreur").setPositiveButton("OK", null).show() }
            }
        }
    }

    private fun searchPodcast() {
        val f = field("Nom du podcast", "")
        AlertDialog.Builder(this).setTitle("Ajouter un podcast").setView(box(f))
            .setPositiveButton("Rechercher") { _, _ ->
                val q = f.text.toString().trim()
                if (q.isEmpty()) return@setPositiveButton
                toast("Recherche…")
                Net.io.execute {
                    val r = runCatching { Podcasts.search(q) }
                    Net.main.post {
                        val found = r.getOrNull().orEmpty()
                        if (found.isEmpty()) { toast("Aucun podcast trouvé pour « $q »"); return@post }
                        AlertDialog.Builder(this).setTitle("Choisis le podcast")
                            .setItems(found.map { "${it.title} — ${it.author}" }.toTypedArray()) { _, i ->
                                Podcasts.subscribe(this, found[i]); toast("Ajouté : ${found[i].title}"); render()
                            }.setNegativeButton("Annuler", null).show()
                    }
                }
            }
            .setNegativeButton("Annuler", null).show()
    }

    private fun pickFavourites() {
        if (!SmartHome.configured(this)) { toast("Configure d'abord Home Assistant ou Tuya"); return }
        toast("Chargement des scènes…")
        Net.io.execute {
            val r = runCatching { SmartHome.list(this) }
            Net.main.post {
                val all = r.getOrNull()
                if (all.isNullOrEmpty()) { toast(r.exceptionOrNull()?.message ?: "Aucune scène trouvée"); return@post }
                val chosen = SmartHome.favourites(this).map { it.id }.toMutableSet()
                val checked = all.map { it.id in chosen }.toBooleanArray()
                AlertDialog.Builder(this).setTitle("Jusqu'à 6 boutons")
                    .setMultiChoiceItems(all.map { "${it.emoji} ${it.name}" }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
                    .setPositiveButton("Enregistrer") { _, _ ->
                        val sel = all.filterIndexed { i, _ -> checked[i] }
                        if (sel.size > 6) toast("Seules les 6 premières sont gardées")
                        SmartHome.saveFavourites(this, sel)
                        render()
                    }
                    .setNegativeButton("Annuler", null).show()
            }
        }
    }
}
