package app.layby

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Spotify on the car screen, like Spotify's own player: album art, song, "Playing from" (playlist or album),
 * Spotify's own buttons (shuffle, repeat, like…), and the lyrics in time with the song.
 * "Up next & library" shrinks the lyrics to a strip at the top and opens a panel below with the queue,
 * your Spotify library and search (the car keyboard button), without leaving the screen.
 * Spotify keeps playing the music; this screen follows and controls it. Hidden while driving like everything else.
 */
@SuppressLint("ViewConstructor")
class LyricsView(ctx: Context) : FrameLayout(ctx) {

    /** Opens Spotify's own app on the car screen (screen sharing), with its own lyrics view. */
    var onOpenSpotifyApp: (() -> Unit)? = null

    // The song's video, played where the lyrics are (Spotify is paused meanwhile).
    private var video: android.webkit.WebView? = null
    private var videoOn = false
    private val videoBtn = TextView(ctx)

    private var controller: MediaController? = null
    private var lyrics: Lyrics.Result? = null
    private var songKey = ""
    private var lineViews: List<TextView> = emptyList()
    private var current = -1
    private var running = false
    private var browsing = false
    private var tab = TAB_QUEUE

    // Left: now playing
    private val art = ImageView(ctx)
    private val title = TextView(ctx)
    private val artist = TextView(ctx)
    private val playingFrom = TextView(ctx)
    private val playBtn = ImageView(ctx)
    private val progress = View(ctx)
    private val progressBox = FrameLayout(ctx)
    private val times = TextView(ctx)
    private val actions = LinearLayout(ctx)
    private val modeBtn = TextView(ctx)
    private var actionKey = ""
    private var lastActiveId = -1L

    // Right: lyrics (full, or a strip while browsing) and the browse panel
    private val lyricsFrame = FrameLayout(ctx)
    private val scroll = ScrollView(ctx)
    private val lines = LinearLayout(ctx)
    private val message = TextView(ctx)
    private val messageBtn = TextView(ctx)
    private val messageBox = LinearLayout(ctx)
    private val panel = LinearLayout(ctx)
    private val tabs = LinearLayout(ctx)
    private val listScroll = ScrollView(ctx)
    private val list = LinearLayout(ctx)

    // Spotify library (if Spotify lets us browse it)
    private var browser: MediaBrowser? = null
    private var browserState = 0 // 0 not tried, 1 connecting, 2 connected, 3 refused
    private val path = ArrayList<Pair<String, String>>() // (mediaId, title)
    private var searchText = ""
    private var searchResults: List<MediaBrowser.MediaItem>? = null

