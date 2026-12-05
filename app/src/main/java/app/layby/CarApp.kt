package app.layby

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.car.app.CarToast
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.core.graphics.drawable.IconCompat
import android.content.pm.PackageManager
import androidx.activity.OnBackPressedCallback
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.EnergyLevel
import androidx.car.app.hardware.info.Mileage
import androidx.car.app.hardware.info.Speed
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class CarHubService : CarAppService() {
    // Personal sideloaded app: accept any Android Auto host.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(): Session { CrashLog.install(this); AdBlock.init(this); return CarHubSession() }
}

class CarHubSession : Session() {
    private lateinit var speed: CarSpeed

    override fun onCreateScreen(intent: Intent): Screen {
        // One drawing surface for the whole session: the native menus sit on top of it, and the player
        // screens (NavigationTemplate) show it.
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(SurfaceRelay(carContext))
        CarController.leaveApp = { carContext.finishCarApp() }
        speed = CarSpeed(carContext)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                speed.stop()
                FixedSpot.stop()
                CarController.stopSpeedWatch()
                CarController.leaveApp = null
                CarController.openKeyboard = null
                CarController.release()
            }
        })
        CarController.startSpeedWatch()
        speed.start()
        FixedSpot.start(carContext)
        return MenuScreen(carContext).apply { marker = MenuScreen.MENU }
    }
}

/** Forwards the car screen's surface and touches to CarController. */
class SurfaceRelay(private val ctx: CarContext) : SurfaceCallback {
    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) = CarController.attachSurface(ctx, surfaceContainer)
    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) = CarController.detachSurface()
    override fun onClick(x: Float, y: Float) = CarController.onClick(x, y)
    override fun onScroll(distanceX: Float, distanceY: Float) = CarController.onScroll(distanceX, distanceY)
    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) = CarController.onScale(scaleFactor)
}

private fun carIcon(c: CarContext, res: Int) = CarIcon.Builder(IconCompat.createWithResource(c, res)).build()
private fun carIcon(bmp: Bitmap) = CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()

/** Round coloured tile with a letter or an emoji, used until (or instead of) a real logo. */
private fun badge(text: String, color: Int): Bitmap {
    val size = 192
    val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val cv = Canvas(b)
    cv.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 44f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
        textSize = if (text.codePointCount(0, text.length) <= 2) 92f else 64f
    }
    cv.drawText(text, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2, p)
    return b
}

/** Home of mg3Yaz on the car: a native Android Auto grid that fits any screen. */
class MenuScreen(carContext: CarContext) : Screen(carContext) {
    private val logos = HashMap<String, Bitmap>()

    init {
        // "Envoyer" on the phone, or Share › mg3Yaz: open the page in a player screen on top of the menu.
        CarController.openRequest = { url, desktop -> openUrl(url, desktop) }
        CarController.pendingLink?.let { (u, d) -> CarController.pendingLink = null; Net.main.post { openUrl(u, d) } }
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { CarController.openRequest = null }
        })
    }

    private fun openUrl(url: String, desktop: Boolean) {
        val site = Sites.forUrl(carContext, url)?.copy(url = url, desktop = desktop)
            ?: Site(Site.baseHost(url), url, desktop, 0xFF2A2D3A.toInt(), "")
        val top = screenManager.top
        if (top is PlayerScreen && top.isWeb) { CarController.run { it.open(site) }; return } // already on a page: just load it there
        screenManager.popTo(MENU)
        screenManager.push(PlayerScreen(carContext, PlayerScreen.Kind.WEB, site))
    }

    companion object { const val MENU = "menu" }

    override fun onGetTemplate(): Template {
        val items = ItemList.Builder()
        Sites.load(carContext).forEach { s ->
            val icon = logos[s.url]?.let { carIcon(it) } ?: run {
                loadLogo(s)
                carIcon(badge(s.badge.ifBlank { s.name.take(1) }, s.color))
            }
            items.addItem(GridItem.Builder().setTitle(s.name).setImage(icon, GridItem.IMAGE_TYPE_LARGE)
                .setOnClickListener { screenManager.push(PlayerScreen(carContext, PlayerScreen.Kind.WEB, s)) }.build())
        }
        items.addItem(GridItem.Builder().setTitle("Deezer").setText("Paroles")
            .setImage(carIcon(badge("🎵", 0xFFA238FF.toInt())), GridItem.IMAGE_TYPE_LARGE)
            .setOnClickListener { screenManager.push(PlayerScreen(carContext, PlayerScreen.Kind.DEEZER, null)) }.build())
        items.addItem(GridItem.Builder().setTitle("Économiseur")
            .setImage(carIcon(badge("🌙", 0xFF1B2247.toInt())), GridItem.IMAGE_TYPE_LARGE)
            .setOnClickListener { screenManager.push(PlayerScreen(carContext, PlayerScreen.Kind.DASHBOARD, null)) }.build())
        items.addItem(GridItem.Builder().setTitle("Maison")
            .setImage(carIcon(badge("🏠", 0xFFFF9A3C.toInt())), GridItem.IMAGE_TYPE_LARGE)
            .setOnClickListener { screenManager.push(HomeScreen(carContext)) }.build())
        return GridTemplate.Builder()
            .setTitle("mg3Yaz")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(items.build())
            .build()
    }

    private fun loadLogo(s: Site) {
        if (logos.containsKey(s.url)) return
        Images.bitmap(Sites.iconUrl(s)) { bmp ->
            if (bmp != null && !logos.containsKey(s.url)) { logos[s.url] = bmp; invalidate() }
        }
    }
}

