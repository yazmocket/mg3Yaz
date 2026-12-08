package app.layby

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Honor phones hide app messages from the system log, so mg3Yaz also writes them to a file that
 * adb can read: /sdcard/Android/data/app.mg3yaz/files/mg3yaz-log.txt (kept under ~200 KB).
 */
object DebugLog {
    @Volatile private var file: File? = null
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.FRANCE)

    fun init(c: Context) {
        if (file == null) file = c.applicationContext.getExternalFilesDir(null)?.let { File(it, "mg3yaz-log.txt") }
    }

    fun log(msg: String) {
        android.util.Log.i("mg3yaz", msg)
        val f = file ?: return
        Net.io.execute {
            runCatching {
                if (f.length() > 200_000) f.writeText("")
                f.appendText("${fmt.format(Date())} $msg\n")
            }
        }
    }
}
