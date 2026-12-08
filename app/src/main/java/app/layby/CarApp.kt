package app.layby

import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import androidx.car.app.ScreenManager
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
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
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
    override fun onCreateSession(): Session { CrashLog.install(this); DebugLog.init(this); DebugLog.log("car session start"); Zen.next(this); AdBlock.init(this); TizenTube.ensure(this); return CarHubSession() }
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
        return MainScreen(carContext)
    }
}

/** Forwards the car screen's surface and touches to CarController. */
class SurfaceRelay(private val ctx: CarContext) : SurfaceCallback {
    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) = CarController.attachSurface(ctx, surfaceContainer)
    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) = CarController.detachSurface()
    override fun onClick(x: Float, y: Float) = CarController.onClick(x, y)
    override fun onScroll(distanceX: Float, distanceY: Float) = CarController.onScroll(distanceX, distanceY)
    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) = CarController.onScale(scaleFactor)
    // The part of the screen Android Auto leaves free (not under its buttons or the media card on wide screens).
    override fun onStableAreaChanged(stableArea: android.graphics.Rect) = CarController.setSafeArea(stableArea, stable = true)
    override fun onVisibleAreaChanged(visibleArea: android.graphics.Rect) = CarController.setSafeArea(visibleArea, stable = false)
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

/**
 * CockpitYaz on the car: one screen. The mosaic (photo, clock, weather, compass, zen sentence, big tiles) is
 * drawn on the surface; a tile opens the video when stopped, and only its sound while driving (the mosaic stays).
 * Buttons: home, play/pause, full screen, keyboard; next to the map buttons: "sound only", Claude, home scenes.
 */
class MainScreen(carContext: CarContext) : Screen(carContext) {
    init {
        CarController.openKeyboard = { screenManager.push(TypeScreen(carContext)) }
        // "Envoyer" on the phone, Share › mg3Yaz, or the media card in Android Auto: open it here.
        CarController.openRequest = { url, desktop -> openUrl(url, desktop) }
        CarController.pendingLink?.let { (u, d) -> CarController.pendingLink = null; Net.main.post { openUrl(u, d) } }
        CarController.run { it.showHomeMosaic() }
        CarController.openYouTube = { screenManager.push(YouTubeScreen(carContext, null)) }
        CarController.openPodcasts = { screenManager.push(PodcastsScreen(carContext)) }
        CarController.openClaude = { screenManager.push(ClaudeScreen(carContext)) }
        carContext.onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { CarController.backInside() }
        })
        val refresh: () -> Unit = { invalidate() }
        CarController.speedStateListeners += refresh
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                CarController.speedStateListeners -= refresh
                CarController.openRequest = null
                CarController.openYouTube = null
                CarController.openPodcasts = null
                CarController.openClaude = null
            }
        })
    }

    private fun openUrl(url: String, desktop: Boolean) {
        val site = Sites.forUrl(carContext, url)?.copy(url = url, desktop = desktop)
            ?: Site(Site.baseHost(url), url, desktop, 0xFF2A2D3A.toInt(), "")
        CarController.run { it.open(site) }
    }

    override fun onGetTemplate(): Template {
        fun act(res: Int, onClick: () -> Unit) =
            Action.Builder().setIcon(carIcon(carContext, res)).setOnClickListener { onClick() }.build()
        val strip = ActionStrip.Builder()
            .addAction(act(R.drawable.ic_home) { CarController.home() })
            .addAction(act(R.drawable.ic_play_pause) { CarController.playPause() })
            .addAction(act(R.drawable.ic_fullscreen) { CarController.toggleFill() })
            .addAction(act(R.drawable.ic_keyboard) { CarController.openKeyboard?.invoke() })
            .build()
        return NavigationTemplate.Builder()
            .setActionStrip(strip)
            .setMapActionStrip(ActionStrip.Builder()
                .addAction(Action.Builder()   // "Vidéo" now when stopped / "Son seul" by hand; the car's speed still decides
                    .setIcon(carIcon(carContext, if (CarController.pictureHidden) R.drawable.ic_show_picture else R.drawable.ic_audio_only))
                    .setOnClickListener {
                        if (CarController.pictureHidden) {
                            if (!CarController.videoNow()) CarToast.makeText(carContext, "Vidéo seulement à l'arrêt", CarToast.LENGTH_SHORT).show()
                        } else CarController.toggleManualAudio()
                        invalidate()
                    }.build())
                // Claude by voice: one press, it listens (works while driving: nothing to read)
                .addAction(Action.Builder().setIcon(carIcon(carContext, R.drawable.ic_claude)).setOnClickListener { screenManager.push(ClaudeScreen(carContext)) }.build())
                .addAction(Action.Builder().setIcon(carIcon(carContext, R.drawable.ic_lightbulb)).setOnClickListener { screenManager.push(HomeScreen(carContext)) }.build())
                .addAction(Action.PAN).build())
            .setPanModeListener { }
            .build()
    }
}

