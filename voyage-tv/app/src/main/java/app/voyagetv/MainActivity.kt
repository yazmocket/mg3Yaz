package app.voyagetv

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.max

class MainActivity : AppCompatActivity() {

    private companion object {
        const val TAB_VIDEOS = 0
        const val TAB_TV = 1
        const val ACCENT = 0xFFF2A93B.toInt()
        const val CARD = 0xFF1E252D.toInt()
        const val MUTED = 0xFF9AA6B2.toInt()
        const val FAVS = "★ Favoris"
        const val ALL = "Toutes"
    }

    private lateinit var store: Store
    private var tab = TAB_VIDEOS

    private lateinit var tabVideos: Button
    private lateinit var tabTv: Button
    private lateinit var search: EditText
    private lateinit var groupsScroll: HorizontalScrollView
    private lateinit var groupsRow: LinearLayout
    private lateinit var grid: RecyclerView
    private lateinit var empty: LinearLayout
    private lateinit var emptyText: TextView
    private lateinit var emptyButton: Button
    private lateinit var loading: ProgressBar
    private val adapter = TileAdapter()

    private var channels: List<Channel> = emptyList()
    private var videos: List<Video> = emptyList()
    private var group = ALL
    private var tvLoaded = false
    private var videosLoaded = false

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            store.videoFolder = uri
            videosLoaded = false
            if (tab == TAB_VIDEOS) show(TAB_VIDEOS)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Int = 14) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        setContentView(buildUi())
        channels = Tv.cached(this)
        show(store.lastTab)
    }

    override fun onResume() {
        super.onResume()
        adapter.notifyDataSetChanged() // favourites / resume marks may have changed
    }

    // ---------------- layout ----------------

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun tabButton(text: String, onClick: () -> Unit) = Button(this).apply {
            this.text = text; isAllCaps = false; textSize = 20f
            setPadding(dp(22), 0, dp(22), 0)
            minHeight = dp(56)
            setOnClickListener { onClick() }
        }
        tabVideos = tabButton("🎬  Mes vidéos") { show(TAB_VIDEOS) }
        tabTv = tabButton("📺  TV en direct") { show(TAB_TV) }
        top.addView(tabVideos, LinearLayout.LayoutParams(-2, dp(56)).apply { rightMargin = dp(10) })
        top.addView(tabTv, LinearLayout.LayoutParams(-2, dp(56)))
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        search = EditText(this).apply {
            hint = "Rechercher"; setSingleLine(); textSize = 18f
            setTextColor(Color.WHITE); setHintTextColor(MUTED)
            background = round(CARD); setPadding(dp(16), 0, dp(16), 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { refresh() }
            })
        }
        top.addView(search, LinearLayout.LayoutParams(dp(260), dp(52)).apply { rightMargin = dp(10) })
        val gear = Button(this).apply {
            text = "⚙"; textSize = 22f
            setOnClickListener { askPinThen { settings() } }
        }
        top.addView(gear, LinearLayout.LayoutParams(dp(60), dp(56)))
        root.addView(top, LinearLayout.LayoutParams(-1, -2))

        groupsRow = LinearLayout(this)
        groupsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(groupsRow)
        }
        root.addView(groupsScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val body = FrameLayout(this)
        grid = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            adapter = this@MainActivity.adapter
            clipToPadding = false
            setPadding(0, dp(8), 0, dp(24))
        }
        body.addView(grid, FrameLayout.LayoutParams(-1, -1))
        body.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateSpan() }
        empty = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            visibility = View.GONE
        }
        emptyText = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), dp(20))
        }
        emptyButton = Button(this).apply { isAllCaps = false; textSize = 18f; setPadding(dp(24), 0, dp(24), 0) }
        empty.addView(emptyText)
        empty.addView(emptyButton, LinearLayout.LayoutParams(-2, dp(60)))
        body.addView(empty, FrameLayout.LayoutParams(-1, -1))
        loading = ProgressBar(this).apply { visibility = View.GONE }
        body.addView(loading, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        return root
    }

    /** Columns that fit the screen: small tiles for channels, bigger ones for videos. */
    private fun updateSpan() {
        if (grid.width == 0) return
        val span = max(2, grid.width / dp(if (tab == TAB_TV) 190 else 260))
        val lm = grid.layoutManager as GridLayoutManager
        if (lm.spanCount != span) grid.post { lm.spanCount = span }
    }

    private fun styleTabs() {
        fun st(b: Button, on: Boolean) {
            b.background = round(if (on) ACCENT else CARD)
            b.setTextColor(if (on) Color.BLACK else Color.WHITE)
            b.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        st(tabVideos, tab == TAB_VIDEOS)
        st(tabTv, tab == TAB_TV)
    }

    // ---------------- tabs ----------------

    private fun show(t: Int) {
        tab = t
        store.lastTab = t
        styleTabs()
        search.setText("")
        updateSpan()
        if (t == TAB_TV) {
            if (!tvLoaded && store.hasTvSource()) reloadTv() else refresh()
        } else {
            if (!videosLoaded && store.videoFolder != null) reloadVideos() else refresh()
        }
    }

    private fun reloadTv() {
        loading.visibility = View.VISIBLE
        Net.io.execute {
            val result = runCatching { Tv.load(applicationContext, store) }
            Net.main.post {
                loading.visibility = View.GONE
                tvLoaded = true
                result.onSuccess { channels = it }
                result.onFailure {
                    Toast.makeText(this, "Chaînes non chargées : ${it.message}", Toast.LENGTH_LONG).show()
                }
                refresh()
            }
        }
    }

    private fun reloadVideos() {
        val folder = store.videoFolder ?: return refresh()
        loading.visibility = View.VISIBLE
        Net.io.execute {
            val list = try { Videos.list(applicationContext, folder) } catch (_: Exception) { emptyList() }
            Net.main.post {
                loading.visibility = View.GONE
                videos = list
                videosLoaded = true
                refresh()
            }
        }
    }

    private fun refresh() {
        val q = search.text.toString().trim().lowercase()
        if (tab == TAB_TV) {
            buildGroups()
            val favs = store.favourites()
            val list = channels.filter {
                (group == ALL || (group == FAVS && it.url in favs) || it.group == group) &&
                    (q.isEmpty() || it.name.lowercase().contains(q))
            }
            adapter.set(list.map { ch ->
                Tile(ch.name, ch.group, fav = ch.url in favs, image = { Net.logo(it, ch.logo) }, wide = false,
                    onClick = { play(list, ch) },
                    onLong = { store.toggleFavourite(ch.url); refresh() })
            })
            when {
                !store.hasTvSource() -> emptyState("Ajoute ta liste de chaînes (M3U ou Xtream) dans les réglages.", "⚙  Réglages") { askPinThen { settings() } }
                channels.isEmpty() -> emptyState("Aucune chaîne chargée. Vérifie la connexion Internet.", "↻  Réessayer") { reloadTv() }
                list.isEmpty() -> emptyState(if (group == FAVS) "Pas encore de favoris : appuie longtemps sur une chaîne pour l'ajouter." else "Rien trouvé.", null, null)
                else -> empty.visibility = View.GONE
            }
        } else {
            groupsScroll.visibility = View.GONE
            val list = videos.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.folder.lowercase().contains(q) }
            adapter.set(list.map { v ->
                val resumed = store.position(v.uri.toString()) > 0
                Tile(v.name, listOf(v.folder, if (resumed) "▶ Reprendre" else "").filter { it.isNotBlank() }.joinToString("  ·  "),
                    fav = false, image = { Videos.thumb(applicationContext, it, v.uri) }, wide = true,
                    onClick = { playVideo(list, v) }, onLong = null)
            })
            when {
                store.videoFolder == null -> emptyState("Choisis le dossier où tu as téléchargé les vidéos pour le voyage.", "📁  Choisir le dossier") { pickFolder.launch(null) }
                videos.isEmpty() -> emptyState("Aucune vidéo dans ce dossier.", "📁  Changer de dossier") { askPinThen { pickFolder.launch(null) } }
                list.isEmpty() -> emptyState("Rien trouvé.", null, null)
                else -> empty.visibility = View.GONE
            }
        }
    }

    private fun emptyState(text: String, button: String?, action: (() -> Unit)?) {
        empty.visibility = View.VISIBLE
        emptyText.text = text
        emptyButton.visibility = if (button == null) View.GONE else View.VISIBLE
        emptyButton.text = button ?: ""
        emptyButton.background = round(ACCENT)
        emptyButton.setTextColor(Color.BLACK)
        emptyButton.setOnClickListener { action?.invoke() }
    }

    private fun buildGroups() {
        val groups = channels.map { it.group }.distinct()
        groupsScroll.visibility = if (channels.isEmpty()) View.GONE else View.VISIBLE
        groupsRow.removeAllViews()
        if (group != ALL && group != FAVS && group !in groups) group = ALL
        for (g in listOf(ALL, FAVS) + groups) {
            val on = g == group
            groupsRow.addView(TextView(this).apply {
                text = g; textSize = 16f
                setTextColor(if (on) Color.BLACK else Color.WHITE)
                background = round(if (on) ACCENT else CARD, 20)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                setOnClickListener { group = g; refresh(); grid.scrollToPosition(0) }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
    }

    private fun play(list: List<Channel>, ch: Channel) {
        PlayerActivity.start(this, ArrayList(list.map { it.url }), ArrayList(list.map { it.name }), list.indexOf(ch), live = true)
    }

    private fun playVideo(list: List<Video>, v: Video) {
        PlayerActivity.start(this, ArrayList(list.map { it.uri.toString() }), ArrayList(list.map { it.name }), list.indexOf(v), live = false)
    }

    // ---------------- settings ----------------

    /** If a code is set, ask for it before opening the settings. */
    private fun askPinThen(action: () -> Unit) {
        if (store.pin.isBlank()) return action()
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Code"
        }
        AlertDialog.Builder(this)
            .setTitle("Code parent")
            .setView(padded(field))
            .setPositiveButton("OK") { _, _ ->
                if (field.text.toString() == store.pin) action()
                else Toast.makeText(this, "Code incorrect", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun padded(v: View) = FrameLayout(this).apply {
        setPadding(dp(24), dp(8), dp(24), 0)
        addView(v)
    }

    private fun settings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        fun label(t: String) = box.addView(TextView(this).apply { text = t; textSize = 15f; setTypeface(null, Typeface.BOLD); setPadding(0, dp(14), 0, dp(2)) })
        fun field(hint: String, value: String, password: Boolean = false) = EditText(this).apply {
            this.hint = hint; setText(value); setSingleLine()
            if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            box.addView(this)
        }
        label("Liste M3U (adresse)")
        val m3u = field("http://…/playlist.m3u", store.m3uUrl)
        label("Ou compte Xtream")
        val server = field("Serveur (http://exemple.com:8080)", store.xtServer)
        val user = field("Utilisateur", store.xtUser)
        val pass = field("Mot de passe", store.xtPass, password = true)
        label("Code parent pour les réglages (vide = aucun)")
        val pin = field("ex. 1234", store.pin).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        box.addView(Button(this).apply {
            text = "📁  Dossier des vidéos"; isAllCaps = false
            setOnClickListener { pickFolder.launch(store.videoFolder) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        box.addView(TextView(this).apply {
            textSize = 13f; setPadding(0, dp(12), 0, 0)
            text = "Astuce : appuie longtemps sur une chaîne pour l'ajouter aux favoris. " +
                "Pour que les enfants ne sortent pas de l'appli, active « Épinglage d'écran » dans les réglages Android."
        })

        AlertDialog.Builder(this)
            .setTitle("Réglages")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("Enregistrer") { _, _ ->
                val changed = m3u.text.toString().trim() != store.m3uUrl || server.text.toString().trim().trimEnd('/') != store.xtServer ||
                    user.text.toString().trim() != store.xtUser || pass.text.toString().trim() != store.xtPass
                store.m3uUrl = m3u.text.toString()
                store.xtServer = server.text.toString()
                store.xtUser = user.text.toString()
                store.xtPass = pass.text.toString()
                store.pin = pin.text.toString()
                if (changed) { tvLoaded = false; channels = emptyList() }
                show(tab)
            }
            .setNeutralButton("↻ Recharger les chaînes") { _, _ -> tvLoaded = false; show(TAB_TV) }
            .setNegativeButton("Annuler", null)
            .show()
    }

    // ---------------- grid ----------------

    class Tile(
        val title: String, val subtitle: String, val fav: Boolean,
        val image: (ImageView) -> Unit, val wide: Boolean,
        val onClick: () -> Unit, val onLong: (() -> Unit)?
    )

    inner class TileAdapter : RecyclerView.Adapter<TileAdapter.Holder>() {
        private var items: List<Tile> = emptyList()
        fun set(list: List<Tile>) { items = list; notifyDataSetChanged() }
        override fun getItemCount() = items.size
        override fun getItemViewType(position: Int) = if (items[position].wide) 1 else 0

        inner class Holder(root: LinearLayout, val img: ImageView, val title: TextView, val sub: TextView) : RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val wide = viewType == 1
            val root = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                background = round(CARD)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }
                isClickable = true; isFocusable = true
                foreground = android.util.TypedValue().let { tv ->
                    parent.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
                    parent.context.getDrawable(tv.resourceId)
                }
            }
            val img = ImageView(parent.context).apply {
                scaleType = if (wide) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                background = round(0xFF0B0E11.toInt(), 10)
                clipToOutline = true
            }
            root.addView(img, LinearLayout.LayoutParams(-1, dp(if (wide) 140 else 100)))
            val title = TextView(parent.context).apply {
                setTextColor(Color.WHITE); textSize = 17f; maxLines = 2
                setPadding(0, dp(8), 0, 0)
            }
            val sub = TextView(parent.context).apply { setTextColor(MUTED); textSize = 13f; maxLines = 1 }
            root.addView(title)
            root.addView(sub)
            return Holder(root, img, title, sub)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val t = items[position]
            h.title.text = if (t.fav) "★ ${t.title}" else t.title
            h.sub.text = t.subtitle
            h.sub.visibility = if (t.subtitle.isBlank()) View.GONE else View.VISIBLE
            t.image(h.img)
            h.itemView.setOnClickListener { t.onClick() }
            val long = t.onLong
            if (long != null) h.itemView.setOnLongClickListener { long(); true } else h.itemView.setOnLongClickListener(null)
        }
    }
}
