package app.voyagetv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Background work, simple downloads and a small logo cache. */
object Net {
    val io = Executors.newFixedThreadPool(4)
    val main = Handler(Looper.getMainLooper())
    const val UA = "VLC/3.0.20 LibVLC/3.0.20"

    fun open(url: String): HttpURLConnection {
        var u = url
        repeat(5) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", UA)
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw Exception("Redirection sans adresse")
                u = URL(URL(u), loc).toString()
                c.disconnect()
                return@repeat
            }
            if (code !in 200..299) { c.disconnect(); throw Exception("Erreur du serveur ($code)") }
            return c
        }
        throw Exception("Trop de redirections")
    }

    fun getText(url: String): String = open(url).let { c ->
        try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    private val logos = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()

    /** Loads a channel logo into [view]; leaves the placeholder if it fails. */
    fun logo(view: ImageView, url: String?) {
        view.tag = url
        if (url.isNullOrBlank()) { view.setImageDrawable(null); return }
        logos.get(url)?.let { view.setImageBitmap(it); return }
        view.setImageDrawable(null)
        if (synchronized(failed) { url in failed }) return
        io.execute {
            val bmp = try {
                open(url).let { c ->
                    try {
                        val bytes = c.inputStream.use { it.readBytes() }
                        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                        var s = 1
                        while (o.outWidth / s > 320 || o.outHeight / s > 320) s *= 2
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
                    } finally { c.disconnect() }
                }
            } catch (_: Exception) { null }
            if (bmp == null) { synchronized(failed) { failed += url }; return@execute }
            logos.put(url, bmp)
            main.post { if (view.tag == url) view.setImageBitmap(bmp) }
        }
    }
}