    private val tick = object : Runnable {
        override fun run() { if (!running) return; update(); postDelayed(this, 150) }
    }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = songChanged()
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            updateButton(); updateActions()
            // Spotify sends these often; redraw the queue only when the current song in it changes,
            // otherwise the list would jump back to the top while you scroll it.
            val id = state?.activeQueueItemId ?: -1L
            if (id != lastActiveId) { lastActiveId = id; if (browsing && tab == TAB_QUEUE) renderPanel() }
        }
        override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) { if (browsing && tab == TAB_QUEUE) renderPanel() }
        override fun onQueueTitleChanged(t: CharSequence?) = updatePlayingFrom()
        override fun onSessionDestroyed() { attach(null) }
    }

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { if (running) attach(NowPlaying.controller(context)) }

    init {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF0E2A1A.toInt(), 0xFF0B0B12.toInt()))
        isClickable = true

        val left = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER // centred on the screen, not stuck to the top
            setPadding(dp(20), dp(14), dp(10), dp(10))
            addView(art.apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(0xFF1DB954.toInt(), 12); clipToOutline = true
            }, LinearLayout.LayoutParams(dp(132), dp(132)))
            addView(title.apply {
                textSize = 18f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
                gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(8), 0, 0)
            }, LinearLayout.LayoutParams(dp(240), WRAP))
            addView(artist.apply {
                textSize = 14f; setTextColor(0xFFB3B3B3.toInt()); gravity = Gravity.CENTER
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(dp(240), WRAP))
            addView(playingFrom.apply {
                textSize = 12f; setTextColor(0xFF1ED760.toInt()); gravity = Gravity.CENTER
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(4), 0, 0)
                setOnClickListener { openBrowse(TAB_QUEUE) } // "back to the playlist": what's playing next in it
            }, LinearLayout.LayoutParams(dp(240), WRAP))
            addView(progressBox.apply {
                background = rounded(0x33FFFFFF, 2)
                addView(progress.apply { background = rounded(0xFF1DB954.toInt(), 2); pivotX = 0f; scaleX = 0f }, LayoutParams(MATCH, MATCH))
            }, LinearLayout.LayoutParams(dp(210), dp(4)).apply { topMargin = dp(10) })
            addView(times.apply { textSize = 11f; setTextColor(0xFF9A9A9A.toInt()); gravity = Gravity.CENTER })
            addView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                addView(button(R.drawable.ms_prev) { if (videoOn) videoSeek(-10) else controller?.transportControls?.skipToPrevious() })
                addView(playBtn.also { styleButton(it, big = true); it.setOnClickListener { playPause() } },
                    LinearLayout.LayoutParams(dp(62), dp(62)).apply { setMargins(dp(10), 0, dp(10), 0) })
                addView(button(R.drawable.ms_next) { if (videoOn) videoSeek(30) else controller?.transportControls?.skipToNext() })
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })
            // Spotify's own extra buttons (shuffle, repeat, like…), as Spotify offers them
            addView(actions.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })
            addView(modeBtn.apply {
                textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
                background = rounded(0x33FFFFFF, 999); setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener { if (browsing) closeBrowse() else openBrowse(tab) }
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(10) })
            addView(videoBtn.apply {
                textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
                background = rounded(0x55E62117, 999); setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener { if (videoOn) closeVideo() else openVideo() }
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })
            addView(TextView(ctx).apply {
                text = "Spotify's own app  ›"; textSize = 12f; setTextColor(0xFFCCCCCC.toInt()); gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { onOpenSpotifyApp?.invoke() }
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        }

        // Lyrics
        lines.orientation = LinearLayout.VERTICAL
        scroll.apply { isVerticalScrollBarEnabled = false; addView(lines, LayoutParams(MATCH, WRAP)) }
        lyricsFrame.apply {
            addView(scroll, LayoutParams(MATCH, MATCH))
            addView(messageBox.apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = GONE
                addView(message.apply { textSize = 18f; setTextColor(0xFFDDDDDD.toInt()); gravity = Gravity.CENTER; setPadding(dp(20), 0, dp(20), 0) })
                addView(messageBtn.apply {
                    textSize = 17f; setTextColor(Color.BLACK); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
                    background = rounded(0xFF1DB954.toInt(), 999); setPadding(dp(24), dp(10), dp(24), dp(10)); visibility = GONE
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(14) })
            }, LayoutParams(MATCH, MATCH))
        }

        // Browse panel: tabs + list
        panel.apply {
            orientation = LinearLayout.VERTICAL; visibility = GONE
            background = rounded(0x22000000, 14)
            addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(tabs) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(10), dp(8), dp(10), dp(4)) })
            list.orientation = LinearLayout.VERTICAL
            listScroll.addView(list, LayoutParams(MATCH, WRAP))
            addView(listScroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }

        val right = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(lyricsFrame, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(panel, LinearLayout.LayoutParams(MATCH, 0, 0f).apply { setMargins(dp(8), dp(4), dp(12), dp(10)) })
        }

        addView(LinearLayout(ctx).apply {
            addView(left, LinearLayout.LayoutParams(dp(270), MATCH))
            addView(right, LinearLayout.LayoutParams(0, MATCH, 1f))
        }, LayoutParams(MATCH, MATCH))
        updateMode()
        updateVideoButton()
    }

    // ---------- lifecycle ----------

    fun start() {
        if (running) return
        running = true
        NowPlaying.addSessionsListener(context, sessions)
        attach(NowPlaying.controller(context))
        if (controller == null && NowPlaying.hasAccess(context) && Spotify.isInstalled(context)) Spotify.play(context)
        post(tick)
    }

    fun stop() {
        closeVideo()
        running = false
        removeCallbacks(tick)
        NowPlaying.removeSessionsListener(context, sessions)
        attach(null)
        try { browser?.disconnect() } catch (_: Exception) {}
        browser = null; browserState = 0; path.clear()
    }

    /**
     * Where a swipe on the car screen should land: the song list while the panel is open, otherwise the lyrics.
     * Android Auto only says "scrolled by so much", not where, so without this the swipe would start at the
     * last button tapped (often on the left) and the list wouldn't move.
     */
    fun scrollTarget(): android.graphics.PointF? {
        val v: View = if (browsing && panel.visibility == VISIBLE) listScroll else scroll
        if (v.width == 0 || v.visibility != VISIBLE) return null
        val loc = IntArray(2)
        v.getLocationInWindow(loc)
        return android.graphics.PointF(loc[0] + v.width / 2f, loc[1] + v.height / 2f)
    }

    /** Back on this screen: up in the library, then close the panel. Returns false when there's nothing to go back to. */
    fun back(): Boolean {
        if (videoOn) { closeVideo(); return true }
        if (browsing && tab == TAB_LIBRARY && path.size > 1) { path.removeAt(path.size - 1); loadLibrary(); return true }
        if (browsing) { closeBrowse(); return true }
        return false
    }

    /** Typed with the car keyboard while the video is up: into the box tapped on its page (e.g. YouTube sign-in). */
    fun typeIntoVideo(text: String): Boolean {
        val v = video ?: return false
        if (!videoOn) return false
        v.evaluateJavascript(Js.typeInto(text), null)
        return true
    }

    /** Typed with the car keyboard: search Spotify. */
    fun search(q: String) {
        val t = q.trim(); if (t.isEmpty()) return
        searchText = t; searchResults = null
        openBrowse(TAB_SEARCH)
        playSearch(t)
    }

    /** Asks Spotify to play the best match, as the Google Assistant does. */
    private fun playSearch(q: String) {
        val c = controller
        if (c == null) { Spotify.play(context); postDelayed({ controller?.transportControls?.playFromSearch(q, Bundle()) }, 1500) }
        else c.transportControls.playFromSearch(q, Bundle())
        searchResults = emptyList()
        if (tab == TAB_SEARCH) renderPanel()
    }

    private fun attach(c: MediaController?) {
        if (c?.sessionToken == controller?.sessionToken && c != null) return
        controller?.unregisterCallback(callback)
        controller = c
        c?.registerCallback(callback, Net.main)
        songKey = ""; actionKey = ""
        songChanged()
        updateActions()
    }

    // ---------- browse mode ----------

    private fun openBrowse(t: Int) {
        browsing = true; tab = t
        if (t == TAB_LIBRARY && browserState == 0) connectLibrary()
        updateMode(); renderPanel()
    }

    private fun closeBrowse() { browsing = false; updateMode() }

    /** Lyrics fill the right side; while browsing they shrink to a strip and the panel opens below. */
    private fun updateMode() {
        (lyricsFrame.layoutParams as? LinearLayout.LayoutParams)?.let {
            if (browsing) { it.height = dp(130); it.weight = 0f } else { it.height = 0; it.weight = 1f }
            lyricsFrame.layoutParams = it
        }
        (panel.layoutParams as? LinearLayout.LayoutParams)?.let { it.weight = if (browsing) 1f else 0f; panel.layoutParams = it }
        panel.visibility = if (browsing) VISIBLE else GONE
        if (browsing) withIcon(modeBtn, R.drawable.ms_lyrics, "Lyrics full screen") else withIcon(modeBtn, R.drawable.ms_queue, "Up next · Library · Search")
        current = -1; post { update() }
    }

    private fun renderPanel() {
        if (!browsing) return
        tabs.removeAllViews()
        listOf(TAB_QUEUE to "Up next", TAB_LIBRARY to "Your library", TAB_SEARCH to "Search").forEach { (id, label) ->
            tabs.addView(chip(label, id == tab) { tab = id; if (id == TAB_LIBRARY && browserState == 0) connectLibrary(); renderPanel() },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) })
        }
        list.removeAllViews()
        when (tab) {
            TAB_QUEUE -> renderQueue()
            TAB_LIBRARY -> renderLibrary(null)
            TAB_SEARCH -> renderSearch()
        }
    }

    private fun renderQueue() {
        val c = controller ?: run { list.addView(note("Nothing is playing on Spotify.")); return }
        val q = c.queue
        val title = c.queueTitle?.toString()
        if (!title.isNullOrBlank()) list.addView(note("Playing from  $title"))
        if (q.isNullOrEmpty()) { list.addView(note("Spotify isn't sharing what's up next right now. Try Your library or Search.")); return }
        val active = c.playbackState?.activeQueueItemId ?: -1
        val start = q.indexOfFirst { it.queueId == active }.coerceAtLeast(0)
        q.drop(start).take(80).forEach { item ->
            val d = item.description
            list.addView(row(d.title?.toString().orEmpty(), d.subtitle?.toString(), d.iconBitmap, d.iconUri?.toString(), item.queueId == active, playable = true) {
                c.transportControls.skipToQueueItem(item.queueId)
            })
        }
    }

    private fun renderSearch() {
        if (searchText.isEmpty()) { list.addView(note("Tap the keyboard button on the left and type a song, artist, album or playlist.")); return }
        val r = searchResults
        when {
            r == null -> list.addView(note("Searching “$searchText”…"))
            r.isEmpty() -> list.addView(note("Asked Spotify to play “$searchText”."))
            else -> { list.addView(note("Results for “$searchText”")); r.forEach { addItem(it) } }
        }
    }

    // ---------- Spotify library ----------

    private fun connectLibrary() {
        val comp = context.packageManager.queryIntentServices(Intent("android.media.browse.MediaBrowserService").setPackage(NowPlaying.SPOTIFY), 0)
            .firstOrNull()?.serviceInfo?.let { ComponentName(it.packageName, it.name) }
        if (comp == null) { browserState = 3; return }
        browserState = 1
        browser = MediaBrowser(context, comp, object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                browserState = 2
                val b = browser ?: return
                path.clear(); path += b.root to "Your library"
                loadLibrary()
            }
            override fun onConnectionFailed() { browserState = 3; if (tab == TAB_LIBRARY) renderPanel() }
            override fun onConnectionSuspended() { browserState = 0 }
        }, Bundle().apply { putBoolean("android.service.media.extra.RECENT", false) })
        try { browser?.connect() } catch (e: Exception) { browserState = 3 }
    }

    private var libraryItems: List<MediaBrowser.MediaItem>? = null

    private fun loadLibrary() {
        val b = browser ?: return
        val id = path.lastOrNull()?.first ?: return
        libraryItems = null
        if (tab == TAB_LIBRARY) renderPanel()
        try {
            b.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
                override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                    if (path.lastOrNull()?.first != parentId) return
                    libraryItems = children
                    if (tab == TAB_LIBRARY) renderPanel()
                    try { b.unsubscribe(parentId) } catch (_: Exception) {}
                }
                override fun onError(parentId: String) { libraryItems = emptyList(); if (tab == TAB_LIBRARY) renderPanel() }
            })
        } catch (e: Exception) { libraryItems = emptyList() }
    }

    private fun renderLibrary(@Suppress("UNUSED_PARAMETER") x: Unit?) {
        when (browserState) {
            0, 1 -> { list.addView(note("Opening your Spotify library…")); return }
            3 -> {
                list.addView(note("Spotify doesn't let other apps open your library. Use Up next or Search here, or Spotify's own app:"))
                list.addView(chip("Open Spotify's own app  ›", true) { onOpenSpotifyApp?.invoke() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { setMargins(dp(14), dp(6), 0, dp(10)) })
                return
            }
        }
        if (path.size > 1) list.addView(row("‹  " + path.dropLast(1).last().second, null, null, null, false, playable = false) { path.removeAt(path.size - 1); loadLibrary() })
        list.addView(note(path.lastOrNull()?.second ?: "Your library"))
        val items = libraryItems
        when {
            items == null -> list.addView(note("Loading…"))
            items.isEmpty() -> list.addView(note("Nothing here."))
            else -> items.forEach { addItem(it) }
        }
    }

    /** A library or search item: folders open inside the panel, songs and playlists start playing. */
    private fun addItem(it: MediaBrowser.MediaItem) {
        val d = it.description
        list.addView(row(d.title?.toString().orEmpty(), d.subtitle?.toString(), d.iconBitmap, d.iconUri?.toString(), false, playable = it.isPlayable) {
            when {
                it.isBrowsable && !it.isPlayable -> { path += (it.mediaId ?: return@row) to (d.title?.toString() ?: ""); tab = TAB_LIBRARY; loadLibrary() }
                it.mediaId != null -> {
                    val c = controller ?: browser?.let { b -> MediaController(context, b.sessionToken) }
                    c?.transportControls?.playFromMediaId(it.mediaId, Bundle())
                    if (it.isBrowsable) { path += it.mediaId!! to (d.title?.toString() ?: ""); tab = TAB_LIBRARY; loadLibrary() }
                }
            }
        })
    }

    // ---------- song & lyrics ----------

    private fun songChanged() {
        val c = controller
        if (!NowPlaying.hasAccess(context)) {
            showInfo("To follow Spotify, mg3Yaz needs “notification access”.\n\nOn the phone, open mg3Yaz → Spotify lyrics and switch it on.",
                "Open the setting on the phone") { NowPlaying.openAccessSettings(context) }
            setSong(null); return
        }
        if (c == null) {
            showInfo("Nothing is playing on Spotify.", if (Spotify.isInstalled(context)) "▶  Play Spotify" else null) { Spotify.play(context) }
            setSong(null); return
        }
        val m = c.metadata
        setSong(m)
        val t = m?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val a = m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        val al = m?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val dur = ((m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) / 1000).toInt()
        val key = "$a|$t"
        if (t.isEmpty() || key == songKey) return
        songKey = key
        lyrics = null; lineViews = emptyList(); current = -1; lines.removeAllViews()
        showInfo("Looking for the lyrics…", null) {}
        if (browsing && tab == TAB_QUEUE) renderPanel()
        Net.io.execute {
            val r = try { Lyrics.find(a, t, al, dur) } catch (e: Exception) { null }
            Net.main.post { if (songKey == key) showLyrics(r) }
        }
    }

    private fun setSong(m: MediaMetadata?) {
        title.text = m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Spotify"
        val album = m?.getString(MediaMetadata.METADATA_KEY_ALBUM)
        artist.text = listOfNotNull(m?.getString(MediaMetadata.METADATA_KEY_ARTIST), album?.takeIf { it.isNotBlank() }).joinToString(" · ")
        val bmp: Bitmap? = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        if (bmp != null) art.setImageBitmap(bmp)
        else {
            art.setImageDrawable(null)
            val uri = m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI) ?: m?.getString(MediaMetadata.METADATA_KEY_ART_URI)
            if (uri != null && uri.startsWith("http")) Images.load(uri, art)
        }
        updatePlayingFrom()
        updateButton()
    }

    private fun updatePlayingFrom() {
        val q = controller?.queueTitle?.toString()
        playingFrom.text = if (q.isNullOrBlank()) "" else "Playing from  $q  ›"
        playingFrom.visibility = if (q.isNullOrBlank()) GONE else VISIBLE
    }

    private fun showLyrics(r: Lyrics.Result?) {
        lyrics = r
        lines.removeAllViews(); current = -1
        when {
            r == null -> { showInfo("Couldn't reach the lyrics service. Check the phone's connection.", null) {}; return }
            r.instrumental -> { showInfo("♪  Instrumental", null) {}; return }
            !r.found -> { showInfo("No lyrics found for this song.", "Spotify's own lyrics  ›") { onOpenSpotifyApp?.invoke() }; return }
        }
        messageBox.visibility = GONE
        scroll.visibility = VISIBLE
        lines.setPadding(dp(16), dp(120), dp(28), dp(200))
        if (r!!.synced.isNotEmpty()) {
            lineViews = r.synced.map { l ->
                lineView(l.text.ifBlank { "♪" }).apply { setOnClickListener { controller?.transportControls?.seekTo(l.timeMs) } }
            }
        } else {
            lineViews = emptyList()
            lines.addView(lineView("Lyrics without timings for this song:", small = true))
            r.plain.lines().forEach { lines.addView(lineView(it.ifBlank { " " }).apply { setTextColor(0xFFE0E0E0.toInt()) }) }
        }
        lineViews.forEach { lines.addView(it) }
        scroll.scrollTo(0, 0)
        update()
    }

    private fun lineView(t: String, small: Boolean = false) = TextView(context).apply {
        text = t; textSize = if (small) 14f else 22f
        setTextColor(if (small) 0xFF9A9A9A.toInt() else 0x66FFFFFF)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun showInfo(text: String, button: String?, onClick: () -> Unit) {
        scroll.visibility = GONE
        messageBox.visibility = VISIBLE
        message.text = text
        messageBtn.visibility = if (button != null) VISIBLE else GONE
        messageBtn.text = button.orEmpty()
        messageBtn.setOnClickListener { onClick() }
    }

    // ---------- Spotify's own buttons (shuffle, repeat, like…) ----------

    private fun updateActions() {
        val st = controller?.playbackState
        val acts = st?.customActions.orEmpty()
        val key = acts.joinToString("|") { "${it.action}:${it.icon}:${it.name}" }
        if (key == actionKey) return
        actionKey = key
        actions.removeAllViews()
        val res = try { context.packageManager.getResourcesForApplication(controller?.packageName ?: return) } catch (e: Exception) { null }
        acts.take(5).forEach { a ->
            val icon: Drawable? = try { res?.getDrawable(a.icon, null)?.mutate()?.apply { setTint(Color.WHITE) } } catch (e: Exception) { null }
            val v: View = if (icon != null) ImageView(context).apply {
                setImageDrawable(icon); scaleType = ImageView.ScaleType.CENTER_INSIDE; setPadding(dp(11), dp(11), dp(11), dp(11))
                contentDescription = a.name
            } else TextView(context).apply { text = a.name; textSize = 11f; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
            v.background = rounded(0x33FFFFFF, 999)
            v.setOnClickListener { controller?.transportControls?.sendCustomAction(a, null) }
            actions.addView(v, LinearLayout.LayoutParams(dp(44), dp(44)).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
    }

    // ---------- timing ----------

    /** Where the song is now: Spotify reports a position and when; we move it on by the time since. */
    private fun positionMs(): Long {
        val s = controller?.playbackState ?: return 0
        var p = s.position
        if (s.state == PlaybackState.STATE_PLAYING && s.lastPositionUpdateTime > 0)
            p += ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
        return p.coerceAtLeast(0)
    }

    private fun mmss(ms: Long) = (ms / 1000).let { "%d:%02d".format(it / 60, it % 60) }

    private fun update() {
        val c = controller ?: return
        val pos = positionMs()
        val dur = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        progress.scaleX = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
        times.text = if (dur > 0) "${mmss(pos)} / ${mmss(dur)}" else ""
        val synced = lyrics?.synced ?: return
        if (synced.isEmpty()) return
        // A little early, so the highlight lands as the line starts rather than after.
        val i = synced.indexOfLast { it.timeMs <= pos + 250 }
        if (i == current) return
        lineViews.getOrNull(current)?.apply { setTextColor(0x66FFFFFF); textSize = 22f }
        current = i
        val v = lineViews.getOrNull(i) ?: return
        v.setTextColor(Color.WHITE); v.textSize = if (browsing) 24f else 28f
        v.post { scroll.smoothScrollTo(0, (v.top - scroll.height / 2 + v.height / 2).coerceAtLeast(0)) }
    }

    // ---------- the song's video ----------

    private fun updateVideoButton() {
        if (videoOn) withIcon(videoBtn, R.drawable.ms_lyrics, "Back to lyrics") else withIcon(videoBtn, R.drawable.ms_video, "Watch the video")
    }

    /**
     * Finds the song's video on YouTube ("artist song official video", first result) and plays it in the lyrics
     * area. Spotify is paused; it carries on from the same point when you go back and press play.
     */
    private fun openVideo() {
        val m = controller?.metadata ?: return
        val t = m.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        if (t.isBlank()) return
        val a = m.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        // "- Remastered 2011", "(feat. …)" and the like are rarely in YouTube titles.
        val clean = t.replace(Regex("\\s+[-–]\\s+.*(remaster|version|edit|live|mono|stereo).*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*[(\\[](feat|with|ft)\\.?[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "").trim()
        val q = java.net.URLEncoder.encode("$a $clean official video".trim(), "UTF-8")
        if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) controller?.transportControls?.pause()
        if (browsing) closeBrowse()
        val w = video ?: android.webkit.WebView(context).also { v ->
            WebSetup.configure(v, context.applicationContext)
            WebSetup.setDesktop(v, false)
            v.addJavascriptInterface(CarKeys, "LaybyCarKeys") // e.g. YouTube's sign-in box opens the car keyboard
            v.setBackgroundColor(Color.BLACK)
            v.webViewClient = CarHubWebClient()
            v.webChromeClient = android.webkit.WebChromeClient()
            lyricsFrame.addView(v, LayoutParams(MATCH, MATCH))
            video = v
        }
        videoOn = true
        scroll.visibility = GONE; messageBox.visibility = GONE; w.visibility = VISIBLE
        updateVideoButton()
        w.loadUrl("about:blank")
        Net.io.execute {
            // First video of the search; if that fails, the search page itself (tap the video there).
            val id = try {
                Regex("\"videoId\":\"([\\w-]{11})\"").find(Net.getText("https://www.youtube.com/results?search_query=$q"))?.groupValues?.get(1)
            } catch (e: Exception) { null }
            Net.main.post {
                if (!videoOn) return@post
                // Without the in-app-browser header, like the main screen: YouTube asked to sign in again otherwise.
                WebSetup.load(w, if (id != null) "https://m.youtube.com/watch?v=$id" else "https://m.youtube.com/results?search_query=$q")
                // Keep the video filling its area, centred (YouTube rebuilds its page as it loads).
                w.removeCallbacks(videoTick); w.postDelayed(videoTick, 1500)
            }
        }
    }

    /** Every second while the video is up: keep it filling the area and show its play/pause state. */
    private val videoTick = object : Runnable {
        override fun run() {
            val w = video ?: return
            if (!videoOn) return
            w.evaluateJavascript(Js.VIDEO_MODE) { r ->
                videoPlaying = r == "\"playing\""
                if (videoOn) playBtn.setImageResource(if (videoPlaying) R.drawable.ms_pause else R.drawable.ms_play)
            }
            w.postDelayed(this, 1000)
        }
    }
    private var videoPlaying = false

    private fun videoSeek(seconds: Int) { video?.evaluateJavascript(Js.seekBy(seconds), null) }

    /** Car buttons: 30 s forward or 10 s back in the song video (nothing when it isn't up). */
    fun skipVideo(forward: Boolean) { if (videoOn) videoSeek(if (forward) 30 else -10) }

    val isVideoOn: Boolean get() = videoOn
    val videoIsPlaying: Boolean get() = videoOn && videoPlaying

    private fun closeVideo() {
        if (!videoOn) return
        video?.removeCallbacks(videoTick)
        videoOn = false
        video?.apply { loadUrl("about:blank"); visibility = GONE }
        updateVideoButton()
        // Lyrics (or the message) back where they were.
        if (lyrics?.found == true) { scroll.visibility = VISIBLE; current = -1 } else messageBox.visibility = VISIBLE
        post { update() }
    }

    fun playPause() {
        // While the video is up, Play/Pause (and the car's buttons) control the video; "Back to lyrics" returns to Spotify.
        if (videoOn) { video?.evaluateJavascript(Js.PLAY_PAUSE, null); videoPlaying = !videoPlaying; playBtn.setImageResource(if (videoPlaying) R.drawable.ms_pause else R.drawable.ms_play); return }
        val c = controller ?: run { Spotify.play(context); return }
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    private fun updateButton() {
        if (videoOn) return // shows the video's state meanwhile
        playBtn.setImageResource(if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) R.drawable.ms_pause else R.drawable.ms_play)
    }

    // ---------- helpers ----------

    private fun row(t: String, sub: String?, bmp: Bitmap?, iconUri: String?, active: Boolean, playable: Boolean, onClick: () -> Unit) =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            if (active) background = rounded(0x331DB954, 10)
            if (bmp != null || iconUri != null) addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; background = rounded(0x22FFFFFF, 6); clipToOutline = true
                if (bmp != null) setImageBitmap(bmp)
                else if (iconUri!!.startsWith("http")) Images.load(iconUri, this)
                else try { setImageURI(android.net.Uri.parse(iconUri)) } catch (_: Exception) {}
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = t; textSize = 16f; setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (active) 0xFF1ED760.toInt() else Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                if (!sub.isNullOrBlank()) addView(TextView(context).apply {
                    text = sub; textSize = 13f; setTextColor(0xFFB3B3B3.toInt()); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(ImageView(context).apply { setImageResource(if (playable) R.drawable.ms_play else R.drawable.ic_back); if (!playable) rotation = 180f; setColorFilter(0xFFB3B3B3.toInt()) },
                LinearLayout.LayoutParams(dp(22), dp(22)))
            setOnClickListener { onClick() }
        }

    private fun note(t: String) = TextView(context).apply {
        text = t; textSize = 14f; setTextColor(0xFFB3B3B3.toInt()); setPadding(dp(14), dp(8), dp(14), dp(6))
    }

    private fun chip(t: String, on: Boolean, onClick: () -> Unit) = TextView(context).apply {
        text = t; textSize = 14f; setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (on) Color.BLACK else Color.WHITE)
        background = rounded(if (on) 0xFF1DB954.toInt() else 0x33FFFFFF, 999)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        setOnClickListener { onClick() }
    }

    private fun button(res: Int, onClick: () -> Unit) = ImageView(context).apply {
        setImageResource(res); styleButton(this, big = false); setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(50), dp(50))
    }

    private fun styleButton(v: ImageView, big: Boolean) {
        v.scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = dp(if (big) 15 else 12); v.setPadding(pad, pad, pad, pad)
        v.setColorFilter(if (big) Color.BLACK else Color.WHITE)
        v.background = rounded(if (big) 0xFF1DB954.toInt() else 0x33FFFFFF, 999)
    }

    /** A Material Symbols icon on the left of a text button. */
    private fun withIcon(v: TextView, res: Int, text: String, sizeDp: Int = 18) {
        v.text = text
        val d = context.getDrawable(res)?.mutate()?.apply { setTint(v.currentTextColor); setBounds(0, 0, dp(sizeDp), dp(sizeDp)) }
        v.setCompoundDrawablesRelative(d, null, null, null)
        v.compoundDrawablePadding = dp(8)
    }


    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radiusDp).toFloat() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val MATCH = LayoutParams.MATCH_PARENT
        private const val WRAP = LayoutParams.WRAP_CONTENT
        private const val TAB_QUEUE = 0
        private const val TAB_LIBRARY = 1
        private const val TAB_SEARCH = 2
    }
}
