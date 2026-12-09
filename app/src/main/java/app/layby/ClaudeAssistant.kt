package app.layby

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Claude, built into CockpitYaz: you speak, Claude answers out loud and can act on the car screen — open a
 * service, play, pause or skip, resume a podcast, run a home scene, start a route in Maps, search YouTube.
 * It knows the moment: time, place, weather, whether the car is moving, what plays.
 * Uses Yaz's own Anthropic API key (Réglages CockpitYaz → Claude), kept on the phone only, with a 1 $ cap.
 */
object ClaudeAssistant {
    private const val MODEL = "claude-haiku-5-5"

    fun key(c: Context) = Prefs.sp(c).getString("claude_key", "")!!.trim()
    fun setKey(c: Context, k: String) = Prefs.sp(c).edit().putString("claude_key", k.trim()).apply()
    fun hasKey(c: Context) = key(c).isNotEmpty()

    // ---------- spending cap ----------
    // Counted from each answer's token usage, at Haiku 5.5 list prices ($0.10 in / $0.50 out per million).
    // The cap is 1 US dollar, a little under 1 euro: past it, the Claude tile turns grey.
    const val LIMIT_USD = 1.0
    fun spentUsd(c: Context) = Prefs.sp(c).getFloat("claude_spent", 0f).toDouble()
    fun blocked(c: Context) = spentUsd(c) >= LIMIT_USD
    fun resetSpent(c: Context) = Prefs.sp(c).edit().putFloat("claude_spent", 0f).apply()
    private fun addSpent(c: Context, usd: Double) = Prefs.sp(c).edit().putFloat("claude_spent", (spentUsd(c) + usd).toFloat()).apply()

    /** The conversation so far (questions and final answers), while the car screen is open. */
    val history = mutableListOf<Pair<String, String>>()

    // ---------- what Claude can do on the car ----------

    /** Runs one action asked by Claude and says what happened (called off the main thread). */
    fun interface Actions { fun run(name: String, input: JSONObject): String }

