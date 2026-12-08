package app.layby

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper

/**
 * The steering-wheel and car media buttons (play/pause, next, previous) for whatever plays on mg3Yaz's car
 * screen: a web page's video, Live TV, an audiobook, a phone video or Spotify on the lyrics screen.
 * mg3Yaz only claims the buttons while something of its own is actually playing, so it never takes them
 * away from Spotify or the radio when it's idle.
 */
object CarMedia {
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastPlaying = false
    private var lastTitle = ""

    private val poll = object : Runnable {
        override fun run() {
            if (PodcastPlayer.active) {
                setState(PodcastPlayer.isPlaying, PodcastPlayer.current?.title ?: "", PodcastPlayer.showTitle)
                handler.postDelayed(this, 2000); return
            }
            val ui = CarController.ui
            if (ui == null) { setState(false, ""); handler.postDelayed(this, 2000); return }
            ui.mediaStatus { playing, title -> setState(playing, title) }
            handler.postDelayed(this, 2000)
        }
    }

    /** For the Android Auto media source (MediaService): the same session, so its card controls what plays. */
    fun token(c: Context): MediaSession.Token { ensure(c); return session!!.sessionToken }

    fun start(c: Context) {
        handler.removeCallbacks(poll)
        handler.postDelayed(poll, 1500)
        ensure(c)
    }

    private fun ensure(c: Context) {
        if (session != null) return
        session = MediaSession(c.applicationContext, "CockpitYaz").apply {
            setCallback(object : MediaSession.Callback() {
                // A podcast playing in mg3Yaz takes the buttons; otherwise the web page on the car screen.
                override fun onPlay() { if (PodcastPlayer.active) PodcastPlayer.play() else CarController.ui?.mediaPlayPause(wantPlaying = true) }
                override fun onPause() { if (PodcastPlayer.active) PodcastPlayer.pause() else CarController.ui?.mediaPlayPause(wantPlaying = false) }
                override fun onStop() { if (PodcastPlayer.active) PodcastPlayer.pause() else CarController.ui?.mediaPlayPause(wantPlaying = false) }
                override fun onSkipToNext() { if (PodcastPlayer.active) PodcastPlayer.skip(true) else CarController.ui?.mediaSkip(forward = true) }
                override fun onSkipToPrevious() { if (PodcastPlayer.active) PodcastPlayer.skip(false) else CarController.ui?.mediaSkip(forward = false) }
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
                    if (id.startsWith("yt:")) {
                        PodcastPlayer.stop()
                        val yt = Sites.load(c).firstOrNull { Site.baseHost(it.url).contains("youtube") }
                        CarController.openFromPhone(YouTubeData.watchUrl(id.removePrefix("yt:")), yt?.desktop ?: false); return
                    }
                    val site = Sites.load(c).firstOrNull { it.url == mediaId } ?: return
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

    fun stop() {
        handler.removeCallbacks(poll)
        session?.let { try { it.isActive = false; it.release() } catch (_: Exception) {} }
        session = null
        lastPlaying = false; lastTitle = ""
    }

    /** Update the card now (a podcast started or paused). */
    fun refresh() { lastTitle = "\u0000"; if (PodcastPlayer.active) setState(PodcastPlayer.isPlaying, PodcastPlayer.current?.title ?: "", PodcastPlayer.showTitle) }

    private fun setState(playing: Boolean, title: String, artist: String = "CockpitYaz") {
        val s = session ?: return
        if (playing == lastPlaying && title == lastTitle) return
        lastPlaying = playing; lastTitle = title
        s.setPlaybackState(PlaybackState.Builder()
            .setActions(ACTIONS)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build())
        s.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title.ifBlank { "CockpitYaz" })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist.ifBlank { "CockpitYaz" })
            .build())
        // mg3Yaz is a media source in Android Auto: stay active so its card stays next to Maps.
        s.isActive = true
    }
}