/** Small pictures for native list rows, loaded once and kept for the session. */
private object RowImages {
    val cache = HashMap<String, Bitmap>()
    fun icon(c: CarContext, url: String?, screen: Screen): CarIcon? {
        if (url.isNullOrBlank()) return null
        cache[url]?.let { return carIcon(it) }
        Images.bitmap(url) { b -> if (b != null && !cache.containsKey(url)) { cache[url] = b; screen.invalidate() } }
        return null
    }
}

private fun row(title: String, sub: String?, image: CarIcon?, onClick: () -> Unit): Row {
    val b = Row.Builder().setTitle(title.ifBlank { "—" }).setOnClickListener { onClick() }
    if (!sub.isNullOrBlank()) b.addText(sub)
    if (image != null) b.setImage(image, Row.IMAGE_TYPE_LARGE)
    return b.build()
}

/**
 * YouTube as a native list: your subscriptions (or YouTube's home), and search with the car keyboard.
 * A video opens in mg3Yaz: the picture when stopped, only the sound while driving.
 */
class YouTubeScreen(carContext: CarContext, private val query: String?) : Screen(carContext) {
    private var videos: List<YouTubeData.Video>? = null
    private var error: String? = null

    init {
        Net.io.execute {
            val r = runCatching { if (query != null) YouTubeData.search(query) else YouTubeData.subscriptions().ifEmpty { YouTubeData.home() } }
            Net.main.post { videos = r.getOrNull() ?: emptyList(); error = r.exceptionOrNull()?.let { "YouTube ne répond pas (Internet ?)" }; invalidate() }
        }
    }

    private fun play(v: YouTubeData.Video) {
        val yt = Sites.load(carContext).firstOrNull { Site.baseHost(it.url).contains("youtube") }
        val site = Site("YouTube", YouTubeData.watchUrl(v.id), yt?.desktop ?: false, yt?.color ?: 0xFFFF0000.toInt(), yt?.badge ?: "")
        screenManager.popToRoot()
        CarController.run { it.open(site) }
    }

    override fun onGetTemplate(): Template {
        val b = ListTemplate.Builder()
            .setTitle(if (query != null) "« $query »" else "YouTube")
            .setHeaderAction(Action.BACK)
            .setActionStrip(ActionStrip.Builder().addAction(Action.Builder().setTitle("Rechercher")
                .setOnClickListener { screenManager.push(YouTubeSearchScreen(carContext)) }.build()).build())
        val list = videos ?: return b.setLoading(true).build()
        val items = ItemList.Builder()
        if (list.isEmpty()) items.setNoItemsMessage(error ?: if (query == null) "Connecte-toi à YouTube sur le téléphone (CockpitYaz → Se connecter), ou fais une recherche." else "Aucun résultat")
        list.forEach { v ->
            items.addItem(row(v.title, listOf(v.channel, v.length).filter { it.isNotBlank() }.joinToString(" · "),
                RowImages.icon(carContext, v.thumb, this)) { play(v) })
        }
        return b.setSingleList(items.build()).build()
    }
}

