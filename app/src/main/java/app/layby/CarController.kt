package app.layby

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import androidx.car.app.SurfaceContainer
import kotlin.math.abs

/** Shows our view tree on the Android Auto screen through an off-screen display. */
class CarPresentation(ctx: Context, display: Display) : Presentation(ctx, display) {
    private var ui: CarUi? = null
    val uiOrNull: CarUi? get() = ui

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val v = CarUi(context) // context here has the car screen's size and density
        ui = v
        setContentView(v)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

object CarController {
    private const val TAG = "CarHub"
    private val handler = Handler(Looper.getMainLooper())

    private var display: VirtualDisplay? = null
    private var presentation: CarPresentation? = null
    private var w = 0
    private var h = 0
    private var dpi = 0

    // Starts hidden: the picture only appears once the car is known to be stopped.
    private var driving = true
    private var speedUnknown = true

    /** A link shared from the phone ("Share › mg3Yaz") while mg3Yaz wasn't on the car yet. */
    var pendingLink: Pair<String, Boolean>? = null

    /** Set while the car-screen activity (parked app) is open. */
    var activityUi: CarUi? = null
        set(v) { field = v; if (v != null) applyDriving() } // a new car screen gets the driving state straight away

    val ui: CarUi? get() = activityUi ?: presentation?.uiOrNull

    // ---------- surface ----------

    fun attachSurface(context: Context, container: SurfaceContainer) {
        val surface = container.surface ?: return
        val newDpi = (container.dpi * Prefs.carScale(context)).toInt().coerceAtLeast(80)
        DebugLog.log("car surface: ${container.width}x${container.height}, car dpi ${container.dpi}, scale ${Prefs.carScale(context)} → dpi $newDpi")
        val vd = display
        if (vd != null) {
            // Same session, the screen came back (e.g. after switching to Maps): keep the page playing.
            if (container.width != w || container.height != h || newDpi != dpi) vd.resize(container.width, container.height, newDpi)
            vd.surface = surface
        } else {
            val dm = context.getSystemService(DisplayManager::class.java)
            val created = dm.createVirtualDisplay(
                "CarHub", container.width, container.height, newDpi, surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            )
            display = created
            sessionStart = System.currentTimeMillis()
            Stats.track(context, "car_session_start", mapOf("width" to container.width, "height" to container.height))
            try {
                val p = CarPresentation(context.applicationContext, created.display)
                p.show()
                presentation = p
                p.uiOrNull?.let { u -> pending?.invoke(u) }
                pending = null
            } catch (e: Exception) {
                Log.e(TAG, "Could not show on car screen", e)
            }
        }
        w = container.width; h = container.height; dpi = newDpi
        anchorX = w / 2f; anchorY = h / 2f
        applyDriving()
        pushSafeArea()
        CarMedia.start(context) // steering-wheel buttons for what plays on the car screen
    }

    // ---------- the free part of the screen ----------

    private val stableArea = android.graphics.Rect()
    private val visibleArea = android.graphics.Rect()

    /** Android Auto tells which part of the surface stays clear of its own buttons and cards. */
    fun setSafeArea(r: android.graphics.Rect, stable: Boolean) {
        (if (stable) stableArea else visibleArea).set(r)
        DebugLog.log("car ${if (stable) "stable" else "visible"} area: $r on ${w}x$h")
        pushSafeArea()
    }

    private fun pushSafeArea() {
        // The stable area doesn't move when Android Auto's buttons fade in and out: the layout stays still.
        val r = if (!stableArea.isEmpty) stableArea else visibleArea
        if (r.isEmpty || w <= 0 || h <= 0) return
        ui?.setSafeArea(r.left.coerceAtLeast(0), r.top.coerceAtLeast(0), (w - r.right).coerceAtLeast(0), (h - r.bottom).coerceAtLeast(0))
    }

    fun detachSurface() {
        display?.surface = null
    }

    private var sessionStart = 0L

    fun release() {
        ui?.let { u ->
            if (sessionStart > 0) Stats.track(u.context, "car_session_end", mapOf("minutes" to (System.currentTimeMillis() - sessionStart) / 60000))
            sessionStart = 0
            Stats.flush(u.context)
        }
        CarMedia.stop()
        try { ui?.leaveTv() } catch (_: Exception) {}
        finishDrag()
        try { presentation?.dismiss() } catch (_: Exception) {}
        presentation = null
        display?.release()
        display = null
    }

    // ---------- actions ----------

    /** What the native menu asked for, run as soon as the car-screen view exists. */
    private var pending: ((CarUi) -> Unit)? = null

    fun run(action: (CarUi) -> Unit) {
        val u = ui
        if (u != null) { pending = null; action(u) } else pending = action
    }

    fun webBack(): Boolean = ui?.webBack() ?: false
    fun backInside(): Boolean = ui?.backInside() ?: false
    fun home() { ui?.showHomeMosaic() }
    fun leaveAll() { pending = null; ui?.leaveAll() }
    fun playPause() = ui?.mediaPlayPause(null)


    fun back() = ui?.back()
    fun toggleFill() = ui?.toggleFill()
    fun typeText(text: String) = ui?.typeText(text)

    /** Set by the car screen: opens the Android Auto keyboard (used by the sidebar's keyboard icon). */
    var openKeyboard: (() -> Unit)? = null

