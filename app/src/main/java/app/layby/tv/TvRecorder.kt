package app.layby.tv

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.layby.Prefs
import app.layby.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One recording: scheduled, running, saved, failed or cancelled. */
data class Recording(
    val id: String, val channelKey: String, val channelName: String, val title: String,
    val start: Long, val end: Long, val status: String, val uri: String = "", val bytes: Long = 0, val message: String = "",
)

/**
 * Records live channels to the phone (Movies/mg3Yaz Recordings), now or at a future time.
 * Starts 2 minutes early and runs 5 minutes late, because programmes rarely keep to the minute.
 */
object TvRecorder {
    private const val KEY = "tv_recordings_v1"
    const val FOLDER = "mg3Yaz Recordings"
    const val EARLY_MS = 2 * 60_000L
    const val LATE_MS = 5 * 60_000L

    const val SCHEDULED = "scheduled"; const val RECORDING = "recording"; const val DONE = "done"
    const val FAILED = "failed"; const val CANCELLED = "cancelled"

    /** Ids being recorded right now → set to false to stop. */
    val running = ConcurrentHashMap<String, Boolean>()

    var listener: (() -> Unit)? = null

    // ---------- storage ----------

    @Synchronized
    fun all(c: Context): List<Recording> = try {
        val a = JSONArray(Prefs.sp(c).getString(KEY, "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Recording(o.getString("id"), o.optString("k"), o.optString("n"), o.optString("t"), o.optLong("s"), o.optLong("e"),
                o.optString("st"), o.optString("u"), o.optLong("b"), o.optString("m"))
        }
    } catch (e: Exception) { emptyList() }

    @Synchronized
    private fun save(c: Context, l: List<Recording>) {
        val a = JSONArray()
        l.forEach {
            a.put(JSONObject().put("id", it.id).put("k", it.channelKey).put("n", it.channelName).put("t", it.title)
                .put("s", it.start).put("e", it.end).put("st", it.status).put("u", it.uri).put("b", it.bytes).put("m", it.message))
        }
        Prefs.sp(c).edit().putString(KEY, a.toString()).apply()
        app.layby.Net.main.post { listener?.invoke() }
    }

    @Synchronized
    fun update(c: Context, id: String, f: (Recording) -> Recording) = save(c, all(c).map { if (it.id == id) f(it) else it })

    fun get(c: Context, id: String) = all(c).firstOrNull { it.id == id }

    @Synchronized
    fun remove(c: Context, id: String) = save(c, all(c).filter { it.id != id })

    /** Upcoming and running first, then saved ones, newest first. */
    fun sorted(c: Context) = all(c).sortedWith(compareBy<Recording>({ it.status != RECORDING }, { it.status != SCHEDULED }, { -it.start }))

    // ---------- scheduling ----------

    fun schedule(c: Context, ch: Channel, title: String, start: Long, end: Long): Recording {
        val r = Recording(UUID.randomUUID().toString().take(10), ch.key, ch.name, title, start, end, SCHEDULED)
        synchronized(this) { save(c, all(c) + r) }
        val beginsAt = start - EARLY_MS
        if (beginsAt <= System.currentTimeMillis() + 60_000) {
            // Starting now: straight away if the app is open, else through an alarm (allowed from the background).
            try { ContextCompat.startForegroundService(c, Intent(c, TvRecordService::class.java).putExtra("id", r.id)) }
            catch (e: Exception) { arm(c, r, System.currentTimeMillis() + 1000) }
        } else arm(c, r, beginsAt)
        return r
    }