/** Car keyboard for a YouTube search (Android Auto blocks typing while driving; voice still works). */
class YouTubeSearchScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template = SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
        override fun onSearchSubmitted(searchText: String) {
            if (searchText.isBlank()) return
            screenManager.pop()
            screenManager.push(YouTubeScreen(carContext, searchText.trim()))
        }
    }).setHeaderAction(Action.BACK).setSearchHint("Rechercher sur YouTube").setShowKeyboardByDefault(true)
        .setItemList(ItemList.Builder().setNoItemsMessage("Tape ta recherche, puis Rechercher").build()).build()
}

/** Claude, voice assistant: tap "Parler", ask out loud, the answer is read out (and shown, short). */
class ClaudeScreen(carContext: CarContext) : Screen(carContext) {
    private var state = "Je t'écoute…"
    private var title = "Claude"
    private var busy = false
    private var listening = false

    init {
        // Opening Claude is enough: it listens straight away (hands on the wheel).
        Net.main.post { talk() }
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { ClaudeAssistant.stopListening() }
        })
    }

    private fun talk() {
        if (!ClaudeAssistant.hasKey(carContext)) { title = "Claude"; state = "Ajoute ta clé sur le téléphone : Réglages CockpitYaz → Claude."; invalidate(); return }
        if (ClaudeAssistant.blocked(carContext)) { title = "Claude en pause"; state = "Limite d'1 € atteinte. Remise à zéro dans Réglages CockpitYaz → Claude."; invalidate(); return }
        if (busy) return
        ClaudeAssistant.listen(carContext,
            onListening = { listening = true; title = "Je t'écoute…"; state = "Parle maintenant."; invalidate() },
            onError = { e -> listening = false; title = "Claude"; state = e; invalidate() },
            onText = { q ->
                listening = false; busy = true; title = "« $q »"; state = "Je réfléchis…"; invalidate()
                Net.io.execute {
                    val r = runCatching { ClaudeAssistant.ask(carContext, q, ClaudeActions(carContext, screenManager)) }
                    Net.main.post {
                        busy = false
                        state = r.getOrElse { it.message ?: "Erreur" }
                        invalidate()
                        // A question back → listen again by itself once it has been said.
                        val again = r.isSuccess && state.trimEnd().endsWith("?")
                        ClaudeAssistant.speak(carContext, state) { if (again && screenManager.top === this) talk() }
                    }
                }
            })
    }

    override fun onGetTemplate(): Template {
        val b = MessageTemplate.Builder(state.take(600))
            .setTitle(title.take(80))
            .setHeaderAction(Action.BACK)
            .setIcon(carIcon(carContext, R.drawable.ic_claude))
            .addAction(Action.Builder().setTitle(if (listening) "J'écoute…" else "Parler").setOnClickListener { talk() }.build())
        if (ClaudeAssistant.history.isNotEmpty())
            b.addAction(Action.Builder().setTitle("Nouvelle conversation").setOnClickListener {
                ClaudeAssistant.history.clear(); ClaudeAssistant.stopSpeaking(); talk()
            }.build())
        if (busy) b.setLoading(true)
        return b.build()
    }
}

/** What Claude can do on the car screen. Runs off the main thread; screen changes are done on it. */
class ClaudeActions(private val car: CarContext, private val screens: ScreenManager) : ClaudeAssistant.Actions {

