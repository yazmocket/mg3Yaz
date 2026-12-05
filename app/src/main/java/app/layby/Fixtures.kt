package app.layby

import android.content.Context
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** The next game of a followed team or competition. */
data class Match(
    val home: String,
    val away: String,
    val competition: String,
    val leagueSlug: String,
    val kickoff: Instant,
    val sport: String = "soccer",
) {
    val title get() = "$home – $away"

    /** How long a game lasts, so it stays on the card while it's on. */
    val lengthSeconds: Long get() = when (sport) {
        "soccer" -> 8100L; "basketball", "hockey" -> 9900L; else -> 12600L
    }
    fun isLive(now: Instant = Instant.now()) = !now.isBefore(kickoff) && now.isBefore(kickoff.plusSeconds(lengthSeconds))

    /** mg3Yaz doesn't guess broadcasters (they differ by country). */
    fun platforms(c: Context): List<Site> = emptyList()
    fun note(): String = ""

}

/** Next games from ESPN's public schedule, for any followed team or competition. Refreshed every hour. */
object Fixtures {
    private const val CACHE_MS = 60 * 60 * 1000L
    private const val ESPN = "https://site.api.espn.com/apis/site/v2/sports"

    private class Entry(@Volatile var match: Match? = null, @Volatile var fetchedAt: Long = 0L)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Entry>()

    /** Returns the cached game right away and refreshes in the background when stale. */
    fun next(c: Context, f: Follow, onUpdate: (Match?) -> Unit): Match? {
        val e = cache.getOrPut(f.key) { Entry() }
        val now = System.currentTimeMillis()
        if (now - e.fetchedAt > CACHE_MS) {
            e.fetchedAt = now
            Net.io.execute {
                val m = try { fetch(f) } catch (x: Exception) { null }
                if (m != null) e.match = m else e.fetchedAt = 0L
                Net.main.post { onUpdate(e.match) }
            }
        }
        e.match?.let { if (it.kickoff.plusSeconds(it.lengthSeconds).isBefore(Instant.now())) { e.match = null; e.fetchedAt = 0L } }
        return e.match
    }

    /** A club also plays its national cups and in Europe; ESPN lists each competition separately. */
    private fun competitions(f: Follow): List<String> {
        if (f.sport != "soccer") return listOf(f.league)
        val cups = when (f.league.substringBefore('.')) {
            "ita" -> listOf("ita.1", "ita.2", "ita.coppa_italia", "ita.super_cup")
            "eng" -> listOf("eng.1", "eng.fa", "eng.league_cup")
            "esp" -> listOf("esp.1", "esp.copa_del_rey", "esp.super_cup")
            "ger" -> listOf("ger.1", "ger.dfb_pokal")
            "fra" -> listOf("fra.1", "fra.coupe_de_france")
            else -> emptyList()
        }
        return (listOf(f.league) + cups + listOf("uefa.champions", "uefa.europa", "uefa.europa.conf")).distinct()
    }

    private fun fetch(f: Follow): Match? {
        val now = Instant.now()
        val list = if (f.teamId != null) {
            competitions(f).flatMap { slug ->
                events("$ESPN/${f.sport}/$slug/teams/${f.teamId}/schedule" + if (f.sport == "soccer") "?fixture=true" else "", f.sport, slug)
            }
        } else {
            // A whole competition: its games over the next three weeks.
            val fmt = DateTimeFormatter.BASIC_ISO_DATE
            val from = LocalDate.now(ZoneId.of("UTC")).minusDays(1)
            events("$ESPN/${f.sport}/${f.league}/scoreboard?dates=${fmt.format(from)}-${fmt.format(from.plusDays(21))}&limit=200", f.sport, f.league)
        }
        return list.filter { it.kickoff.plusSeconds(it.lengthSeconds).isAfter(now) }.minByOrNull { it.kickoff }
    }

    private fun events(url: String, sport: String, slug: String): List<Match> = try {
        val a = JSONObject(Net.getText(url)).optJSONArray("events")
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { parse(a.getJSONObject(it), sport, slug) }
    } catch (e: Exception) { emptyList() }

    private fun parse(e: JSONObject, sport: String, slug: String): Match? {
        val date = e.optString("date").takeIf { it.isNotBlank() } ?: return null
        val kickoff = try { Instant.parse(date) } catch (x: Exception) {
            try { Instant.parse(date.replace("Z", ":00Z")) } catch (y: Exception) { return null }
        }
        val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val status = comp.optJSONObject("status")?.optJSONObject("type")
        if (status?.optBoolean("completed") == true) return null
        val teams = comp.optJSONArray("competitors") ?: return null
        var home = ""; var away = ""
        for (i in 0 until teams.length()) {
            val t = teams.getJSONObject(i)
            val name = t.optJSONObject("team")?.let { it.optString("shortDisplayName").ifBlank { it.optString("displayName") } }.orEmpty()
                .replace("Internazionale", "Inter")
            if (t.optString("homeAway") == "home") home = name else away = name
        }
        if (home.isBlank() || away.isBlank()) return null
        val league = e.optJSONObject("league")
        val compName = league?.optString("abbreviation")?.takeIf { it.isNotBlank() }
            ?: league?.optString("name")?.takeIf { it.isNotBlank() }
            ?: NAMES[slug] ?: Follows.LEAGUES.firstOrNull { it.slug == slug }?.name ?: slug
        return Match(home, away, compName, slug, kickoff, sport)
    }

    private val NAMES = mapOf(
        "uefa.champions" to "Champions League", "uefa.europa" to "Europa League", "uefa.europa.conf" to "Conference League",
        "ita.coppa_italia" to "Coppa Italia", "ita.super_cup" to "Supercoppa", "eng.fa" to "FA Cup", "eng.league_cup" to "League Cup",
        "esp.copa_del_rey" to "Copa del Rey", "esp.super_cup" to "Supercopa", "ger.dfb_pokal" to "DFB-Pokal", "fra.coupe_de_france" to "Coupe de France",
    )
}