    fun canExact(c: Context): Boolean = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun alarmIntent(c: Context, id: String) = PendingIntent.getBroadcast(c, id.hashCode(),
        Intent(c, TvRecordReceiver::class.java).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun arm(c: Context, r: Recording, at: Long) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = alarmIntent(c, r.id)
        if (canExact(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** After a phone restart alarms are gone: set them again. */
    fun rearmAll(c: Context) {
        val now = System.currentTimeMillis()
        all(c).forEach { r ->
            if (r.status == SCHEDULED && r.end > now) arm(c, r, maxOf(now + 5000, r.start - EARLY_MS))
            if (r.status == RECORDING && running[r.id] == null) update(c, r.id) { it.copy(status = FAILED, message = "Stopped when the phone restarted") }
        }
    }

    fun cancel(c: Context, id: String) {
        c.getSystemService(AlarmManager::class.java).cancel(alarmIntent(c, id))
        if (running.containsKey(id)) running[id] = false
        else update(c, id) { if (it.status == SCHEDULED) it.copy(status = CANCELLED) else it }
    }

    // ---------- sizes ----------

    /** Gigabytes for a stream of [mbps] lasting [ms]. */
    fun gb(mbps: Double, ms: Long) = mbps * 1_000_000 / 8 * (ms / 1000.0) / 1e9

    fun freeGb(): Double = try { StatFs(Environment.getExternalStorageDirectory().path).availableBytes / 1e9 } catch (e: Exception) { -1.0 }

    fun fmtGb(g: Double) = if (g < 1) "${(g * 1000).toInt()} MB" else String.format(Locale.US, "%.1f GB", g)

    fun fmtBytes(b: Long) = fmtGb(b / 1e9)

    // ---------- the actual download (runs in the service) ----------

    internal fun record(c: Context, id: String) {
        val r = get(c, id) ?: return
        if (r.status == CANCELLED) return
        running[id] = true
        val ch = TvRepo.find(r.channelKey) ?: run {
            TvRepo.loadCacheNow(c); TvRepo.find(r.channelKey)
        }
        if (ch == null) { finish(c, id, FAILED, "Channel not found any more"); return }
        // Use a different account from the one playing on screen, so both fit in the connection limits.
        val streams = TvRepo.streamsFor(c, ch).sortedBy { it.first == TvRepo.playingSource }
        if (streams.isEmpty()) { finish(c, id, FAILED, "No source has this channel"); return }
        val (uri, out) = try { openOutput(c, r) } catch (e: Exception) { finish(c, id, FAILED, "Couldn't create the file: ${e.message}"); return }
        update(c, id) { it.copy(status = RECORDING, uri = uri.toString(), message = "") }
        val endAt = r.end + LATE_MS
        var bytes = 0L
        var lastSave = 0L
        var problems = 0
        try {
            out.use { o ->
                var i = 0
                while (System.currentTimeMillis() < endAt && running[id] == true) {
                    val url = streams[i % streams.size].second
                    val before = bytes
                    try {
                        val counter: (Int) -> Unit = { n ->
                            bytes += n
                            if (System.currentTimeMillis() - lastSave > 10_000) { lastSave = System.currentTimeMillis(); update(c, id) { it.copy(bytes = bytes) } }
                        }
                        val keepGoing = { System.currentTimeMillis() < endAt && running[id] == true }
                        if (url.contains(".m3u8", true)) {
                            val ts = if (url.contains("/live/")) url.replace(Regex("\\.m3u8$", RegexOption.IGNORE_CASE), ".ts") else null
                            if (ts == null || !tryContinuous(ts, o, counter, keepGoing)) recordHls(url, o, counter, keepGoing)
                        } else continuous(url, o, counter, keepGoing)
                    } catch (e: Exception) { /* fall through: retry / next source */ }
                    if (bytes == before) { problems++; i++; Thread.sleep(3000) } else problems = 0
                    if (problems > streams.size * 4) break
                }
            }
        } catch (e: Exception) { }
        val stopped = running[id] == false
        when {
            bytes < 512 * 1024 -> { deleteOutput(c, uri); finish(c, id, FAILED, "No source sent any video", 0) }
            else -> { publish(c, uri); finish(c, id, DONE, if (stopped) "Stopped early" else if (System.currentTimeMillis() < endAt) "Ended early: the stream stopped" else "", bytes) }
        }
    }

    private fun finish(c: Context, id: String, status: String, msg: String, bytes: Long = -1) {
        running.remove(id)
        update(c, id) { it.copy(status = status, message = msg, bytes = if (bytes >= 0) bytes else it.bytes) }
    }

    private fun conn(url: String, timeout: Int): HttpURLConnection {
        var u = URL(url)
        repeat(5) {
            val h = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000; readTimeout = timeout; instanceFollowRedirects = false
                setRequestProperty("User-Agent", TvNet.UA)
            }
            val code = h.responseCode
            if (code in 300..399) { val loc = h.getHeaderField("Location"); h.disconnect(); u = URL(u, loc); return@repeat }
            if (code !in 200..299) { h.disconnect(); throw java.io.IOException("HTTP $code") }
            return h
        }
        throw java.io.IOException("Too many redirects")
    }

    /** A plain never-ending stream (.ts): copy it to the file. */
    private fun continuous(url: String, o: OutputStream, count: (Int) -> Unit, go: () -> Boolean) {
        val h = conn(url, 20_000)
        try {
            h.inputStream.use { inp ->
                val buf = ByteArray(64 * 1024)
                while (go()) { val n = inp.read(buf); if (n < 0) break; o.write(buf, 0, n); count(n) }
            }
        } finally { h.disconnect() }
    }

    private fun tryContinuous(url: String, o: OutputStream, count: (Int) -> Unit, go: () -> Boolean): Boolean {
        var got = 0L
        try { continuous(url, o, { n -> got += n; count(n) }, go) } catch (e: Exception) { }
        return got > 0
    }

    /** HLS: keep reading the playlist and append each new piece. */
    private fun recordHls(url: String, o: OutputStream, count: (Int) -> Unit, go: () -> Boolean) {
        var media = url
        var text = String(conn(media, 15_000).let { h -> try { h.inputStream.readBytes() } finally { h.disconnect() } })
        if (text.contains("#EXT-X-STREAM-INF")) {
            // Master list: take the best quality.
            val lines = text.lines()
            var best = -1L; var pick = ""
            lines.forEachIndexed { i, l ->
                if (l.startsWith("#EXT-X-STREAM-INF")) {
                    val bw = Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0
                    val next = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return@forEachIndexed
                    if (bw > best) { best = bw; pick = next.trim() }
                }
            }
            media = URL(URL(media), pick).toString()
            text = ""
        }
        val done = LinkedHashSet<String>()
        var idle = 0
        while (go()) {
            if (text.isEmpty()) text = String(conn(media, 15_000).let { h -> try { h.inputStream.readBytes() } finally { h.disconnect() } })
            val target = Regex("#EXT-X-TARGETDURATION:(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 6
            var added = 0
            for (l in text.lines()) {
                val s = l.trim()
                if (s.isEmpty() || s.startsWith("#")) continue
                val seg = URL(URL(media), s).toString()
                if (!done.add(seg)) continue
                if (!go()) break
                val h = conn(seg, 20_000)
                try { h.inputStream.use { inp -> val b = inp.readBytes(); o.write(b); count(b.size) } } finally { h.disconnect() }
                added++
            }
            while (done.size > 200) done.remove(done.first())
            if (text.contains("#EXT-X-ENDLIST")) break
            idle = if (added == 0) idle + 1 else 0
            if (idle > 6) throw java.io.IOException("Stream stopped")
            text = ""
            Thread.sleep(target * 1000 / 2)
        }
    }

    private fun fileName(r: Recording): String {
        val d = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.getDefault()).format(Date(r.start))
        val t = (if (r.title.isNotBlank() && r.title != r.channelName) "${r.channelName} - ${r.title}" else r.channelName)
            .replace(Regex("[\\\\/:*?\"<>|]"), " ").take(90).trim()
        return "$t - $d.ts"
    }

    private fun openOutput(c: Context, r: Recording): Pair<Uri, OutputStream> {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(r))
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp2t")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/" + FOLDER)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = c.contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v)
                ?: throw java.io.IOException("storage refused")
            return uri to (c.contentResolver.openOutputStream(uri) ?: throw java.io.IOException("storage refused")).buffered(256 * 1024)
        }
        val dir = File(c.getExternalFilesDir(Environment.DIRECTORY_MOVIES), FOLDER).apply { mkdirs() }
        val f = File(dir, fileName(r))
        return Uri.fromFile(f) to FileOutputStream(f).buffered(256 * 1024)
    }

    private fun publish(c: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29 && uri.scheme == "content") try {
            c.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { }
    }

    private fun deleteOutput(c: Context, uri: Uri) {
        try { if (uri.scheme == "content") c.contentResolver.delete(uri, null, null) else File(uri.path!!).delete() } catch (e: Exception) { }
    }
}

