package app.voyagetv

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.documentfile.provider.DocumentFile

data class Video(val name: String, val uri: Uri, val folder: String)

/** Videos stored on the tablet (downloaded before the trip), read from a folder the user picked. */
object Videos {
    private val exts = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "3gp", "ts")

    fun list(c: Context, root: Uri): List<Video> {
        val dir = DocumentFile.fromTreeUri(c, root) ?: return emptyList()
        val out = ArrayList<Video>()
        fun walk(d: DocumentFile, path: String, depth: Int) {
            for (f in d.listFiles()) {
                val n = f.name ?: continue
                if (f.isDirectory) { if (depth < 4) walk(f, if (path.isEmpty()) n else "$path / $n", depth + 1); continue }
                val isVideo = f.type?.startsWith("video/") == true || n.substringAfterLast('.', "").lowercase() in exts
                if (isVideo) out += Video(n.substringBeforeLast('.'), f.uri, path)
            }
        }
        walk(dir, "", 0)
        return out.sortedWith(compareBy({ it.folder.lowercase() }, { it.name.lowercase() }))
    }

    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun thumb(c: Context, view: ImageView, uri: Uri) {
        val key = uri.toString()
        view.tag = key
        thumbs.get(key)?.let { view.setImageBitmap(it); return }
        view.setImageDrawable(null)
        if (Build.VERSION.SDK_INT < 29) return
        Net.io.execute {
            val bmp = try { c.contentResolver.loadThumbnail(uri, Size(480, 270), null) } catch (_: Exception) { null } ?: return@execute
            thumbs.put(key, bmp)
            Net.main.post { if (view.tag == key) view.setImageBitmap(bmp) }
        }
    }
}
