package app.layby

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** One streaming service / web app shown as a tile. */
data class Site(
    val name: String,
    val url: String,
    val desktop: Boolean,
    val color: Int,
    val badge: String,
) {
    val host: String get() = baseHost(url)

    fun matches(pageUrl: String): Boolean {
        val h = baseHost(pageUrl)
        return h.isNotEmpty() && (h == host || h.endsWith(".$host") || host.endsWith(".$h"))
    }

    companion object {
        /** "www.netflix.com" -> "netflix.com", "web.stremio.com" -> "stremio.com" */
        fun baseHost(url: String): String {
            val h = (Uri.parse(url).host ?: return "").lowercase()
            val parts = h.split('.')
            return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else h
        }
    }
}

object Sites {
    private const val KEY = "sites_v1"

    /** Nothing is preset: on first start you pick your services from the list below, or add any website. */
    /** Before any choice on the phone: Yaz's two services, so the car screen is never empty. */
    val DEFAULTS: List<Site> by lazy {
        listOf(Site("YouTube", "https://m.youtube.com", false, 0xFFFF0033.toInt(), "YT"),
            Site("TikTok", "https://www.tiktok.com", true, 0xFF25F4EE.toInt(), "TT"))
    }

    private val palette = intArrayOf(
        0xFF2E7D32.toInt(), 0xFF6A1B9A.toInt(), 0xFFEF6C00.toInt(), 0xFF00838F.toInt(), 0xFF4E342E.toInt(),
    )

    fun load(c: Context): List<Site> = loadRaw(c)

    /**
     * Sites whose front door turns away the "desktop Chrome" disguise from a phone (Paramount+ answers
     * "403 / Error 54113") but lets normal phone Chrome in. These always open as the phone site, even when
     * they were added before this list existed.
     */
    // Paramount+ was here, but the real cause of its block was the in-app-browser header (fixed in WebSetup.load),
    // and its phone site sends "Play" to the Play Store. It plays as the desktop site again.
    private val PHONE_ONLY = emptySet<String>()

    fun desktopFor(url: String, desktop: Boolean) = desktop && Site.baseHost(url) !in PHONE_ONLY

    /** True until the user has saved a list at least once (used to show the welcome screen). */
    fun isFirstRun(c: Context) = Prefs.sp(c).getString(KEY, null) == null

    /**
     * Shortcuts to the web players of popular services, grouped by where they're available. mg3Yaz isn't
     * affiliated with any of them; these are just web addresses, like browser bookmarks.
     */
    data class Group(val code: String, val title: String, val sites: List<Site>)

    private fun s(name: String, url: String, desktop: Boolean = true) =
        Site(name, url, desktop, 0xFF2A2D3A.toInt(), name.filter { it.isLetterOrDigit() }.take(3).uppercase())