/** Alarm → start the recording service. Also re-sets alarms after a phone restart. */
class TvRecordReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED) { TvRecorder.rearmAll(c); return }
        val id = i.getStringExtra("id") ?: return
        try { ContextCompat.startForegroundService(c, Intent(c, TvRecordService::class.java).putExtra("id", id)) }
        catch (e: Exception) {
            TvRecorder.update(c, id) { it.copy(status = TvRecorder.FAILED, message = "Android didn't let the recording start in the background. Allow \"Alarms & reminders\" for mg3Yaz.") }
        }
    }
}

/** Keeps recordings going with the screen off; shows a notification while it works. */
class TvRecordService : Service() {
    private val active = ConcurrentHashMap.newKeySet<String>()

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val id = i?.getStringExtra("id")
        goForeground()
        if (id == null || !active.add(id)) { if (active.isEmpty()) stopSelf(); return START_NOT_STICKY }
        Thread {
            try { TvRecorder.record(applicationContext, id) } finally {
                active.remove(id)
                val r = TvRecorder.get(applicationContext, id)
                if (r?.status == TvRecorder.DONE) TvHealthWorker.notify(applicationContext, "rec-$id", "Recording saved: ${r.title.ifBlank { r.channelName }}",
                    "${TvRecorder.fmtBytes(r.bytes)} · Movies › ${TvRecorder.FOLDER}")
                if (r?.status == TvRecorder.FAILED) TvHealthWorker.notify(applicationContext, "rec-$id", "Recording failed: ${r.title.ifBlank { r.channelName }}", r.message)
                if (active.isEmpty()) { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf() } else goForeground()
            }
        }.start()
        goForeground()
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("tv_rec", "Recordings", NotificationManager.IMPORTANCE_LOW))
        val names = active.mapNotNull { TvRecorder.get(this, it) }.joinToString(", ") { it.title.ifBlank { it.channelName } }
        val n: Notification = NotificationCompat.Builder(this, "tv_rec")
            .setSmallIcon(R.drawable.ic_tv)
            .setContentTitle(if (active.size > 1) "Recording ${active.size} programmes" else "Recording")
            .setContentText(names.ifBlank { "Starting…" })
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 1, Intent(this, PhoneLiveTvActivity::class.java).putExtra("page", "recordings"), PendingIntent.FLAG_IMMUTABLE))
            .build()
        ServiceCompat.startForeground(this, 4242, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
    }
}
