package app.layby

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

object Prefs {
    fun sp(c: Context): SharedPreferences = c.getSharedPreferences("carhub", Context.MODE_PRIVATE)

    /** The "La riposte" video Yaz asked to be rid of (Jojo le punk…): its YouTube id, matched below. */
    private const val RIPOSTE_VIDEO_ID = "UaR504KN0mI"

    /**
     * Clean-up run at every start (car and phone). Yaz was stuck with "La riposte" relaunching at every car
     * session: the resume pointer had latched onto that video, and resuming it re-saved it, so it could never
     * clear itself. We drop it here — before the resume reads it — so the session resumes whatever he genuinely
     * plays last instead, and we drop any "La riposte" subscription, saved episode and saved position. Runs
     * every time (no one-time flag): cheap, and it can't get stuck again. It only touches "La riposte"; any
     * other last media is left alone.
     */
    fun migrate(c: Context) {
        val sp = sp(c)
        val ed = sp.edit(); var changed = false
        // Forget the resume pointer if it points at the "La riposte" video.
        val lm = sp.getString("last_media", null)
        if (lm != null && (lm.contains(RIPOSTE_VIDEO_ID) || lm.contains("riposte", true))) {
            ed.remove("last_media"); lastMediaCache = ""; changed = true
        }
        // Drop a "La riposte" podcast subscription, if there is one.
        runCatching {
            val a = JSONArray(sp.getString("pod_subs", "[]"))
            val kept = JSONArray()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (!o.optString("title").contains("riposte", true)) kept.put(o)
            }
            if (kept.length() != a.length()) { ed.putString("pod_subs", kept.toString()); changed = true }
        }
        // Drop the last-played episode and its saved position if it was "La riposte".
        runCatching {
            val o = JSONObject(sp.getString("pod_last", "") ?: "")
            if (o.optString("title").contains("riposte", true) || o.optString("show").contains("riposte", true)) {
                ed.remove("pod_last")
                o.optString("url").takeIf { it.isNotBlank() }?.let { ed.remove("pod_pos:$it") }
                changed = true
            }
        }
        if (changed) ed.apply()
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
