package app.layby

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.Surface
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Shows the phone's screen on the car screen (for example a game-streaming app played with a Bluetooth
 * controller connected to the phone, using the car display as the monitor). Parked use only.
 */
object Mirror {

    @Volatile var projection: MediaProjection? = null; private set
    private var display: VirtualDisplay? = null
    private var surface: Surface? = null
    private var w = 1280; private var h = 720; private var dpi = 160

    /** Told when mirroring starts or stops (each car screen shows a hint while waiting). */
    val listeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    val isRunning get() = projection != null

    /** Set by the service so it can end itself when mirroring stops. */
    internal var serviceStop: (() -> Unit)? = null

    /** Opens the phone-side step: Android asks permission to share the screen. */
    fun start(c: Context, openApp: String? = null): Boolean = try {
        c.startActivity(Intent(c, MirrorActivity::class.java).putExtra("open", openApp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: Exception) { false }

    /** The car screen gives us where to draw. Null when it goes away. */
    @Synchronized
    fun setSurface(s: Surface?, width: Int, height: Int, densityDpi: Int) {
        surface = s
        if (s != null) { w = width; h = height; dpi = densityDpi }
        attach()
    }

    @Synchronized
    internal fun started(p: MediaProjection) {
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            // Only for this session: a late "stopped" from an earlier session must not end the new one.
            override fun onStop() {
                synchronized(this@Mirror) { if (projection === p) stopped() }
            }
        }, Net.main)
        attach()
        Net.main.post { listeners.forEach { it(true) } }
    }

    @Synchronized
    private fun attach() {
        val p = projection ?: return
        val d = display
        if (d == null) {
            // Android allows one virtual display per permission, so it is created once and then re-pointed.
            display = try {
                p.createVirtualDisplay("CockpitYaz mirror", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, Net.main)
            } catch (e: Exception) { null }
        } else {
            try { d.resize(w, h, dpi); d.surface = surface } catch (e: Exception) {}
        }
    }

    @Synchronized
    fun stop() {
        val p = projection
        if (p != null) try { p.stop() } catch (e: Exception) {}
        stopped()
    }

    @Synchronized
    private fun stopped() {
        try { display?.release() } catch (e: Exception) {}
        display = null
        projection = null
        val s = serviceStop; serviceStop = null
        Net.main.post { s?.invoke(); listeners.forEach { it(false) } }
    }
}

/** Phone screen: asks Android for permission to share the screen, then goes to the home screen to pick an app. */
class MirrorActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mpm = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) {
            val i = Intent(this, MirrorService::class.java).putExtra("code", resultCode).putExtra("data", data)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            val app = intent.getStringExtra("open")
            if (app == null || !PhoneApps.launch(this, app)) {
                Toast.makeText(this, "L'écran du téléphone est sur la voiture. Ouvre l'appli que tu veux.", Toast.LENGTH_LONG).show()
                startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } else {
            Toast.makeText(this, "Partage d'écran refusé", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}

/** Keeps the screen sharing going (Android requires a notification while it runs). */
class MirrorService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        // "Stop" from the notification: end straight away (re-announcing a screen-sharing service with no
        // sharing permission is refused on newer Android).
        if (i?.action == "stop") { Mirror.stop(); stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("mirror", "Écran du téléphone sur la voiture", NotificationManager.IMPORTANCE_LOW))
        val stop = android.app.PendingIntent.getService(this, 2, Intent(this, MirrorService::class.java).setAction("stop"), android.app.PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, "mirror")
            .setSmallIcon(R.drawable.ic_tv)
            .setContentTitle("Écran du téléphone sur la voiture")
            .setContentText("Visible à l'arrêt seulement · Arrêter pour finir")
            .addAction(0, "Arrêter", stop)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, 4343, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)

        val code = i?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = i?.getParcelableExtra("data")
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        // Starting again while sharing: end the old session without letting it stop this service.
        Mirror.serviceStop = null
        Mirror.stop()
        val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
        if (p == null) { stopSelf(); return START_NOT_STICKY }
        Mirror.serviceStop = { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf() }
        Mirror.started(p)
        return START_NOT_STICKY
    }
}
