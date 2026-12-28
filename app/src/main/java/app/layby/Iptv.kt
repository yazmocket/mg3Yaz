package app.layby

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONArray
import java.io.File
import java.net.URLEncoder

/**
 * Télé (IPTV) built into CockpitYaz: Yaz's own source (an M3U link and/or an Xtream account, set on the phone in
 * Réglages CockpitYaz → Télé), the channels as native lists on the car, the picture on the car screen when
 * stopped and the sound only while driving. Same parser as the Voyage TV tablet app.
 */
object Iptv {
    data class Channel(val name: String, val url: String, val group: String, val logo: String?)

    fun m3u(c: Context) = Prefs.sp(c).getString("iptv_m3u", "")!!.trim()
    fun server(c: Context) = Prefs.sp(c).getString("iptv_xt_server", "")!!.trim()
    fun user(c: Context) = Prefs.sp(c).getString("iptv_xt_user", "")!!.trim()
    fun pass(c: Context) = Prefs.sp(c).getString("iptv_xt_pass", "")!!.trim()
    fun set(c: Context, key: String, v: String) { Prefs.sp(c).edit().putString(key, v.trim()).apply(); memory = null }
    fun configured(c: Context) = m3u(c).isNotBlank() || (server(c).isNotBlank() && user(c).isNotBlank())

    @Volatile private var memory: List<Channel>? = null
    private fun cacheFile(c: Context) = File(c.filesDir, "iptv_channels.tsv")

    /** The channels: from memory, else the copy on the phone, else downloaded. Network: call off the main thread. */
    fun channels(c: Context, refresh: Boolean = false): List<Channel> {
        if (!refresh) memory?.let { return it }
        if (!refresh) cached(c).takeIf { it.isNotEmpty() }?.let { memory = it; return it }
        return load(c).also { memory = it }
    }

    /** Channels already known (memory or the phone's copy), never from the network: safe on the main thread. */
    fun known(c: Context): List<Channel> = memory ?: cached(c).also { if (it.isNotEmpty()) memory = it }

    fun groups(c: Context): List<String> = channels(c).map { it.group }.distinct()

    private fun load(c: Context): List<Channel> {
        val out = ArrayList<Channel>()
        val errors = ArrayList<String>()
        if (m3u(c).isNotBlank()) try { out += parseM3u(Net.getText(m3u(c))) } catch (e: Exception) { errors += "M3U : ${e.message}" }
        if (server(c).isNotBlank() && user(c).isNotBlank()) try { out += xtream(c) } catch (e: Exception) { errors += "Xtream : ${e.message}" }
        if (out.isEmpty()) {
            cached(c).takeIf { it.isNotEmpty() }?.let { return it }
            throw Exception(errors.joinToString("\n").ifBlank { "Aucune chaîne trouvée" })
        }
        save(c, out)
        return out
    }

