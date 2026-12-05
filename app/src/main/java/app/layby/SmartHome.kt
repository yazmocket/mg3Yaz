package app.layby

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * "Maison" buttons on the car: Home Assistant scenes/scripts/automations, and Tuya "Tap-to-Run" scenes
 * (Tuya cloud project: Access ID + Secret + data center + home ID, set in mg3Yaz settings on the phone).
 * Every call here does network work: run it on a background thread (Net.io).
 */
object SmartHome {
    /** id is "ha:<entity_id>" or "tuya:<scene_id>". */
    data class Scene(val id: String, val name: String) {
        val emoji: String get() = when {
            id.startsWith("ha:script.") -> "⚡"
            id.startsWith("ha:automation.") -> "🔁"
            else -> "🏠"
        }
    }

    // ---------- settings ----------
    private fun sp(c: Context) = Prefs.sp(c)
    fun haUrl(c: Context) = sp(c).getString("ha_url", "")!!.trim().trimEnd('/')
    fun haToken(c: Context) = sp(c).getString("ha_token", "")!!.trim()
    fun tuyaId(c: Context) = sp(c).getString("tuya_id", "")!!.trim()
    fun tuyaSecret(c: Context) = sp(c).getString("tuya_secret", "")!!.trim()
    fun tuyaHome(c: Context) = sp(c).getString("tuya_home", "")!!.trim()
    fun tuyaEndpoint(c: Context) = sp(c).getString("tuya_endpoint", "https://openapi.tuyaeu.com")!!.trim().trimEnd('/')
    fun set(c: Context, key: String, value: String) = sp(c).edit().putString(key, value.trim()).apply()

    fun hasHa(c: Context) = haUrl(c).isNotEmpty() && haToken(c).isNotEmpty()
    fun hasTuya(c: Context) = tuyaId(c).isNotEmpty() && tuyaSecret(c).isNotEmpty() && tuyaHome(c).isNotEmpty()
    fun configured(c: Context) = hasHa(c) || hasTuya(c)

    /** Scenes shown as big buttons on the screensaver (chosen on the phone), at most 6. */
    fun favourites(c: Context): List<Scene> = try {
        val a = JSONArray(sp(c).getString("home_favs", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Scene(o.getString("id"), o.getString("name")) } }
    } catch (_: Exception) { emptyList() }

    fun saveFavourites(c: Context, list: List<Scene>) {
        val a = JSONArray()
        list.take(6).forEach { a.put(JSONObject().put("id", it.id).put("name", it.name)) }
        sp(c).edit().putString("home_favs", a.toString()).apply()
    }

    // ---------- list & trigger ----------

    /** All scenes from every configured source. Throws with a readable message if nothing could be read. */
    fun list(c: Context): List<Scene> {
        val out = ArrayList<Scene>()
        val errors = ArrayList<String>()
        if (hasHa(c)) try { out += haList(c) } catch (e: Exception) { errors += "Home Assistant : ${e.message}" }
        if (hasTuya(c)) try { out += tuyaList(c) } catch (e: Exception) { errors += "Tuya : ${e.message}" }
        if (out.isEmpty() && errors.isNotEmpty()) throw Exception(errors.joinToString("\n"))
        return out.sortedBy { it.name.lowercase() }
    }

    fun trigger(c: Context, s: Scene) {
        when {
            s.id.startsWith("ha:") -> haTrigger(c, s.id.removePrefix("ha:"))
            s.id.startsWith("tuya:") -> tuyaTrigger(c, s.id.removePrefix("tuya:"))
        }
    }

    // ---------- Home Assistant (REST API, long-lived token) ----------

