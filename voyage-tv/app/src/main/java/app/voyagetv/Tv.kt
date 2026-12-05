package app.voyagetv

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.net.URLEncoder

data class Channel(val name: String, val url: String, val group: String, val logo: String?)

/** Loads the live channels from an M3U playlist and/or an Xtream account, with an offline copy of the list. */
object Tv {
    private fun cacheFile(c: Context) = File(c.filesDir, "channels.tsv")

    fun load(c: Context, s: Store): List<Channel> {
        val out = ArrayList<Channel>()
        val errors = ArrayList<String>()
        if (s.m3uUrl.isNotBlank()) try { out += parseM3u(Net.getText(s.m3uUrl)) } catch (e: Exception) { errors += "M3U : ${e.message}" }
        if (s.xtServer.isNotBlank() && s.xtUser.isNotBlank()) try { out += xtream(s) } catch (e: Exception) { errors += "Xtream : ${e.message}" }
        if (out.isEmpty()) {
            val cached = cached(c)
            if (cached.isNotEmpty()) return cached
            throw Exception(errors.joinToString("\n").ifBlank { "Aucune chaîne trouvée" })
        }
        save(c, out)
        return out
    }

    fun cached(c: Context): List<Channel> = try {
        cacheFile(c).readLines().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 4) null else Channel(f[0], f[1], f[2], f[3].ifBlank { null })
        }
    } catch (_: Exception) { emptyList() }

    private fun save(c: Context, list: List<Channel>) {
        fun clean(v: String?) = (v ?: "").replace('\t', ' ').replace('\n', ' ')
        try {
            cacheFile(c).writeText(list.joinToString("\n") { "${clean(it.name)}\t${clean(it.url)}\t${clean(it.group)}\t${clean(it.logo)}" })
        } catch (_: Exception) {}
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

    private fun xtream(s: Store): List<Channel> {
        val server = if (s.xtServer.startsWith("http")) s.xtServer else "http://${s.xtServer}"
        val u = URLEncoder.encode(s.xtUser, "UTF-8")
        val p = URLEncoder.encode(s.xtPass, "UTF-8")
        val api = "$server/player_api.php?username=$u&password=$p"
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
            out += Channel(
                name = o.optString("name").ifBlank { "Chaîne $id" },
                url = "$server/live/${s.xtUser}/${s.xtPass}/$id.m3u8",
                group = cats[o.optString("category_id")] ?: "Autres",
                logo = o.optString("stream_icon").ifBlank { null }
            )
        }
        return out
    }
}
