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
 * mg3Yaz screensaver: your own wallpaper, big clock and date, weather, compass, where you are,
 * a news ticker and your home buttons (Home Assistant / Tuya scenes chosen on the phone).
 * Hidden while driving, like everything else on the car screen.
 */
class DashboardView(ctx: Context) : FrameLayout(ctx) {

    companion object {
        const val DEFAULT_FEED = "https://www.francetvinfo.fr/titres.rss"
        fun wallpaper(c: Context): Uri? = Prefs.sp(c).getString("dash_wall", null)?.let(Uri::parse)
        fun feed(c: Context): String = Prefs.sp(c).getString("dash_feed", DEFAULT_FEED)!!.ifBlank { DEFAULT_FEED }

        private const val ACCENT = 0xFFFF9A3C.toInt()       // pumpkin orange
        private const val GLASS = 0x8C0B0E1A.toInt()        // dark see-through cards
        private const val MOON = 0xFFE8E6D9.toInt()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun glass(r: Int = 22) = GradientDrawable().apply { setColor(GLASS); cornerRadius = dp(r).toFloat(); setStroke(dp(1), 0x33FFFFFF) }
    private fun label(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(context).apply {
        textSize = size; setTextColor(color); typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.create("sans-serif-light", Typeface.NORMAL)
        setShadowLayer(8f, 0f, 2f, 0x99000000.toInt())
    }

    private val wall = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val shade = View(ctx)
    private val date = label(20f, MOON)
    private val weatherIcon = label(46f)
    private val weatherTemp = label(40f, bold = true)
    private val weatherText = label(15f, MOON)
    private val place = label(18f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val coords = label(13f, 0xFFB9BCCB.toInt())
    private val compass = CompassView(ctx)
    private val heading = label(14f, MOON).apply { gravity = Gravity.CENTER }
    private val news = label(17f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val newsSource = label(11f, ACCENT, bold = true).apply { text = "ACTU" ; letterSpacing = 0.15f }
    private val scenes = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private lateinit var newsBar: View

    private var headlines: List<String> = emptyList()
    private var headlineIndex = 0
    private var lastWeatherAt = 0L
    private var lastPlaceAt = 0L
    private var lastLoc: Location? = null
    private var running = false
    private var locListener: LocationListener? = null

    init {
        setBackgroundColor(0xFF070912.toInt())
        addView(wall, LayoutParams(MATCH, MATCH))
        addView(shade, LayoutParams(MATCH, MATCH))
        shade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x66000000, 0x11000000, 0xCC000000.toInt()))

        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(28), dp(22), dp(28), dp(18)) }
        addView(root, LayoutParams(MATCH, MATCH))

        // Top: clock + date on the left, weather on the right
        val top = LinearLayout(ctx).apply { gravity = Gravity.TOP }
        top.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextClock(ctx).apply {
                format24Hour = "HH:mm"; format12Hour = "HH:mm"
                textSize = 84f; setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
                setShadowLayer(14f, 0f, 3f, 0xAA000000.toInt())
                includeFontPadding = false
            })
            addView(date)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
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

