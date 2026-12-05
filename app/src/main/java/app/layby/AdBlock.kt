package app.layby

import android.content.Context
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Optional ad and tracker blocking for the websites shown in mg3Yaz (off by default). Uses a public list of
 * known ad and tracking domains; requests to them are refused. Pages themselves are never blocked.
 */
object AdBlock {
    private const val KEY = "adblock_on"
    private const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val REFRESH_MS = 7L * 24 * 3600 * 1000

    @Volatile private var domains: Set<String> = emptySet()
    @Volatile var enabled = false; private set
    private val started = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lock = Any()

    fun count() = domains.size

    private fun file(c: Context) = File(c.filesDir, "adblock-hosts.txt")

    /** Called at start-up: loads the saved list if blocking is on, and refreshes it once a week. */
    fun init(c: Context) {
        val app = c.applicationContext
        enabled = Prefs.sp(app).getBoolean(KEY, false)
        // Once per app start (the phone screen and the car both call this; two downloads at once would clash).
        if (!enabled || started.getAndSet(true)) return
        Net.io.execute {
            loadSaved(app)
            val f = file(app)
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > REFRESH_MS) try { download(app) } catch (_: Exception) {}
        }
    }

    /** Switch on or off. Turning it on downloads the list if needed; done(ok) runs on the main thread. */
    fun setEnabled(c: Context, on: Boolean, done: (Boolean) -> Unit) {
        val app = c.applicationContext
        Prefs.sp(app).edit().putBoolean(KEY, on).apply()
        enabled = on
        if (!on) { domains = emptySet(); done(true); return }
        Net.io.execute {
            val ok = try { if (!file(app).exists()) download(app) else loadSaved(app); true } catch (_: Exception) { loadSaved(app); domains.isNotEmpty() }
            Net.main.post { done(ok) }
        }
    }

    private fun loadSaved(c: Context) = synchronized(lock) {
        val f = file(c)
        if (!f.exists()) return@synchronized
        val s = HashSet<String>(100_000)
        f.forEachLine { line -> parse(line)?.let { s += it } }
        domains = s
    }

    private fun download(c: Context) = synchronized(lock) {
        val conn = URL(LIST_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000; conn.readTimeout = 30_000
        val tmp = File(c.filesDir, "adblock-hosts.tmp")
        val s = HashSet<String>(100_000)
        conn.inputStream.bufferedReader().useLines { lines ->
            tmp.bufferedWriter().use { w -> lines.forEach { l -> parse(l)?.let { d -> s += d; w.write(d); w.newLine() } } }
        }
        conn.disconnect()
        if (s.size < 1000) throw java.io.IOException("list too small")
        if (!tmp.renameTo(file(c))) throw java.io.IOException("couldn't save the list")
        domains = s
    }

    /** "0.0.0.0 ads.example.com" (hosts format) or a bare domain → the domain. */
    private fun parse(line: String): String? {
        val t = line.substringBefore('#').trim()
        if (t.isEmpty()) return null
        val parts = t.split(Regex("\\s+"))
        val d = (if (parts.size >= 2) parts[1] else parts[0]).lowercase()
        if (d == "localhost" || d.endsWith(".localdomain") || d == "0.0.0.0" || !d.contains('.')) return null
        return d
    }

    /** True if this host or one of its parent domains is on the list. */
    fun blocks(host: String?): Boolean {
        if (!enabled || host == null) return false
        val set = domains
        if (set.isEmpty()) return false
        var h = host.lowercase()
        while (true) {
            if (h in set) return true
            val i = h.indexOf('.')
            if (i < 0 || h.indexOf('.', i + 1) < 0) return false
            h = h.substring(i + 1)
        }
    }

    fun emptyResponse() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
}