    private fun tool(name: String, description: String, props: JSONObject, required: List<String> = emptyList()) =
        JSONObject().put("name", name).put("description", description)
            .put("input_schema", JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(required)))

    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun choice(desc: String, vararg values: String) = JSONObject().put("type", "string").put("description", desc).put("enum", JSONArray(values.toList()))

    private val TOOLS = JSONArray()
        .put(tool("ouvrir", "Ouvre quelque chose sur l'écran de la voiture : l'accueil, YouTube, Deezer, les podcasts, l'écran du téléphone, la maison, ou un des services de Yaz par son nom (TikTok…). À l'arrêt la vidéo s'affiche, en roulant seul le son joue.",
            JSONObject().put("cible", str("accueil, youtube, deezer, podcasts, telephone, maison, ou le nom d'un service")), listOf("cible")))
        .put(tool("lecture", "Commande ce qui joue (vidéo, podcast ou Deezer).",
            JSONObject().put("action", choice("Ce qu'il faut faire", "lecture", "pause", "suivant", "precedent", "son_seul", "video")), listOf("action")))
        .put(tool("podcast", "Lance un podcast : reprend le dernier écouté, ou le dernier épisode d'une émission à laquelle Yaz est abonné.",
            JSONObject().put("emission", str("Nom de l'émission, vide pour reprendre le dernier épisode écouté"))))
        .put(tool("youtube", "Cherche sur YouTube (version TV) et affiche les résultats.",
            JSONObject().put("recherche", str("Ce qu'il faut chercher")), listOf("recherche")))
        .put(tool("maison", "Lance une scène de la maison (Home Assistant ou Tuya), par exemple ouvrir le portail ou allumer le salon.",
            JSONObject().put("scene", str("Nom de la scène")), listOf("scene")))
        .put(tool("itineraire", "Lance la navigation dans Google Maps vers une destination.",
            JSONObject().put("destination", str("Adresse, lieu ou commerce")), listOf("destination")))
        .put(tool("phrase_zen", "Donne une nouvelle phrase zen de développement personnel et l'affiche sur l'accueil.", JSONObject()))
        // Search on the web (Anthropic's server tool): opening hours, a shop, a cinema's showtimes, news…
        .put(JSONObject().put("type", "web_search_20260318").put("name", "web_search").put("max_uses", 3))

    private fun system(c: Context): String {
        val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.FRANCE).format(Date())
        val ck = Cockpit
        val sites = Sites.load(c).joinToString(", ") { it.name }
        val pods = Podcasts.subscriptions(c).joinToString(", ") { it.title }.ifBlank { "aucune" }
        val scenes = SmartHome.favourites(c).joinToString(", ") { it.name }.ifBlank { "aucune en favori" }
        return """Tu es Claude, intégré à CockpitYaz, l'appli Android Auto de Yaz dans sa MG3 Hybride. Tu parles à Yaz à voix haute pendant qu'il conduit.
Maintenant : $now. Lieu : ${ck.place ?: "inconnu"}. Météo : ${ck.weather ?: "inconnue"}.
La voiture ${if (ck.driving) "roule" else "est à l'arrêt"}${CarController.lastSpeed?.let { ", à ${Math.round(it * 3.6)} km/h" } ?: ""}.${CarController.energyPercent?.let { " Réservoir ou batterie : ${Math.round(it)} %." } ?: ""}${CarController.rangeMeters?.let { " Autonomie : ${Math.round(it / 1000)} km." } ?: ""}${CarController.odometerMeters?.let { " Compteur : ${Math.round(it / 1000)} km." } ?: ""}
${ck.nowPlaying?.let { "En cours de lecture : $it." } ?: "Rien ne joue."}
Services sur l'écran : $sites. Podcasts suivis : $pods. Scènes maison favorites : $scenes.
Règles :
- Réponds en français, à l'oral : 1 à 3 phrases courtes, sans listes, sans markdown, sans emoji.
- Quand Yaz demande d'ouvrir, lancer, mettre, couper, passer, aller quelque part ou piloter la maison, utilise l'outil adapté, puis confirme en une phrase très courte.
- En roulant, l'image est toujours cachée et seul le son joue : ne propose jamais de regarder une vidéo en roulant.
- Tu as Internet avec l'outil web_search : pour des horaires (magasin, cinéma, séances), un commerce, un lieu, l'actualité ou tout ce que tu ne sais pas, cherche sur le web (avec la ville où est Yaz si c'est près de lui), puis réponds en une ou deux phrases. Ne lis jamais de liens ni de sources à voix haute.
- Si la demande est floue, pose une seule question courte.
- Tu peux être chaleureux et un peu zen, sans faire de longs discours."""
    }

    /**
     * Asks Claude, letting it use the actions above; returns what to say. Network: call off the main thread.
     * Throws with a readable message.
     */
    fun ask(c: Context, question: String, actions: Actions): String {
        if (blocked(c)) throw Exception("Limite d'1 $ atteinte : Claude est en pause. Tu peux la remettre à zéro dans Réglages CockpitYaz.")
        val msgs = JSONArray()
        history.takeLast(12).forEach { (role, text) -> msgs.put(JSONObject().put("role", role).put("content", text)) }
        msgs.put(JSONObject().put("role", "user").put("content", question))
        val sys = system(c)
        var acted = false
        var container: String? = null
        repeat(6) {
            // Haiku 5.5 thinks by default: low effort keeps answers quick, and the room left for its thinking
            // means the spoken answer is never cut off.
            val json = call(c, JSONObject().put("model", MODEL).put("max_tokens", 2000).put("system", sys)
                .put("output_config", JSONObject().put("effort", "low"))
                .put("tools", TOOLS).put("messages", msgs).apply { container?.let { put("container", it) } })
            json.optJSONObject("container")?.optString("id")?.takeIf { it.isNotEmpty() }?.let { container = it }
            val content = json.optJSONArray("content") ?: JSONArray()
            val text = (0 until content.length()).mapNotNull { content.optJSONObject(it)?.takeIf { b -> b.optString("type") == "text" }?.optString("text") }
                .joinToString("").replace(Regex("\\s+"), " ").trim()
            val uses = (0 until content.length()).mapNotNull { content.optJSONObject(it)?.takeIf { b -> b.optString("type") == "tool_use" } }
            val stop = json.optString("stop_reason")
            if (stop == "pause_turn") {
                // The web search is still going on the server: send the turn back unchanged so it carries on.
                msgs.put(JSONObject().put("role", "assistant").put("content", content))
                return@repeat
            }
            if (stop != "tool_use" || uses.isEmpty()) {
                // Never "done" when nothing was done: an empty answer is an error unless an action ran.
                if (text.isBlank()) when {
                    stop == "refusal" -> throw Exception("Claude ne peut pas répondre à ça.")
                    !acted -> throw Exception("Claude n'a pas pu répondre, réessaie plus simplement.")
                }
                val answer = text.ifBlank { "C'est fait." }
                history += "user" to question
                history += "assistant" to answer
                return answer
            }
            // Claude asked for actions: run them, give back what happened, and let it finish its answer.
            msgs.put(JSONObject().put("role", "assistant").put("content", content))
            val results = JSONArray()
            acted = true
            uses.forEach { u ->
                val out = try { actions.run(u.optString("name"), u.optJSONObject("input") ?: JSONObject()) } catch (e: Exception) { "Échec : ${e.message}" }
                DebugLog.log("Claude action ${u.optString("name")} ${u.optJSONObject("input")} → $out")
                results.put(JSONObject().put("type", "tool_result").put("tool_use_id", u.optString("id")).put("content", out))
            }
            msgs.put(JSONObject().put("role", "user").put("content", results))
        }
        return "C'est fait."
    }

    private fun call(c: Context, body: JSONObject): JSONObject {
        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 10_000; readTimeout = 60_000
            setRequestProperty("x-api-key", key(c))
            setRequestProperty("anthropic-version", "2023-06-01")
            setRequestProperty("content-type", "application/json")
            outputStream.use { it.write(body.toString().toByteArray()) }
        }
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText() ?: ""
            when (code) {
                in 200..299 -> {}
                401 -> throw Exception("Clé API refusée. Vérifie-la dans Réglages CockpitYaz → Claude.")
                429 -> throw Exception("Trop de questions d'un coup, réessaie dans un instant.")
                529, 503 -> throw Exception("Claude est très demandé en ce moment, réessaie dans une minute.")
                else -> { DebugLog.log("Claude error $code: ${text.take(300)}"); throw Exception("Claude ne répond pas (erreur $code).") }
            }
            val json = JSONObject(text)
            json.optJSONObject("usage")?.let { u ->
                // Haiku 5.5: 0.10 $ / 0.50 $ per million tokens; a web search costs 0.01 $.
                addSpent(c, u.optLong("input_tokens") * 0.10 / 1_000_000 + u.optLong("output_tokens") * 0.50 / 1_000_000 +
                    (u.optJSONObject("server_tool_use")?.optLong("web_search_requests") ?: 0L) * 0.01)
            }
            return json
        } finally { conn.disconnect() }
    }

    // ---------- voice ----------

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var afterSpeech: (() -> Unit)? = null
    private var pendingText: String? = null

    // Claude speaks on the car's guidance channel (like Maps: loud, over the music), and the music is
    // turned down while it speaks, then comes back.
    private val voiceAttrs = android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var focus: android.media.AudioFocusRequest? = null

    private fun duckMusic(c: Context) {
        val am = c.getSystemService(android.media.AudioManager::class.java) ?: return
        if (focus != null) return
        val f = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(voiceAttrs).setOnAudioFocusChangeListener { }.build()
        if (am.requestAudioFocus(f) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = f
        appCtx = c.applicationContext
    }

    private var appCtx: Context? = null
    private fun restoreMusic() {
        val f = focus ?: return
        focus = null
        appCtx?.getSystemService(android.media.AudioManager::class.java)?.abandonAudioFocusRequest(f)
    }

    private fun say(t: TextToSpeech, text: String) {
        val p = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f) }
        t.speak(text, TextToSpeech.QUEUE_FLUSH, p, "claude")
    }

    /** Says [text] in French; [onDone] runs on the main thread once it has finished. */
    fun speak(c: Context, text: String, onDone: (() -> Unit)? = null) {
        afterSpeech = onDone
        duckMusic(c)
        val t = tts
        if (t != null && ttsReady) { say(t, text); return }
        pendingText = text
        if (t != null) return // still starting: it says the latest text once ready
        tts = TextToSpeech(c.applicationContext) { ok ->
                if (ok != TextToSpeech.SUCCESS) {
                    // Failed: drop it, so the next answer tries again with a fresh one.
                    try { tts?.shutdown() } catch (_: Exception) {}
                    tts = null; pendingText = null; afterSpeech = null
                    restoreMusic()
                    return@TextToSpeech
                }
                ttsReady = true
                tts?.language = Locale.FRANCE
                tts?.setAudioAttributes(voiceAttrs)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { Net.main.post { restoreMusic(); afterSpeech?.also { afterSpeech = null }?.invoke() } }
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) { Net.main.post { restoreMusic(); afterSpeech = null } }
                    override fun onStop(id: String?, interrupted: Boolean) { Net.main.post { restoreMusic() } }
                })
                pendingText?.let { p -> tts?.let { say(it, p) } }
                pendingText = null
            }
    }

    fun stopSpeaking() { afterSpeech = null; tts?.stop(); restoreMusic() }

    private var recognizer: SpeechRecognizer? = null

    /** Listens once (French) and hands over the words, or an error message. Main thread. */
    fun listen(c: Context, onText: (String) -> Unit, onError: (String) -> Unit, onListening: () -> Unit) {
        stopSpeaking()
        if (!SpeechRecognizer.isRecognitionAvailable(c)) { onError("La reconnaissance vocale n'est pas disponible sur ce téléphone."); return }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(c.applicationContext)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = onListening()
            override fun onResults(results: Bundle?) {
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (t.isBlank()) onError("Je n'ai rien entendu.") else onText(t)
            }
            override fun onError(error: Int) = onError(when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Autorise le micro : Réglages CockpitYaz → Claude."
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Je n'ai rien entendu."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Pas de réseau pour la reconnaissance vocale."
                else -> "Le micro n'a pas marché, réessaie."
            })
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR"))
    }

    fun stopListening() { try { recognizer?.cancel() } catch (_: Exception) {} }
}

/** What's happening right now, so Claude knows the moment (filled by the car screen). */
object Cockpit {
    @Volatile var place: String? = null
    @Volatile var weather: String? = null
    @Volatile var driving = false
    @Volatile var nowPlaying: String? = null
}