/**
 * Shows the drawing surface: a web player, Deezer with lyrics, or the screensaver. Buttons: back (also the
 * car's own back), full screen, keyboard, and "P", which Android Auto only runs while the car is parked.
 */
class PlayerScreen(carContext: CarContext, private val kind: Kind, private val site: Site?) : Screen(carContext) {
    enum class Kind { WEB, DEEZER, DASHBOARD }
    val isWeb get() = kind == Kind.WEB

    init {
        CarController.openKeyboard = { screenManager.push(TypeScreen(carContext)) }
        CarController.run { ui ->
            when (kind) {
                Kind.WEB -> site?.let { ui.open(it) }
                Kind.DEEZER -> ui.showDeezer()
                Kind.DASHBOARD -> ui.showDashboard()
            }
        }
        carContext.onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        val refresh: () -> Unit = { invalidate() }
        CarController.speedStateListeners += refresh
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            // Stop what played here, unless another player screen has already taken over the surface.
            override fun onDestroy(owner: LifecycleOwner) {
                CarController.speedStateListeners -= refresh
                if (screenManager.top !is PlayerScreen) CarController.leaveAll()
            }
        })
    }

    private fun goBack() {
        if (kind == Kind.WEB && CarController.webBack()) return
        screenManager.pop()
    }

    override fun onGetTemplate(): Template {
        fun act(res: Int, onClick: () -> Unit) =
            Action.Builder().setIcon(carIcon(carContext, res)).setOnClickListener { onClick() }.build()
        // "P": Android Auto only runs it while the car is parked (otherwise it shows its own message).
        // For cars that don't share their speed (like the Kia), it shows the picture for 2 minutes.
        val parked = Action.Builder().setTitle("P")
            .setOnClickListener(ParkedOnlyOnClickListener.create { CarController.confirmParked() })
            .build()
        val playPause = Action.Builder().setTitle("⏯").setOnClickListener { CarController.playPause() }.build()
        // "P" only when the car (and the optional phone GPS) give no speed; otherwise stopping is enough.
        val needP = !CarController.speedKnown
        val strip = ActionStrip.Builder().addAction(act(R.drawable.ic_back) { goBack() })
        when (kind) {
            Kind.WEB -> {
                strip.addAction(playPause)   // works while driving too: the sound keeps playing
                strip.addAction(act(R.drawable.ic_fullscreen) { CarController.toggleFill() })
                strip.addAction(if (needP) parked else act(R.drawable.ic_keyboard) { CarController.openKeyboard?.invoke() })
            }
            Kind.DASHBOARD -> {
                strip.addAction(Action.Builder().setTitle("Maison").setOnClickListener { screenManager.push(HomeScreen(carContext)) }.build())
                if (needP) strip.addAction(parked)
            }
            Kind.DEEZER -> if (needP) strip.addAction(parked)
        }
        return NavigationTemplate.Builder()
            .setActionStrip(strip.build())
            .setMapActionStrip(ActionStrip.Builder().addAction(Action.PAN).build())
            .setPanModeListener { }
            .build()
    }
}

/** "Maison": your Home Assistant / Tuya scenes as native buttons. */
class HomeScreen(carContext: CarContext) : Screen(carContext) {
    private var scenes: List<SmartHome.Scene>? = null
    private var error: String? = null

    init { load() }

    private fun load() {
        Net.io.execute {
            val r = runCatching { SmartHome.list(carContext) }
            Net.main.post {
                scenes = r.getOrNull() ?: emptyList()
                error = r.exceptionOrNull()?.message
                invalidate()
            }
        }
    }

