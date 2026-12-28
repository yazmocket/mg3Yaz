package app.layby

import android.media.MediaDescription
import android.media.browse.MediaBrowser
import android.net.Uri
import android.os.Bundle
import android.service.media.MediaBrowserService

/**
 * CockpitYaz as an audio app in Android Auto (its media card sits next to Maps). Native lists, usable while
 * driving: your podcasts and their episodes, and your services (YouTube opens as on a TV; sound only while
 * driving, the picture on CockpitYaz's screen when stopped).
 */
class MediaService : MediaBrowserService() {
    override fun onCreate() {
        super.onCreate()
        sessionToken = CarMedia.token(this)
        CarMedia.start(this)
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?) = BrowserRoot("root", null)

    private fun browsable(id: String, title: String, sub: String? = null, icon: String? = null) = MediaBrowser.MediaItem(
        MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(sub).setIconUri(icon?.let(Uri::parse)).build(),
        MediaBrowser.MediaItem.FLAG_BROWSABLE)

    private fun playable(id: String, title: String, sub: String? = null, icon: String? = null) = MediaBrowser.MediaItem(
        MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(sub).setIconUri(icon?.let(Uri::parse)).build(),
        MediaBrowser.MediaItem.FLAG_PLAYABLE)

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        when {
            parentId == "root" -> {
                val items = mutableListOf<MediaBrowser.MediaItem>()
                PodcastPlayer.last(this)?.let { (e, show) ->
                    items += playable("pod:${e.feed}\u0001${e.url}", "Reprendre : ${e.title}", show, e.image)
                }
                items += browsable("podcasts", "Podcasts", "Tes abonnements")
                if (Iptv.configured(this)) items += browsable("tele", "Télé", "Tes chaînes : son en roulant, image à l'arrêt")
                items += browsable("sites", "Mes services", "Son en roulant, image à l'arrêt")
                result.sendResult(items)
            }
            parentId == "podcasts" -> result.sendResult(Podcasts.subscriptions(this).map {
                browsable("feed:${it.feed}", it.title, it.author, it.image)
            }.toMutableList())
            parentId.startsWith("feed:") -> {
                result.detach()
                val feed = parentId.removePrefix("feed:")
                Net.io.execute {
                    val eps = try { Podcasts.episodes(feed) } catch (_: Exception) { emptyList() }
                    result.sendResult(eps.map { playable("pod:${it.feed}\u0001${it.url}", it.title, it.date, it.image) }.toMutableList())
                }
            }
            parentId == "tele" -> {
                result.detach()
                Net.io.execute {
                    val all = runCatching { Iptv.channels(this) }.getOrDefault(emptyList())
                    result.sendResult(all.map { it.group }.distinct().map { g ->
                        browsable("tvg:$g", g, "${all.count { it.group == g }} chaînes")
                    }.toMutableList())
                }
            }
            parentId.startsWith("tvg:") -> {
                val g = parentId.removePrefix("tvg:")
                result.sendResult(Iptv.known(this).filter { it.group == g }.map { playable("tv:${it.url}", it.name, it.group, it.logo) }.toMutableList())
            }
            parentId == "sites" -> result.sendResult(Sites.load(this).map {
                playable(it.url, it.name, "Son en roulant, image à l'arrêt")
            }.toMutableList())
            else -> result.sendResult(mutableListOf())
        }
    }
}
