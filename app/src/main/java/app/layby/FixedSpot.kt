package app.layby

import android.content.Context

/**
 * "Poste fixe" mode, for an Android Auto screen that isn't in a car (e.g. a head unit set up in a guard
 * post): the picture shows straight away and stays on. It only applies to a screen that gives no speed:
 * once a speed has come in during the session (a real car), the car's speed decides as usual.
 */
object FixedSpot {
    fun isOn(c: Context) = Prefs.sp(c).getBoolean("fixed_mode", false)
    fun setOn(c: Context, on: Boolean) = Prefs.sp(c).edit().putBoolean("fixed_mode", on).apply()

    private var on = false
    /** Set when the screen has reported a speed this session: then it's a car, and this mode stays out. */
    var sawSpeed = false

    val running get() = on
    fun allowed() = on && !sawSpeed
    fun secondsToWait() = 0

    fun start(c: Context) { on = isOn(c); CarController.refreshDriving() }
    fun stop() { on = false; sawSpeed = false }
}
