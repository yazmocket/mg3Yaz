package app.layby

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * "Poste fixe" mode, for an Android Auto screen that isn't in a moving car (e.g. a head unit set up in a
 * guard post). When the car doesn't share its speed, the picture may show as long as the phone hasn't moved:
 * it must have stayed within RADIUS_M of the same spot for STILL_MS. If it moves, goes faster than walking
 * pace (GPS), or its position is unknown for too long, the picture hides again. Off by default.
 */
object FixedSpot {
    private const val RADIUS_M = 150f
    private const val STILL_MS = 3 * 60_000L
    private const val MAX_AGE_MS = 3 * 60_000L
    private const val MAX_SPEED = 1.5f // m/s

    fun isOn(c: Context) = Prefs.sp(c).getBoolean("fixed_mode", false)
    fun setOn(c: Context, on: Boolean) = Prefs.sp(c).edit().putBoolean("fixed_mode", on).apply()

    private var anchor: Location? = null
    private var stillSince = 0L
    private var lastFixAt = 0L
    private var listener: LocationListener? = null
    private var lm: LocationManager? = null

    /** True when the picture may show: the phone has stayed put long enough and its position is fresh. */
    fun allowed(): Boolean {
        if (listener == null || anchor == null) return false
        val now = SystemClock.elapsedRealtime()
        return now - lastFixAt < MAX_AGE_MS && now - stillSince >= STILL_MS
    }

    /** Seconds before the picture may show (for the note on the screen), or 0. */
    fun secondsToWait(): Int {
        if (listener == null || anchor == null) return -1
        return ((STILL_MS - (SystemClock.elapsedRealtime() - stillSince)) / 1000).toInt().coerceAtLeast(0)
    }

    val running get() = listener != null

    @SuppressLint("MissingPermission")
    fun start(c: Context) {
        if (listener != null || !isOn(c)) return
        val fine = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        val m = c.getSystemService(LocationManager::class.java) ?: return
        val l = LocationListener { onFix(it) }
        anchor = null; stillSince = 0L; lastFixAt = 0L
        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            if (p == LocationManager.GPS_PROVIDER && !fine) continue
            try { m.requestLocationUpdates(p, 10_000L, 0f, l, Looper.getMainLooper()) } catch (_: Exception) {}
        }
        listener = l; lm = m
    }

    fun stop() {
        listener?.let { try { lm?.removeUpdates(it) } catch (_: Exception) {} }
        listener = null; lm = null; anchor = null
    }

    private fun onFix(loc: Location) {
        val now = SystemClock.elapsedRealtime()
        lastFixAt = now
        val a = anchor
        val moving = (loc.hasSpeed() && loc.speed > MAX_SPEED) ||
            (a != null && a.distanceTo(loc) > RADIUS_M + loc.accuracy.coerceAtMost(100f))
        if (a == null || moving) { anchor = loc; stillSince = now }
        CarController.refreshDriving()
    }
}
