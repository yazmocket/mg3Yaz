package app.layby

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Small set of building blocks so the phone screens share one dark, card-based look. */
class PhoneUi(private val a: Activity) {
    companion object {
        // mg3Yaz "nuit d'hiver" palette
        const val BG = 0xFF14182E.toInt()      // Nuit
        const val CARD = 0xFF1E2442.toInt()    // Encre
        const val LINE = 0xFF2B3256.toInt()
        const val TEXT = 0xFFEEE8D6.toInt()    // Lune
        const val MUTED = 0xFF9BA1BF.toInt()   // Brume
        const val ACCENT = 0xFFFF8A2B.toInt()  // Citrouille: the main action
        const val BLUE = 0xFF8FB8FF.toInt()    // Givre: secondary actions
        const val GREEN = 0xFF6CCB8F.toInt()
        const val AMBER = 0xFFE0B64A.toInt()
        const val RED = 0xFFE5604F.toInt()
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    /** Sets up a dark scrolling page and returns the column to fill. */
    fun page(): LinearLayout {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(40)) }
        a.window.decorView.setBackgroundColor(BG)
        a.setContentView(ScrollView(a).apply { setBackgroundColor(BG); addView(col) })
        return col
    }

    fun rounded(color: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke)
    }

    fun text(t: CharSequence, size: Float, color: Int = TEXT, bold: Boolean = false) = TextView(a).apply {
        text = t; textSize = size; setTextColor(color); typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    fun title(t: String, sub: String? = null): View = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), dp(12), dp(4), dp(4))
        addView(text(t, 26f, bold = true))
        if (sub != null) addView(text(sub, 14f, MUTED).apply { setPadding(0, dp(4), 0, 0) })
    }

    fun section(t: String): View = text(t, 15f, MUTED, bold = true).apply {
        setPadding(dp(6), dp(24), dp(6), dp(8))
    }

    /** A rounded card; rows added to it get thin separators. */
    fun card(): LinearLayout = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 18)
        clipToOutline = true
    }

    fun addRow(card: LinearLayout, row: View) {
        if (card.childCount > 0) card.addView(View(a).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(MATCH, 1).apply { leftMargin = dp(68) })
        card.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** Square icon tile: a drawable, a web icon, or an emoji. */
    fun icon(sizeDp: Int = 40, bg: Int = 0xFF262935.toInt(), drawable: Drawable? = null, url: String? = null, emoji: String? = null, res: Int = 0): View =
        FrameLayout(a).apply {
            background = rounded(bg, 11)
            clipToOutline = true
            if (emoji != null) addView(text(emoji, sizeDp * 0.45f).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(MATCH, MATCH))
            if (drawable != null || url != null || res != 0) addView(ImageView(a).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                val pad = if (res != 0) dp(sizeDp) / 5 else dp(sizeDp) / 9
                setPadding(pad, pad, pad, pad)
                when { drawable != null -> setImageDrawable(drawable); res != 0 -> setImageResource(res); else -> Images.load(url, this) }
            }, FrameLayout.LayoutParams(MATCH, MATCH))
        }

    /** Icon, title and detail on the left; anything (buttons, chevron) on the right. */
    fun row(icon: View?, title: String, sub: String? = null, onClick: (() -> Unit)? = null, vararg right: View): LinearLayout = LinearLayout(a).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(12), dp(12), dp(12))
        if (icon != null) addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(14) })
        addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(title, 16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (!sub.isNullOrBlank()) addView(text(sub, 13f, MUTED).apply { maxLines = 6; setPadding(0, dp(2), 0, 0) })
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        right.forEach { addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8) }) }
        if (onClick != null) { isClickable = true; setOnClickListener { onClick() } }
    }

    fun chevron(): View = text("›", 24f, MUTED).apply { setPadding(dp(6), 0, dp(2), dp(2)) }

    /** Small rounded button. filled = coloured background; otherwise outlined. */
    fun pill(label: String, color: Int = BLUE, filled: Boolean = false, onClick: () -> Unit): TextView = text(label, 13f, if (filled) Color.WHITE else color, bold = true).apply {
        gravity = Gravity.CENTER
        minWidth = dp(44)
        background = if (filled) rounded(color, 999) else rounded(Color.TRANSPARENT, 999, color)
        if (filled && color == ACCENT) setTextColor(BG)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        setOnClickListener { onClick() }
    }

    /** Full-width button. */
    fun bigButton(label: String, color: Int = ACCENT, filled: Boolean = true, onClick: () -> Unit): View = text(label, 16f, if (filled) Color.WHITE else color, bold = true).apply {
        gravity = Gravity.CENTER
        background = if (filled) rounded(color, 14) else rounded(CARD, 14)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setOnClickListener { onClick() }
    }

    fun space(h: Int = 10): View = View(a).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    fun note(t: String): View = text(t, 12f, MUTED).apply { setPadding(dp(6), dp(10), dp(6), 0) }

    /** Coloured dot + text, for statuses. */
    fun status(t: String, color: Int): TextView = text(t, 13f, color).apply {
        setCompoundDrawablesRelativeWithIntrinsicBounds(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setSize(dp(8), dp(8)) }, null, null, null)
        compoundDrawablePadding = dp(8)
    }

    fun lp(top: Int = 0) = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(top) }
}
