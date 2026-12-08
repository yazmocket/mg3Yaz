package app.layby

import android.content.Context
import android.webkit.WebView
import java.io.File

/**
 * YouTube as on a TV (youtube.com/tv, big tiles, sign-in with a code) plus TizenTube
 * (github.com/reisxd/TizenTube): no ads, SponsorBlock, speed control.
 * The script is downloaded from npm (jsDelivr) and kept on the phone, refreshed once a week.
 */
object TizenTube {
    const val URL = "https://www.youtube.com/tv"
    private const val SCRIPT_URL = "https://cdn.jsdelivr.net/npm/@foxreis/tizentube/dist/userScript.js"
    private const val WEEK = 7L * 24 * 3600 * 1000

    /** Looks like a Samsung TV browser, so YouTube keeps its TV version. */
    const val TV_UA =
        "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) 76.0.3809.146/6.0 TV Safari/537.36"

    fun isTv(url: String?): Boolean {
        val u = url ?: return false
        return Regex("^https?://(www\\.)?youtube\\.com/tv").containsMatchIn(u)
    }

    private fun file(c: Context) = File(c.filesDir, "tizentube.js")

    /** Downloads the script if it is missing or more than a week old; then calls [done] on the main thread. */
    fun ensure(c: Context, done: (() -> Unit)? = null) {
        val f = file(c)
        if (f.length() > 10_000 && System.currentTimeMillis() - f.lastModified() < WEEK) { done?.invoke(); return }
        Net.io.execute {
            runCatching {
                val js = Net.getText(SCRIPT_URL)
                DebugLog.log("TizenTube: downloaded ${js.length} chars")
                if (js.length > 10_000) { val tmp = File(f.path + ".tmp"); tmp.writeText(js); tmp.renameTo(f) }
            }.onFailure { DebugLog.log("TizenTube: download failed: $it") }
            Net.main.post { done?.invoke() }
        }
    }

    /** Adds the script to the YouTube TV page (once per page load). */
    fun inject(web: WebView) {
        if (!isTv(web.url)) return
        val f = file(web.context)
        DebugLog.log("TizenTube: page ${web.url}, script ${f.length()} bytes")
        if (f.length() < 10_000) { ensure(web.context) { if (file(web.context).length() >= 10_000) inject(web) }; return }
        val js = runCatching { f.readText() }.getOrNull() ?: return
        web.evaluateJavascript("(function(){if(window.__mg3tt)return 'deja';window.__mg3tt=1;try{if(window.trustedTypes&&trustedTypes.createPolicy&&!trustedTypes.defaultPolicy){try{trustedTypes.createPolicy('default',{createHTML:function(x){return x},createScript:function(x){return x},createScriptURL:function(x){return x}})}catch(e){}}\n$js\n;return 'ok'}catch(e){return 'erreur '+e}})()") { r ->
            DebugLog.log("TizenTube inject on ${web.url}: $r")
        }
    }
}
