package app.layby

import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * YouTube as native lists on the car: search and your subscriptions, read from youtube.com with the
 * sign-in you made in mg3Yaz on the phone (same cookies). Choosing a video opens it in mg3Yaz:
 * the picture when stopped, only the sound while driving. Network: call off the main thread.
 */
object YouTubeData {
    data class Video(val id: String, val title: String, val channel: String, val length: String, val thumb: String?)

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun search(q: String) = videosFrom("https://www.youtube.com/results?hl=fr&gl=FR&search_query=" + URLEncoder.encode(q, "UTF-8"))
    fun subscriptions() = videosFrom("https://www.youtube.com/feed/subscriptions?hl=fr&gl=FR")
    fun home() = videosFrom("https://www.youtube.com/?hl=fr&gl=FR")

    fun watchUrl(id: String) = "https://m.youtube.com/watch?v=$id"

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Language", "fr-FR,fr;q=0.9")
        try { CookieManager.getInstance().getCookie("https://www.youtube.com")?.let { c.setRequestProperty("Cookie", it) } } catch (_: Exception) {}
        try { return c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    }

    private fun videosFrom(url: String): List<Video> {
        val html = get(url)
        val start = html.indexOf("ytInitialData = ").takeIf { it >= 0 }?.plus(16)
            ?: html.indexOf("ytInitialData\"] = ").takeIf { it >= 0 }?.plus(18)
            ?: return emptyList()
        val end = html.indexOf(";</script>", start).takeIf { it > 0 } ?: return emptyList()
        val data = try { JSONObject(html.substring(start, end)) } catch (_: Exception) { return emptyList() }
        val out = LinkedHashMap<String, Video>()
        collect(data, out, 0)
        return out.values.take(40)
    }

    private fun text(o: JSONObject?): String {
        if (o == null) return ""
        o.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
        o.optJSONArray("runs")?.let { r -> return (0 until r.length()).joinToString("") { r.getJSONObject(it).optString("text") } }
        o.optString("content").takeIf { it.isNotBlank() }?.let { return it }
        return ""
    }

    private fun thumb(o: JSONObject?): String? {
        val t = o?.optJSONArray("thumbnails") ?: o?.optJSONArray("sources") ?: return null
        return t.optJSONObject(t.length() - 1)?.optString("url")?.let { if (it.startsWith("//")) "https:$it" else it }
    }

    /** Walks the page data and keeps every video it finds (old "renderers" and the newer "lockup" format). */
    private fun collect(any: Any?, out: LinkedHashMap<String, Video>, depth: Int) {
        if (depth > 40 || out.size >= 40) return
        when (any) {
            is JSONObject -> {
                for (key in listOf("videoRenderer", "gridVideoRenderer", "compactVideoRenderer", "videoWithContextRenderer")) {
                    any.optJSONObject(key)?.let { v ->
                        val id = v.optString("videoId")
                        if (id.isNotBlank() && id !in out) out[id] = Video(id, text(v.optJSONObject("title")).ifBlank { text(v.optJSONObject("headline")) },
                            text(v.optJSONObject("ownerText")).ifBlank { text(v.optJSONObject("shortBylineText")) },
                            text(v.optJSONObject("lengthText")), thumb(v.optJSONObject("thumbnail")))
                    }
                }
                any.optJSONObject("lockupViewModel")?.let { l ->
                    val id = l.optString("contentId")
                    if (id.isNotBlank() && l.optString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO" && id !in out) {
                        val meta = l.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
                        val channel = meta?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
                            ?.optJSONObject(0)?.optJSONArray("metadataParts")?.optJSONObject(0)?.optJSONObject("text")?.optString("content") ?: ""
                        val img = l.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")?.optJSONObject("image")
                        out[id] = Video(id, meta?.optJSONObject("title")?.optString("content") ?: "", channel, "", thumb(img))
                    }
                }
                val keys = any.keys()
                while (keys.hasNext()) collect(any.opt(keys.next()), out, depth + 1)
            }
            is JSONArray -> for (i in 0 until any.length()) collect(any.opt(i), out, depth + 1)
        }
    }
}