    /** Set by the car screen: closes CarHub so Android Auto shows the app that's now playing. */
    var leaveApp: (() -> Unit)? = null

    /** From the phone's "On car" button. */
    /** Set by the car's native menu: opens a page in a player screen (from the phone or Share › mg3Yaz). */
    var openRequest: ((String, Boolean) -> Unit)? = null

    /** Set by the car's main screen: open YouTube / Podcasts as native Android Auto lists. */
    var openPodcasts: (() -> Unit)? = null
    var openTele: (() -> Unit)? = null
    var openClaude: (() -> Unit)? = null

    fun openFromPhone(url: String, desktop: Boolean): Boolean {
        openRequest?.let { Net.main.post { it(url, desktop) }; return true }
        val u = ui ?: return false
        u.open(url, desktop)
        return true
    }

    // ---------- speed ----------

    /** The car's last reported speed in m/s (null = the car doesn't say). */
    var lastSpeed: Float? = null
        private set
    /** From the car, where it shares them (else null): odometer, fuel/battery %, range left (Claude uses them). */
    var odometerMeters: Float? = null
    var energyPercent: Float? = null
    var rangeMeters: Float? = null

    fun setSpeed(metersPerSecond: Float?) {
        lastSpeed = metersPerSecond
        if (metersPerSecond != null) FixedSpot.sawSpeed = true
        updateDriving()
    }

    /** Told when the speed becomes known or unknown. */
    val speedStateListeners = mutableListOf<() -> Unit>()

    fun startSpeedWatch() { updateDriving() }
    fun stopSpeedWatch() {}

    /** Called when "Poste fixe" is switched on for this session. */
    fun refreshDriving() = updateDriving()

    /**
     * The car's speed decides: above ~7 km/h the picture hides (sound only), at a stop it comes back.
     * Unknown speed → sound only, except in "Poste fixe" mode (a screen that isn't in a car).
     */
    private fun updateDriving() {
        val v = lastSpeed
        val wasUnknown = speedUnknown
        speedUnknown = v == null
        if (wasUnknown != speedUnknown) speedStateListeners.toList().forEach { it() }
        when {
            v == null -> driving = !FixedSpot.allowed()
            v > 2.0f -> driving = true          // above ~7 km/h
            v < 0.5f -> driving = false         // stopped
        }
        applyDriving()
    }

    /** "Son seul" button: hide the picture by hand, on top of the automatic hiding (which always stays on). */
    var manualAudio = false
        private set
    fun toggleManualAudio() { manualAudio = !manualAudio; applyDriving() }

    /** True while the picture is hidden (moving, speed unknown, or "son seul" chosen). */
    val pictureHidden get() = driving || manualAudio

    /**
     * "Vidéo" button: show the picture right away when the car's latest speed says it's stopped (under ~7 km/h),
     * without waiting for the speed to settle. Above that it refuses, and moving off hides it as usual.
     */
    fun videoNow(): Boolean {
        val v = lastSpeed ?: return false
        if (v >= 2.0f) return false
        manualAudio = false
        driving = false
        applyDriving()
        return true
    }

    /** Every car screen that exists (not only the one in front) follows the driving state. */
    private fun applyDriving() {
        listOfNotNull(activityUi, presentation?.uiOrNull).forEach {
            it.setDriving(driving || manualAudio)
            it.setParkedInfo(speedUnknown, 0)
        }
    }

    // ---------- touch ----------
    // Android Auto gives us taps (x, y) and scroll distances, but not where a drag starts.
    // A scroll therefore starts where you last tapped.

    private var anchorX = 0f
    private var anchorY = 0f
    private var dragging = false
    private var dragDown = 0L
    private var dragX = 0f
    private var dragY = 0f
    private var dragMoved = 0f
    private val endDrag = Runnable { finishDrag() }

    fun onClick(x: Float, y: Float) {
        finishDrag()
        anchorX = x; anchorY = y
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN, x, y, down)
        handler.postDelayed({ send(MotionEvent.ACTION_UP, x, y, down) }, 40)
    }

    fun onScroll(distanceX: Float, distanceY: Float) {
        if (!dragging) {
            dragging = true
            dragDown = SystemClock.uptimeMillis()
            val t = ui?.scrollTarget(anchorX, anchorY)
            dragX = t?.x ?: anchorX; dragY = t?.y ?: anchorY; dragMoved = 0f
            send(MotionEvent.ACTION_DOWN, dragX, dragY, dragDown)
        }
        dragX -= distanceX
        dragY -= distanceY
        dragMoved += abs(distanceX) + abs(distanceY)
        send(MotionEvent.ACTION_MOVE, dragX, dragY, dragDown)
        handler.removeCallbacks(endDrag)
        handler.postDelayed(endDrag, 120)
    }

    fun onScale(factor: Float) {
        ui?.web?.zoomBy(factor.coerceIn(0.5f, 2f))
    }

    private fun finishDrag() {
        if (!dragging) return
        dragging = false
        handler.removeCallbacks(endDrag)
        // A tiny movement must not count as a tap.
        send(if (dragMoved < 12f) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, dragX, dragY, dragDown)
    }

    private fun send(action: Int, x: Float, y: Float, downTime: Long) {
        val root = presentation?.window?.decorView ?: return
        val ev = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        root.dispatchTouchEvent(ev)
        ev.recycle()
    }
}
