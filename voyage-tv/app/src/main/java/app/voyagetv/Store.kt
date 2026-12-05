package app.voyagetv

import android.content.Context
import android.net.Uri

/** Everything the app remembers: sources, the videos folder, favourites, where each video was stopped. */
class Store(c: Context) {
    private val p = c.applicationContext.getSharedPreferences("voyage", Context.MODE_PRIVATE)

    var m3uUrl: String
        get() = p.getString("m3u", "") ?: ""
        set(v) = p.edit().putString("m3u", v.trim()).apply()
    var xtServer: String
        get() = p.getString("xt_server", "") ?: ""
        set(v) = p.edit().putString("xt_server", v.trim().trimEnd('/')).apply()
    var xtUser: String
        get() = p.getString("xt_user", "") ?: ""
        set(v) = p.edit().putString("xt_user", v.trim()).apply()
    var xtPass: String
        get() = p.getString("xt_pass", "") ?: ""
        set(v) = p.edit().putString("xt_pass", v.trim()).apply()

    var videoFolder: Uri?
        get() = p.getString("folder", null)?.let(Uri::parse)
        set(v) = p.edit().putString("folder", v?.toString()).apply()

    /** Optional code that protects the settings from little hands. */
    var pin: String
        get() = p.getString("pin", "") ?: ""
        set(v) = p.edit().putString("pin", v.trim()).apply()

    var lastTab: Int
        get() = p.getInt("tab", 0)
        set(v) = p.edit().putInt("tab", v).apply()

    fun hasTvSource() = m3uUrl.isNotBlank() || (xtServer.isNotBlank() && xtUser.isNotBlank())

    fun favourites(): Set<String> = p.getStringSet("favs", emptySet()) ?: emptySet()
    fun toggleFavourite(url: String) {
        val s = favourites().toMutableSet()
        if (!s.remove(url)) s += url
        p.edit().putStringSet("favs", s).apply()
    }

    fun position(key: String): Long = p.getLong("pos:$key", 0L)
    fun savePosition(key: String, ms: Long, durationMs: Long) {
        // Near the end counts as finished: start from the beginning next time.
        val v = if (durationMs > 0 && ms > durationMs - 15_000) 0L else ms
        p.edit().putLong("pos:$key", v).apply()
    }
}