    private fun cached(c: Context): List<Channel> = try {
        cacheFile(c).readLines().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 4) null else Channel(f[0], f[1], f[2], f[3].ifBlank { null })
        }
    } catch (_: Exception) { emptyList() }

    private fun save(c: Context, list: List<Channel>) {
        fun clean(v: String?) = (v ?: "").replace('\t', ' ').replace('\n', ' ')
        try { cacheFile(c).writeText(list.joinToString("\n") { "${clean(it.name)}\t${clean(it.url)}\t${clean(it.group)}\t${clean(it.logo)}" }) } catch (_: Exception) {}
    }

    private val attr = Regex("""([\w-]+)="([^"]*)"""")

    fun parseM3u(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var name: String? = null
        var group = ""
        var logo: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val attrs = attr.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    name = line.substringAfterLast(',').trim().ifBlank { attrs["tvg-name"] ?: "Chaîne" }
                    group = attrs["group-title"] ?: ""
                    logo = attrs["tvg-logo"]?.ifBlank { null }
                }
                line.startsWith("#EXTGRP", ignoreCase = true) -> group = line.substringAfter(':').trim()
                line.isEmpty() || line.startsWith("#") -> {}
                else -> {
                    out += Channel(name ?: line.substringAfterLast('/'), line, group.ifBlank { "Autres" }, logo)
                    name = null; group = ""; logo = null
                }
            }
        }
        return out
    }

    private fun xtream(c: Context): List<Channel> {
        val s = server(c).let { if (it.startsWith("http")) it.trimEnd('/') else "http://${it.trimEnd('/')}" }
        val u = URLEncoder.encode(user(c), "UTF-8")
        val p = URLEncoder.encode(pass(c), "UTF-8")
        val api = "$s/player_api.php?username=$u&password=$p"
        val cats = HashMap<String, String>()
        try {
            val a = JSONArray(Net.getText("$api&action=get_live_categories"))
            for (i in 0 until a.length()) a.getJSONObject(i).let { cats[it.optString("category_id")] = it.optString("category_name") }
        } catch (_: Exception) {}
        val text = Net.getText("$api&action=get_live_streams")
        if (!text.trimStart().startsWith("[")) throw Exception("identifiants refusés ou serveur incorrect")
        val a = JSONArray(text)
        val out = ArrayList<Channel>(a.length())
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val id = o.optString("stream_id")
            if (id.isBlank()) continue
            out += Channel(o.optString("name").ifBlank { "Chaîne $id" }, "$s/live/${user(c)}/${pass(c)}/$id.m3u8",
                cats[o.optString("category_id")] ?: "Autres", o.optString("stream_icon").ifBlank { null })
        }
        return out
    }
}

/** Plays one TV channel (sound always; the picture goes to the car screen's TV layer when it's shown). */
object IptvPlayer {
    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var appContext: Context? = null
    var current: Iptv.Channel? = null
        private set
    var error: String? = null
        private set
    val active get() = current != null
    val isPlaying get() = player?.isPlaying == true
    /** Told when what plays changes (car screen, media card). */
    val listeners = mutableListOf<() -> Unit>()
    private fun changed() = main.post { listeners.toList().forEach { it() }; CarMedia.refresh() }

    private fun player(c: Context): ExoPlayer {
        appContext = c.applicationContext
        return player ?: ExoPlayer.Builder(c.applicationContext).build().also { p ->
            p.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) error = null; changed() }
                override fun onPlayerError(e: PlaybackException) {
                    error = "Chaîne indisponible (${e.errorCodeName.removePrefix("ERROR_CODE_").lowercase()})"
                    DebugLog.log("Télé: ${current?.name}: ${e.errorCodeName} ${e.message}")
                    changed()
                }
            })
            player = p
        }
    }

    fun attach(view: TextureView?) { player?.setVideoTextureView(view) }

    /** Plays [ch]; stops the podcast so only one sound plays. */
    fun play(c: Context, ch: Iptv.Channel) {
        PodcastPlayer.stop()
        current = ch; error = null
        Prefs.sp(c).edit().putString("iptv_last", ch.url).apply()
        val p = player(c)
        p.setMediaItem(MediaItem.Builder().setUri(ch.url).setMediaMetadata(
            androidx.media3.common.MediaMetadata.Builder().setTitle(ch.name).setArtist(ch.group).build()).build())
        p.prepare(); p.play()
        changed()
    }

    fun play() { player?.play() }
    fun pause() { player?.pause() }
    fun playPause() { player?.let { if (it.isPlaying) it.pause() else it.play() } }

    /** Next / previous channel in the same group. */
    fun skip(forward: Boolean) {
        val c = appContext ?: return
        val cur = current ?: return
        val list = Iptv.known(c).filter { it.group == cur.group }
        val i = list.indexOfFirst { it.url == cur.url }
        if (list.isEmpty()) return
        play(c, list[((if (i < 0) 0 else i) + (if (forward) 1 else -1) + list.size) % list.size])
    }

    fun stop() {
        if (current == null) return
        player?.stop(); player?.clearMediaItems()
        current = null
        changed()
    }

    /** The last channel watched, if it's still in the list (for "Reprendre"). */
    fun last(c: Context): Iptv.Channel? {
        val url = Prefs.sp(c).getString("iptv_last", null) ?: return null
        return Iptv.known(c).firstOrNull { it.url == url }
    }
}
