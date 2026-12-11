package app.layby

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

object Prefs {
    fun sp(c: Context): SharedPreferences = c.getSharedPreferences("carhub", Context.MODE_PRIVATE)

    /** Car screen zoom, 0.6 – 1.5. Lower = more content fits on the screen. */
    fun carScale(c: Context): Float = sp(c).getFloat("scale", 1f)
    fun setCarScale(c: Context, v: Float) = sp(c).edit().putFloat("scale", v.coerceIn(0.6f, 1.5f)).apply()

    /**
     * The last thing that was being listened to, so a new car session picks it up by itself.
     * type: "pod" (the last podcast, resumed at its saved position) or "web" (the page's url, e.g. the
     * YouTube video). Written only when it changes.
     */
    private var lastMediaCache = ""
    fun setLastMedia(c: Context, type: String, url: String = "") {
        val key = "$type|$url"
        if (key == lastMediaCache) return
        lastMediaCache = key
        sp(c).edit().putString("last_media", JSONObject().put("type", type).put("url", url).toString()).apply()
    }
    /** (type, url) of the last media, or null. */
    fun lastMedia(c: Context): Pair<String, String>? = try {
        val o = JSONObject(sp(c).getString("last_media", null) ?: return null)
        o.getString("type") to o.optString("url")
    } catch (_: Exception) { null }
}
