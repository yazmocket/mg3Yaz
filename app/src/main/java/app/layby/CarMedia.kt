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
            val ui = CarController.ui
            if (ui == null) { setState(false, ""); return }
            ui.mediaStatus { playing, title -> setState(playing, title) }
            handler.postDelayed(this, 2000)
        }
    }

    fun start(c: Context) {
        handler.removeCallbacks(poll)
        handler.postDelayed(poll, 1500)
        if (session != null) return
        session = MediaSession(c.applicationContext, "mg3Yaz").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { CarController.ui?.mediaPlayPause(wantPlaying = true) }
                override fun onPause() { CarController.ui?.mediaPlayPause(wantPlaying = false) }
                override fun onStop() { CarController.ui?.mediaPlayPause(wantPlaying = false) }
                override fun onSkipToNext() { CarController.ui?.mediaSkip(forward = true) }
                override fun onSkipToPrevious() { CarController.ui?.mediaSkip(forward = false) }
                override fun onFastForward() { CarController.ui?.mediaSkip(forward = true) }
                override fun onRewind() { CarController.ui?.mediaSkip(forward = false) }
            })
        }
    }

    fun stop() {
        handler.removeCallbacks(poll)
        session?.let { try { it.isActive = false; it.release() } catch (_: Exception) {} }
        session = null
        lastPlaying = false; lastTitle = ""
    }

    private fun setState(playing: Boolean, title: String) {
        val s = session ?: return
        if (playing == lastPlaying && title == lastTitle) return
        lastPlaying = playing; lastTitle = title
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
        s.setPlaybackState(PlaybackState.Builder()
            .setActions(actions)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build())
        s.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title.ifBlank { "mg3Yaz" })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "mg3Yaz")
            .build())
        // Active only while playing: when paused for good, the buttons go back to the last app that played.
        if (playing) s.isActive = true
    }
}