    private fun haList(c: Context): List<Scene> {
        val a = JSONArray(http("GET", haUrl(c) + "/api/states", null, mapOf("Authorization" to "Bearer ${haToken(c)}")))
        val out = ArrayList<Scene>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val id = o.optString("entity_id")
            if (!(id.startsWith("scene.") || id.startsWith("script.") || id.startsWith("automation."))) continue
            val name = o.optJSONObject("attributes")?.optString("friendly_name")?.ifBlank { null } ?: id
            out += Scene("ha:$id", name)
        }
        return out
    }

    private fun haTrigger(c: Context, entity: String) {
        val domain = entity.substringBefore('.')
        val service = if (domain == "automation") "trigger" else "turn_on"
        http("POST", haUrl(c) + "/api/services/$domain/$service", JSONObject().put("entity_id", entity).toString(),
            mapOf("Authorization" to "Bearer ${haToken(c)}", "Content-Type" to "application/json"))
    }

    // ---------- Tuya cloud (OpenAPI, HMAC-SHA256 signed requests) ----------

    private var tuyaToken: String? = null
    private var tuyaTokenUntil = 0L

    private fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun hmac(data: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        return mac.doFinal(data.toByteArray()).joinToString("") { "%02X".format(it) }
    }

    /** One signed Tuya call. path includes the query string (keys already sorted). */
    private fun tuya(c: Context, method: String, path: String, body: String = "", withToken: Boolean = true): JSONObject {
        val id = tuyaId(c); val secret = tuyaSecret(c)
        val token = if (withToken) tuyaAccessToken(c) else ""
        val t = System.currentTimeMillis().toString()
        val nonce = UUID.randomUUID().toString()
        val stringToSign = "$method\n${sha256Hex(body)}\n\n$path"
        val sign = hmac(id + token + t + nonce + stringToSign, secret)
        val headers = mutableMapOf("client_id" to id, "sign" to sign, "t" to t, "nonce" to nonce, "sign_method" to "HMAC-SHA256")
        if (withToken) headers["access_token"] = token
        if (body.isNotEmpty()) headers["Content-Type"] = "application/json"
        val o = JSONObject(http(method, tuyaEndpoint(c) + path, body.ifEmpty { null }, headers))
        if (!o.optBoolean("success")) throw Exception(o.optString("msg", "refusé") + " (" + o.optInt("code") + ")")
        return o
    }

    private fun tuyaAccessToken(c: Context): String {
        tuyaToken?.let { if (System.currentTimeMillis() < tuyaTokenUntil) return it }
        val r = tuya(c, "GET", "/v1.0/token?grant_type=1", withToken = false).getJSONObject("result")
        val tok = r.getString("access_token")
        tuyaToken = tok
        tuyaTokenUntil = System.currentTimeMillis() + (r.optLong("expire_time", 3600) - 120) * 1000
        return tok
    }

    private fun tuyaList(c: Context): List<Scene> {
        val home = tuyaHome(c)
        val res = try {
            tuya(c, "GET", "/v1.1/homes/$home/scenes").opt("result")
        } catch (_: Exception) {
            tuya(c, "GET", "/v1.0/homes/$home/scenes").opt("result")
        }
        val arr: JSONArray = when (res) {
            is JSONArray -> res
            is JSONObject -> res.optJSONArray("list") ?: JSONArray()
            else -> JSONArray()
        }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val sid = o.optString("scene_id").ifBlank { o.optString("id") }
            Scene("tuya:$sid", o.optString("name").ifBlank { "Scène $sid" })
        }
    }

    private fun tuyaTrigger(c: Context, sceneId: String) {
        tuya(c, "POST", "/v1.0/homes/${tuyaHome(c)}/scenes/$sceneId/trigger")
    }

    // ---------- http ----------

    private fun http(method: String, url: String, body: String?, headers: Map<String, String>): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000; readTimeout = 12000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) { doOutput = true; outputStream.use { it.write(body.toByteArray()) } }
        }
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText() ?: ""
            if (code == 401 || code == 403) throw Exception("accès refusé, vérifie le jeton / les identifiants")
            if (code !in 200..299) throw Exception("erreur $code")
            return text
        } finally { conn.disconnect() }
    }
}
