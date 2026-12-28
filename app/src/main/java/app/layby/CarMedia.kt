package app.layby

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper

/**
 * CockpitYaz's media card in Android Auto (next to Maps) and the steering-wheel buttons: what plays
 * (podcast, YouTube, a service), with its picture. When nothing plays, the card offers to resume the last
 * podcast, or shows the trip's zen sentence on your wallpaper — never an empty grey card.
 */
object CarMedia {
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastPlaying = false
    private var lastTitle = ""
    private var lastImage: String? = null

    private var appContext: Context? = null

    private val poll = object : Runnable {
        override fun run() {
            val c = appContext
            when {
                PodcastPlayer.active -> PodcastPlayer.current.let { e ->
                    if (PodcastPlayer.isPlaying && c != null) Prefs.setLastMedia(c, "pod")
                    setState(PodcastPlayer.isPlaying, e?.title ?: "", PodcastPlayer.showTitle, e?.image)
                }
                IptvPlayer.active -> IptvPlayer.current.let { ch ->
                    if (IptvPlayer.isPlaying && c != null) Prefs.setLastMedia(c, "tv", ch?.url ?: "")
                    setState(IptvPlayer.isPlaying, ch?.name ?: "", "Télé · ${ch?.group ?: ""}", ch?.logo)
                }
                CarController.ui?.web?.url != null -> CarController.ui?.let { ui -> ui.mediaStatus { playing, title ->
                    if (playing && c != null) Prefs.setLastMedia(c, "web", ui.web.url ?: "")
                    val site = c?.let { Sites.forUrl(it, ui.web.url ?: "") }?.name
                    // At a stop, the card shows the current YouTube video's thumbnail; while driving it stays on
                    // Jack (never a video image on the move — sound only).
                    if (CarController.pictureHidden) setState(playing, title.ifBlank { site ?: "" }, site ?: "CockpitYaz", null)
                    else ui.mediaArt { art -> setState(playing, title.ifBlank { site ?: "" }, site ?: "CockpitYaz", art.ifBlank { null }) }
                } }
                c != null -> idle(c)
            }
            handler.postDelayed(this, 2000)
        }
    }

    /** Nothing plays: "Reprendre" the last podcast (play resumes it), else the trip's zen sentence. */
    private fun idle(c: Context) {
        val last = PodcastPlayer.last(c)
        if (last != null) setState(false, "Reprendre : ${last.first.title}", last.second, last.first.image)
        else setState(false, Zen.now(c), "CockpitYaz", null)
    }

    // ---------- pictures for the card ----------
    private val art = HashMap<String, android.graphics.Bitmap>()
    private var wallArt: android.graphics.Bitmap? = null

    private fun picture(c: Context?, url: String?): android.graphics.Bitmap? {
        if (url != null) {
            art[url]?.let { return it }
            Images.bitmap(url) { b -> if (b != null) { art[url] = b; lastTitle = "\u0000" } }
        }
        if (wallArt == null && c != null) wallArt = runCatching {
            val uri = DashboardView.wallpaper(c) ?: return@runCatching null
            val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
            c.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
        }.getOrNull()
        return wallArt
    }

    /** For the Android Auto media source (MediaService): the same session, so its card controls what plays. */
    fun token(c: Context): MediaSession.Token { ensure(c); return session!!.sessionToken }

    fun start(c: Context) {
        appContext = c.applicationContext
        handler.removeCallbacks(poll)
        handler.postDelayed(poll, 1500)
        ensure(c)
    }

