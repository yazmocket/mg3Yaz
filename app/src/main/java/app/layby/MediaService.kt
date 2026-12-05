package app.layby

import android.media.MediaDescription
import android.media.browse.MediaBrowser
import android.os.Bundle
import android.service.media.MediaBrowserService

/**
 * Makes mg3Yaz an audio app for Android Auto: it gets a media card next to Maps (play/pause, next), and a
 * list of your services that can be started while driving — sound only; the picture is on mg3Yaz's own
 * screen when the car is stopped.
 */
class MediaService : MediaBrowserService() {
    override fun onCreate() {
        super.onCreate()
        sessionToken = CarMedia.token(this)
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?) = BrowserRoot("root", null)

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        if (parentId != "root") { result.sendResult(mutableListOf()); return }
        val items = Sites.load(this).map { s ->
            MediaBrowser.MediaItem(
                MediaDescription.Builder().setMediaId(s.url).setTitle(s.name).setSubtitle("Son en roulant, image à l'arrêt").build(),
                MediaBrowser.MediaItem.FLAG_PLAYABLE)
        }
        result.sendResult(items.toMutableList())
    }
}
