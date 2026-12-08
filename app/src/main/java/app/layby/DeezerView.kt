package app.layby

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/**
 * Deezer on the car screen: cover, song, artist, play controls, and the lyrics in time with the song
 * (from LRCLIB). Deezer keeps playing the music in its own app; this screen follows and controls it
 * through Android's media sessions (needs "notification access" for mg3Yaz, switched on from the phone).
 */
class DeezerView(ctx: Context) : FrameLayout(ctx) {

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun label(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(context).apply {
        textSize = size; setTextColor(color); typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private val bg = View(ctx)
    private val cover = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = round(0xFF1C2030.toInt(), 18) }
    private val title = label(24f, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val artist = label(17f, 0xFFC9C3E0.toInt()).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val time = label(13f, 0xFFA9A3C0.toInt())
    private val progress = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
    private val playBtn = ImageView(ctx).apply { setImageResource(R.drawable.ms_play); setColorFilter(0xFF14110A.toInt()); val p = (20 * resources.displayMetrics.density).toInt(); setPadding(p, p, p, p) }
    private val lyricsCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(140), 0, dp(220)) }
    private val lyricsScroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(lyricsCol) }
    private val info = label(18f, 0xFFDDD8F0.toInt()).apply { gravity = Gravity.CENTER; setPadding(dp(20), 0, dp(20), 0) }

    private var controller: MediaController? = null
    private var lines: List<Lyrics.Line> = emptyList()
    private var lineViews: List<TextView> = emptyList()
    private var current = -1
    private var trackKey = ""
    private var running = false

    init {
        addView(bg, LayoutParams(MATCH, MATCH))
        bg.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF141826.toInt(), 0xFF090B12.toInt(), 0xFF10131F.toInt()))

        val row = LinearLayout(ctx).apply { setPadding(dp(26), dp(22), dp(26), dp(22)) }
        addView(row, LayoutParams(MATCH, MATCH))

        // Left: cover and controls
        val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        left.addView(cover, LinearLayout.LayoutParams(dp(170), dp(170)))
        left.addView(title, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) })
        left.addView(artist)
        left.addView(progress, LinearLayout.LayoutParams(MATCH, dp(6)).apply { topMargin = dp(14) })
        left.addView(time, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        val controls = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        // Sober round buttons: white icons on dark glass, the main one in moon gold (same look as the mosaic).
        fun btn(icon: Int, onClick: () -> Unit) = ImageView(ctx).apply {
            setImageResource(icon); setColorFilter(Color.WHITE); setPadding(dp(16), dp(16), dp(16), dp(16))
            background = round(0x26FFFFFF, 40)
            setOnClickListener { onClick() }
        }
        controls.addView(btn(R.drawable.ms_prev) { controller?.transportControls?.skipToPrevious() }, LinearLayout.LayoutParams(dp(60), dp(60)))
        playBtn.apply { background = round(0xFFF2D45C.toInt(), 40); setOnClickListener { playPause() } }
        controls.addView(playBtn, LinearLayout.LayoutParams(dp(76), dp(76)).apply { leftMargin = dp(14); rightMargin = dp(14) })
        controls.addView(btn(R.drawable.ms_next) { controller?.transportControls?.skipToNext() }, LinearLayout.LayoutParams(dp(60), dp(60)))
        left.addView(controls, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) })
        row.addView(left, LinearLayout.LayoutParams(dp(300), MATCH))

        // Right: lyrics
        val right = FrameLayout(ctx)
        right.addView(lyricsScroll, LayoutParams(MATCH, MATCH))
        right.addView(info, LayoutParams(MATCH, MATCH))
        row.addView(right, LinearLayout.LayoutParams(0, MATCH, 1f).apply { leftMargin = dp(30) })
    }

    // ---------- lifecycle ----------

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { attach() }

    fun start() {
        if (running) return
        running = true
        NowPlaying.addSessionsListener(context, sessions)
        attach()
        post(tick)
    }

    fun stop() {
        running = false
        removeCallbacks(tick)
        NowPlaying.removeSessionsListener(context, sessions)
        controller?.unregisterCallback(callback)
        controller = null
    }

    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = showTrack()
        override fun onPlaybackStateChanged(state: PlaybackState?) = showState()
        override fun onSessionDestroyed() { attach() }
    }

    private fun attach() {
        if (!NowPlaying.hasAccess(context)) {
            showInfo("Pour suivre Deezer, CockpitYaz a besoin de « l'accès aux notifications ».\n\nSur le téléphone : CockpitYaz → Réglages CockpitYaz → Deezer.")
            return
        }
        val c = NowPlaying.controller(context)
        if (c?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = c
            c?.registerCallback(callback, Net.main)
        }
        if (c == null) {
            showInfo("Rien ne joue sur Deezer.\n\nAppuie sur lecture pour lancer ta musique.")
            title.text = "Deezer"; artist.text = ""; cover.setImageDrawable(null)
            playBtn.setImageResource(R.drawable.ms_play)
            return
        }
        showTrack(); showState()
    }

    private fun playPause() {
        val c = controller
        if (c == null) { Deezer.play(context); postDelayed({ attach(); controller?.transportControls?.play() }, 2000); return }
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    private fun showState() {
        val playing = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        playBtn.setImageResource(if (playing) R.drawable.ms_pause else R.drawable.ms_play)
    }

    private fun showTrack() {
        val m = controller?.metadata ?: return
        val t = m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val a = m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val album = m.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val dur = (m.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000).toInt()
        title.text = t.ifBlank { "Deezer" }
        artist.text = a
        val art: Bitmap? = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
        if (art != null) cover.setImageBitmap(art) else cover.setImageDrawable(null)
        val key = "$a|$t"
        if (key == trackKey || t.isBlank()) return
        trackKey = key
        lines = emptyList(); current = -1
        lyricsCol.removeAllViews()
        showInfo("Recherche des paroles…")
        Net.io.execute {
            val r = try { Lyrics.find(a, t, album, dur) } catch (_: Exception) { null }
            post {
                if (trackKey != key) return@post
                when {
                    r == null -> showInfo("Paroles indisponibles (pas d'Internet ?)")
                    r.instrumental -> showInfo("♪  Instrumental  ♪")
                    r.synced.isNotEmpty() -> showLines(r.synced)
                    r.plain.isNotBlank() -> showLines(r.plain.lines().map { Lyrics.Line(-1, it) })
                    else -> showInfo("Pas de paroles trouvées pour ce titre.")
                }
            }
        }
    }

    private fun showInfo(t: String) {
        info.text = t; info.visibility = VISIBLE; lyricsScroll.visibility = INVISIBLE
    }

    private fun showLines(l: List<Lyrics.Line>) {
        lines = l
        lyricsCol.removeAllViews()
        lineViews = l.map { line ->
            label(24f, 0x66FFFFFF).apply {
                text = line.text.ifBlank { "♪" }
                setPadding(0, dp(8), 0, dp(8))
                typeface = Typeface.DEFAULT_BOLD
            }.also { lyricsCol.addView(it) }
        }
        current = -1
        info.visibility = GONE; lyricsScroll.visibility = VISIBLE
        lyricsScroll.scrollTo(0, 0)
    }

    /** Where the song is now: the player reports a position and when; we move it on by the time since. */
    private fun positionMs(): Long {
        val s = controller?.playbackState ?: return 0
        var p = s.position
        if (s.state == PlaybackState.STATE_PLAYING) p += ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
        return p.coerceAtLeast(0)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val pos = positionMs()
            val dur = controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            if (dur > 0) progress.progress = (pos * 1000 / dur).toInt().coerceIn(0, 1000)
            time.text = fmt(pos) + if (dur > 0) " / " + fmt(dur) else ""
            if (lines.isNotEmpty() && lines[0].timeMs >= 0) {
                val i = lines.indexOfLast { it.timeMs <= pos + 250 }
                if (i != current) highlight(i)
            }
            postDelayed(this, 250)
        }
    }

    private fun highlight(i: Int) {
        current = i
        lineViews.forEachIndexed { k, v ->
            v.setTextColor(when { k == i -> Color.WHITE; k < i -> 0x55FFFFFF; else -> 0x88FFFFFF.toInt() })
            v.textSize = if (k == i) 30f else 24f
        }
        val v = lineViews.getOrNull(i) ?: return
        lyricsScroll.post { lyricsScroll.smoothScrollTo(0, (v.top - lyricsScroll.height / 3).coerceAtLeast(0)) }
    }

    private fun fmt(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }
}

/** Starts Deezer's own app (it keeps playing in the background while the car shows mg3Yaz). */
object Deezer {
    const val PKG = "deezer.android.app"
    fun isInstalled(c: Context) = try { c.packageManager.getPackageInfo(PKG, 0); true } catch (_: Exception) { false }
    fun play(c: Context) {
        try {
            c.packageManager.getLaunchIntentForPackage(PKG)?.let {
                c.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (_: Exception) {}
    }
}

private const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT
private const val WRAP = FrameLayout.LayoutParams.WRAP_CONTENT
