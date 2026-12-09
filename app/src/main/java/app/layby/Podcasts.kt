package app.layby

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Html
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Podcasts as native Android Auto lists: your subscriptions (chosen on the phone), their latest episodes,
 * and playback here in mg3Yaz (sound only, so it works while driving and next to Maps).
 */
object Podcasts {
    data class Show(val feed: String, val title: String, val author: String, val image: String?)
    data class Episode(val feed: String, val title: String, val url: String, val date: String, val image: String?)

    // ---------- subscriptions ----------

    fun subscriptions(c: Context): List<Show> = try {
        val a = JSONArray(Prefs.sp(c).getString("pod_subs", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Show(o.getString("feed"), o.getString("title"), o.optString("author"), o.optString("image").ifBlank { null }) } }
    } catch (_: Exception) { emptyList() }

    private fun save(c: Context, list: List<Show>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("feed", it.feed).put("title", it.title).put("author", it.author).put("image", it.image ?: "")) }
        Prefs.sp(c).edit().putString("pod_subs", a.toString()).apply()
    }

    fun subscribe(c: Context, s: Show) { save(c, subscriptions(c).filter { it.feed != s.feed } + s) }
    fun unsubscribe(c: Context, feed: String) { save(c, subscriptions(c).filter { it.feed != feed }) }

    /** Searches the Apple Podcasts directory (free, no account). Network: call off the main thread. */
    fun search(term: String): List<Show> {
        val url = "https://itunes.apple.com/search?media=podcast&country=FR&limit=25&term=" + URLEncoder.encode(term, "UTF-8")
        val a = JSONObject(Net.getText(url)).optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val feed = o.optString("feedUrl").ifBlank { return@mapNotNull null }
            Show(feed, o.optString("collectionName"), o.optString("artistName"), o.optString("artworkUrl600").ifBlank { null })
        }
    }

    // ---------- episodes ----------

    private val cache = HashMap<String, Pair<Long, List<Episode>>>()

    private fun clean(s: String) = Html.fromHtml(s.replace("<![CDATA[", "").replace("]]>", ""), Html.FROM_HTML_MODE_LEGACY).toString().trim()

    /** Latest episodes of a show (kept 30 minutes). Network: call off the main thread. */
    fun episodes(feed: String): List<Episode> {
        synchronized(cache) { cache[feed] }?.let { (at, list) -> if (System.currentTimeMillis() - at < 30 * 60_000) return list }
        val xml = Net.getText(feed)
        val showImage = Regex("<itunes:image[^>]*href=\"([^\"]+)\"").find(xml.substringBefore("<item"))?.groupValues?.get(1)
        val items = Regex("<item[\\s>].*?</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml).take(40).mapNotNull { m ->
            val it = m.value
            val url = Regex("<enclosure[^>]*url=\"([^\"]+)\"").find(it)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return@mapNotNull null
            val title = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(it)?.groupValues?.get(1)?.let(::clean) ?: "Épisode"
            val date = Regex("<pubDate>(.*?)</pubDate>").find(it)?.groupValues?.get(1)?.let { d -> d.split(" ").take(4).joinToString(" ") } ?: ""
            val img = Regex("<itunes:image[^>]*href=\"([^\"]+)\"").find(it)?.groupValues?.get(1) ?: showImage
            Episode(feed, title, url, date, img)
        }.toList()
        synchronized(cache) { cache[feed] = System.currentTimeMillis() to items }
        return items
    }

    fun findEpisode(feed: String, url: String): Episode? = synchronized(cache) { cache[feed] }?.second?.firstOrNull { it.url == url }
}

/** Plays podcast episodes (ExoPlayer), remembers where each one stopped, and tells CarMedia what plays. */
object PodcastPlayer {
    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var appContext: Context? = null
    var current: Podcasts.Episode? = null
        private set
    var showTitle: String = ""
        private set
    val active get() = current != null
    val isPlaying get() = player?.isPlaying == true

    private val saver = object : Runnable {
        override fun run() { savePosition(); main.postDelayed(this, 10_000) }
    }

    private fun player(c: Context): ExoPlayer {
        appContext = c.applicationContext
        return player ?: ExoPlayer.Builder(c.applicationContext).build().also { p ->
            p.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) savePosition(); CarMedia.refresh() }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) { current?.let { pos(it.url, 0) }; CarMedia.refresh() }
                }
                override fun onPlayerError(error: PlaybackException) { CarMedia.refresh() }
            })
            player = p
        }
    }

    private fun pos(url: String, ms: Long) { appContext?.let { Prefs.sp(it).edit().putLong("pod_pos:$url", ms).apply() } }
    fun savedPosition(c: Context, url: String) = Prefs.sp(c).getLong("pod_pos:$url", 0L)

    private fun savePosition() {
        val p = player ?: return
        val e = current ?: return
        if (p.duration > 0 && p.currentPosition > p.duration - 30_000) pos(e.url, 0) else pos(e.url, p.currentPosition)
    }

    fun play(c: Context, e: Podcasts.Episode, show: String) {
        CarController.ui?.mediaPlayPause(false) // the web page stops: one sound at a time
        savePosition()
        val p = player(c)
        current = e; showTitle = show
        p.setMediaItem(MediaItem.fromUri(e.url), savedPosition(c, e.url))
        p.prepare(); p.play()
        Prefs.sp(c).edit().putString("pod_last", JSONObject().put("feed", e.feed).put("title", e.title).put("url", e.url).put("date", e.date).put("image", e.image ?: "").put("show", show).toString()).apply()
        main.removeCallbacks(saver); main.postDelayed(saver, 10_000)
        CarMedia.refresh()
    }

    /** The last episode you listened to, to pick it up again. */
    fun last(c: Context): Pair<Podcasts.Episode, String>? = try {
        val o = JSONObject(Prefs.sp(c).getString("pod_last", null) ?: return null)
        Podcasts.Episode(o.getString("feed"), o.getString("title"), o.getString("url"), o.optString("date"), o.optString("image").ifBlank { null }) to o.optString("show")
    } catch (_: Exception) { null }

    fun playPause() { val p = player ?: return; if (p.isPlaying) p.pause() else p.play() }
    fun pause() { player?.pause() }
    fun play() { player?.play() }
    fun skip(forward: Boolean) { val p = player ?: return; p.seekTo((p.currentPosition + if (forward) 30_000 else -10_000).coerceAtLeast(0)) }

    /** Stop the podcast for good (e.g. a web video starts). */
    fun stop() {
        savePosition()
        player?.pause()
        current = null
        main.removeCallbacks(saver)
        CarMedia.refresh()
    }
}
