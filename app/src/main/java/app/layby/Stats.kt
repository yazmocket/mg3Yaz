package app.layby

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import app.layby.tv.TvRepo

/**
 * Anonymous usage statistics (on by default, one switch to turn off; see docs/PRIVACY.md).
 *
 * What is sent: which features and which built-in services are opened, car sessions and their length,
 * a daily "active" ping, crashes, mg3Yaz and Android version, phone model and the phone's language setting.
 * Never: web addresses, titles, playlists or TV sources, sign-ins, what you type, or location.
 * Websites you added yourself are only counted as "custom".
 *
 * Each install has a random ID made up by mg3Yaz (not tied to the phone or to you), so users can be
 * counted. Events go to PostHog's EU servers as anonymous events (no person profiles), and the project is
 * set to discard IP addresses. Nothing is sent before the first-launch notice has been shown.
 */
object Stats {
    private const val KEY = "phc_npQaz9RME2NHohixUj8GjXBMkff3pFCrHx3gfbFW63y9"
    private const val URL_BATCH = "https://eu.i.posthog.com/batch/"
    private const val MAX_QUEUE = 300

    private fun prefs(c: Context) = c.getSharedPreferences("stats", Context.MODE_PRIVATE)

    /** The user's choice: on unless turned off. */
    fun isOn(c: Context) = false // mg3Yaz: never sends anything
    fun setOn(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).apply()
        if (!on) prefs(c).edit().remove("queue").apply() // drop anything not yet sent
    }

    /** The first-launch notice has been shown (only then is anything sent). */
    fun noticeShown(c: Context) = prefs(c).getBoolean("notice", false)
    fun setNoticeShown(c: Context) = prefs(c).edit().putBoolean("notice", true).apply()

    private fun active(c: Context) = isOn(c) && noticeShown(c)

    private fun id(c: Context): String {
        val p = prefs(c)
        return p.getString("id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("id", it).apply() }
    }

    /** Records one event. Cheap: it's queued and sent in small batches. */
    fun track(c: Context, event: String, props: Map<String, Any?> = emptyMap()) {
        val app = c.applicationContext
        if (!active(app)) return
        try {
            val p = JSONObject()
            props.forEach { (k, v) -> if (v != null) p.put(k, v) }
            p.put("\$process_person_profile", false) // anonymous event: no person profile
            p.put("\$geoip_disable", true)            // no location lookup
            p.put("\$lib", "layby-android")
            p.put("app_version", Updates.current(app))
            p.put("android", Build.VERSION.SDK_INT)
            p.put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            p.put("locale", Locale.getDefault().toLanguageTag())
            val e = JSONObject().put("event", event).put("distinct_id", id(app)).put("properties", p)
                .put("timestamp", java.time.Instant.now().toString())
            synchronized(this) {
                val q = queue(app)
                q.put(e)
                while (q.length() > MAX_QUEUE) q.remove(0)
                prefs(app).edit().putString("queue", q.toString()).apply()
                if (q.length() >= 15 || System.currentTimeMillis() - prefs(app).getLong("sent", 0) > 15 * 60_000) flush(app)
            }
        } catch (_: Exception) {}
    }

    /** One "active" event per day, with a few counts that show how mg3Yaz is set up. */
    fun daily(c: Context) {
        val app = c.applicationContext
        if (!active(app)) return
        val today = java.time.LocalDate.now().toString()
        if (prefs(app).getString("day", null) == today) return
        prefs(app).edit().putString("day", today).apply()
        track(app, "daily_active", mapOf(
            "services" to Sites.load(app).size,
            "tv_channels" to TvRepo.channels.size,
            "teams" to Follows.all(app).size,
            "phone_apps" to PhoneApps.chosen(app).size,
            "beta" to Updates.beta(app),
        ))
    }

    /** A built-in service's name, or "custom" for a website the user added (its address is never sent). */
    fun serviceName(url: String): String = Sites.catalogName(url) ?: "custom"

    private fun queue(c: Context) = try { JSONArray(prefs(c).getString("queue", "[]")) } catch (e: Exception) { JSONArray() }

    /** Sends what's queued, in the background. */
    fun flush(c: Context) {
        val app = c.applicationContext
        if (!active(app)) return
        val batch: JSONArray
        synchronized(this) {
            batch = queue(app)
            if (batch.length() == 0) return
            prefs(app).edit().remove("queue").putLong("sent", System.currentTimeMillis()).apply()
        }
        Net.io.execute {
            val ok = try {
                val con = URL(URL_BATCH).openConnection() as HttpURLConnection
                con.requestMethod = "POST"; con.doOutput = true
                con.connectTimeout = 10_000; con.readTimeout = 10_000
                con.setRequestProperty("Content-Type", "application/json")
                con.outputStream.use { it.write(JSONObject().put("api_key", KEY).put("batch", batch).toString().toByteArray()) }
                val code = con.responseCode; con.disconnect(); code in 200..299
            } catch (e: Exception) { false }
            if (!ok) synchronized(this) {
                // No signal (common in a car park): put them back for next time.
                val q = queue(app)
                for (i in 0 until batch.length()) q.put(batch.get(i))
                while (q.length() > MAX_QUEUE) q.remove(0)
                prefs(app).edit().putString("queue", q.toString()).apply()
            }
        }
    }
}
