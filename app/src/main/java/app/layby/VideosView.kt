package app.layby

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.TextUtils
import android.util.Size
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * "Phone videos" on the car: the videos saved on the phone (camera, downloads, recordings), newest first.
 * Tap one to play it full screen; Back returns to the list. Each video continues where you left it.
 */
class VideosView(ctx: Context) : FrameLayout(ctx) {
    class Video(val id: Long, val uri: Uri, val name: String, val durationMs: Long)

    private val listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(24)) }
    private val scroll = ScrollView(ctx).apply { addView(listBox) }
    private val playerView = PlayerView(ctx).apply {
        visibility = GONE
        setBackgroundColor(Color.BLACK)
        controllerShowTimeoutMs = 3000
        setShowNextButton(false); setShowPreviousButton(false)
    }
    private var playerOrNull: ExoPlayer? = null
    private val player: ExoPlayer
        get() = playerOrNull ?: ExoPlayer.Builder(context).build().also { playerOrNull = it; playerView.player = it }
    private var current: Video? = null

    init {
        setBackgroundColor(0xFF12121A.toInt())
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(playerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    val isPlaying: Boolean get() = playerOrNull?.isPlaying == true
    val title: String get() = current?.name ?: ""

    fun start() { if (playerView.visibility != VISIBLE) render() }

    fun playPause() {
        val p = playerOrNull ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    fun setPlaying(on: Boolean) { val p = playerOrNull ?: return; if (on) p.play() else p.pause() }

    fun seekBy(ms: Long) { val p = playerOrNull ?: return; p.seekTo((p.currentPosition + ms).coerceAtLeast(0)) }

    fun pause() { if (playerOrNull?.isPlaying == true) playerOrNull?.pause(); savePosition() }

    /** Back: from the player to the list. False when already on the list. */
    fun back(): Boolean {
        if (playerView.visibility != VISIBLE) return false
        savePosition()
        playerOrNull?.stop()
        current = null
        playerView.visibility = GONE
        scroll.visibility = VISIBLE
        render()
        return true
    }

    /** The car screen is closing: free the player. */
    fun release() {
        savePosition()
        playerOrNull?.release(); playerOrNull = null
        playerView.player = null
        current = null
        playerView.visibility = GONE
        scroll.visibility = VISIBLE
    }

    private fun play(v: Video) {
        current = v
        scroll.visibility = GONE
        playerView.visibility = VISIBLE
        val p = player
        p.setMediaItem(MediaItem.fromUri(v.uri))
        p.prepare()
        val at = prefs().getLong("pos_${v.id}", 0L)
        if (at > 5000 && (v.durationMs <= 0 || at < v.durationMs - 10_000)) p.seekTo(at)
        p.playWhenReady = true
        endListener?.let { p.removeListener(it) }
        endListener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                // Watched to the end: next time it starts from the beginning.
                if (state == Player.STATE_ENDED) prefs().edit().remove("pos_${v.id}").apply()
            }
        }.also { p.addListener(it) }
    }
    private var endListener: Player.Listener? = null

    private fun savePosition() {
        val v = current ?: return
        val p = playerOrNull ?: return
        if (p.playbackState == Player.STATE_ENDED) return
        prefs().edit().putLong("pos_${v.id}", p.currentPosition).apply()
    }

    private fun prefs() = context.getSharedPreferences("phone_videos", Context.MODE_PRIVATE)

    private fun render() {
        listBox.removeAllViews()
        listBox.addView(text("Phone videos", 22f, bold = true))
        if (!hasAccess(context)) {
            listBox.addView(text("On the phone, open mg3Yaz › Phone videos on the car and tap Allow, so mg3Yaz can show the videos saved on your phone.", 15f, 0xFFB8B8C8.toInt()).apply { setPadding(0, dp(10), 0, 0) })
            return
        }
        Net.io.execute {
            val vids = load(context)
            post {
                if (vids.isEmpty()) {
                    listBox.addView(text("No videos saved on this phone yet.", 15f, 0xFFB8B8C8.toInt()).apply { setPadding(0, dp(10), 0, 0) })
                    return@post
                }
                listBox.addView(text("${vids.size} videos · newest first", 13f, 0xFF9C9EAD.toInt()).apply { setPadding(0, dp(2), 0, dp(8)) })
                vids.forEach { listBox.addView(row(it)) }
            }
        }
    }

    private fun row(v: Video): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
        background = GradientDrawable().apply { setColor(0xFF1E1E2A.toInt()); cornerRadius = dp(12).toFloat() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        val thumb = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF2A2A3A.toInt())
        }
        addView(thumb, LinearLayout.LayoutParams(dp(112), dp(63)))
        if (Build.VERSION.SDK_INT >= 29) Net.io.execute {
            val bmp = try { context.contentResolver.loadThumbnail(v.uri, Size(320, 180), null) } catch (e: Exception) { null }
            if (bmp != null) thumb.post { thumb.setImageBitmap(bmp) }
        }
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        col.addView(text(v.name, 16f, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        val pos = prefs().getLong("pos_${v.id}", 0L)
        val sub = duration(v.durationMs) + if (pos > 5000) " · continue from ${duration(pos)}" else ""
        col.addView(text(sub, 13f, 0xFF9C9EAD.toInt()))
        addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        setOnClickListener { play(v) }
    }

    private fun duration(ms: Long): String {
        if (ms <= 0) return "Video"
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun text(t: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(context).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        val PERMISSION: String = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

        fun hasAccess(c: Context) = c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 34 && c.checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED)

        fun load(c: Context): List<Video> {
            val out = ArrayList<Video>()
            val coll = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val cols = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION)
            try {
                c.contentResolver.query(coll, cols, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { cur ->
                    val iId = cur.getColumnIndexOrThrow(cols[0]); val iName = cur.getColumnIndexOrThrow(cols[1]); val iDur = cur.getColumnIndexOrThrow(cols[2])
                    while (cur.moveToNext() && out.size < 500) {
                        val id = cur.getLong(iId)
                        out += Video(id, ContentUris.withAppendedId(coll, id), cur.getString(iName)?.substringBeforeLast('.') ?: "Video", cur.getLong(iDur))
                    }
                }
            } catch (e: Exception) {}
            return out
        }
    }
}
