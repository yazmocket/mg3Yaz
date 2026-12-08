package app.layby

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Song lyrics from LRCLIB (lrclib.net), a free open database. Most songs come with timings for each
 * line ("synced"), which lets the car screen highlight the line being sung. Looked up when a song starts,
 * kept in memory for the session, never stored.
 */
object Lyrics {
    class Line(val timeMs: Long, val text: String)

    /** synced: timed lines; plain: untimed text; none of them: not found. */
    class Result(val synced: List<Line>, val plain: String, val instrumental: Boolean) {
        val found get() = synced.isNotEmpty() || plain.isNotBlank() || instrumental
    }

    private const val API = "https://lrclib.net/api"
    private val cache = HashMap<String, Result>()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Runs on a background thread. durationSec 0 = unknown. */
    fun find(artist: String, title: String, album: String, durationSec: Int): Result {
        val key = "$artist|$title|$durationSec".lowercase()
        synchronized(cache) { cache[key]?.let { return it } }
        val main = mainArtist(artist)
        val clean = cleanTitle(title)
        val r = exact(artist, title, album, durationSec)
            ?: exact(main, clean, album, durationSec)
            ?: search("track_name=${enc(clean)}&artist_name=${enc(main)}", durationSec)
            ?: search("q=${enc("$main $clean")}", durationSec)
            ?: search("track_name=${enc(clean)}", durationSec, artist = main)
            ?: Result(emptyList(), "", false)
        synchronized(cache) { cache[key] = r }
        return r
    }

    /** "Artist A, Artist B" or "A & B" or "A feat. B" → "Artist A". */
    private fun mainArtist(a: String) = a.split(Regex(",|&| feat\\.? | ft\\.? | x ", RegexOption.IGNORE_CASE)).first().trim().ifEmpty { a }

    private fun get(url: String): String? = try {
        val conn = Net.open(url)
        conn.setRequestProperty("User-Agent", "CockpitYaz (personal Android Auto app)")
        try { if (conn.responseCode == 200) conn.inputStream.bufferedReader().readText() else null } finally { conn.disconnect() }
    } catch (e: Exception) { null }

    private fun exact(artist: String, title: String, album: String, dur: Int): Result? {
        if (dur <= 0) return null
        val url = "$API/get?artist_name=${enc(artist)}&track_name=${enc(title)}&album_name=${enc(album)}&duration=$dur"
        return get(url)?.let { parse(JSONObject(it)) }?.takeIf { it.found }
    }

    /**
     * Looser search: same song, closest length (within 15 s), preferring results with timings.
     * [artist] set = the query had no artist, so keep only results whose artist matches.
     */
    private fun search(query: String, dur: Int, artist: String? = null): Result? {
        val a = get("$API/search?$query")?.let { JSONArray(it) } ?: return null
        val wanted = artist?.let { norm(it) }
        val items = (0 until a.length()).map { a.getJSONObject(it) }
            .filter { wanted == null || norm(it.optString("artistName")).contains(wanted) || wanted.contains(norm(it.optString("artistName"))) }
        val best = items.sortedWith(compareBy(
            { if (it.isNull("syncedLyrics") || it.optString("syncedLyrics").isBlank()) 1 else 0 },
            { if (dur > 0) abs(it.optDouble("duration", 0.0) - dur) else 0.0 },
        )).firstOrNull { dur <= 0 || it.optDouble("duration", 0.0) <= 0.0 || abs(it.optDouble("duration", 0.0) - dur) < 15 } ?: return null
        return parse(best).takeIf { it.found }
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    /** "Song - Remastered 2011" or "Song (feat. X)" → "Song", which matches more often. */
    private fun cleanTitle(t: String) = t.replace(Regex("\\s+[-–]\\s+.*(remaster|version|edit|live|mix|mono|stereo|bonus|single|radio|acoustic|from ).*", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*[(\\[](feat|with|ft)\\.?[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "").trim()

    private fun parse(o: JSONObject): Result {
        val synced = o.optString("syncedLyrics").takeUnless { o.isNull("syncedLyrics") }.orEmpty()
        val plain = o.optString("plainLyrics").takeUnless { o.isNull("plainLyrics") }.orEmpty()
        return Result(parseLrc(synced), plain, o.optBoolean("instrumental"))
    }

    /** "[01:23.45] text" lines (a line may carry several time tags) → sorted timed lines. */
    fun parseLrc(lrc: String): List<Line> {
        val tag = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?]")
        val out = ArrayList<Line>()
        for (raw in lrc.lines()) {
            val tags = tag.findAll(raw).toList()
            if (tags.isEmpty()) continue
            val text = raw.substring(tags.last().range.last + 1).trim()
            for (m in tags) {
                val min = m.groupValues[1].toLong(); val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3]
                val ms = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
                out += Line(min * 60_000 + sec * 1000 + ms, text)
            }
        }
        return out.sortedBy { it.timeMs }
    }
}
