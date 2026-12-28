package app.layby

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.net.URLEncoder

/**
 * Everything drawn on the car screen, in layers:
 *  - the web page (YouTube TV, TikTok, other services) with a thin title bar,
 *  - its full-screen video,
 *  - the phone's screen (mirror),
 *  - the Deezer + lyrics screen,
 *  - the mosaic (clock, weather, zen phrase, tiles) — always in front while driving: sound only.
 */
@SuppressLint("ViewConstructor")
class CarUi(ctx: Context, @Suppress("unused") private val withToolbar: Boolean = false) : FrameLayout(ctx) {

    val web = WebView(ctx)
    private val fullscreen = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK); visibility = GONE }
    /** Thin bar above pages: Android Auto draws its own round button top right, the bar keeps it off the page. */
    private val webBar = LinearLayout(ctx)
    private val webBarTitle = TextView(ctx)
    private val mirror = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK); visibility = GONE }
    private val mirrorHint = TextView(ctx)
    private val deezer = DeezerView(ctx).apply { visibility = GONE }
    private val dash = DashboardView(ctx)
    /** Télé (IPTV): the channel's picture, 16:9 centred on black (sound only while driving). */
    private val tv = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK); visibility = GONE }
    private val tvPicture = android.view.TextureView(ctx)
    private val tvHint = TextView(ctx)
    private var tvOpen = false

    private var fsCallback: WebChromeClient.CustomViewCallback? = null
    private var desktop = false
    /** YouTube TV: fit its 16:9 picture inside the free area, centred, black bars on the sides (the TV layout
     *  is made for 16:9, and the MG3 screen is much wider, so filling it cut the page off). */
    private var tvMode = false

    /** True while the mosaic is what you chose to see (otherwise a page, Deezer or the phone is in front). */
    private var onHome = true
    private var deezerOpen = false
    // Starts hidden: the picture only shows once CarController says the car is stopped.
    private var isDriving = true
    private var speedUnknownNow = false

    init {
        setBackgroundColor(BG)
        WebSetup.configure(web, ctx.applicationContext)
        web.addJavascriptInterface(CarKeys, "LaybyCarKeys") // tapping a text box opens the car keyboard
        web.webViewClient = CarHubWebClient()
        web.webChromeClient = CarHubChromeClient(::showFullscreen, ::hideFullscreen)
        web.setBackgroundColor(Color.BLACK)

        addView(web, FrameLayout.LayoutParams(MATCH, MATCH).apply { topMargin = dp(WEB_BAR_DP) })
        webBar.apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(16), 0, dp(16), 0)
            addView(webBarTitle.apply { setTextColor(0xFFB8B8C8.toInt()); textSize = 15f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(View(ctx), LinearLayout.LayoutParams(dp(90), 1)) // Android Auto's button sits here
        }
        addView(webBar, FrameLayout.LayoutParams(MATCH, dp(WEB_BAR_DP)))
        addView(fullscreen, FrameLayout.LayoutParams(MATCH, MATCH))
        buildMirror()
        addView(mirror, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(deezer, FrameLayout.LayoutParams(MATCH, MATCH))
        tv.addView(tvPicture, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        tv.addView(tvHint.apply { setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER; visibility = GONE },
            FrameLayout.LayoutParams(MATCH, MATCH))
        addView(tv, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(dash, FrameLayout.LayoutParams(MATCH, MATCH))

        // YouTube opens as on a TV (youtube.com/tv) with TizenTube: no ads, SponsorBlock. Other sites as pages.
        dash.onOpenSite = { site -> if (Site.baseHost(site.url).contains("youtube")) open(TizenTube.URL, false) else open(site) }
        dash.onPodcasts = { CarController.openPodcasts?.invoke() }
        dash.onClaude = { CarController.openClaude?.invoke() }
        dash.onMirror = { showMirror() }
        dash.onDeezer = { showDeezer() }
        dash.onTele = { CarController.openTele?.invoke() }
        dash.onZen = { showMirror(ZEN_IPTV) }
        dash.onShowVideo = { if (!isDriving) { onHome = false; refreshLayers() } }
        dash.onPlayPause = { mediaPlayPause(null) }
        dash.onNext = { mediaSkip(forward = true) }
        post { context.getSystemService(android.hardware.display.DisplayManager::class.java)?.registerDisplayListener(rotation, Net.main) }
    }

    // ---------- what's in front ----------

    /**
     * The mosaic shows when you chose it, and always while driving (the page or Deezer keeps playing
     * underneath: sound only). Stopped again → the page or Deezer comes back by itself.
     */
    private fun refreshLayers() {
        val mirrorOn = mirror.visibility == VISIBLE
        val mirrorSide = mirrorOn && phonePortrait() && !isDriving // phone upright: small on the right
        val showDash = onHome || isDriving || mirrorSide
        dash.visibility = if (showDash) VISIBLE else GONE
        if (showDash) dash.bringToFront()
        layoutMirror(mirrorSide)
        if (mirrorOn && !isDriving) mirror.bringToFront()
        deezer.visibility = if (!onHome && deezerOpen && !isDriving) VISIBLE else GONE
        tv.visibility = if (!onHome && tvOpen && !isDriving) VISIBLE else GONE
        if (tv.visibility == VISIBLE) { tv.bringToFront(); layoutTv() }
        if (deezer.visibility == VISIBLE) deezer.start() else deezer.stop()
        dash.setDriving(isDriving)
        dash.setStatus(when {
            speedUnknownNow && !FixedSpot.allowed() -> "La voiture ne donne pas sa vitesse : son seul"
            isDriving -> "En route : son seul"
            else -> null
        })
    }

    fun open(url: String, desktopMode: Boolean) {
        hideDeezer()
        hideMirror()
        closeTv()
        PodcastPlayer.stop() // one sound at a time
        exitFullscreen()
        onHome = false
        desktop = Sites.desktopFor(url, desktopMode)
        tvMode = TizenTube.isTv(url)
        webBarTitle.text = Sites.forUrl(context, url)?.name ?: Site.baseHost(url)
        if (tvMode) { TizenTube.ensure(context); WebSetup.setTv(web) } else WebSetup.setDesktop(web, desktop)
        WebSetup.load(web, url)
        web.visibility = VISIBLE
        applyWebBounds()
        refreshLayers()
    }

    fun open(site: Site) = open(site.url, site.desktop)

    /**
     * New car session: bring the last page back playing, but keep the mosaic in front (sound only, like
     * driving). The video never takes over the screen on connection — that left a black screen while a
     * YouTube TV page was still loading. Yaz sees his home; "Voir la vidéo" brings the picture up at a stop.
     */
    fun resumeInBackground(url: String, desktopMode: Boolean) {
        hideDeezer()
        hideMirror()
        PodcastPlayer.stop() // one sound at a time
        exitFullscreen()
        onHome = true        // the mosaic stays in front; the page plays underneath
        desktop = Sites.desktopFor(url, desktopMode)
        tvMode = TizenTube.isTv(url)
        webBarTitle.text = Sites.forUrl(context, url)?.name ?: Site.baseHost(url)
        if (tvMode) { TizenTube.ensure(context); WebSetup.setTv(web) } else WebSetup.setDesktop(web, desktop)
        WebSetup.load(web, url)
        web.visibility = VISIBLE
        applyWebBounds()
        refreshLayers()
        resumeAutoplay(background = true)
    }

    /**
     * After reopening the last page at a new car session, make sure playback actually starts: YouTube TV loads
     * the watch page paused, so nudge it a few times once it has loaded (play, or an "OK" for the TV player).
     * [background] keeps nudging while the mosaic is in front (session-start resume); otherwise it stops once
     * you're back home.
     */
    fun resumeAutoplay(background: Boolean = false) {
        val task = object : Runnable {
            var tries = 0
            var okSent = false
            override fun run() {
                if (!isAttachedToWindow || web.url == null) return
                if (!background && onHome) return
                val again = this
                web.evaluateJavascript(Js.RESUME_PLAY) { res ->
                    if (res != "\"playing\"") {
                        // YouTube TV loads the watch page paused with no <video> yet and ignores the
                        // JS-synthesised Enter (untrusted). Send one real "OK" to the web view: it
                        // reaches the page as a trusted key event and starts the TV player. Only once,
                        // because "OK" toggles play/pause.
                        if (res == "\"enter\"" && !okSent) { okSent = true; sendTvOk() }
                        if (++tries < 7) postDelayed(again, 1500)
                    }
                }
            }
        }
        postDelayed(task, 2500)
    }

    private fun sendTvOk() {
        web.requestFocus()
        val t = android.os.SystemClock.uptimeMillis()
        val code = android.view.KeyEvent.KEYCODE_DPAD_CENTER
        web.dispatchKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, code, 0))
        web.dispatchKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, code, 0))
    }

    fun showDeezer() {
        hideMirror()
        closeTv()
        web.evaluateJavascript(Js.PAUSE_ALL, null)
        PodcastPlayer.stop()
        exitFullscreen()
        onHome = false; deezerOpen = true
        if (NowPlaying.controller(context) == null) Deezer.play(context)
        refreshLayers()
    }

    private fun hideDeezer() { deezerOpen = false; deezer.stop(); deezer.visibility = GONE }

    // ---------- Télé (IPTV) ----------

    /** Plays a channel: the picture at a stop, the sound only while driving (the mosaic stays in front). */
    fun playTv(ch: Iptv.Channel) {
        hideDeezer(); hideMirror(); exitFullscreen()
        web.evaluateJavascript(Js.PAUSE_ALL, null)
        onHome = false; tvOpen = true
        IptvPlayer.attach(tvPicture)
        IptvPlayer.play(context, ch)
        refreshLayers()
    }

    private fun closeTv() { if (!tvOpen && !IptvPlayer.active) return; tvOpen = false; IptvPlayer.stop(); tv.visibility = GONE }

    private val tvListener: () -> Unit = {
        tvHint.text = IptvPlayer.error ?: ""
        tvHint.visibility = if (IptvPlayer.error != null) VISIBLE else GONE
    }

    /** 16:9 picture as big as the free area allows, centred. */
    private fun layoutTv() {
        val freeW = (width - safeL - safeR).coerceAtLeast(1); val freeH = (height - safeT - safeB).coerceAtLeast(1)
        val w = minOf(freeW, freeH * 16 / 9); val h = w * 9 / 16
        val lp = tvPicture.layoutParams as FrameLayout.LayoutParams
        if (lp.width != w || lp.height != h || lp.leftMargin != safeL) {
            lp.width = w; lp.height = h; lp.gravity = Gravity.TOP or Gravity.START
            lp.leftMargin = safeL + (freeW - w) / 2; lp.topMargin = safeT + (freeH - h) / 2
            tvPicture.layoutParams = lp
        }
    }

    /** The mosaic (what plays keeps playing). */
    fun showHomeMosaic() {
        exitFullscreen()
        hideMirror()
        onHome = true
        dash.start()
        dash.buildTiles(force = true)
        refreshLayers()
    }

    fun showDashboard() = showHomeMosaic()

    /** A new zen sentence on the mosaic (asked through Claude). */
    fun newZen(): String = Zen.next(context).also { dash.showZen(it) }
    fun hideDashboard() {}
    fun leaveAll() {}
    fun leaveTv() {}

    /** Back: leave full screen, then go back in the page, then return to the mosaic. False when already home. */
    fun backInside(): Boolean {
        if (onHome) return false
        if (webBack()) return true
        showHomeMosaic()
        return true
    }

    /** Back inside a page: leaves full screen, then goes back in its history. False when there's nothing left. */
    fun webBack(): Boolean {
        if (tvOpen) return false
        if (fullscreen.visibility == VISIBLE) { exitFullscreen(); return true }
        if (!onHome && !deezerOpen && mirror.visibility != VISIBLE && web.canGoBack()) { web.goBack(); return true }
        return false
    }

    fun back() { if (!backInside()) showHomeMosaic() }

    /** Back from the car's controls. False when there's nothing to go back to (the app can close). */
    fun handleBack(): Boolean = backInside()

    fun toggleFill() { if (!onHome) web.evaluateJavascript(Js.FILL_VIDEO, null) }

    /** Where a car swipe should start: where the last tap was (null), or the middle in full screen. */
    fun scrollTarget(@Suppress("UNUSED_PARAMETER") lastX: Float, @Suppress("UNUSED_PARAMETER") lastY: Float): android.graphics.PointF? = null

    fun typeText(text: String) {
        if (onHome || web.url == null) { openTyped(text); return }
        web.evaluateJavascript(Js.typeInto(text)) { r -> if (r != "true") openTyped(text) }
    }

    private fun openTyped(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val q = URLEncoder.encode(t, "UTF-8")
        when {
            t.startsWith("http://") || t.startsWith("https://") -> open(t, desktop)
            !t.contains(' ') && t.contains('.') -> open("https://$t", desktop)
            TizenTube.isTv(web.url) -> open("${TizenTube.URL}#/search?q=$q", false)
            else -> open("https://www.google.com/search?q=$q", desktop)
        }
    }

    private fun showFullscreen(view: View, cb: WebChromeClient.CustomViewCallback) {
        fullscreen.removeAllViews()
        fullscreen.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
        fullscreen.visibility = VISIBLE
        fsCallback = cb
        applyWebBounds()
        refreshLayers()
    }

    private fun hideFullscreen() {
        fullscreen.removeAllViews()
        fullscreen.visibility = GONE
        fsCallback = null
    }

    /** Leaves a page's full-screen video and tells the page, so the video is back in its place. */
    private fun exitFullscreen() {
        val cb = fsCallback
        hideFullscreen()
        try { cb?.onCustomViewHidden() } catch (_: Exception) {}
    }

    // ---------- driving ----------

    fun setDriving(driving: Boolean) { isDriving = driving; refreshLayers() }

    fun setParkedInfo(speedUnknown: Boolean, @Suppress("UNUSED_PARAMETER") secondsLeft: Int) {
        if (speedUnknown != speedUnknownNow) { speedUnknownNow = speedUnknown; refreshLayers() }
    }

    fun setSpeedUnknown(@Suppress("UNUSED_PARAMETER") unknown: Boolean) {}

    // ---------- sound: steering-wheel buttons, the media card and the mosaic's bar ----------

    fun pauseAll() { web.evaluateJavascript(Js.PAUSE_ALL, null) }

    /** Play/pause what plays. [wantPlaying] null = toggle. */
    fun mediaPlayPause(wantPlaying: Boolean?) {
        when {
            PodcastPlayer.active -> when (wantPlaying) { true -> PodcastPlayer.play(); false -> PodcastPlayer.pause(); null -> PodcastPlayer.playPause() }
            IptvPlayer.active -> when (wantPlaying) { true -> IptvPlayer.play(); false -> IptvPlayer.pause(); null -> IptvPlayer.playPause() }
            web.url != null && !deezerOpen -> web.evaluateJavascript(when (wantPlaying) { true -> Js.PLAY; false -> Js.PAUSE_ALL; null -> Js.PLAY_PAUSE }, null)
            else -> NowPlaying.controller(context)?.let { c ->
                val playing = c.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
                if (wantPlaying ?: !playing) c.transportControls.play() else c.transportControls.pause()
            }
        }
    }

    /** Next / previous: 30 s forward or 10 s back in a video; next or previous episode or song otherwise. */
    fun mediaSkip(forward: Boolean) {
        when {
            PodcastPlayer.active -> PodcastPlayer.skip(forward)
            IptvPlayer.active -> IptvPlayer.skip(forward)
            web.url != null && !deezerOpen -> web.evaluateJavascript(Js.seekBy(if (forward) 30 else -10), null)
            else -> NowPlaying.controller(context)?.transportControls?.let { if (forward) it.skipToNext() else it.skipToPrevious() }
        }
    }

    /** Whether the page is playing, and its title, for the car's media card. */
    fun mediaStatus(cb: (Boolean, String) -> Unit) {
        if (web.url == null) cb(false, "") else web.evaluateJavascript(Js.IS_PLAYING) { r -> cb(r == "true", web.title.orEmpty()) }
    }

    /** The current YouTube video's thumbnail URL, for the media card next to Maps; '' if none. */
    fun mediaArt(cb: (String) -> Unit) {
        if (web.url == null || !TizenTube.isTv(web.url)) { cb(""); return }
        web.evaluateJavascript(Js.MEDIA_ART) { r ->
            cb(r?.trim()?.removeSurrounding("\"")?.replace("\\/", "/")?.takeIf { it.startsWith("http") } ?: "")
        }
    }

    /** What plays, shown on the mosaic's "now playing" bar. */
    private val nowPoll = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            if (dash.visibility == VISIBLE) when {
                PodcastPlayer.active -> dash.setNowPlaying(PodcastPlayer.current?.title ?: "", PodcastPlayer.isPlaying, video = false)
                IptvPlayer.active -> dash.setNowPlaying("Télé · ${IptvPlayer.current?.name ?: ""}", IptvPlayer.isPlaying, video = true)
                web.url != null && !deezerOpen -> mediaStatus { playing, title ->
                    dash.setNowPlaying(webBarTitle.text?.toString()?.ifBlank { null } ?: title, playing, video = true) }
                else -> {
                    val c = if (NowPlaying.hasAccess(context)) NowPlaying.controller(context) else null
                    val m = c?.metadata
                    val t = listOfNotNull(m?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE), m?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)).joinToString(" · ")
                    dash.setNowPlaying(t, c?.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING, video = deezerOpen)
                }
            }
            postDelayed(this, 1500)
        }
    }

    // ---------- layout inside Android Auto's free area ----------

    private var safeL = 0; private var safeT = 0; private var safeR = 0; private var safeB = 0
    private var lastInsets = ""
    private var lastTvBox = ""

    /** Insets (pixels) of the part Android Auto keeps clear: everything lays itself out inside it. */
    fun setSafeArea(left: Int, top: Int, right: Int, bottom: Int) {
        safeL = left; safeT = top; safeR = right; safeB = bottom
        deezer.setPadding(left, top, right, bottom)
        applyWebBounds()
        lastInsets = ""
        refreshLayers()
    }

    /**
     * Places the web page (and its full-screen video) in the free area. YouTube TV is letterboxed to a
     * centred 16:9 box so the whole TV layout stays visible, with black bars on the sides; other pages fill
     * the free area with the thin title bar on top.
     */
    private fun applyWebBounds() {
        val webLp = web.layoutParams as? FrameLayout.LayoutParams ?: return
        val fsLp = fullscreen.layoutParams as? FrameLayout.LayoutParams
        val freeW = width - safeL - safeR
        val freeH = height - safeT - safeB
        if (tvMode && freeW > 0 && freeH > 0) {
            webBar.visibility = GONE
            setBackgroundColor(Color.BLACK)
            var boxW = freeW; var boxH = boxW * 9 / 16
            if (boxH > freeH) { boxH = freeH; boxW = boxH * 16 / 9 }
            val left = safeL + (freeW - boxW) / 2
            val top = safeT + (freeH - boxH) / 2
            val right = width - left - boxW
            val bottom = height - top - boxH
            webLp.setMargins(left, top, right, bottom); web.layoutParams = webLp
            fsLp?.let { it.setMargins(left, top, right, bottom); fullscreen.layoutParams = it }
            val box = "${boxW}x$boxH @ $left,$top in free ${freeW}x$freeH of ${width}x$height"
            if (box != lastTvBox) { lastTvBox = box; DebugLog.log("YouTube TV 16:9 box: $box") }
        } else {
            webBar.visibility = VISIBLE
            setBackgroundColor(BG)
            webLp.setMargins(safeL, safeT + dp(WEB_BAR_DP), safeR, safeB); web.layoutParams = webLp
            fsLp?.let { it.setMargins(0, 0, 0, 0); fullscreen.layoutParams = it }
        }
        (webBar.layoutParams as? FrameLayout.LayoutParams)?.let { it.setMargins(safeL, safeT, safeR, 0); webBar.layoutParams = it }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyWebBounds()
    }

    private fun phoneMetrics(): android.util.DisplayMetrics {
        val m = android.util.DisplayMetrics()
        val d = context.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        @Suppress("DEPRECATION") d?.getRealMetrics(m)
        return m
    }

    private fun phonePortrait(): Boolean { val m = phoneMetrics(); return m.heightPixels >= m.widthPixels }

    /** Phone upright: a narrow panel on the right, the mosaic keeps the rest. Phone sideways: the whole free area. */
    private fun layoutMirror(side: Boolean) {
        val lp = mirror.layoutParams as? FrameLayout.LayoutParams ?: return
        var dashRight = safeR
        if (side) {
            val m = phoneMetrics()
            val freeH = (height - safeT - safeB).coerceAtLeast(1)
            val ratio = if (m.heightPixels > 0) m.widthPixels.toFloat() / m.heightPixels else 0.46f
            val panelW = (freeH * ratio).toInt() + dp(8)
            lp.width = panelW + safeR; lp.height = MATCH; lp.gravity = Gravity.END or Gravity.TOP
            mirror.setPadding(0, safeT, safeR, safeB)
            mirror.setBackgroundColor(Color.TRANSPARENT)
            dashRight = safeR + panelW + dp(8)
        } else {
            lp.width = MATCH; lp.height = MATCH; lp.gravity = Gravity.NO_GRAVITY
            mirror.setPadding(safeL, safeT, safeR, safeB)
            mirror.setBackgroundColor(Color.BLACK)
        }
        mirror.layoutParams = lp
        val key = "$safeL,$safeT,$dashRight,$safeB"
        if (key != lastInsets) { lastInsets = key; dash.setInsets(safeL, safeT, dashRight, safeB) }
    }

    private val rotation = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) { if (displayId == android.view.Display.DEFAULT_DISPLAY) post { refreshLayers() } }
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
    }

    // ---------- the phone's screen ----------

    private fun buildMirror() {
        val tex = android.view.TextureView(context)
        tex.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
            var s: android.view.Surface? = null
            override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                s = android.view.Surface(st); Mirror.setSurface(s, w, h, resources.displayMetrics.densityDpi)
            }
            override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                Mirror.setSurface(s, w, h, resources.displayMetrics.densityDpi)
            }
            override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                Mirror.setSurface(null, 0, 0, 0); s?.release(); s = null; return true
            }
            override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
        }
        mirror.addView(tex, FrameLayout.LayoutParams(MATCH, MATCH))
        mirrorHint.apply {
            setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER
            setPadding(dp(40), 0, dp(40), 0); setBackgroundColor(0xEE0B0F1A.toInt())
        }
        mirror.addView(mirrorHint, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private val mirrorListener: (Boolean) -> Unit = { updateMirrorHint() }

    private fun updateMirrorHint() {
        if (Mirror.isRunning) { mirrorHint.visibility = GONE; return }
        mirrorHint.visibility = VISIBLE
        mirrorHint.text = "Regarde ton téléphone : touche « Commencer » pour partager l'écran.\n\n" +
            "Rien ne s'affiche ? Déverrouille le téléphone, puis touche de nouveau la tuile Téléphone."
    }

    fun showMirror(openApp: String? = null) {
        hideDeezer()
        exitFullscreen()
        web.evaluateJavascript(Js.PAUSE_ALL, null)
        onHome = false
        mirror.visibility = VISIBLE
        updateMirrorHint()
        closeTv()
        if (!Mirror.isRunning) Mirror.start(context.applicationContext, openApp)
        else if (openApp != null) context.packageManager.getLaunchIntentForPackage(openApp)?.let {
            runCatching { context.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        refreshLayers()
    }

    private fun hideMirror() {
        if (mirror.visibility != VISIBLE) return
        mirror.visibility = GONE
        Mirror.stop()
        refreshLayers()
    }

    // ---------- lifecycle ----------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (mirrorListener !in Mirror.listeners) Mirror.listeners.add(mirrorListener)
        if (tvListener !in IptvPlayer.listeners) IptvPlayer.listeners.add(tvListener)
        if (IptvPlayer.active) IptvPlayer.attach(tvPicture)
        dash.start()
        removeCallbacks(nowPoll); post(nowPoll)
        // A link shared from the phone before the app was on the car.
        CarController.pendingLink?.let { (u, d) -> CarController.pendingLink = null; post { open(u, d) } }
    }

    override fun onDetachedFromWindow() {
        IptvPlayer.listeners.remove(tvListener)
        IptvPlayer.attach(null)
        Mirror.listeners.remove(mirrorListener)
        context.getSystemService(android.hardware.display.DisplayManager::class.java)?.unregisterDisplayListener(rotation)
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** Zen IPTV (app.zeniptv.mobile): opened on the phone and shown through the phone's screen tile. */
        const val ZEN_IPTV = "app.zeniptv.mobile"
        private const val BG = 0xFF0B0D14.toInt()
        private const val WEB_BAR_DP = 52
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
