package app.layby.tv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import app.layby.Images
import app.layby.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live TV, used both on the car screen and in the phone app.
 * Home: continue watching, favourites, folders, then countries. Inside: lists with back and home buttons.
 * Player: full screen in landscape; in portrait the picture sits on top with details and channels below.
 */
@SuppressLint("ViewConstructor")
class TvView(ctx: Context, private val openWeb: (String, Boolean) -> Unit) : FrameLayout(ctx) {

    // ----- browsing -----
    private val browse = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val header = LinearLayout(ctx)
    private val headerTitle = TextView(ctx)
    private val headerCount = TextView(ctx)
    private val chipsScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
    private val homeScroll = ScrollView(ctx)
    private val homeCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val pageList = ListView(ctx)

    // ----- player -----
    private val playerArea = FrameLayout(ctx).apply { setBackgroundColor(BG); visibility = GONE }
    private val videoBox = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK) }
    private val texture = TextureView(ctx)
    private val subtitleView = SubtitleView(ctx)
    private val fullOverlay = FrameLayout(ctx)
    private val miniOverlay = FrameLayout(ctx)
    private val fullTitle = TextView(ctx)
    private val fullSub = TextView(ctx)
    private val fullButtons = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
    private val statusLine = TextView(ctx)
    private val panel = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
    private val panelHead = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val zapList = ListView(ctx)
    private val sheet = FrameLayout(ctx).apply { visibility = GONE }
    private var player: TvPlayer? = null
    private var videoW = 16; private var videoH = 9

    // ----- hooks for the phone app (null in the car) -----
    /** 0 = browsing, 1 = picture on top (portrait), 2 = full screen. */
    var onPlayerMode: ((Int) -> Unit)? = null
    /** Ask the phone to turn sideways (true) or back upright (false). */
    var onFullScreen: ((Boolean) -> Unit)? = null
    var onCast: ((Channel, String) -> Unit)? = null
    var onExternal: ((Channel, String) -> Unit)? = null
    var onOpenRecording: ((Recording) -> Unit)? = null
    var onNeedExactAlarms: (() -> Unit)? = null

    private var playList: List<Channel> = emptyList()
    private var fullRequested = false
    private var mode = 0

    /** null = home; "country:IT", "folder:<name>", "fav", "recent", "search:<q>", "recordings" */
    private var page: String? = null
    private var group: String? = null

    private val listener: () -> Unit = { if (!isPlaying) render() }
    private val recListener: () -> Unit = { if (!isPlaying && (page == "recordings" || page == null)) render() }
    private val ticker = object : Runnable {
        override fun run() { if (!isPlaying) render(); postDelayed(this, 60_000) }
    }
    private val hideOverlays = Runnable { fullOverlay.visibility = GONE; miniOverlay.visibility = GONE }

    init {
        setBackgroundColor(BG)
        buildHeader()
        browse.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
        browse.addView(chipsScroll, LinearLayout.LayoutParams(MATCH, WRAP))
        homeScroll.addView(homeCol, FrameLayout.LayoutParams(MATCH, WRAP))
        browse.addView(homeScroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        pageList.apply { divider = null; dividerHeight = 0; selector = rounded(0x14FFFFFF, 0f); visibility = GONE; setPadding(0, 0, 0, dp(24)); clipToPadding = false }
        browse.addView(pageList, LinearLayout.LayoutParams(MATCH, 0, 1f))
        addView(browse, FrameLayout.LayoutParams(MATCH, MATCH))
        buildPlayer()
        addView(playerArea, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(sheet, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        TvRepo.addListener(listener)
        TvRecorder.listener = recListener
        TvRepo.ensureLoaded(context)
        render()
        postDelayed(ticker, 60_000)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { if (isPlaying) layoutPlayer() }
    }

    override fun onDetachedFromWindow() {
        TvRepo.removeListener(listener)
        if (TvRecorder.listener === recListener) TvRecorder.listener = null
        removeCallbacks(ticker)
        player?.release(); player = null
        super.onDetachedFromWindow()
    }

    // ---------- public ----------

    val isPlaying get() = playerArea.visibility == VISIBLE

    /** Returns false when there is nothing to go back to inside TV. */
    fun back(): Boolean {
        if (sheet.visibility == VISIBLE) { sheet.visibility = GONE; return true }
        if (isPlaying) {
            if (mode == 2 && fullRequested && onFullScreen != null) setFull(false) else closePlayer()
            return true
        }
        if (page != null) { page = null; group = null; render(); return true }
        return false
    }

    fun home() { sheet.visibility = GONE; if (isPlaying) closePlayer(); page = null; group = null; render() }

    fun openPage(p: String) { if (isPlaying) closePlayer(); page = p; group = null; render() }

    fun search(q: String) = openPage("search:$q")


    fun playPause() { player?.togglePause() }
    fun pause() { player?.pause() }

    /** Live TV was left (another screen, the app closed, the car disconnected): close the stream for real. */
    fun leave() { player?.park() }

    // ---------- browsing ----------

    private fun buildHeader() {
        header.apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(18), dp(10))
            addView(iconButton(R.drawable.ic_back) { back() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(iconButton(R.drawable.ic_home) { home() }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8) })
            addView(headerTitle.apply {
                textSize = 21f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(14), 0, dp(8), 0)
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(headerCount.apply { textSize = 13f; setTextColor(MUTED) })
        }
    }

    fun render() {
        if (page == null) {
            header.visibility = GONE; chipsScroll.visibility = GONE; pageList.visibility = GONE
            homeScroll.visibility = VISIBLE
            renderHome()
        } else {
            header.visibility = VISIBLE; homeScroll.visibility = GONE; pageList.visibility = VISIBLE
            renderPage(page!!)
        }
    }

    private fun renderHome() {
        val c = context
        homeCol.removeAllViews()
        val sources = TvSources.all(c)
        val chans = TvRepo.channels
        homeCol.addView(statusChip(), LinearLayout.LayoutParams(WRAP, WRAP).apply { setMargins(dp(20), dp(16), dp(20), 0) })

        if (sources.isEmpty() || chans.isEmpty()) {
            homeCol.addView(emptyState(sources.isEmpty()), LinearLayout.LayoutParams(MATCH, WRAP))
            return
        }
        val byKey = chans.associateBy { it.key }
        val recents = TvRepo.recents(c).mapNotNull { byKey[it] }
        val favs = TvRepo.favourites(c).mapNotNull { byKey[it] }
        if (recents.isNotEmpty()) homeCol.addView(row("Continue watching", recents) { openPage("recent") })
        if (favs.isNotEmpty()) homeCol.addView(row("Favourites", favs) { openPage("fav") })
        TvRepo.folders(c).forEach { (name, keys) ->
            val list = keys.mapNotNull { byKey[it] }
            if (list.isNotEmpty()) homeCol.addView(row(name, list) { openPage("folder:$name") })
        }

        val recs = TvRecorder.all(c)
        val busy = recs.count { it.status == TvRecorder.RECORDING }
        val planned = recs.count { it.status == TvRecorder.SCHEDULED }
        val saved = recs.count { it.status == TvRecorder.DONE }
        if (recs.isNotEmpty()) {
            homeCol.addView(sectionTitle("Recordings"))
            homeCol.addView(listRow("⏺", "Recordings", listOfNotNull(
                if (busy > 0) "$busy recording now" else null, if (planned > 0) "$planned planned" else null, if (saved > 0) "$saved saved" else null,
            ).joinToString(" · ")) { openPage("recordings") })
        }

        homeCol.addView(sectionTitle("Countries"))
        TvRepo.byCountry().forEach { (code, list) ->
            homeCol.addView(listRow(Countries.flag(code), Countries.name(code), "${list.size} channels") { openPage("country:$code") })
        }
        homeCol.addView(View(c), LinearLayout.LayoutParams(1, dp(28)))
    }

    private fun statusChip(): View = text(sourcesSummary(), 12f, color = 0xFFC9CAD4.toInt()).apply {
        val bad = TvSources.status(context).values.any { !it.ok }
        setCompoundDrawablesRelativeWithIntrinsicBounds(GradientDrawable().apply {
            shape = GradientDrawable.OVAL; setColor(if (TvRepo.loading) 0xFFE0B64A.toInt() else if (bad) 0xFFE0794A.toInt() else 0xFF4AC07A.toInt()); setSize(dp(8), dp(8))
        }, null, null, null)
        compoundDrawablePadding = dp(8)
        background = rounded(CARD, dp(999).toFloat()); setPadding(dp(12), dp(7), dp(14), dp(7))
    }

    private fun emptyState(noSources: Boolean): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(28), dp(24), dp(24))
        addView(text(if (noSources) "Add your playlists to start" else if (TvRepo.loading) "Loading your channels…" else "No channels found", 24f, bold = true))
        addView(text(
            if (noSources) "On your phone, open mg3Yaz → Sources & folders, and add a playlist you have the rights to (M3U link or Xtream login). If one stops working, the next takes over by itself."
            else if (TvRepo.loading) "Downloading channels, logos and the TV guide. The first time can take a minute."
            else "Check your sources on the phone: ${TvRepo.lastError}",
            15f, color = MUTED).apply { setPadding(0, dp(10), 0, dp(20)) })
    }

    /** A row of small logo squares; "See all" opens the full list. */
    private fun row(title: String, list: List<Channel>, seeAll: () -> Unit): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionTitle(title), LinearLayout.LayoutParams(0, WRAP, 1f))
            if (list.size > 4) addView(text("See all", 13f, bold = true, color = MUTED).apply {
                setPadding(dp(12), dp(18), dp(20), dp(8)); setOnClickListener { seeAll() }
            })
        })
        val r = LinearLayout(context).apply { setPadding(dp(20), 0, dp(12), 0) }
        list.take(30).forEach { ch -> r.addView(smallTile(ch, list), LinearLayout.LayoutParams(dp(96), WRAP).apply { rightMargin = dp(12) }) }
        addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(r) })
    }

    private fun smallTile(ch: Channel, list: List<Channel>): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(logoSquare(ch, 96), LinearLayout.LayoutParams(dp(96), dp(96)))
        addView(text(ch.name, 12f, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(6), 0, 0) })
        Epg.now(ch)?.let { addView(text(it.title, 11f, color = MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }) }
        setOnClickListener { play(ch, list) }
        setOnLongClickListener { TvRepo.toggleFavourite(context, ch.key); render(); true }
    }

    /** One line with an emoji (flag) or icon, a title, a detail and a chevron. */
    private fun listRow(emoji: String, title: String, sub: String, onClick: () -> Unit): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(10), dp(16), dp(10))
        addView(text(emoji, 24f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(40), WRAP))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
            addView(text(title, 16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (sub.isNotBlank()) addView(text(sub, 13f, color = MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(ImageView(context).apply { setImageResource(R.drawable.ic_chevron); alpha = 0.5f }, LinearLayout.LayoutParams(dp(22), dp(22)))
        isClickable = true
        background = rounded(0x00000000, 0f)
        setOnClickListener { onClick() }
    }

    private fun renderPage(p: String) {
        val c = context
        if (p == "recordings") { renderRecordings(); return }
        val (title, list) = when {
            p.startsWith("country:") -> p.removePrefix("country:").let { code -> "${Countries.flag(code)}  ${Countries.name(code)}" to TvRepo.channels.filter { it.country == code } }
            p.startsWith("folder:") -> p.removePrefix("folder:").let { n -> n to TvRepo.folders(c)[n].orEmpty().mapNotNull { TvRepo.find(it) } }
            p == "fav" -> "Favourites" to TvRepo.favourites(c).mapNotNull { TvRepo.find(it) }
            p == "recent" -> "Continue watching" to TvRepo.recents(c).mapNotNull { TvRepo.find(it) }
            p.startsWith("search:") -> p.removePrefix("search:").let { q -> "“$q”" to TvRepo.search(q) }
            else -> "Channels" to emptyList()
        }
        headerTitle.text = title
        val groups = list.flatMap { it.groups }.distinct()
        if (p.startsWith("country:") && groups.size > 1) {
            val chips = LinearLayout(c).apply { setPadding(dp(16), dp(2), dp(16), dp(10)) }
            (listOf("All") + groups).forEach { g ->
                val selected = (g == "All" && group == null) || g == group
                chips.addView(text(g, 13f, bold = selected, color = if (selected) BG else 0xFFC9CAD4.toInt()).apply {
                    background = rounded(if (selected) TEXT else CARD, dp(10).toFloat())
                    setPadding(dp(14), dp(9), dp(14), dp(9))
                    setOnClickListener { group = if (g == "All") null else g; render() }
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) })
            }
            chipsScroll.removeAllViews(); chipsScroll.addView(chips); chipsScroll.visibility = VISIBLE
        } else chipsScroll.visibility = GONE
        val shown = list.filter { group == null || group in it.groups }
        headerCount.text = "${shown.size} channels"
        pageList.adapter = ChannelAdapter(shown, null, showWhere = !p.startsWith("country:")) { ch -> play(ch, shown) }
    }

    // ---------- channel list rows ----------

    private inner class ChannelAdapter(val items: List<Channel>, val currentKey: (() -> String?)?, val showWhere: Boolean = false, val onPick: (Channel) -> Unit) : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val ch = items[p]
            val v = (convert as? ChannelRow) ?: ChannelRow()
            v.bind(ch, currentKey?.invoke() == ch.key, showWhere)
            v.setOnClickListener { onPick(ch) }
            v.setOnLongClickListener { TvRepo.toggleFavourite(context, ch.key); notifyDataSetChanged(); true }
            return v
        }
    }

    private inner class ChannelRow : LinearLayout(context) {
        val logo = logoSquare(null, 56)
        val name = text("", 15f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val sub = text("", 13f, color = MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val loc = text("", 12f, color = 0xFF7FA7E8.toInt()).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val bar = FrameLayout(context).apply { background = rounded(0xFF2E3040.toInt(), dp(2).toFloat()) }
        val fill = View(context).apply { background = rounded(ACCENT, dp(2).toFloat()) }
        val heart = ImageView(context).apply { setImageResource(R.drawable.ic_heart_filled); alpha = 0.8f }

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(logo, LinearLayout.LayoutParams(dp(56), dp(56)))
            bar.addView(fill, FrameLayout.LayoutParams(0, MATCH))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0)
                addView(name); addView(sub); addView(loc)
                addView(bar, LinearLayout.LayoutParams(dp(120), dp(3)).apply { topMargin = dp(6) })
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(heart, LinearLayout.LayoutParams(dp(18), dp(18)))
        }

        fun bind(ch: Channel, current: Boolean, showWhere: Boolean) {
            loc.visibility = if (showWhere) VISIBLE else GONE
            if (showWhere) loc.text = where(ch)
            setLogo(logo, ch)
            name.text = ch.name
            name.setTextColor(if (current) ACCENT else TEXT)
            val now = Epg.now(ch)
            sub.text = now?.let { "${it.title} · until ${hm(it.stop)}" } ?: ch.group
            bar.visibility = if (now != null) VISIBLE else GONE
            if (now != null) fill.layoutParams = FrameLayout.LayoutParams((dp(120) * now.progress()).toInt(), MATCH)
            heart.visibility = if (TvRepo.isFavourite(context, ch.key)) VISIBLE else GONE
            setBackgroundColor(if (current) 0x1AE94560 else 0)
        }
    }

    // ---------- logos ----------

    /** A rounded square holding the channel logo, on a light or dark backdrop depending on the logo. */
    private inner class LogoBox(sizeDp: Int) : FrameLayout(context) {
        val initials = text("", if (sizeDp > 70) 18f else 14f, bold = true, color = MUTED).apply { gravity = Gravity.CENTER }
        val img = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val plate = rounded(PLATE_DARK, dp(if (sizeDp > 70) 16 else 12).toFloat())
        init {
            background = plate
            clipToOutline = true
            addView(initials, FrameLayout.LayoutParams(MATCH, MATCH))
            val pad = dp(sizeDp) / 8
            img.setPadding(pad, pad, pad, pad)
            addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
        }
    }

    private fun logoSquare(ch: Channel?, sizeDp: Int): LogoBox = LogoBox(sizeDp).also { if (ch != null) setLogo(it, ch) }

    private fun setLogo(box: LogoBox, ch: Channel) {
        box.initials.text = ch.name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase()
        box.initials.visibility = VISIBLE
        box.plate.setColor(PLATE_DARK)
        val url = Logos.forChannel(ch)
        Images.load(url, box.img) { bmp ->
            box.initials.visibility = GONE
            box.plate.setColor(plateFor(url, bmp))
        }
    }

    /** Dark logos on transparent backgrounds get a light plate; everything else stays dark. */
    private fun plateFor(url: String, b: Bitmap): Int = PLATES.getOrPut(url) {
        if (!b.hasAlpha()) return@getOrPut PLATE_DARK
        var lum = 0.0; var n = 0; var transparent = 0; var total = 0
        val sx = maxOf(1, b.width / 24); val sy = maxOf(1, b.height / 24)
        var y = 0
        while (y < b.height) {
            var x = 0
            while (x < b.width) {
                val p = try { b.getPixel(x, y) } catch (e: Exception) { 0 }
                total++
                if (Color.alpha(p) > 140) { lum += (0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)) / 255; n++ }
                else transparent++
                x += sx
            }
            y += sy
        }
        if (n == 0 || transparent < total / 10) PLATE_DARK else if (lum / n < 0.42) PLATE_LIGHT else PLATE_DARK
    }

    // ---------- recordings ----------

    private fun renderRecordings() {
        val c = context
        chipsScroll.visibility = GONE
        headerTitle.text = "Recordings"
        val recs = TvRecorder.sorted(c)
        headerCount.text = "Free: ${TvRecorder.fmtGb(TvRecorder.freeGb())}"
        val df = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())
        pageList.adapter = object : BaseAdapter() {
            override fun getCount() = maxOf(1, recs.size)
            override fun getItem(p: Int) = recs.getOrNull(p)
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
                val r = recs.getOrNull(p) ?: return text("Nothing recorded yet. While watching, tap ⏺ to record what's on now or later.", 15f, color = MUTED).apply { setPadding(dp(20), dp(20), dp(20), dp(20)) }
                val (icon, state) = when (r.status) {
                    TvRecorder.RECORDING -> "🔴" to "Recording now · ${TvRecorder.fmtBytes(r.bytes)} so far · until ${hm(r.end + TvRecorder.LATE_MS)}"
                    TvRecorder.SCHEDULED -> "⏰" to "Planned · ${df.format(Date(r.start))}–${hm(r.end)}"
                    TvRecorder.DONE -> "🎬" to "Saved · ${TvRecorder.fmtBytes(r.bytes)}${if (r.message.isNotBlank()) " · ${r.message}" else ""}"
                    TvRecorder.CANCELLED -> "⏹" to "Cancelled"
                    else -> "⚠️" to "Failed · ${r.message}"
                }
                return listRow(icon, "${r.title.ifBlank { r.channelName }} · ${r.channelName}", "${if (r.status == TvRecorder.SCHEDULED) "" else df.format(Date(r.start)) + " · "}$state") {
                    recordingActions(r)
                }
            }
        }
    }

    private fun recordingActions(r: Recording) {
        val c = context
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (r.status == TvRecorder.DONE && onOpenRecording != null) items += "Play" to { onOpenRecording?.invoke(r) }
        if (r.status == TvRecorder.RECORDING) items += "Stop recording now" to { TvRecorder.cancel(c, r.id) }
        if (r.status == TvRecorder.SCHEDULED) items += "Cancel this recording" to { TvRecorder.cancel(c, r.id); render() }
        if (r.status != TvRecorder.RECORDING && r.status != TvRecorder.SCHEDULED) items += "Remove from this list (the file stays)" to { TvRecorder.remove(c, r.id); render() }
        TvRepo.find(r.channelKey)?.let { ch -> items += "Watch ${ch.name} live" to { play(ch, listOf(ch)) } }
        showSheet(r.title.ifBlank { r.channelName }, if (r.status == TvRecorder.DONE) "Saved on the phone in Movies › ${TvRecorder.FOLDER}" else "", items)
    }

    /** Record now / later sheet, with size estimates for this channel's quality. */
    private fun recordSheet() {
        val c = context
        val ch = player?.channel ?: return
        val mbps = player?.mbps() ?: 6.0
        val now = System.currentTimeMillis()
        val items = ArrayList<Pair<String, () -> Unit>>()
        fun size(ms: Long) = "about ${TvRecorder.fmtGb(TvRecorder.gb(mbps, ms + TvRecorder.EARLY_MS + TvRecorder.LATE_MS))}"
        fun add(label: String, title: String, start: Long, end: Long) {
            items += label to {
                TvRecorder.schedule(c.applicationContext, ch, title, start, end)
                if (!TvRecorder.canExact(c) && start - TvRecorder.EARLY_MS > now + 60_000) onNeedExactAlarms?.invoke()
                showStatus(if (start <= now) "Recording ${title.ifBlank { ch.name }}" else "Planned: ${title.ifBlank { ch.name }} at ${hm(start)}")
                refreshPanel()
            }
        }
        Epg.now(ch)?.let { p -> add("Record now: ${p.title} (until ${hm(p.stop)}) · ${size(p.stop - now)}", p.title, now, p.stop) }
        for (m in listOf(30, 60, 120)) add("Record the next ${if (m < 60) "$m min" else "${m / 60} h"} · ${size(m * 60_000L)}", Epg.now(ch)?.title ?: ch.name, now, now + m * 60_000L)
        Epg.upcoming(ch, 8).forEach { p -> add("${dayHm(p.start)}  ${p.title} · ${size(p.stop - p.start)}", p.title, p.start, p.stop) }
        showSheet("Record ${ch.name}",
            "This channel: about ${String.format(Locale.US, "%.1f", mbps)} Mbit/s ≈ ${TvRecorder.fmtGb(TvRecorder.gb(mbps, 3_600_000))} per hour. " +
                "Free on the phone: ${TvRecorder.fmtGb(TvRecorder.freeGb())}. Saved in Movies › ${TvRecorder.FOLDER}.", items)
    }

    // ---------- sheet (choices that work in the car too) ----------

    private fun showSheet(title: String, note: String, items: List<Pair<String, () -> Unit>>, selected: Int = -1) {
        val c = context
        sheet.removeAllViews()
        sheet.addView(View(c).apply { setBackgroundColor(0xAA000000.toInt()); setOnClickListener { sheet.visibility = GONE } }, FrameLayout.LayoutParams(MATCH, MATCH))
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(16), dp(8), dp(12))
            addView(text(title, 18f, bold = true).apply { setPadding(dp(14), 0, dp(14), dp(4)) })
            if (note.isNotBlank()) addView(text(note, 13f, color = MUTED).apply { setPadding(dp(14), 0, dp(14), dp(8)) })
            items.forEachIndexed { i, (label, action) ->
                addView(text((if (i == selected) "✓  " else "") + label, 15f, bold = i == selected, color = if (i == selected) ACCENT else TEXT).apply {
                    setPadding(dp(14), dp(13), dp(14), dp(13))
                    setOnClickListener { sheet.visibility = GONE; action() }
                })
            }
            addView(text("Close", 15f, bold = true, color = MUTED).apply { gravity = Gravity.CENTER; setPadding(dp(14), dp(14), dp(14), dp(6)); setOnClickListener { sheet.visibility = GONE } })
        }
        val card = ScrollView(c).apply { background = rounded(0xFF1E2029.toInt(), dp(20).toFloat()); addView(col) }
        val maxW = minOf(width - dp(24), dp(520))
        sheet.addView(card, FrameLayout.LayoutParams(maxW, WRAP, Gravity.CENTER).apply { topMargin = dp(24); bottomMargin = dp(24) })
        sheet.visibility = VISIBLE
    }

    // ---------- player ----------

    private fun buildPlayer() {
        val c = context
        videoBox.addView(texture, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        subtitleView.setStyle(CaptionStyleCompat(Color.WHITE, 0x00000000, 0x00000000, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null))
        subtitleView.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.1f)
        videoBox.addView(subtitleView, FrameLayout.LayoutParams(MATCH, MATCH))
        videoBox.setOnClickListener { toggleOverlay() }
        videoBox.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob -> if (r - l != or_ - ol || b - t != ob - ot) post { fitVideo() } }

        // Full-screen controls
        fullOverlay.addView(View(c).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xCC000000.toInt(), 0x00000000, 0x00000000, 0xCC000000.toInt()))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        fullOverlay.addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(24), 0)
            addView(iconButton(R.drawable.ic_back) { back() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0)
                addView(fullTitle.apply { textSize = 19f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                addView(fullSub.apply { textSize = 13f; setTextColor(0xFFC9CAD4.toInt()); maxLines = 2 })
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))
        fullOverlay.addView(HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false; isFillViewport = true
            addView(fullButtons.apply { setPadding(dp(12), 0, dp(12), dp(16)) })
        }, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        videoBox.addView(fullOverlay, FrameLayout.LayoutParams(MATCH, MATCH))

        // Small-picture controls
        miniOverlay.addView(View(c).apply { setBackgroundColor(0x55000000) }, FrameLayout.LayoutParams(MATCH, MATCH))
        miniOverlay.addView(iconButton(R.drawable.ic_playpause) { player?.togglePause(); showOverlay() }, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        miniOverlay.addView(iconButton(R.drawable.ic_fullscreen) { setFull(true) }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(10), dp(10)) })
        miniOverlay.addView(iconButton(R.drawable.ic_back) { back() }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.START).apply { setMargins(dp(10), dp(10), 0, 0) })
        videoBox.addView(miniOverlay, FrameLayout.LayoutParams(MATCH, MATCH))

        statusLine.apply {
            textSize = 13f; setTextColor(Color.WHITE); visibility = GONE
            background = rounded(0xE62B2416.toInt(), dp(10).toFloat()); setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        videoBox.addView(statusLine, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(66) })
        playerArea.addView(videoBox, FrameLayout.LayoutParams(MATCH, MATCH))

        // Portrait details panel under the picture
        zapList.apply { divider = null; dividerHeight = 0; addHeaderView(panelHead, null, false) }
        panel.addView(zapList, LinearLayout.LayoutParams(MATCH, MATCH))
        playerArea.addView(panel, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    /** Player buttons, shared by the full-screen bar and the portrait panel. */
    private fun controls(into: LinearLayout, size: Int, full: Boolean) {
        into.removeAllViews()
        val c = context
        fun b(icon: Int, action: () -> Unit) = into.addView(iconButton(icon) { action(); if (full) showOverlay() },
            LinearLayout.LayoutParams(dp(size), dp(size)).apply { setMargins(dp(5), 0, dp(5), 0) })
        b(R.drawable.ic_prev) { step(-1) }
        b(R.drawable.ic_playpause) { player?.togglePause() }
        b(R.drawable.ic_next) { step(1) }
        val ch = player?.channel
        b(if (ch != null && TvRepo.isFavourite(c, ch.key)) R.drawable.ic_heart_filled else R.drawable.ic_heart) {
            player?.channel?.let { TvRepo.toggleFavourite(c, it.key); updateInfo() }
        }
        into.addView(text("⏺", size * 0.36f, color = ACCENT).apply {
            gravity = Gravity.CENTER; background = rounded(0x33F0F0F5, dp(14).toFloat())
            setOnClickListener { recordSheet() }
        }, LinearLayout.LayoutParams(dp(size), dp(size)).apply { setMargins(dp(5), 0, dp(5), 0) })
        b(R.drawable.ic_subtitles) { tracksSheet() }
        if (ch != null && (ch.qualities().size > 1 || ch.variants.size > ch.streams.size)) {
            into.addView(text(player?.currentQuality()?.substringBefore(' ')?.ifBlank { "Q" } ?: "Q", size * 0.27f, bold = true).apply {
                gravity = Gravity.CENTER; background = rounded(0x33F0F0F5, dp(14).toFloat())
                setOnClickListener { qualitySheet() }
            }, LinearLayout.LayoutParams(dp(size), dp(size)).apply { setMargins(dp(5), 0, dp(5), 0) })
        }
        if (onCast != null) b(R.drawable.ic_cast) { handOff(onCast) }
        if (onExternal != null) b(R.drawable.ic_open_external) { handOff(onExternal) }
        if (full) {
            if (onFullScreen != null) b(R.drawable.ic_fullscreen_exit) { setFull(false) }
            b(R.drawable.ic_close) { closePlayer() }
        } else b(R.drawable.ic_fullscreen) { setFull(true) }
    }

    /** Hand the stream to Chromecast or another app: stop here first (most accounts allow one stream at a time). */
    private fun handOff(to: ((Channel, String) -> Unit)?) {
        val p = player ?: return
        val ch = p.channel ?: return
        val url = p.currentUrl() ?: return
        closePlayer()
        to?.invoke(ch, url)
    }

    /** Pick the quality: each version of the channel, with the playlists that have it. */
    private fun qualitySheet() {
        val p = player ?: return
        val ch = p.channel ?: return
        val c = context
        val now = p.currentQuality()
        val qs = ch.qualities()
        val items = ArrayList<Pair<String, () -> Unit>>()
        val pref = TvRepo.preferredQuality(c, ch.key)
        items += ((if (pref == null) "✓ " else "") + "Automatic (best that works)") to { TvRepo.setPreferredQuality(c, ch.key, null); p.play(ch); updateInfo() }
        var sel = -1
        qs.forEach { q ->
            val letters = ch.variants.filter { it.quality == q }.map { TvSources.letter(c, it.sourceId) }.distinct().sorted()
            if (q == now) sel = items.size
            items += "${q.ifBlank { "Standard" }} · playlist${if (letters.size > 1) "s" else ""} ${letters.joinToString(", ")}" to {
                TvRepo.setPreferredQuality(c, ch.key, q); p.play(ch); updateInfo(); showStatus("Quality: ${q.ifBlank { "Standard" }}")
            }
        }
        showSheet("Quality · ${ch.name}", "Playing now: ${now.ifBlank { "Standard" }}. Your choice is remembered for this channel; if it stops working, another version takes over.", items, sel)
    }

    private fun tracksSheet() {
        val p = player ?: return
        val audio = p.options(C.TRACK_TYPE_AUDIO)
        val subs = p.options(C.TRACK_TYPE_TEXT)
        val items = ArrayList<Pair<String, () -> Unit>>()
        var sel = -1
        audio.forEach { o -> if (o.selected && audio.size > 1) sel = items.size; items += "🔊  ${o.label}" to { p.choose(o); showStatus("Audio: ${o.label}") } }
        subs.forEach { o -> items += "💬  ${o.label}" to { p.choose(o); showStatus("Subtitles: ${o.label}") } }
        val note = when {
            audio.size <= 1 && subs.size <= 1 -> "This channel sends one soundtrack and no subtitles."
            subs.size <= 1 -> "This channel has no subtitles."
            else -> ""
        }
        showSheet("Audio & subtitles", note, items, sel)
    }

    private fun play(ch: Channel, list: List<Channel>) = guard("play") { _play(ch, list) }

    private fun _play(ch: Channel, list: List<Channel>) {
        val p = player ?: TvPlayer(context, texture, subtitleView, { msg -> showStatus(msg) }, { w, h -> videoW = w; videoH = h; fitVideo() }, { }).also { player = it }
        playList = list
        sheet.visibility = GONE
        playerArea.visibility = VISIBLE
        p.play(ch)
        layoutPlayer()
        updateInfo()
        showOverlay()
    }

    private fun setFull(on: Boolean) {
        fullRequested = on
        onFullScreen?.invoke(on)
        layoutPlayer()
    }

    /** Full screen when the screen is wide (or asked for); otherwise picture on top with the panel below. */
    private fun layoutPlayer() = guard("layoutPlayer") { _layoutPlayer() }

    private fun _layoutPlayer() {
        if (!isPlaying) return
        val portrait = height > width
        val newMode = if (!portrait || fullRequested) 2 else 1
        if (newMode == 2) {
            videoBox.layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            panel.visibility = GONE
        } else {
            val h = width * 9 / 16
            videoBox.layoutParams = FrameLayout.LayoutParams(MATCH, h, Gravity.TOP)
            panel.layoutParams = FrameLayout.LayoutParams(MATCH, MATCH).apply { topMargin = h }
            panel.visibility = VISIBLE
        }
        // Back from sideways to upright: the user turned the phone, so stop forcing full screen.
        if (newMode != mode) { mode = newMode; onPlayerMode?.invoke(mode) }
        controls(fullButtons, 52, full = true)
        refreshPanel()
        showOverlay()
        post { fitVideo() }
    }

    /** Keep the picture's shape: fit inside the box, centred. */
    private fun fitVideo() = guard("fitVideo") { _fitVideo() }

    private fun _fitVideo() {
        val bw = videoBox.width; val bh = videoBox.height
        if (bw == 0 || bh == 0 || videoW == 0 || videoH == 0) return
        val scale = minOf(bw.toFloat() / videoW, bh.toFloat() / videoH)
        texture.layoutParams = FrameLayout.LayoutParams((videoW * scale).toInt(), (videoH * scale).toInt(), Gravity.CENTER)
    }

    private fun refreshPanel() = guard("refreshPanel") { _refreshPanel() }

    private fun _refreshPanel() {
        if (!isPlaying || mode != 1) return
        val c = context
        val ch = player?.channel ?: return
        panelHead.removeAllViews()
        val now = Epg.now(ch)
        panelHead.addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(16), 0)
            addView(iconButton(R.drawable.ic_back) { back() }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(iconButton(R.drawable.ic_home) { home() }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(8) })
            addView(logoSquare(ch, 44), LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(12) })
            addView(text(ch.name + if (TvRepo.isFavourite(c, ch.key)) "  ♥" else "", 18f, bold = true).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        })
        panelHead.addView(text(where(ch) + "  ›", 13f, color = 0xFF7FA7E8.toInt()).apply {
            setPadding(dp(16), dp(10), dp(16), 0)
            setOnClickListener { val g = ch.group; closePlayer(); page = "country:${ch.country}"; group = g; render() }
        })
        panelHead.addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
            if (now != null) {
                addView(text(now.title, 16f, bold = true))
                addView(text("${hm(now.start)} – ${hm(now.stop)}", 13f, color = MUTED))
                addView(progress(now.progress(), dp(200)), LinearLayout.LayoutParams(dp(200), dp(3)).apply { topMargin = dp(8) })
                if (now.desc.isNotBlank()) addView(text(now.desc, 13f, color = 0xFFC9CAD4.toInt()).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(8), 0, 0) })
            } else addView(text(ch.group, 14f, color = MUTED))
        })
        val btns = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(11), dp(14), dp(11), dp(6)) }
        controls(btns, 46, full = false)
        panelHead.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(btns) })
        val later = Epg.upcoming(ch, 4)
        if (later.isNotEmpty()) {
            panelHead.addView(text("Coming up · tap to record", 14f, bold = true).apply { setPadding(dp(16), dp(16), dp(16), dp(4)) })
            later.forEach { p ->
                panelHead.addView(LinearLayout(c).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(7), dp(16), dp(7))
                    addView(text(dayHm(p.start), 13f, bold = true, color = MUTED), LinearLayout.LayoutParams(dp(92), WRAP))
                    addView(text(p.title, 14f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, WRAP, 1f))
                    addView(text("⏺", 15f, color = ACCENT).apply { setPadding(dp(10), 0, 0, 0) })
                    setOnClickListener { recordSheet() }
                })
            }
        }
        if (playList.size > 1) panelHead.addView(text("More channels", 14f, bold = true).apply { setPadding(dp(16), dp(18), dp(16), dp(4)) })
        val others = if (playList.size > 1) playList else emptyList()
        zapList.adapter = ChannelAdapter(others, { player?.channel?.key }) { pick -> player?.play(pick); updateInfo() }
    }

    private fun step(delta: Int) {
        val cur = player?.channel ?: return
        if (playList.size < 2) return
        val i = playList.indexOfFirst { it.key == cur.key }
        val next = playList[(i + delta + playList.size) % playList.size]
        player?.play(next); updateInfo()
    }

    private fun closePlayer() {
        player?.stop()
        sheet.visibility = GONE
        playerArea.visibility = GONE
        if (fullRequested) { fullRequested = false; onFullScreen?.invoke(false) }
        mode = 0; onPlayerMode?.invoke(0)
        render()
    }

    private fun updateInfo() = guard("updateInfo") { _updateInfo() }

    private fun _updateInfo() {
        val ch = player?.channel ?: return
        val now = Epg.now(ch)
        val next = Epg.upcoming(ch, 1).firstOrNull()
        fullTitle.text = ch.name + if (TvRepo.isFavourite(context, ch.key)) "  ♥" else ""
        fullSub.text = listOfNotNull(
            now?.let { "${it.title} · ${hm(it.start)}–${hm(it.stop)}" },
            next?.let { "Next: ${it.title} at ${hm(it.start)}" },
        ).joinToString("\n").ifBlank { ch.group }
        controls(fullButtons, 52, full = true)
        refreshPanel()
    }

    private fun toggleOverlay() {
        val shown = (if (mode == 2) fullOverlay else miniOverlay).visibility == VISIBLE
        if (shown) hideOverlays.run() else showOverlay()
    }

    private fun showOverlay() {
        fullOverlay.visibility = if (mode == 2) VISIBLE else GONE
        miniOverlay.visibility = if (mode == 1) VISIBLE else GONE
        removeCallbacks(hideOverlays); postDelayed(hideOverlays, 5000)
    }

    private fun showStatus(msg: String) {
        if (msg.isBlank()) { statusLine.visibility = GONE; return }
        statusLine.text = msg; statusLine.visibility = VISIBLE
        removeCallbacks(hideStatus)
        if (!msg.endsWith("…")) postDelayed(hideStatus, 6000) // messages ending in "…" stay until the next one
        updateInfo()
    }
    private val hideStatus = Runnable { statusLine.visibility = GONE }

    // ---------- helpers ----------

    /** "🇮🇹 Italy · SPORT HD/4K, SKY · playlists A, B" — where a channel comes from. */
    private fun where(ch: Channel): String {
        val letters = ch.streams.keys.map { TvSources.letter(context, it) }.filter { it.isNotBlank() }.sorted()
        return listOf(
            "${Countries.flag(ch.country)} ${Countries.name(ch.country)}",
            ch.groups.joinToString(", "),
            if (letters.isNotEmpty()) "playlist${if (letters.size > 1) "s" else ""} ${letters.joinToString(", ")}" else "",
        ).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** Catches an error instead of closing the app, and shows it so it can be reported. */
    private fun guard(where: String, block: () -> Unit) {
        try { block() } catch (e: Throwable) {
            app.layby.CrashLog.save(context, e, where)
            val mine = e.stackTrace.filter { it.className.startsWith("app.layby") }.take(4).joinToString("\n") { "${it.fileName}:${it.lineNumber} ${it.methodName}" }
            post { showSheet("Something went wrong ($where)", "$e\n$mine\n\nPlease send a screenshot of this.", emptyList()) }
        }
    }

    private fun sourcesSummary(): String {
        val c = context
        val src = TvSources.all(c); val st = TvSources.status(c)
        val soon = src.mapIndexedNotNull { i, s ->
            val e = st[s.id]?.expiresAt ?: 0
            val days = if (e > 0) ((e - System.currentTimeMillis()) / 86_400_000L) else -1
            if (e > 0 && days in 0..7) "Source ${'A' + i} expires in $days days" else null
        }
        if (TvRepo.loading) return "Updating channels and guide…"
        if (soon.isNotEmpty()) return soon.first()
        val bad = src.count { st[it.id]?.ok == false }
        return if (src.isEmpty()) "No sources yet" else if (bad == 0) "All ${src.size} sources working" else "$bad of ${src.size} sources not working · using backups"
    }

    private fun sectionTitle(t: String) = text(t, 17f, bold = true).apply { setPadding(dp(20), dp(22), dp(20), dp(10)) }

    private fun iconButton(icon: Int, onClick: () -> Unit): View = ImageView(context).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(11), dp(11), dp(11), dp(11))
        background = rounded(0x33F0F0F5, dp(14).toFloat())
        setOnClickListener { onClick() }
    }

    private fun progress(f: Float, w: Int): View = FrameLayout(context).apply {
        background = rounded(0xFF2E3040.toInt(), dp(2).toFloat())
        addView(View(context).apply { background = rounded(ACCENT, dp(2).toFloat()) }, FrameLayout.LayoutParams((w * f).toInt(), MATCH))
    }

    private fun text(t: String, size: Float, bold: Boolean = false, color: Int = TEXT) = TextView(context).apply {
        text = t; textSize = size; setTextColor(color)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun rounded(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = r }

    private fun hm(t: Long): String = HM.format(Date(t))

    private fun dayHm(t: Long): String {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        return if (SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(t)) == today) hm(t) else SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(t))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val BG = 0xFF0E0F14.toInt()
        private const val CARD = 0xFF1A1C24.toInt()
        private const val TEXT = 0xFFF0F0F5.toInt()
        private const val MUTED = 0xFF9C9EAD.toInt()
        private const val ACCENT = 0xFFE94560.toInt()
        private const val PLATE_DARK = 0xFF232632.toInt()
        private const val PLATE_LIGHT = 0xFFE9EAEF.toInt()
        private val PLATES = HashMap<String, Int>()
        private val HM = SimpleDateFormat("HH:mm", Locale.getDefault())
    }
}
