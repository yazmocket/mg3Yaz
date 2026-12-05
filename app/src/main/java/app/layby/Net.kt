package app.layby

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object Net {
    val io = Executors.newFixedThreadPool(3)
    val main = Handler(Looper.getMainLooper())

    fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) CarHub/1.0")
        }

    fun getText(url: String): String = open(url).run {
        try { inputStream.bufferedReader().readText() } finally { disconnect() }
    }
}

/** Tiny image loader for posters, with a memory cache. */
object Images {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun load(url: String?, into: ImageView) = load(url, into, null)

    private const val MAX_SIDE = 512
    private const val MAX_BYTES = 8 * 1024 * 1024

    /**
     * Downloads a picture and shrinks it to at most 512 px a side. Some playlist logos are enormous
     * images; drawing them full size made Android close the app.
     */
    private fun fetch(url: String): Bitmap? {
        var u = java.net.URL(url)
        var bytes: ByteArray? = null
        for (i in 0 until 4) {
            val c = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 10000; instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) CarHub/1.0")
            }
            try {
                val code = c.responseCode
                if (code in 300..399) { u = java.net.URL(u, c.getHeaderField("Location") ?: return null); continue }
                if (code !in 200..299) return null
                if (c.contentLengthLong > MAX_BYTES) return null
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                c.inputStream.use { inp ->
                    while (true) { val n = inp.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > MAX_BYTES) return null }
                }
                bytes = out.toByteArray()
            } finally { c.disconnect() }
            break
        }
        val b = bytes ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= MAX_SIDE || o.outHeight / (sample * 2) >= MAX_SIDE) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val big = maxOf(bmp.width, bmp.height)
        return if (big > MAX_SIDE) {
            val f = MAX_SIDE.toFloat() / big
            Bitmap.createScaledBitmap(bmp, maxOf(1, (bmp.width * f).toInt()), maxOf(1, (bmp.height * f).toInt()), true)
        } else bmp
    }

    /** Downloads (or takes from the cache) a picture and hands it over on the main thread; null if it fails. */
    fun bitmap(url: String, onDone: (Bitmap?) -> Unit) {
        cache.get(url)?.let { onDone(it); return }
        Net.io.execute {
            val bmp = try { fetch(url) } catch (e: Throwable) { null }
            if (bmp != null) cache.put(url, bmp)
            Net.main.post { onDone(bmp) }
        }
    }

    /** Same, and tells [onBitmap] once the picture is shown (used to pick a backdrop that suits the logo). */
    fun load(url: String?, into: ImageView, onBitmap: ((Bitmap) -> Unit)?) {
        into.tag = url
        into.setImageDrawable(null)
        if (url.isNullOrBlank()) return
        cache.get(url)?.let { into.setImageBitmap(it); onBitmap?.invoke(it); return }
        Net.io.execute {
            val bmp = try { fetch(url) } catch (e: Throwable) { null }
            if (bmp != null) {
                cache.put(url, bmp)
                Net.main.post { if (into.tag == url) { into.setImageBitmap(bmp); onBitmap?.invoke(bmp) } }
            }
        }
    }
}