        root.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))

        // Middle row: location card + compass
        val mid = LinearLayout(ctx).apply { gravity = Gravity.BOTTOM }
        mid.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(); setPadding(dp(18), dp(12), dp(18), dp(12))
            addView(label(11f, ACCENT, bold = true).apply { text = "📍 POSITION"; letterSpacing = 0.12f })
            addView(place); addView(coords)
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(14) })
        mid.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = glass(60); setPadding(dp(10), dp(10), dp(10), dp(8))
            addView(compass, LinearLayout.LayoutParams(dp(108), dp(108)))
            addView(heading)
        })
        root.addView(mid, LinearLayout.LayoutParams(MATCH, WRAP))

        // Home buttons
        root.addView(scenes, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })

        // News ticker
        newsBar = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glass(16); setPadding(dp(16), dp(10), dp(16), dp(10))
            addView(newsSource, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(12) })
            addView(news, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        root.addView(newsBar, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })

        news.text = "Chargement de l'actualité…"
        place.text = "Position…"
        weatherText.text = "Météo…"
    }

    /** While driving: no reading, so the news ticker hides; the rest stays (one glance is enough). */
    fun setDriving(driving: Boolean) { newsBar.visibility = if (driving) GONE else VISIBLE }

    // ---------- lifecycle ----------

    fun start() {
        if (running) return
        running = true
        loadWallpaper()
        buildScenes()
        updateDate()
        startLocation()
        loadNews()
        post(tick)
    }

    fun stop() {
        running = false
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
            if (n % 8 == 0 && headlines.isNotEmpty()) nextHeadline()
            if (n % 900 == 0) loadNews() // every 15 minutes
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

    private fun loadWallpaper() {
        val uri = wallpaper(context) ?: run { wall.setImageBitmap(null); wall.background = nightSky(); return }
        Net.io.execute {
            val bmp = try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                while (o.outWidth / (s * 2) >= 1920 || o.outHeight / (s * 2) >= 1080) s *= 2
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
            } catch (_: Exception) { null }
            post { if (bmp != null) wall.setImageBitmap(bmp) else wall.background = nightSky() }
        }
    }

    /** Without a wallpaper: a deep night-blue sky with a pale moon glow. */
    private fun nightSky() = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(0xFF1B2247.toInt(), 0xFF0B0F24.toInt(), 0xFF2A1636.toInt()))

    // ---------- home buttons ----------

    private fun buildScenes() {
        scenes.removeAllViews()
        val favs = SmartHome.favourites(context)
        scenes.visibility = if (favs.isEmpty()) GONE else VISIBLE
        favs.forEach { s ->
            val b = TextView(context).apply {
                text = "${s.emoji}  ${s.name}"; textSize = 16f; setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
                background = GradientDrawable().apply { setColor(0xB3FF9A3C.toInt()); cornerRadius = dp(18).toFloat() }
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setOnClickListener { v ->
                    v.alpha = 0.5f
                    val label = this
                    Net.io.execute {
                        val ok = try { SmartHome.trigger(context, s); true } catch (_: Exception) { false }
                        post {
                            v.alpha = 1f
                            label.text = (if (ok) "✓  " else "✕  ") + s.name
                            postDelayed({ label.text = "${s.emoji}  ${s.name}" }, 2500)
                        }
                    }
                }
            }
            scenes.addView(b, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (scenes.childCount > 0) leftMargin = dp(10) })
        }
    }

    // ---------- location, compass, weather ----------

    private fun hasLocation() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!hasLocation()) {
            place.text = "Position non autorisée"
            coords.text = "Sur le téléphone : mg3Yaz → Réglages mg3Yaz → Localisation"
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
            post { place.text = name ?: "Position trouvée" }
        }
    }

    private fun loadWeather(loc: Location) {
        lastWeatherAt = System.currentTimeMillis()
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${loc.latitude}&longitude=${loc.longitude}" +
            "&current=temperature_2m,weather_code,wind_speed_10m,is_day&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1"
        Net.io.execute {
            val r = try { JSONObject(Net.getText(url)) } catch (_: Exception) { null }
            post {
                if (r == null) { weatherText.text = "Météo indisponible"; return@post }
                val cur = r.optJSONObject("current") ?: return@post
                val daily = r.optJSONObject("daily")
                val code = cur.optInt("weather_code")
                val day = cur.optInt("is_day", 1) == 1
                weatherIcon.text = weatherEmoji(code, day)
                weatherTemp.text = "${Math.round(cur.optDouble("temperature_2m"))}°"
                val min = daily?.optJSONArray("temperature_2m_min")?.optDouble(0)
                val max = daily?.optJSONArray("temperature_2m_max")?.optDouble(0)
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

    // ---------- news ----------

    private fun loadNews() {
        val url = feed(context)
        Net.io.execute {
            val titles = try {
                val xml = Net.getText(url)
                Regex("<item[\\s>].*?<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
                    .map { clean(it.groupValues[1]) }.filter { it.isNotBlank() }.take(30).toList()
            } catch (_: Exception) { emptyList() }
            val source = try { Uri.parse(url).host?.removePrefix("www.")?.substringBefore('.')?.uppercase() } catch (_: Exception) { null }
            post {
                if (titles.isEmpty()) { news.text = "Actualité indisponible"; return@post }
                headlines = titles; headlineIndex = -1
                newsSource.text = source ?: "ACTU"
                nextHeadline()
            }
        }
    }

    private fun clean(s: String) = s.replace("<![CDATA[", "").replace("]]>", "")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#039;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace(Regex("<[^>]+>"), "").trim()

    private fun nextHeadline() {
        headlineIndex = (headlineIndex + 1) % headlines.size
        news.animate().alpha(0f).setDuration(250).withEndAction {
            news.text = headlines[headlineIndex]
            news.animate().alpha(1f).setDuration(350).start()
        }.start()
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