    override fun onGetTemplate(): Template {
        val b = GridTemplate.Builder().setTitle("Maison").setHeaderAction(Action.BACK)
        val list = scenes ?: return b.setLoading(true).build()
        val items = ItemList.Builder()
        when {
            !SmartHome.configured(carContext) -> items.setNoItemsMessage("Ajoute Home Assistant ou Tuya sur le téléphone : mg3Yaz → Réglages mg3Yaz → Maison")
            list.isEmpty() -> items.setNoItemsMessage(error ?: "Aucune scène trouvée")
        }
        list.forEach { s ->
            items.addItem(GridItem.Builder().setTitle(s.name)
                .setImage(carIcon(badge(s.emoji, 0xFF2C3550.toInt())), GridItem.IMAGE_TYPE_LARGE)
                .setOnClickListener {
                    Net.io.execute {
                        val ok = runCatching { SmartHome.trigger(carContext, s) }.isSuccess
                        Net.main.post { CarToast.makeText(carContext, if (ok) "✓ ${s.name}" else "Échec : ${s.name}", CarToast.LENGTH_SHORT).show() }
                    }
                }.build())
        }
        return b.setSingleList(items.build()).build()
    }
}

/** Speed (to hide the picture while moving), odometer and energy, from the car where it shares them. */
class CarSpeed(private val carContext: CarContext) {
    private var speedListener: OnCarDataAvailableListener<Speed>? = null
    private var mileageListener: OnCarDataAvailableListener<Mileage>? = null
    private var energyListener: OnCarDataAvailableListener<EnergyLevel>? = null

    fun start() = startSpeedWithPermission()
    fun stop() { stopSpeed(); gps.stop() }

    private fun startSpeedWithPermission() {
        val perm = "com.google.android.gms.permission.CAR_SPEED"
        // For Spaceship mode's drive view: the car's odometer, and its fuel or battery level and range.
        val extra = listOf("com.google.android.gms.permission.CAR_MILEAGE", "com.google.android.gms.permission.CAR_FUEL")
        fun has(p: String) = ContextCompat.checkSelfPermission(carContext, p) == PackageManager.PERMISSION_GRANTED
        // mg3Yaz: the speed matters most, so it's asked for on its own (asking it together with other car
        // permissions could get the whole request refused). Odometer and fuel are only nice-to-have.
        if (has(perm)) startSpeed()
        else try {
            carContext.requestPermissions(listOf(perm)) { granted, _ ->
                if (granted.contains(perm) || has(perm)) startSpeed() else CarController.setSpeed(null)
            }
        } catch (e: Exception) { CarController.setSpeed(null) }
        if (extra.all(::has)) startCarInfo()
        gps.start()
    }

    private val gps = GpsSpeed(carContext)

    private fun startSpeed() {
        try {
            val info = carContext.getCarService(CarHardwareManager::class.java).carInfo
            val l = OnCarDataAvailableListener<Speed> { s ->
                val v = s.displaySpeedMetersPerSecond.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value
                    ?: s.rawSpeedMetersPerSecond.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value
                CarController.setSpeed(v)
            }
            info.addSpeedListener(ContextCompat.getMainExecutor(carContext), l)
            speedListener = l
        } catch (e: Exception) {
            CarController.setSpeed(null)
        }
    }

    /** Odometer and energy (fuel or battery) where the car shares them; silently nothing otherwise. */
    private fun startCarInfo() {
        val info = try { carContext.getCarService(CarHardwareManager::class.java).carInfo } catch (e: Exception) { return }
        val ex = ContextCompat.getMainExecutor(carContext)
        try {
            val m = OnCarDataAvailableListener<Mileage> { d ->
                d.odometerMeters.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value?.let { CarController.odometerMeters = it }
            }
            info.addMileageListener(ex, m); mileageListener = m
        } catch (_: Exception) {}
        try {
            val e = OnCarDataAvailableListener<EnergyLevel> { d ->
                (d.fuelPercent.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value
                    ?: d.batteryPercent.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value)?.let { CarController.energyPercent = it }
                d.rangeRemainingMeters.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value?.let { CarController.rangeMeters = it }
            }
            info.addEnergyLevelListener(ex, e); energyListener = e
        } catch (_: Exception) {}
    }

    private fun stopSpeed() {
        try {
            val info = carContext.getCarService(CarHardwareManager::class.java).carInfo
            mileageListener?.let { info.removeMileageListener(it) }
            energyListener?.let { info.removeEnergyLevelListener(it) }
        } catch (_: Exception) {}
        mileageListener = null; energyListener = null
        val l = speedListener ?: return
        try { carContext.getCarService(CarHardwareManager::class.java).carInfo.removeSpeedListener(l) } catch (_: Exception) {}
        speedListener = null
    }
}

/** Android Auto keyboard: types into the field you tapped, or opens a web address / search. */
class TypeScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template =
        SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) {}
            override fun onSearchSubmitted(searchText: String) {
                CarController.typeText(searchText)
                screenManager.pop()
            }
        })
            .setHeaderAction(Action.BACK)
            .setShowKeyboardByDefault(true)
            .setSearchHint("Texte, adresse web ou recherche")
            .setItemList(ItemList.Builder().setNoItemsMessage("Appuie sur Rechercher pour envoyer").build())
            .build()
}