    private fun ensure(c: Context) {
        if (session != null) return
        session = MediaSession(c.applicationContext, "CockpitYaz").apply {
            setCallback(object : MediaSession.Callback() {
                // A podcast playing in mg3Yaz takes the buttons; otherwise the web page on the car screen.
                override fun onPlay() {
                    val ui = CarController.ui
                    when {
                        PodcastPlayer.active -> PodcastPlayer.play()
                        IptvPlayer.active -> IptvPlayer.play()
                        ui?.web?.url != null -> ui.mediaPlayPause(wantPlaying = true)
                        else -> PodcastPlayer.last(c)?.let { (e, show) -> PodcastPlayer.play(c, e, show) }   // the card's "Reprendre"
                    }
                }
                override fun onPause() { when { PodcastPlayer.active -> PodcastPlayer.pause(); IptvPlayer.active -> IptvPlayer.pause(); else -> CarController.ui?.mediaPlayPause(wantPlaying = false) } }
                override fun onStop() { when { PodcastPlayer.active -> PodcastPlayer.pause(); IptvPlayer.active -> IptvPlayer.pause(); else -> CarController.ui?.mediaPlayPause(wantPlaying = false) } }
                override fun onSkipToNext() { when { PodcastPlayer.active -> PodcastPlayer.skip(true); IptvPlayer.active -> IptvPlayer.skip(true); else -> CarController.ui?.mediaSkip(forward = true) } }
                override fun onSkipToPrevious() { when { PodcastPlayer.active -> PodcastPlayer.skip(false); IptvPlayer.active -> IptvPlayer.skip(false); else -> CarController.ui?.mediaSkip(forward = false) } }
                override fun onFastForward() { if (PodcastPlayer.active) PodcastPlayer.skip(true) else CarController.ui?.mediaSkip(forward = true) }
                override fun onRewind() { if (PodcastPlayer.active) PodcastPlayer.skip(false) else CarController.ui?.mediaSkip(forward = false) }
                // From the media card / mg3Yaz's audio list in Android Auto (works while driving: sound only).
                override fun onPlayFromMediaId(mediaId: String?, extras: android.os.Bundle?) {
                    val id = mediaId ?: return
                    if (id.startsWith("pod:")) {   // pod:<feed>\u0001<episode url>
                        val (feed, url) = id.removePrefix("pod:").split('\u0001').let { it[0] to it.getOrElse(1) { "" } }
                        val show = Podcasts.subscriptions(c).firstOrNull { it.feed == feed }?.title ?: ""
                        val ep = Podcasts.findEpisode(feed, url) ?: PodcastPlayer.last(c)?.first?.takeIf { it.url == url } ?: return
                        PodcastPlayer.play(c, ep, show); return
                    }
                    if (id.startsWith("tv:")) {   // tv:<channel url> — the TV layer if the car screen is open, else sound only
                        val ch = Iptv.known(c).firstOrNull { it.url == id.removePrefix("tv:") } ?: return
                        val ui = CarController.ui
                        if (ui != null) ui.playTv(ch) else IptvPlayer.play(c, ch)
                        return
                    }
                    var site = Sites.load(c).firstOrNull { it.url == mediaId } ?: return
                    if (Site.baseHost(site.url).contains("youtube")) site = site.copy(url = TizenTube.URL, desktop = false)
                    PodcastPlayer.stop()
                    if (!CarController.openFromPhone(site.url, site.desktop)) {
                        CarController.pendingLink = site.url to site.desktop
                        setPlaybackState(PlaybackState.Builder()
                            .setState(PlaybackState.STATE_ERROR, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
                            .setErrorMessage("Ouvre CockpitYaz une fois sur l'écran, puis reviens ici")
                            .setActions(ACTIONS).build())
                        lastPlaying = false; lastTitle = "\u0000"
                    }
                }
            })
            setPlaybackState(PlaybackState.Builder().setActions(ACTIONS)
                .setState(PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
            setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "CockpitYaz").build())
            isActive = true
        }
    }

    private const val ACTIONS = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP or
        PlaybackState.ACTION_PLAY_FROM_MEDIA_ID

    /**
     * The car screen closed. The session stays: MediaService handed its token to Android Auto once, and a
     * released session would leave the media card next to Maps dead. Only the polling stops; the card shows
     * "Reprendre" / the zen sentence, and wakes up again when something plays.
     */
    fun stop() {
        handler.removeCallbacks(poll)
        lastPlaying = false; lastTitle = "\u0000"
        appContext?.let { idle(it) }
    }

    /** Update the card now (a podcast started or paused). */
    fun refresh() { lastTitle = "\u0000"; handler.removeCallbacks(poll); handler.post(poll) }

    private fun setState(playing: Boolean, title: String, artist: String = "CockpitYaz", image: String? = null) {
        val s = session ?: return
        if (playing == lastPlaying && title == lastTitle && image == lastImage) return
        lastPlaying = playing; lastTitle = title; lastImage = image
        val pic = picture(appContext, image)
        s.setPlaybackState(PlaybackState.Builder()
            .setActions(ACTIONS)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build())
        s.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title.ifBlank { "CockpitYaz" })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist.ifBlank { "CockpitYaz" })
            .apply { if (pic != null) { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, pic); putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, pic) } }
            .build())
        // CockpitYaz is a media source in Android Auto: stay active so its card stays next to Maps.
        s.isActive = true
    }
}
