package app.layby

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast

/**
 * "Share › mg3Yaz" from any app (YouTube, a browser, a streaming app's share button): opens the link on the
 * car screen. If mg3Yaz isn't on the car yet, the link waits and opens as soon as it is.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        }
        val url = text?.let { ShareLinks.firstUrl(it) }
        if (url == null) {
            Toast.makeText(this, "Aucun lien à envoyer à la voiture", Toast.LENGTH_SHORT).show()
        } else {
            val (u, desktop) = ShareLinks.forCar(this, url)
            Stats.track(this, "share_to_car", mapOf("service" to Stats.serviceName(u), "car_connected" to (CarController.ui != null)))
            if (CarController.openFromPhone(u, desktop)) {
                Toast.makeText(this, "Ouvert sur l'écran de la voiture", Toast.LENGTH_SHORT).show()
            } else {
                CarController.pendingLink = u to desktop
                Toast.makeText(this, "Ça s'ouvrira dès que CockpitYaz sera sur l'écran de la voiture", Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }
}

object ShareLinks {
    private val URL = Regex("""https?://[^\s<>"']+""")

    fun firstUrl(text: String): String? = URL.find(text)?.value?.trimEnd('.', ',', ')', ']', '!', '?')

    /**
     * The address to open on the car and whether as the computer version: a service you added keeps its own
     * setting; YouTube links go to YouTube TV (which CockpitYaz uses); anything else as a computer.
     */
    fun forCar(c: android.content.Context, url: String): Pair<String, Boolean> {
        val uri = Uri.parse(url)
        val host = uri.host.orEmpty().lowercase()
        val yt = when {
            host == "youtu.be" -> uri.pathSegments.firstOrNull()
            host.endsWith("youtube.com") && uri.path == "/watch" -> uri.getQueryParameter("v")
            host.endsWith("youtube.com") && uri.path.orEmpty().startsWith("/shorts/") -> uri.pathSegments.getOrNull(1)
            host.endsWith("youtube.com") && uri.path.orEmpty().startsWith("/live/") -> uri.pathSegments.getOrNull(1)
            else -> null
        }
        if (yt != null) {
            // YouTube TV everywhere (with TizenTube), as the tiles do. A start time in seconds is kept.
            val t = uri.getQueryParameter("t")?.removeSuffix("s")?.takeIf { s -> s.all { it.isDigit() } && s.isNotEmpty() }?.let { "&t=$it" } ?: ""
            return "${TizenTube.URL}#/watch?v=$yt$t" to false
        }
        val mine = Sites.load(c).firstOrNull { it.matches(url) }
        return url to (mine?.desktop ?: true)
    }
}
