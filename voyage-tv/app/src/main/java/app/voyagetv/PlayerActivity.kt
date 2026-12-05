package app.voyagetv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/** Full-screen player for a live channel or a video stored on the tablet. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        private const val TITLE = "title"
        private const val LIVE = "live"
        private const val LIST = "list"
        private const val INDEX = "index"

        /** [urls] lets the "next / previous" buttons move through the list the item came from. */
        fun start(c: Context, urls: ArrayList<String>, titles: ArrayList<String>, index: Int, live: Boolean) {
            c.startActivity(Intent(c, PlayerActivity::class.java)
                .putStringArrayListExtra(LIST, urls)
                .putStringArrayListExtra(TITLE, titles)
                .putExtra(INDEX, index)
                .putExtra(LIVE, live))
        }
    }

    private lateinit var store: Store
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var info: TextView
    private var urls = ArrayList<String>()
    private var titles = ArrayList<String>()
    private var index = 0
    private var live = false
    private var retries = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        urls = intent.getStringArrayListExtra(LIST) ?: arrayListOf()
        titles = intent.getStringArrayListExtra(TITLE) ?: arrayListOf()
        index = savedInstanceState?.getInt(INDEX) ?: intent.getIntExtra(INDEX, 0)
        live = intent.getBooleanExtra(LIVE, false)
        if (urls.isEmpty()) { finish(); return }

        val root = FrameLayout(this)
        view = PlayerView(this).apply {
            setShowNextButton(true)
            setShowPreviousButton(true)
            setShowFastForwardButton(!live)
            setShowRewindButton(!live)
            keepScreenOn = true
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> info.visibility = v })
        }
        info = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 20f
            setShadowLayer(6f, 0f, 0f, 0xFF000000.toInt())
            val d = resources.displayMetrics.density
            setPadding((24 * d).toInt(), (20 * d).toInt(), (24 * d).toInt(), 0)
        }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        root.addView(info, FrameLayout.LayoutParams(-1, -2))
        setContentView(root)
        hideBars()
    }

    private fun hideBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onStart() {
        super.onStart()
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(Net.UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000).setReadTimeoutMs(20000)
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(30_000)
            .build()
        p.setMediaItems(urls.map { MediaItem.Builder().setUri(Uri.parse(it)).setMediaId(it).build() }, index, if (live) 0L else store.position(urls[index]))
        p.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                index = p.currentMediaItemIndex
                retries = 0
                showTitle()
                if (!live && reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    val pos = store.position(urls[index])
                    if (pos > 0) p.seekTo(index, pos)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (live && retries < 3) {
                    // Live streams drop often on mobile data: try again a few times.
                    retries++
                    info.text = "${titles.getOrNull(index) ?: ""}\nReconnexion… ($retries/3)"
                    info.visibility = View.VISIBLE
                    Net.main.postDelayed({ player?.let { it.prepare(); it.play() } }, 2000L * retries)
                } else {
                    info.text = "${titles.getOrNull(index) ?: ""}\nImpossible de lire : vérifie la connexion ou passe à la suivante."
                    info.visibility = View.VISIBLE
                    view.showController()
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) retries = 0
            }
        })
        p.prepare()
        p.playWhenReady = true
        view.player = p
        player = p
        showTitle()
    }

    private fun showTitle() { info.text = titles.getOrNull(index) ?: "" }

    private fun savePosition() {
        val p = player ?: return
        if (live || p.currentMediaItemIndex !in urls.indices) return
        store.savePosition(urls[p.currentMediaItemIndex], p.currentPosition, p.duration)
    }

    override fun onStop() {
        super.onStop()
        savePosition()
        view.player = null
        player?.release()
        player = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(INDEX, index)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }
}