    private fun <T> onMain(block: () -> T): T {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return block()
        val latch = java.util.concurrent.CountDownLatch(1)
        var out: Result<T>? = null
        Net.main.post { out = runCatching(block); latch.countDown() }
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return out?.getOrThrow() ?: throw Exception("pas de réponse de l'écran")
    }

    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^a-z0-9 ]"), " ").trim()

    private fun <T> best(list: List<T>, query: String, name: (T) -> String): T? {
        val q = norm(query)
        return list.firstOrNull { norm(name(it)) == q }
            ?: list.firstOrNull { norm(name(it)).contains(q) || q.contains(norm(name(it))) }
            ?: list.maxByOrNull { t -> norm(name(t)).split(' ').count { w -> w.length > 2 && q.contains(w) } }
                ?.takeIf { t -> norm(name(t)).split(' ').any { w -> w.length > 2 && q.contains(w) } }
    }

    private fun ui(action: (CarUi) -> Unit) = onMain { screens.popToRoot(); CarController.run(action) }

    override fun run(name: String, input: JSONObject): String { return when (name) {
        "ouvrir" -> {
            val t = input.optString("cible")
            val n = norm(t)
            when {
                n.contains("accueil") || n.contains("mosaique") -> { onMain { screens.popToRoot(); CarController.home() }; "Accueil affiché." }
                n.contains("youtube") -> { ui { it.open(TizenTube.URL, false) }; "YouTube ouvert." }
                n.contains("deezer") || n.contains("musique") -> { ui { it.showDeezer() }; "Deezer ouvert, la musique démarre." }
                n.contains("podcast") -> { onMain { screens.popToRoot(); screens.push(PodcastsScreen(car)) }; "Liste des podcasts ouverte." }
                n.contains("telephone") || n.contains("miroir") -> { ui { it.showMirror() }; "Écran du téléphone demandé : il faut toucher Commencer sur le téléphone." }
                n.contains("maison") || n.contains("domotique") -> { onMain { screens.popToRoot(); screens.push(HomeScreen(car)) }; "Scènes de la maison ouvertes." }
                else -> best(Sites.load(car), t) { it.name }?.let { s -> ui { it.open(s) }; "${s.name} ouvert." }
                    ?: "Je ne trouve pas « $t » parmi les services."
            }
        }
        "lecture" -> {
            when (input.optString("action")) {
                "lecture" -> onMain { CarController.ui?.mediaPlayPause(true) }
                "pause" -> onMain { CarController.ui?.mediaPlayPause(false) }
                "suivant" -> onMain { CarController.ui?.mediaSkip(true) }
                "precedent" -> onMain { CarController.ui?.mediaSkip(false) }
                "son_seul" -> onMain { if (!CarController.pictureHidden) CarController.toggleManualAudio() }
                "video" -> return if (onMain { CarController.videoNow() }) "Vidéo affichée." else "Impossible : la vidéo ne s'affiche qu'à l'arrêt."
            }
            "Fait."
        }
        "podcast" -> {
            val wanted = input.optString("emission")
            if (wanted.isBlank()) {
                val last = PodcastPlayer.last(car) ?: return "Aucun épisode à reprendre."
                onMain { screens.popToRoot(); PodcastPlayer.play(car, last.first, last.second) }
                "Reprise de « ${last.first.title} »."
            } else {
                val show = best(Podcasts.subscriptions(car), wanted) { it.title }
                    ?: return "Yaz ne suit pas d'émission nommée « $wanted ». Il peut l'ajouter dans Réglages CockpitYaz → Podcasts."
                val ep = Podcasts.episodes(show.feed).firstOrNull() ?: return "Pas d'épisode trouvé pour ${show.title}."
                onMain { screens.popToRoot(); PodcastPlayer.play(car, ep, show.title) }
                "Lecture du dernier épisode de ${show.title} : « ${ep.title} »."
            }
        }
        "youtube" -> {
            val q = java.net.URLEncoder.encode(input.optString("recherche"), "UTF-8")
            ui { it.open("${TizenTube.URL}#/search?q=$q", false) }
            "Recherche YouTube affichée."
        }
        "maison" -> {
            if (!SmartHome.configured(car)) return "La maison n'est pas configurée sur le téléphone."
            val all = SmartHome.favourites(car) + runCatching { SmartHome.list(car) }.getOrDefault(emptyList())
            val sc = best(all.distinctBy { it.id }, input.optString("scene")) { it.name } ?: return "Je ne trouve pas cette scène."
            SmartHome.trigger(car, sc)
            "Scène « ${sc.name} » lancée."
        }
        "itineraire" -> {
            val d = input.optString("destination")
            onMain { car.startCarApp(Intent(CarContext.ACTION_NAVIGATE).setData(Uri.parse("geo:0,0?q=" + Uri.encode(d)))) }
            "Navigation vers $d lancée dans Maps."
        }
        "phrase_zen" -> onMain { CarController.ui?.newZen() } ?: "Pas d'écran d'accueil."
        else -> "Action inconnue."
    } }
}

