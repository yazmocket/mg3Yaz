package app.layby

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

object Prefs {
    fun sp(c: Context): SharedPreferences = c.getSharedPreferences("carhub", Context.MODE_PRIVATE)

    /**
     * One-time clean-up, run once per install. Yaz was stuck with the podcast "La riposte" (Jojo le punk…)
     * relaunching at every car session: the resume pointer had latched onto it. We forget that stuck pointer
     * so the next session resumes whatever he genuinely plays last, and we drop any "La riposte" subscription,
     * saved episode and saved position he asked to remove. Harmless to run again (gated by a flag).
     */
    fun migrate(c: Context) {
        val sp = sp(c)
        if (sp.getBoolean("forget_riposte_1", false)) return
        val ed = sp.edit()
        ed.remove("last_media")              // the auto-relaunch latched on the "La riposte" video: forget it
        lastMediaCache = ""
        // Drop a "La riposte" podcast subscription, if there is one.
        runCatching {
            val a = JSONArray(sp.getString("pod_subs", "[]"))
            val kept = JSONArray()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (!o.optString("title").contains("riposte", true)) kept.put(o)
            }
            if (kept.length() != a.length()) ed.putString("pod_subs", kept.toString())
        }
        // Drop the last-played episode and its saved position if it was "La riposte".
        runCatching {
            val o = JSONObject(sp.getString("pod_last", "") ?: "")
            if (o.optString("title").contains("riposte", true) || o.optString("show").contains("riposte", true)) {
                ed.remove("pod_last")
                o.optString("url").takeIf { it.isNotBlank() }?.let { ed.remove("pod_pos:$it") }
            }
        }
        ed.putBoolean("forget_riposte_1", true).apply()
    }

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
