package app.layby

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * CockpitYaz home on the car: your wallpaper (its light follows the time of day), big clock and date,
 * weather, compass, where you are, a calm sentence for the trip, what plays, and big tiles
 * (services, Claude, phone, podcasts, Deezer, home scenes). Stays in front while driving: sound only.
 */
class DashboardView(ctx: Context) : FrameLayout(ctx) {

    companion object {
        /** The photo chosen on the phone, or else wallpaper.jpg put in the app's folder (adb push). */
        fun wallpaper(c: Context): Uri? = Prefs.sp(c).getString("dash_wall", null)?.let(Uri::parse)
            ?: c.getExternalFilesDir(null)?.let { java.io.File(it, "wallpaper.jpg") }?.takeIf { it.length() > 0 }?.let(Uri::fromFile)

        private const val ACCENT = 0xFFF2D45C.toInt()       // moon gold
        private const val GLASS = 0xB30A0C14.toInt()        // dark see-through cards (text stays readable on any photo)
        private const val TILE = 0xA60E111B.toInt()         // tiles: dark glass, the photo shows through a little
        private const val MOON = 0xFFE8E6D9.toInt()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun glass(r: Int = 22) = GradientDrawable().apply { setColor(GLASS); cornerRadius = dp(r).toFloat(); setStroke(dp(1), 0x26FFFFFF) }
    private fun label(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(context).apply {
        textSize = size; setTextColor(color); typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.create("sans-serif-light", Typeface.NORMAL)
        setShadowLayer(8f, 0f, 2f, 0x99000000.toInt())
    }

    // Your photo, whole and in proportion (never cut), over a blurred, darkened copy that fills the edges.
    private val wallFill = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.55f }
    private val wall = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val safe = FrameLayout(ctx)
    private lateinit var content: LinearLayout
    private val shade = View(ctx)
    private val shadeLeft = View(ctx)
    private val dim = View(ctx).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
    private val date = label(20f, MOON)
    private val weatherIcon = label(38f)
    private val weatherTemp = label(32f, bold = true)
    private val weatherText = label(15f, MOON)
    private val place = label(16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val coords = label(12f, 0xFFB9BCCB.toInt())
    private val compass = CompassView(ctx)
    private val heading = label(12f, MOON).apply { gravity = Gravity.CENTER }
    private val zen = label(19f).apply {
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        typeface = Typeface.create("serif", Typeface.ITALIC)
    }
    private lateinit var zenBar: View
    private val clock = TextClock(ctx)
    private val compassBox = LinearLayout(ctx)
    private val sky = View(ctx)            // the light of the time of day, over the photo
    private val stars = StarsView(ctx)     // a few twinkling stars at night
    private var compact = false

    // ---- mosaic: app tiles and the "now playing" bar ----
    /** Set by CarUi: open a service, open Deezer, show the video again (parked). */
    var onOpenSite: ((Site) -> Unit)? = null
    var onDeezer: (() -> Unit)? = null
    var onPodcasts: (() -> Unit)? = null
    var onClaude: (() -> Unit)? = null
    var onMirror: (() -> Unit)? = null
    var onShowVideo: (() -> Unit)? = null
    var onPlayPause: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null

    private val tiles = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
    private val tilesScroll = android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(tiles) }
    private val status = label(14f, Color.WHITE, bold = true).apply {
        background = GradientDrawable().apply { setColor(0xCC000000.toInt()); cornerRadius = dp(16).toFloat() }
        setPadding(dp(14), dp(6), dp(14), dp(6)); visibility = GONE
    }
    private val nowTitle = label(16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val nowSub = label(12f, MOON)
    private val nowPlay = ImageView(ctx).apply { setImageResource(R.drawable.ms_play); setColorFilter(Color.WHITE); val p = (14 * resources.displayMetrics.density).toInt(); setPadding(p, p, p, p) }
    private val nowShow = label(14f, Color.BLACK, bold = true).apply {
        text = "Voir la vidéo"; gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(ACCENT); cornerRadius = dp(18).toFloat() }
        setPadding(dp(16), dp(8), dp(16), dp(8))
    }
    private lateinit var nowBar: LinearLayout
    private var tilesArea: View? = null
    private var lastSize = ""
    private var driving = false
    private var hasVideo = false

    private var sunrise = 7 * 60 + 30    // minutes after midnight, updated with the weather
    private var sunset = 18 * 60
    private var lastWeatherAt = 0L
    private var lastPlaceAt = 0L
    private var lastLoc: Location? = null
    private var running = false
    private var locListener: LocationListener? = null

    init {
        setBackgroundColor(0xFF070912.toInt())
        addView(safe, LayoutParams(MATCH, MATCH))
        // Both the blurred edges and the photo stay inside the free area (nothing glows behind Android Auto's bars).
        safe.addView(wallFill, LayoutParams(MATCH, MATCH))
        safe.addView(wall, LayoutParams(MATCH, MATCH))
        addView(shade, LayoutParams(MATCH, MATCH))
        addView(shadeLeft, LayoutParams(MATCH, MATCH))
        safe.addView(sky, LayoutParams(MATCH, MATCH))
        safe.addView(stars, LayoutParams(MATCH, MATCH))
        addView(dim, LayoutParams(MATCH, MATCH))
        // Veils so the writing never melts into the photo: darker at the top (clock), and much darker at the
        // bottom (tiles), plus a soft shadow on the left where the clock and date sit.
        shade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x8C000000.toInt(), 0x26000000, 0x33000000, 0xE6000000.toInt()))
        shadeLeft.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0x99000000.toInt(), 0x33000000, 0x00000000))

        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(16), dp(24), dp(14)) }
        content = root
        addView(root, LayoutParams(MATCH, MATCH))

        // Top: clock + date on the left, weather on the right
        val top = LinearLayout(ctx).apply { gravity = Gravity.TOP }
        top.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(clock.apply {
                format24Hour = "HH:mm"; format12Hour = "HH:mm"
                textSize = 64f; setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
                setShadowLayer(14f, 0f, 3f, 0xAA000000.toInt())
                includeFontPadding = false
            })
            addView(date)
            addView(place, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) })
            addView(coords)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(compassBox.apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(compass, LinearLayout.LayoutParams(dp(76), dp(76)))
            addView(heading)
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(14) })
        top.addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glass(); setPadding(dp(18), dp(10), dp(22), dp(10))
            addView(weatherIcon, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(10) })
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(weatherTemp); addView(weatherText)
            })
        })
        root.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))



        // The sentence for this trip: a thin gold line, then the words (hidden while driving: no reading)
        zenBar = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glass(16); setPadding(dp(16), dp(10), dp(18), dp(10))
            addView(View(ctx).apply { setBackgroundColor(ACCENT) }, LinearLayout.LayoutParams(dp(3), dp(30)).apply { rightMargin = dp(14) })
            addView(zen, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        root.addView(zenBar, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })

        // Now playing: what plays (sound only while driving), play/pause, next, and "show the video" when parked
        nowBar = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; visibility = GONE
            background = glass(20); setPadding(dp(14), dp(8), dp(10), dp(8))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(nowTitle); addView(nowSub)
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            fun round(t: View, size: Int, click: () -> Unit) = addView(t.apply {
                background = GradientDrawable().apply { setColor(0x26FFFFFF); cornerRadius = dp(size).toFloat() }
                setOnClickListener { click() }
            }, LinearLayout.LayoutParams(dp(size), dp(size)).apply { leftMargin = dp(10) })
            round(nowPlay, 52) { onPlayPause?.invoke() }
            round(ImageView(ctx).apply { setImageResource(R.drawable.ms_next); setColorFilter(Color.WHITE); setPadding(dp(14), dp(14), dp(14), dp(14)) }, 52) { onNext?.invoke() }
            addView(nowShow.apply { setOnClickListener { onShowVideo?.invoke() } }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(12) })
        }
        root.addView(nowBar, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })

        // The mosaic: one row of big tiles (services, Deezer, your home scenes)
        // The tiles take exactly the height that's left (nothing pushed off the screen), sitting at the bottom.
        val tilesHolder = FrameLayout(ctx)
        tilesHolder.addView(tilesScroll, LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        tilesHolder.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, oR, ob ->
            if (b - t != ob - ot || r - l != oR - ol) post { buildTiles() }
        }
        root.addView(tilesHolder, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(10) })
        tilesArea = tilesHolder

        // Status pill (driving: sound only / speed unknown), centred at the top
        addView(status, LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(10) })

        zen.text = Zen.now(ctx)
        place.text = "Position…"
        weatherText.text = "Météo…"
    }

    /** A new sentence (asked to Claude), faded in. */
    fun showZen(text: String) {
        zen.animate().alpha(0f).setDuration(250).withEndAction { zen.text = text; zen.animate().alpha(1f).setDuration(400).start() }.start()
    }

    /** While driving: no reading, so the sentence hides; the rest stays (one glance is enough). */
    fun setDriving(driving: Boolean) {
        this.driving = driving
        Cockpit.driving = driving
        updateMood()
        zenBar.visibility = if (driving) GONE else VISIBLE
        nowShow.visibility = if (hasVideo && !driving) VISIBLE else GONE
    }

    /** Keep everything inside the part Android Auto leaves free (its buttons and media card cover the rest). */
    fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        // Narrow (next to Android Auto's media card or the phone's screen): a lighter layout, same information.
        val freeW = ((if (width > 0) width else resources.displayMetrics.widthPixels) - left - right) / resources.displayMetrics.density
        compact = freeW < 900
        clock.textSize = if (compact) 50f else 64f
        compassBox.visibility = if (compact) GONE else VISIBLE
        coords.visibility = if (compact) GONE else VISIBLE
        zen.textSize = if (compact) 16f else 19f
        content.setPadding(left + dp(if (compact) 16 else 20), top + dp(12), right + dp(if (compact) 16 else 20), bottom + dp(12))
        safe.setPadding(left, top, right, bottom)
        val lp = status.layoutParams as LayoutParams
        lp.topMargin = top + dp(8); lp.leftMargin = left; lp.rightMargin = right
        status.layoutParams = lp
        post { buildTiles(force = true) }
    }

    // ---------- lifecycle ----------

    fun start() {
        if (running) return
        running = true
        loadWallpaper()
        startBreathing()
        buildTiles()
        updateDate()
        startLocation()
        updateSky()
        post(tick)
    }

    fun stop() {
        running = false
        stopBreathing()
        removeCallbacks(tick)
        stopLocation()
    }

    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

    private val tick = object : Runnable {
        var n = 0
        override fun run() {
            if (!running) return
            n++
            updateDate()
            if (n % 60 == 0) updateSky()
            if (System.currentTimeMillis() - lastWeatherAt > 20 * 60_000) lastLoc?.let { loadWeather(it) }
            postDelayed(this, 1000)
        }
    }

    private fun updateDate() {
        val now = java.util.Date()
        val f = java.text.SimpleDateFormat("EEEE d MMMM", Locale.FRANCE).format(now)
        date.text = f.replaceFirstChar { it.uppercase() }
    }

    // ---------- wallpaper ----------

    private var playingNow = false
    private var breathing: android.animation.ValueAnimator? = null

    /**
     * The photo moves with what's on screen: a slow breath at rest, a gentle zoom toward the top of the picture
     * while something plays, and darker while driving (only a glance at the screen then).
     */
    private fun updateMood() {
        val target = when { driving -> 1.03f; playingNow -> 1.09f; else -> 1f }
        safe.pivotX = safe.width * 0.42f; safe.pivotY = safe.height * 0.32f
        safe.animate().scaleX(target).scaleY(target).setDuration(1800).start()
        dim.animate().alpha(when { driving -> 0.35f; playingNow -> 0.15f; else -> 0f }).setDuration(900).start()
    }

    private fun startBreathing() {
        if (breathing != null) return
        breathing = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 22_000; repeatMode = android.animation.ValueAnimator.REVERSE; repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                wall.translationX = (f - 0.5f) * dp(18); wall.translationY = (0.5f - f) * dp(8)
            }
            start()
        }
    }

    private fun stopBreathing() { breathing?.cancel(); breathing = null; stars.twinkle(false) }

    /**
     * The photo's light follows the day: rosy dawn, clear day, golden hour, violet dusk, then a deep blue night
     * with a few twinkling stars. Changes slowly, minute by minute (sunrise and sunset come with the weather).
     */
    private fun updateSky() {
        val cal = java.util.Calendar.getInstance()
        val m = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        // Key moments of the day and the colour laid over the photo at each one (alpha in the top byte).
        val keys = listOf(
            0 to 0x730A1440, sunrise - 50 to 0x730A1440, sunrise to 0x4DFF8A65, sunrise + 90 to 0x14FFE0B2,
            sunrise + 180 to 0x00000000, sunset - 120 to 0x00000000, sunset - 40 to 0x40FFB347,
            sunset + 10 to 0x597A3D9A, sunset + 70 to 0x730A1440, 24 * 60 to 0x730A1440)
        var color = keys.last().second
        for (i in 0 until keys.size - 1) {
            val (a, ca) = keys[i]; val (b, cb) = keys[i + 1]
            if (m >= a && m < b) { color = blend(ca, cb, (m - a).toFloat() / (b - a).coerceAtLeast(1)); break }
        }
        sky.setBackgroundColor(color)
        val night = m < sunrise - 20 || m > sunset + 50
        stars.visibility = if (night) VISIBLE else GONE
        stars.twinkle(night && running)
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(x: Int, s: Int) = (x shr s) and 0xFF
        fun mix(s: Int) = (ch(a, s) + (ch(b, s) - ch(a, s)) * t).toInt().coerceIn(0, 255)
        return (mix(24) shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    private fun loadWallpaper() {
        val uri = wallpaper(context) ?: run { wall.setImageBitmap(null); wallFill.setImageDrawable(null); wallFill.background = nightSky(); wallFill.alpha = 1f; return }
        Net.io.execute {
            val bmp = try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                while (o.outWidth / (s * 2) >= 1920 || o.outHeight / (s * 2) >= 1080) s *= 2
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
            } catch (_: Exception) { null }
            // A tiny copy, stretched: a cheap, soft blur for the edges.
            val blur = bmp?.let { try { android.graphics.Bitmap.createScaledBitmap(it, 32, (32f * it.height / it.width).toInt().coerceAtLeast(8), true) } catch (_: Exception) { null } }
            post {
                if (bmp != null) { wall.setImageBitmap(bmp); wallFill.background = null; wallFill.alpha = 0.55f; wallFill.setImageBitmap(blur); post { updateMood() } }
                else { wall.setImageBitmap(null); wallFill.setImageDrawable(null); wallFill.background = nightSky(); wallFill.alpha = 1f }
            }
        }
    }

    /** Without a wallpaper: a deep night-blue sky with a pale moon glow. */
    private fun nightSky() = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(0xFF1B2247.toInt(), 0xFF0B0F24.toInt(), 0xFF2A1636.toInt()))

    // ---------- mosaic tiles ----------

    /** Tiles: your services, Deezer, then your home scenes. Their size follows the screen's height. */
    fun buildTiles(force: Boolean = false) {
        // Height left for the tiles (minus their name underneath), so the row is never pushed off the screen.
        val areaH = tilesArea?.height ?: 0
        if (areaH <= 0) return
        val labelH = dp(26)                      // the name under each tile
        val gap = dp(if (compact) 10 else 14)
        val freeW = (if (width > 0) width else resources.displayMetrics.widthPixels) - content.paddingLeft - content.paddingRight
        val count = (Sites.load(context).size + 4 + SmartHome.favourites(context).size).coerceAtLeast(1)
        // 1) One row of big tiles if they all fit.
        var rows = 1
        var tileH = (areaH - labelH).coerceIn(dp(36), dp(140))
        var tileW = (tileH * 1.35f).toInt()
        if (count * tileW + gap * (count - 1) > freeW) {
            // 2) Two rows (e.g. next to the media card), when there's the height for it and the tiles stay big enough.
            val cols = (count + 1) / 2
            val h2 = ((areaH - gap) / 2 - labelH).coerceAtMost(dp(120))
            val w2 = minOf((h2 * 1.35f).toInt(), (freeW - gap * (cols - 1)) / cols)
            if (h2 >= dp(54) && w2 >= dp(76)) { rows = 2; tileW = w2; tileH = minOf(h2, (w2 / 1.1f).toInt()) }
            else {
                // 3) One row that fits the width; past that, it scrolls sideways.
                val fitW = (freeW - gap * (count - 1)) / count
                tileW = fitW.coerceAtLeast(dp(72)); tileH = minOf(tileH, (tileW / 1.2f).toInt())
            }
        }
        val perRow = if (rows == 2) (count + 1) / 2 else count
        val key = "$tileW x $tileH x $count x $rows"
        if (!force && key == lastSize && tiles.childCount > 0) return
        lastSize = key
        tiles.removeAllViews()
        var row: LinearLayout? = null
        // Dark glass tiles, one thin coloured line at the bottom for each service: sober, readable on any photo.
        fun tile(name: String, color: Int, iconUrl: String?, emoji: String?, icon: Int = 0, click: (View) -> Unit) {
            val pad = (tileH * 0.24f).toInt()
            val img = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(pad, pad, pad, pad) }
            val big = label(30f, MOON).apply { gravity = Gravity.CENTER; text = emoji ?: name.take(1) }
            if (icon != 0) { img.setImageResource(icon); img.setColorFilter(MOON); big.visibility = GONE }
            val line = View(context).apply { setBackgroundColor(color) }
            val box = FrameLayout(context).apply {
                background = GradientDrawable().apply { setColor(TILE); cornerRadius = dp(18).toFloat(); setStroke(dp(1), 0x2EFFFFFF) }
                clipToOutline = true
                addView(big, LayoutParams(MATCH, MATCH))
                addView(img, LayoutParams(MATCH, MATCH))
                addView(line, LayoutParams(MATCH, dp(3), Gravity.BOTTOM))
            }
            if (iconUrl != null) Images.load(iconUrl, img) { big.visibility = GONE }
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(box, LinearLayout.LayoutParams(tileW, tileH))
                addView(label(14f, bold = true).apply {
                    text = name; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
                    textSize = if (tileW < dp(100)) 12f else 14f
                    setPadding(0, dp(6), 0, 0)
                }, LinearLayout.LayoutParams(tileW, WRAP))
                setOnClickListener { v -> v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).withEndAction { v.animate().scaleX(1f).scaleY(1f).setDuration(120).start() }.start(); click(v) }
            }
            val r = row?.takeIf { it.childCount < perRow } ?: LinearLayout(context).also {
                tiles.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (tiles.childCount > 0) topMargin = gap / 2 })
                row = it
            }
            r.addView(col, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (r.childCount > 0) leftMargin = gap })
        }
        Sites.load(context).forEach { s -> tile(s.name, s.color, Sites.iconUrl(s), null) { onOpenSite?.invoke(s) } }
        // Claude greys out once the 1 € cap is reached.
        if (ClaudeAssistant.blocked(context)) {
            tile("Claude", 0xFF4A4D57.toInt(), null, null, R.drawable.ic_claude) { showStatus("Claude : limite d'1 € atteinte", 3000) }
            row?.let { it.getChildAt(it.childCount - 1)?.alpha = 0.4f }
        } else tile("Claude", 0xFFD97757.toInt(), null, null, R.drawable.ic_claude) { onClaude?.invoke() }
        tile("Téléphone", 0xFF5AA9D6.toInt(), null, null, R.drawable.ms_screen) { onMirror?.invoke() }
        tile("Podcasts", 0xFF9B6BD6.toInt(), null, null, R.drawable.ms_mic) { onPodcasts?.invoke() }
        tile("Deezer", 0xFFA238FF.toInt(), null, null, R.drawable.ms_music) { onDeezer?.invoke() }
        SmartHome.favourites(context).forEach { sc ->
            tile(sc.name, ACCENT, null, sc.emoji) { v ->
                v.alpha = 0.5f
                Net.io.execute {
                    val ok = try { SmartHome.trigger(context, sc); true } catch (_: Exception) { false }
                    post { v.alpha = 1f; showStatus(if (ok) "✓ ${sc.name}" else "Échec : ${sc.name}", 2500) }
                }
            }
        }
    }

    // ---------- status and now playing ----------

    private var statusText: String? = null

    /** The lasting status (e.g. "Son seul : la voiture roule"), or null. */
    fun setStatus(text: String?) {
        statusText = text
        status.text = text ?: ""
        status.visibility = if (text.isNullOrBlank()) GONE else VISIBLE
    }

    /** A short message (e.g. a scene was run), then back to the lasting status. */
    fun showStatus(text: String, ms: Long) {
        status.text = text; status.visibility = VISIBLE
        postDelayed({ setStatus(statusText) }, ms)
    }

    /** What plays: title (blank = nothing), whether it's playing, whether there's a video to show again. */
    fun setNowPlaying(title: String, playing: Boolean, video: Boolean) {
        hasVideo = video
        playingNow = title.isNotBlank()
        Cockpit.nowPlaying = title.ifBlank { null }
        updateMood()
        nowBar.visibility = if (title.isBlank()) GONE else VISIBLE
        nowTitle.text = title
        nowSub.text = if (driving) "Son seul pendant la conduite" else if (video) "À l'arrêt : la vidéo est prête" else ""
        nowPlay.setImageResource(if (playing) R.drawable.ms_pause else R.drawable.ms_play)
        nowShow.visibility = if (video && !driving) VISIBLE else GONE
    }

    // ---------- location, compass, weather ----------

    private fun hasLocation() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!hasLocation()) {
            place.text = "Position non autorisée"
            coords.text = "Sur le téléphone : CockpitYaz → Réglages CockpitYaz → Localisation"
            weatherText.text = "Météo : il faut la position"
            return
        }
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        val l = LocationListener { onLocation(it) }
        locListener = l
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                lm.getLastKnownLocation(p)?.let { if (lastLoc == null) onLocation(it) }
                lm.requestLocationUpdates(p, 3000L, 5f, l, Looper.getMainLooper())
            } catch (_: Exception) {}
        }
    }

    private fun stopLocation() {
        val l = locListener ?: return
        try { context.getSystemService(LocationManager::class.java)?.removeUpdates(l) } catch (_: Exception) {}
        locListener = null
    }

    private fun onLocation(loc: Location) {
        val first = lastLoc == null
        lastLoc = loc
        coords.text = String.format(Locale.FRANCE, "%.5f, %.5f%s", loc.latitude, loc.longitude,
            if (loc.hasAltitude()) " · alt. ${loc.altitude.toInt()} m" else "")
        if (loc.hasBearing() && loc.hasSpeed() && loc.speed > 1.5f) {
            compass.heading = loc.bearing
            heading.text = "${cardinal(loc.bearing)} · ${loc.bearing.toInt()}°"
        } else if (heading.text.isNullOrEmpty()) heading.text = "Cap au départ"
        if (first || System.currentTimeMillis() - lastPlaceAt > 60_000) { lastPlaceAt = System.currentTimeMillis(); loadPlace(loc) }
        if (first) loadWeather(loc)
    }

    private fun cardinal(deg: Float): String {
        val names = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        return names[(((deg % 360) + 360 + 22.5f) / 45f).toInt() % 8]
    }

    private fun loadPlace(loc: Location) {
        Net.io.execute {
            val name = try {
                @Suppress("DEPRECATION")
                Geocoder(context, Locale.FRANCE).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()?.let { a ->
                    listOfNotNull(a.thoroughfare, a.locality ?: a.subAdminArea, a.countryName).distinct().joinToString(", ")
                }
            } catch (_: Exception) { null }
            post { place.text = name ?: "Position trouvée"; Cockpit.place = name }
        }
    }

    private fun loadWeather(loc: Location) {
        lastWeatherAt = System.currentTimeMillis()
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${loc.latitude}&longitude=${loc.longitude}" +
            "&current=temperature_2m,weather_code,wind_speed_10m,is_day&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset&timezone=auto&forecast_days=1"
        Net.io.execute {
            val r = try { JSONObject(Net.getText(url)) } catch (_: Exception) { null }
            post {
                if (r == null) { weatherText.text = "Météo indisponible"; return@post }
                val cur = r.optJSONObject("current") ?: return@post
                val daily = r.optJSONObject("daily")
                fun minutes(k: String): Int? {
                    val hm = daily?.optJSONArray(k)?.optString(0)?.substringAfter('T')?.split(':') ?: return null
                    return (hm.getOrNull(0)?.toIntOrNull() ?: return null) * 60 + (hm.getOrNull(1)?.toIntOrNull() ?: 0)
                }
                minutes("sunrise")?.let { sunrise = it }; minutes("sunset")?.let { sunset = it }
                updateSky()
                val code = cur.optInt("weather_code")
                val day = cur.optInt("is_day", 1) == 1
                weatherIcon.text = weatherEmoji(code, day)
                weatherTemp.text = "${Math.round(cur.optDouble("temperature_2m"))}°"
                val min = daily?.optJSONArray("temperature_2m_min")?.optDouble(0)
                val max = daily?.optJSONArray("temperature_2m_max")?.optDouble(0)
                Cockpit.weather = "${Math.round(cur.optDouble("temperature_2m"))} degrés, ${weatherName(code).lowercase()}"
                weatherText.text = weatherName(code) + (if (min != null && max != null) "  ·  ${Math.round(min)}° / ${Math.round(max)}°" else "") +
                    "\nVent ${Math.round(cur.optDouble("wind_speed_10m"))} km/h"
            }
        }
    }

    private fun weatherEmoji(code: Int, day: Boolean) = when (code) {
        0 -> if (day) "☀️" else "🌙"
        1, 2 -> if (day) "🌤️" else "🌙"
        3 -> "☁️"
        45, 48 -> "🌫️"
        in 51..67 -> "🌧️"
        in 71..77, 85, 86 -> "❄️"
        in 80..82 -> "🌦️"
        in 95..99 -> "⛈️"
        else -> "🌡️"
    }

    private fun weatherName(code: Int) = when (code) {
        0 -> "Ciel dégagé"; 1 -> "Plutôt dégagé"; 2 -> "Éclaircies"; 3 -> "Couvert"
        45, 48 -> "Brouillard"
        in 51..57 -> "Bruine"; in 61..67 -> "Pluie"; in 71..77 -> "Neige"
        in 80..82 -> "Averses"; 85, 86 -> "Averses de neige"; in 95..99 -> "Orage"
        else -> "—"
    }

    /** A few small stars that twinkle slowly over the night sky (drawn ~12 times a second, only at night). */
    class StarsView(ctx: Context) : View(ctx) {
        private val rnd = java.util.Random(7)
        private val pts = List(38) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat() * 0.55f, 0.6f + rnd.nextFloat() * 1.6f, rnd.nextFloat() * 6.28f) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private var t = 0f
        private var on = false
        private val frame = object : Runnable { override fun run() { if (!on) return; t += 0.08f; invalidate(); postDelayed(this, 80) } }
        fun twinkle(v: Boolean) { if (v == on) return; on = v; removeCallbacks(frame); if (v) post(frame) }
        override fun onDetachedFromWindow() { twinkle(false); super.onDetachedFromWindow() }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            for (p in pts) {
                paint.alpha = (90 + 140 * (0.5f + 0.5f * sin(t + p[3]))).toInt().coerceIn(0, 255)
                c.drawCircle(p[0] * width, p[1] * height, p[2] * d, paint)
            }
        }
    }

    /** A simple compass rose that turns so the arrow points to where the car is heading. */
    class CompassView(ctx: Context) : View(ctx) {
        var heading = 0f
            set(v) { field = v; invalidate() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x66FFFFFF }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8E6D9.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        private val north = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT }
        private val south = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCE8E6D9.toInt() }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = min(cx, cy) - 4f
            ring.strokeWidth = r * 0.05f
            c.drawCircle(cx, cy, r, ring)
            text.textSize = r * 0.26f
            c.save()
            c.rotate(-heading, cx, cy)       // the rose turns, the car's direction stays up
            val marks = arrayOf("N", "E", "S", "O")
            for (i in 0..3) {
                val a = Math.toRadians(i * 90.0 - 90)
                val x = cx + (r * 0.72f * cos(a)).toFloat(); val y = cy + (r * 0.72f * sin(a)).toFloat() + text.textSize / 3
                text.color = if (i == 0) ACCENT else 0xFFE8E6D9.toInt()
                c.drawText(marks[i], x, y, text)
            }
            c.restore()
            // Needle: the way you're going is always up
            val p = Path().apply { moveTo(cx, cy - r * 0.48f); lineTo(cx + r * 0.13f, cy); lineTo(cx - r * 0.13f, cy); close() }
            c.drawPath(p, north)
            val q = Path().apply { moveTo(cx, cy + r * 0.48f); lineTo(cx + r * 0.13f, cy); lineTo(cx - r * 0.13f, cy); close() }
            c.drawPath(q, south)
        }
    }
}

private const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT
private const val WRAP = FrameLayout.LayoutParams.WRAP_CONTENT
