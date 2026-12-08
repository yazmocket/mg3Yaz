package app.layby

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Claude as a voice assistant on the car screen: you speak, Claude answers out loud (short answers made
 * for driving). Uses your own Anthropic API key, entered on the phone (Réglages CockpitYaz → Claude) and kept
 * on the phone only. The conversation lasts while mg3Yaz is open on the car.
 */
object ClaudeAssistant {
    private const val MODEL = "claude-haiku-5-5"

    fun key(c: Context) = Prefs.sp(c).getString("claude_key", "")!!.trim()
    fun setKey(c: Context, k: String) = Prefs.sp(c).edit().putString("claude_key", k.trim()).apply()
    fun hasKey(c: Context) = key(c).isNotEmpty()

    // ---------- spending cap ----------
    // Counted from each answer's token usage, at Haiku 5.5 list prices ($0.10 in / $0.50 out per million).
    // The cap is 1 US dollar, which is a little under 1 euro: past it, the Claude tile turns grey.
    const val LIMIT_USD = 1.0
    fun spentUsd(c: Context) = Prefs.sp(c).getFloat("claude_spent", 0f).toDouble()
    fun blocked(c: Context) = spentUsd(c) >= LIMIT_USD
    fun resetSpent(c: Context) = Prefs.sp(c).edit().putFloat("claude_spent", 0f).apply()
    private fun addSpent(c: Context, usd: Double) = Prefs.sp(c).edit().putFloat("claude_spent", (spentUsd(c) + usd).toFloat()).apply()

    /** The conversation so far (user / assistant turns). */
    val history = mutableListOf<Pair<String, String>>()

    private fun system(): String {
        val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.FRANCE).format(Date())
        return "Tu es Claude, l'assistant vocal de Yaz dans sa voiture (une MG3, via l'appli CockpitYaz sur Android Auto). " +
            "Nous sommes le $now, Yaz habite à Avignon. Réponds en français, à l'oral : 1 à 3 phrases courtes, " +
            "sans listes, sans markdown, sans emoji, faciles à écouter en conduisant. Si une réponse demande de lire " +
            "ou de regarder l'écran longtemps, propose d'y revenir à l'arrêt. Tu n'as pas accès à Internet ni au téléphone : " +
            "si tu ne sais pas quelque chose de récent, dis-le simplement."
    }

    /** Asks Claude; returns the answer text. Network: call off the main thread. Throws with a readable message. */
    fun ask(c: Context, question: String): String {
        if (blocked(c)) throw Exception("Limite d'1 € atteinte : Claude est en pause. Tu peux la remettre à zéro dans Réglages CockpitYaz.")
        val msgs = JSONArray()
        history.takeLast(10).forEach { (role, text) -> msgs.put(JSONObject().put("role", role).put("content", text)) }
        msgs.put(JSONObject().put("role", "user").put("content", question))
        val body = JSONObject().put("model", MODEL).put("max_tokens", 400).put("system", system()).put("messages", msgs).toString()
        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 10_000; readTimeout = 40_000
            setRequestProperty("x-api-key", key(c))
            setRequestProperty("anthropic-version", "2023-06-01")
            setRequestProperty("content-type", "application/json")
            outputStream.use { it.write(body.toByteArray()) }
        }
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText() ?: ""
            when (code) {
                in 200..299 -> {}
                401 -> throw Exception("Clé API refusée. Vérifie-la dans Réglages CockpitYaz → Claude.")
                429 -> throw Exception("Trop de questions d'un coup, réessaie dans un instant.")
                else -> throw Exception("Claude ne répond pas (erreur $code).")
            }
            val json = JSONObject(text)
            json.optJSONObject("usage")?.let { u ->
                addSpent(c, u.optLong("input_tokens") * 0.10 / 1_000_000 + u.optLong("output_tokens") * 0.50 / 1_000_000)
            }
            val content = json.optJSONArray("content") ?: JSONArray()
            val answer = (0 until content.length()).mapNotNull { content.optJSONObject(it)?.takeIf { b -> b.optString("type") == "text" }?.optString("text") }
                .joinToString(" ").trim().ifBlank { "Je n'ai pas de réponse." }
            history += "user" to question
            history += "assistant" to answer
            return answer
        } finally { conn.disconnect() }
    }

    // ---------- voice ----------

    private var tts: TextToSpeech? = null

    fun speak(c: Context, text: String) {
        val t = tts
        if (t == null) {
            tts = TextToSpeech(c.applicationContext) { ok ->
                if (ok == TextToSpeech.SUCCESS) { tts?.language = Locale.FRANCE; tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "claude") }
            }
        } else t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "claude")
    }

    fun stopSpeaking() { tts?.stop() }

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
}
