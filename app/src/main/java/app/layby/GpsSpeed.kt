package app.layby

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * Optional (off by default, switched on in Réglages mg3Yaz): the phone's GPS speed, used only when the car
 * doesn't share its own speed. Stopped → the picture shows; moving → it hides. No GPS fix → stays hidden.
 */
class GpsSpeed(private val c: Context) {
    companion object {
        fun isOn(c: Context) = Prefs.sp(c).getBoolean("gps_speed", false)
        fun setOn(c: Context, on: Boolean) = Prefs.sp(c).edit().putBoolean("gps_speed", on).apply()
    }

    private var listener: LocationListener? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (listener != null || !isOn(c)) return
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = c.getSystemService(LocationManager::class.java) ?: return
        val l = LocationListener { loc -> CarController.setGpsSpeed(if (loc.hasSpeed()) loc.speed else null) }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, l, Looper.getMainLooper())
            listener = l
        } catch (_: Exception) {}
    }

    fun stop() {
        listener?.let { try { c.getSystemService(LocationManager::class.java)?.removeUpdates(it) } catch (_: Exception) {} }
        listener = null
        CarController.setGpsSpeed(null)
    }
}