    private val ALL_GROUPS = listOf(
        Group("", "Partout", listOf(
            s("YouTube", "https://m.youtube.com", false), s("Netflix", "https://www.netflix.com"),
            s("Prime Video", "https://www.primevideo.com"), s("Disney+", "https://www.disneyplus.com"),
            s("Apple TV+", "https://tv.apple.com"), s("HBO Max", "https://play.hbomax.com"),
            s("Paramount+", "https://www.paramountplus.com"), s("DAZN", "https://www.dazn.com"),
            s("Crunchyroll", "https://www.crunchyroll.com"), s("MUBI", "https://mubi.com"),
            s("Pluto TV", "https://pluto.tv"), s("Twitch", "https://www.twitch.tv"),
            s("Stremio", "https://web.stremio.com"), s("Rakuten TV", "https://www.rakuten.tv"),
            s("Plex", "https://app.plex.tv/desktop"),
        )),
        // mg3Yaz: short videos and podcasts (a podcast's sound keeps playing while driving, like any page)
        Group("", "Vidéos courtes et podcasts", listOf(
            s("TikTok", "https://www.tiktok.com"),
            s("Apple Podcasts", "https://podcasts.apple.com/fr/", false),
            s("Radio France", "https://www.radiofrance.fr/podcasts", false),
        )),
        Group("US", "États-Unis", listOf(
            s("Hulu", "https://www.hulu.com"), s("Peacock", "https://www.peacocktv.com"),
            s("Sling TV", "https://watch.sling.com"), s("Tubi", "https://tubitv.com"),
            s("PBS", "https://www.pbs.org/video"), s("ESPN", "https://www.espn.com/watch"),
            s("Fubo", "https://www.fubo.tv"), s("Philo", "https://www.philo.com"),
        )),
        Group("GB", "Royaume-Uni", listOf(
            s("BBC iPlayer", "https://www.bbc.co.uk/iplayer"), s("ITVX", "https://www.itv.com"),
            s("Channel 4", "https://www.channel4.com"), s("My5", "https://www.channel5.com"),
            s("NOW", "https://www.nowtv.com"), s("Sky Go", "https://www.sky.com/watch/sky-go"),
            s("TNT Sports", "https://www.tntsports.co.uk"),
        )),
        Group("IT", "Italie", listOf(
            s("NOW", "https://www.nowtv.it"), s("Mediaset Infinity", "https://mediasetinfinity.mediaset.it"),
            s("RaiPlay", "https://www.raiplay.it"), s("TIMVISION", "https://www.timvision.it"),
            s("discovery+", "https://www.discoveryplus.com/it"), s("La7", "https://www.la7.it"),
            s("Chili", "https://it.chili.com"),
        )),
        Group("FR", "France", listOf(
            s("Canal+", "https://www.canalplus.com"), s("france.tv", "https://www.france.tv"),
            s("TF1+", "https://www.tf1.fr"), s("M6+", "https://www.m6.fr"), s("ARTE", "https://www.arte.tv"),
            s("Molotov", "https://www.molotov.tv"), s("beIN SPORTS", "https://connect.beinsports.com"),
        )),
        Group("DE", "Allemagne et Autriche", listOf(
            s("ARD Mediathek", "https://www.ardmediathek.de"), s("ZDF", "https://www.zdf.de"),
            s("Joyn", "https://www.joyn.de"), s("RTL+", "https://plus.rtl.de"), s("WOW", "https://www.wowtv.de"),
            s("MagentaTV", "https://web.magentatv.de"), s("ORF ON", "https://on.orf.at"),
        )),
        Group("ES", "Espagne", listOf(
            s("RTVE Play", "https://www.rtve.es/play"), s("Atresplayer", "https://www.atresplayer.com"),
            s("Mitele", "https://www.mitele.es"), s("Movistar Plus+", "https://ver.movistarplus.es"),
            s("Filmin", "https://www.filmin.es"),
        )),
        Group("NL", "Pays-Bas et Belgique", listOf(
            s("NPO Start", "https://npo.nl/start"), s("Videoland", "https://www.videoland.com"),
            s("VRT MAX", "https://www.vrt.be/vrtmax"), s("RTBF Auvio", "https://auvio.rtbf.be"),
        )),
    )

    /** The phone's own country first, then the rest. */
    /** The built-in service this address belongs to, or null for any other website (for anonymous statistics). */
    fun catalogName(url: String): String? = ALL_GROUPS.asSequence().flatMap { it.sites.asSequence() }.firstOrNull { it.matches(url) }?.name

    fun catalog(c: Context): List<Group> {
        val cc = c.resources.configuration.locales[0].country.uppercase().let { if (it == "UK") "GB" else it }
        val mine = ALL_GROUPS.filter { it.code.isNotEmpty() && (it.code == cc || (cc in listOf("AT", "CH") && it.code == "DE") ||
            (cc in listOf("BE", "LU") && it.code == "NL") || (cc == "MC" && it.code == "FR") || (cc == "IE" && it.code == "GB")) }
        return mine + ALL_GROUPS.filter { it.code.isEmpty() } + ALL_GROUPS.filter { it.code.isNotEmpty() && it !in mine }
    }

    private fun loadRaw(c: Context): List<Site> {
        val raw = Prefs.sp(c).getString(KEY, null) ?: return DEFAULTS
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Site(
                    o.getString("name"), o.getString("url"), o.optBoolean("desktop", true),
                    o.optInt("color", palette[i % palette.size]),
                    o.optString("badge", o.getString("name").take(2).uppercase()),
                )
            }
        } catch (e: Exception) {
            DEFAULTS
        }
    }

    fun save(c: Context, list: List<Site>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("name", it.name).put("url", it.url).put("desktop", it.desktop)
                    .put("color", it.color).put("badge", it.badge)
            )
        }
        Prefs.sp(c).edit().putString(KEY, arr.toString()).apply()
    }

    fun reset(c: Context) = Prefs.sp(c).edit().remove(KEY).apply()

    fun newSite(c: Context, name: String, url: String, desktop: Boolean): Site {
        val n = load(c).size
        val fixed = if (url.startsWith("http")) url else "https://$url"
        return Site(name, fixed, desktop, palette[n % palette.size], name.take(2).uppercase())
    }

    /** The service's own website icon in high resolution (same source Chrome uses for bookmark icons). */
    fun iconUrl(s: Site): String =
        "https://www.google.com/s2/favicons?sz=256&domain_url=" + java.net.URLEncoder.encode(s.url, "UTF-8")

    /** Finds which service a page belongs to (also checks Mediaset). */
    fun forUrl(c: Context, url: String): Site? =
        load(c).firstOrNull { it.matches(url) }
}