/** Podcasts as native lists: pick up the last episode, your shows, then their episodes. */
class PodcastsScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val items = ItemList.Builder()
        PodcastPlayer.last(carContext)?.let { (e, show) ->
            items.addItem(row("▶ Reprendre : ${e.title}", show, RowImages.icon(carContext, e.image, this)) {
                PodcastPlayer.play(carContext, e, show); screenManager.popToRoot()
            })
        }
        val subs = Podcasts.subscriptions(carContext)
        subs.forEach { s ->
            items.addItem(Row.Builder().setTitle(s.title).addText(s.author.ifBlank { "Podcast" }).setBrowsable(true)
                .apply { RowImages.icon(carContext, s.image, this@PodcastsScreen)?.let { setImage(it, Row.IMAGE_TYPE_LARGE) } }
                .setOnClickListener { screenManager.push(EpisodesScreen(carContext, s)) }.build())
        }
        if (subs.isEmpty() && PodcastPlayer.last(carContext) == null)
            items.setNoItemsMessage("Ajoute tes podcasts sur le téléphone : CockpitYaz → Réglages CockpitYaz → Podcasts")
        return ListTemplate.Builder().setTitle("Podcasts").setHeaderAction(Action.BACK).setSingleList(items.build()).build()
    }
}

class EpisodesScreen(carContext: CarContext, private val show: Podcasts.Show) : Screen(carContext) {
    private var eps: List<Podcasts.Episode>? = null

    init {
        Net.io.execute {
            val r = runCatching { Podcasts.episodes(show.feed) }
            Net.main.post { eps = r.getOrNull() ?: emptyList(); invalidate() }
        }
    }

    override fun onGetTemplate(): Template {
        val b = ListTemplate.Builder().setTitle(show.title).setHeaderAction(Action.BACK)
        val list = eps ?: return b.setLoading(true).build()
        val items = ItemList.Builder()
        if (list.isEmpty()) items.setNoItemsMessage("Aucun épisode (pas d'Internet ?)")
        list.forEach { e ->
            val started = PodcastPlayer.savedPosition(carContext, e.url) > 0
            items.addItem(row(e.title, (if (started) "▶ En cours · " else "") + e.date, null) {
                PodcastPlayer.play(carContext, e, show.title); screenManager.popToRoot()
            })
        }
        return b.setSingleList(items.build()).build()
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
            !SmartHome.configured(carContext) -> items.setNoItemsMessage("Ajoute Home Assistant ou Tuya sur le téléphone : CockpitYaz → Réglages CockpitYaz → Maison")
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
    fun stop() = stopSpeed()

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
    }

    private fun startSpeed() {
        try {
            val info = carContext.getCarService(CarHardwareManager::class.java).carInfo
            val l = OnCarDataAvailableListener<Speed> { s ->
                // Raw speed first: the "display" speed is smoothed and took about a minute to drop to zero.
                val v = s.rawSpeedMetersPerSecond.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value
                    ?: s.displaySpeedMetersPerSecond.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value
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
