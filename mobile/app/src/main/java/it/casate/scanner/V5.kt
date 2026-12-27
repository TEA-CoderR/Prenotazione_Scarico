package it.casate.scanner

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The pieces of the look chosen on 2026-12-27 (white page, light-grey cards, blue): one function per piece of the design,
 * with its sizes. Every page uses them except the scan results, which keep their own look (Ui.kt, Kit.kt).
 * The numbers are the design's own (1 px there = 1 dp here); the letters are Inter, as in the design.
 */
internal object K5 {
    const val INK = 0xFF0B1220.toInt()
    const val MUT = 0xFF5B6478.toInt()
    const val FAINT = 0xFF8A93A6.toInt()
    const val GREY = 0xFF7C818B.toInt()
    const val LINE = 0xFFE7E9EE.toInt()
    const val CARD = 0xFFF4F5F7.toInt()
    const val DIV = 0xFFE6E8EC.toInt()
    const val KEY = 0xFFE9EBEE.toInt()
    const val CHEV = 0xFFC3C8D1.toInt()
    const val BLUE = 0xFF2F5BFF.toInt()
    const val GREEN = 0xFF0E9F6E.toInt()
    const val AMBER = 0xFFB26A00.toInt()
    const val RED = 0xFFD92D20.toInt()
    const val DOT = 0xFFFF4D3D.toInt()
    /** Bottom of a page under the floating bar. */
    const val NAV_ROOM = 100
}

/** The line icons of the design (24 × 24, round caps). */
internal object I5 {
    private fun s(d: String, vararg c: FloatArray) = Icons.make(d, *c)
    private fun o(x: Float, y: Float, r: Float) = floatArrayOf(x, y, r)
    val BACK = s("M15 5l-7 7 7 7")
    val CHEV = s("M9 6l6 6-6 6")
    val DOWN = s("M6 9l6 6 6-6")
    val PREV = s("M15 6l-6 6 6 6")
    val HOME = s("M3 10.5L12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z")
    val CART = s("M2 3h3l2.6 12.2a1 1 0 0 0 1 .8h9.7a1 1 0 0 0 1-.8L21 7H6", o(9f, 20f, 1.4f), o(18f, 20f, 1.4f))
    val SCAN = s("M3 7V5a2 2 0 0 1 2-2h2M17 3h2a2 2 0 0 1 2 2v2M21 17v2a2 2 0 0 1-2 2h-2M7 21H5a2 2 0 0 1-2-2v-2M7 12h10")
    val TRUCK = s("M2 6h12v10H2zM14 9h4l4 4v3h-8", o(6f, 17.5f, 1.8f), o(18f, 17.5f, 1.8f))
    val CHAT = s("M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12z")
    val SEARCH = s("M20 20l-4-4", o(11f, 11f, 7f))
    val PLUS = s("M12 5v14M5 12h14")
    val CAL = s("M6 5h12a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3zM3 10h18M8 3v4M16 3v4")
    val CAM = s("M3 8a2 2 0 0 1 2-2h2l2-2h6l2 2h2a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", o(12f, 13f, 3.5f))
    val CHECK = s("M5 12.5l4.5 4.5L19 7.5")
    val X = s("M6 6l12 12M18 6L6 18")
    val DROP = s("M12 3c0 0 7 7.5 7 12a7 7 0 0 1-14 0c0-4.5 7-12 7-12z")
    val SWAP = s("M4 8h14l-3-3M20 16H6l3 3")
    val BELL = s("M6 16V11a6 6 0 0 1 12 0v5l2 2H4zM10 20a2 2 0 0 0 4 0")
    val BOX = s("M21 8L12 3 3 8v8l9 5 9-5zM3 8l9 5 9-5M12 13v8")
    val SEND = s("M22 2L11 13M22 2l-7 20-4-9-9-4z")
    val DOTS = s("", o(5f, 12f, 1.5f), o(12f, 12f, 1.5f), o(19f, 12f, 1.5f))
    val CLOCK = s("M12 7v5l3 2", o(12f, 12f, 9f))
    val ZOOM = s("M20 20l-4-4M11 8v6M8 11h6", o(11f, 11f, 7f))
    val EDIT = s("M4 20h4L19 9l-4-4L4 16z")
    val USER = s("M4 21c1.5-4 4.5-6 8-6c3.5 0 6.5 2 8 6", o(12f, 8f, 4f))
    val STORE = s("M4 9l1.5-5h13L20 9M4 9v11h16V9M4 9h16M9 20v-6h6v6")
    val PHONE = s("M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a2 2 0 0 1-2 2A16 16 0 0 1 3 6a2 2 0 0 1 2-2")
    val DROP_IN = s("M12 4v11M7 11l5 5 5-5M5 20h14")
    val PALLET = s("M3 17h18M5 17v3M12 17v3M19 17v3M6 7h12a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V8a1 1 0 0 1 1-1z")
}

/** Grey card with rows: a thin line between two rows, 16 from the sides (drawn, it takes no room). */
internal class Grp(ctx: Context, private val d: Float) : LinearLayout(ctx) {
    private val p = Paint().apply { color = K5.DIV }
    var lines = true
    init {
        orientation = VERTICAL
        background = GradientDrawable().apply { setColor(K5.CARD); cornerRadius = 18 * d }
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
    }
    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        if (!lines) return
        var first = true
        for (k in 0 until childCount) {
            val v = getChildAt(k)
            if (v.visibility == View.GONE) continue
            if (!first) c.drawRect(16 * d, v.top.toFloat(), width - 16 * d, v.top + maxOf(1f, d.toInt().toFloat()), p)
            first = false
        }
    }
}

/** A window from the bottom, white, with the small grab bar (the design's sheet). */
internal class Sheet5(private val v: V5, cancelable: Boolean = true) {
    val body: LinearLayout = v.ui.col()
    var onCancel: (() -> Unit)? = null
    val dialog = object : Dialog(v.ui.ctx()) {
        override fun dismiss() {        // the keyboard goes away with the window (see Sheet)
            currentFocus?.let { f ->
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(f.windowToken, 0)
            }
            super.dismiss()
        }
    }

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = v.ui.dpf(26f)
        val root = v.ui.col()
        root.background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        root.setPadding(v.ui.dp(20), v.ui.dp(10), v.ui.dp(20), v.ui.dp(30))
        root.addView(View(v.ui.ctx()).apply { background = v.ui.bg(0xFFD7DBE2.toInt(), 9) },
            LinearLayout.LayoutParams(v.ui.dp(40), v.ui.dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = v.ui.dp(14) })
        val maxH = (v.ui.ctx().resources.displayMetrics.heightPixels * 0.82).toInt()
        val scroll = object : ScrollView(v.ui.ctx()) {
            override fun onMeasure(w: Int, h: Int) {
                val room = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) maxH else minOf(maxH, MeasureSpec.getSize(h))
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST))
            }
        }
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(body)
        root.addView(scroll)
        dialog.setContentView(Scale5(v.ui.ctx(), root))
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.4f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            attributes = attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        dialog.setCancelable(cancelable)
        dialog.setCanceledOnTouchOutside(cancelable)
        dialog.setOnCancelListener { onCancel?.invoke() }
    }

    fun show(): Sheet5 { if ((v.ui.ctx() as? android.app.Activity)?.isFinishing != true) dialog.show(); return this }
    fun close() { if (dialog.isShowing) dialog.dismiss() }
}

internal class V5(private val a: MainActivity) {
    val ui get() = a.ui
    private fun dp(v: Int) = ui.dp(v)

    companion object {
        private val faces = HashMap<Int, Typeface>()
        /** Inter in the weights of the design (400 · 500 · 600 · 700 · 800); 1 = JetBrains Mono (codes). */
        fun face(ctx: Context, w: Int): Typeface = faces.getOrPut(w) {
            runCatching {
                ctx.resources.getFont(when (w) {
                    1 -> R.font.jbmono_500
                    2 -> R.font.jbmono_700
                    500 -> R.font.inter_500
                    600 -> R.font.inter_600
                    700 -> R.font.inter_700
                    800 -> R.font.inter_800
                    else -> R.font.inter_400
                })
            }.getOrDefault(if (w >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
        }

        /** The name in the logo's place: whole words on one or two lines, small enough to fit, without «S.P.A.» and the like. */
        fun logoName(supplier: String): Pair<String, Float> {
            val words = supplier.uppercase().replace(COMPANY, " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.ifEmpty { listOf(supplier) }
            val one = words.first()
            val two = words.drop(1).firstOrNull { it.length > 1 && it != "&" && it != "E" }.orEmpty()
            val short = if (one.length + two.length <= 7 && two.isNotEmpty()) "$one $two" else if (two.isNotEmpty()) "$one\n$two" else one
            val longest = short.split('\n').maxOf { it.length }
            return short to when { longest <= 8 -> 10f; longest <= 10 -> 9f; longest <= 12 -> 7.5f; else -> 6.5f }
        }
        private val COMPANY = Regex("\\b(S\\.?\\s?P\\.?\\s?A|S\\.?\\s?R\\.?\\s?L\\.?\\s?S?|S\\.?\\s?N\\.?\\s?C|S\\.?\\s?A\\.?\\s?S)\\b\\.?")

        /** The suppliers' own logos we have (from their scheda); the others show their name. */
        fun logoRes(supplier: String): Int {
            val s = supplier.uppercase()
            return when {
                s.startsWith("MELONI") -> R.drawable.logo_meloni
                s.startsWith("COLZANI") -> R.drawable.logo_colzani_s_p_a
                s.startsWith("GEKO") -> R.drawable.logo_geko
                s.contains("BRIANTINA") -> R.drawable.logo_la_briantina
                s.startsWith("TAVOLA") -> R.drawable.logo_tavola
                else -> 0
            }
        }
    }

    // ---------------------------------------------------------------- letters
    fun text(s: CharSequence, size: Float = 15f, color: Int = K5.INK, weight: Int = 500, spacing: Float = 0f, line: Float = 0f) =
        TextView(a).apply {
            text = s
            px(size)
            setTextColor(color)
            typeface = face(a, weight)
            includeFontPadding = false
            letterSpacing = spacing
            if (line > 0f) setLineSpacing(0f, line / 1.21f)
        }

    fun mono(s: CharSequence, size: Float = 12.5f, color: Int = K5.FAINT) = text(s, size, color, 1).oneLine()

    fun icon(spec: Icons.Spec, size: Int = 22, color: Int = K5.INK, stroke: Float = 1.9f) = ui.icon(spec, color, size, stroke)

    fun chev(color: Int = K5.CHEV) = icon(I5.CHEV, 18, color, 1.9f)

    // ---------------------------------------------------------------- the page
    /**
     * A page: `head` stays at the top, `body` scrolls (room for the bar / the dock at the bottom), `dock` stays at the
     * bottom. `keep` = remembers where the list was.
     */
    fun page(head: View?, body: View, dock: View? = null, keep: String? = null, bottom: Int = K5.NAV_ROOM, wrap: ((ScrollView) -> View)? = null): FrameLayout {
        val f = FrameLayout(a)
        f.setBackgroundColor(Color.WHITE)
        val c = ui.col()
        if (head != null) c.addView(head)
        val sv = ScrollView(a).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; clipToPadding = false; setPadding(0, 0, 0, dp(bottom)); addView(body) }
        if (keep != null) sv.keep(keep)
        c.addView(wrap?.invoke(sv) ?: sv, ui.lp(h = 0, weight = 1f))
        f.addView(c, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (dock != null) {
            f.addView(dock, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            // the list ends above the dock, whatever its height
            dock.addOnLayoutChangeListener { _, _, t, _, b, _, _, _, _ ->
                val h = b - t + dp(12)
                if (sv.paddingBottom != h) sv.post { sv.setPadding(0, 0, 0, h) }
            }
        }
        return f
    }

    /** Shows a full page of this look (white, also behind the clock). */
    fun open(v: View, back: (() -> Unit)?) {
        a.showFull(Scale5(a, v), dark = false, back = back)
        a.window.statusBarColor = Color.WHITE
        a.window.navigationBarColor = Color.WHITE
    }

    /** Header of an inner page: ← · title (· line under it) · right. */
    fun hdr(title: CharSequence, sub: CharSequence? = null, right: View? = null, onBack: () -> Unit): View {
        val r = ui.row()
        r.setPadding(dp(8), dp(4), dp(8), dp(4))
        r.minimumHeight = dp(52)
        r.addView(ib(I5.BACK, "Indietro", 24) { onBack() })
        val t = ui.col()
        t.addView(text(title, 18f, K5.INK, 700).oneLine())
        if (!sub.isNullOrEmpty()) t.addView(text(sub, 13f, K5.GREY, 500).lines(2))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 6))
        if (right != null) r.addView(right, (right.layoutParams as? LinearLayout.LayoutParams ?: ui.lp(w = ui.WRAP)).apply { if (marginStart == 0) marginStart = dp(6) })
        return r
    }

    /** Round icon to tap, 44. */
    fun ib(spec: Icons.Spec, desc: String, size: Int = 22, color: Int = K5.INK, stroke: Float = 1.9f, dot: Boolean = false, onClick: () -> Unit): FrameLayout {
        val f = FrameLayout(a)
        f.addView(icon(spec, size, color, stroke), FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
        if (dot) f.addView(View(a).apply { background = ui.circle(K5.DOT) },
            FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP or Gravity.END).apply { topMargin = dp(10); marginEnd = dp(11) })
        f.contentDescription = desc
        f.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        return ui.tap(f, 999) { onClick() }
    }

    /** «+ Nuovo»: grey pill, blue words. */
    fun newPill(label: String = "Nuovo", spec: Icons.Spec = I5.PLUS, onClick: () -> Unit): View {
        val r = ui.row()
        r.background = ui.bg(K5.CARD, 99)
        r.setPadding(dp(10), 0, dp(14), 0)
        r.addView(icon(spec, 18, K5.BLUE, 2.4f))
        r.addView(text(label, 14.5f, K5.BLUE, 700).oneLine(), ui.lp(w = ui.WRAP, start = 4))
        r.contentDescription = label
        r.layoutParams = LinearLayout.LayoutParams(ui.WRAP, dp(38)).apply { marginEnd = dp(8) }
        return ui.tap(r, 99) { onClick() }
    }

    fun big(s: CharSequence, size: Float = 32f): TextView = text(s, size, K5.INK, 800, -0.02f).oneLine()

    /** «Da fare                3» over a card. */
    fun sec(title: CharSequence, right: CharSequence? = null, color: Int = K5.MUT, top: Int = 22, onRight: (() -> Unit)? = null): View {
        val r = ui.row()
        r.setPadding(dp(20), dp(top), dp(20), dp(8))
        r.addView(text(title, 13f, color, 600).oneLine(), ui.lp(w = 0, weight = 1f))
        if (right != null) {
            val t = text(right, 13f, if (onRight != null) K5.BLUE else color, 600)
            if (onRight != null) ui.tap(t, 8) { onRight() }
            r.addView(t)
        }
        return r
    }

    fun grp(): Grp = Grp(a, ui.dpf(1f))
    fun grpLp(top: Int = 0) = ui.lp(top = top).apply { marginStart = dp(12); marginEnd = dp(12) }

    /** A row of a grey card: `lead` · name / line · `trail` · ›. */
    fun row(lead: View?, title: CharSequence, sub: CharSequence? = null, trail: View? = null, size: Float = 16f, subColor: Int = K5.MUT,
            subWeight: Int = 400, chevron: Boolean = true, titleLines: Int = 1, onClick: (() -> Unit)? = null): LinearLayout {
        val r = ui.row()
        r.setPadding(dp(16), dp(12), dp(16), dp(12))
        if (lead != null) r.addView(lead)
        val t = ui.col()
        t.addView(text(title, size, K5.INK, 600).lines(titleLines))
        if (!sub.isNullOrEmpty()) t.addView(text(sub, 13.5f, subColor, subWeight).lines(2), ui.lp(top = 2))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = if (lead != null) 14 else 0))
        if (trail != null) r.addView(trail, (trail.layoutParams as? LinearLayout.LayoutParams ?: ui.lp(w = ui.WRAP)).apply { marginStart = dp(14) })
        if (chevron && onClick != null) r.addView(chev(), ui.fixed(18, 18, 14))
        r.contentDescription = title
        if (onClick != null) ui.tap(r, 0) { onClick() }
        return r
    }

    /** What a row of an order starts with: the supplier's logo; none = nothing, its name is written in full in the row. */
    fun mark(supplier: String, size: Int = 44): View? = if (logoRes(supplier) != 0) logo(supplier, size) else null

    /** The supplier's logo on white, or its name when we have none. */
    fun logo(supplier: String, size: Int = 44): View {
        val f = FrameLayout(a)
        val w = Math.round(size * 1.9f)
        f.background = ui.bg(Color.WHITE, 10)
        val id = logoRes(supplier)
        if (id != 0) f.addView(ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageResource(id) },
            FrameLayout.LayoutParams(dp(w) * 88 / 100, dp(size) * 72 / 100, Gravity.CENTER))
        else {
            val (name, letters) = logoName(supplier)
            f.addView(text(name, letters, K5.INK, 800).lines(2).apply { gravity = Gravity.CENTER; maxWidth = dp(w) * 94 / 100 },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        f.layoutParams = LinearLayout.LayoutParams(dp(w), dp(size))
        return f
    }

    /** The product's photo on white (its first letters until it is there). */
    fun photo(ean: String, name: String, size: Int = 56, radius: Int = 12, zoom: Boolean = false, onShown: ((Boolean) -> Unit)? = null): View {
        val f = FrameLayout(a)
        f.background = ui.bg(Color.WHITE, radius)
        f.outlineProvider = ViewOutlineProvider.BACKGROUND
        f.clipToOutline = true
        val letters = name.split(' ', '.', '-').filter { it.isNotEmpty() && it[0].isLetter() }.take(2).joinToString("") { it.take(1) }.uppercase()
        // an item we only know the code of: a box, not an empty square
        if (letters.isEmpty()) f.addView(icon(I5.BOX, size * 2 / 5, K5.FAINT, 1.8f), FrameLayout.LayoutParams(dp(size * 2 / 5), dp(size * 2 / 5), Gravity.CENTER))
        else f.addView(text(letters, if (size >= 48) 15f else 11f, K5.FAINT, 700), FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val img = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.WHITE); visibility = View.GONE; val p = dp(if (size >= 48) 4 else 2); setPadding(p, p, p, p) }
        f.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        f.layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        if (ean.isNotEmpty()) ui.images?.into(img, ean, dp(size)) { ok ->
            img.visibility = if (ok) View.VISIBLE else View.GONE
            onShown?.invoke(ok)
            if (ok && zoom) { f.isClickable = true; f.contentDescription = "Foto di $name"; f.setOnClickListener { ui.zoom(ean, name) } }
        }
        return f
    }

    /** The state on the right of a row: grey words, or red with its dot («In ritardo»). */
    fun state(s: String, bad: Boolean = false): View {
        if (!bad) return text(s, 12.5f, K5.GREY, 500).oneLine()
        val r = ui.row()
        r.addView(View(a).apply { background = ui.circle(K5.RED) }, ui.fixed(7, 7))
        r.addView(text(s, 12.5f, K5.RED, 600).oneLine(), ui.lp(w = ui.WRAP, start = 6))
        return r
    }

    // ---------------------------------------------------------------- buttons, fields
    /** Button, 52 high: blue (`fill`) or grey ([K5.CARD]). */
    fun btn(label: CharSequence, fill: Int = K5.BLUE, icon: Icons.Spec? = null, enabled: Boolean = true, h: Int = 52, size: Float = 16f, onClick: () -> Unit): LinearLayout {
        val grey = fill == K5.CARD || fill == Color.WHITE
        val fg = if (!enabled) K5.FAINT else if (grey) K5.INK else Color.WHITE
        val r = ui.row(Gravity.CENTER)
        r.background = ui.bg(if (enabled) fill else K5.KEY, 16)
        if (icon != null) r.addView(icon(icon, 20, fg, 1.9f))
        r.addView(text(label, size, fg, 700).oneLine(), ui.lp(w = ui.WRAP, start = if (icon != null) 8 else 0))
        r.contentDescription = label
        r.layoutParams = ui.lp(h = dp(h))
        if (enabled) ui.tap(r, 16, !grey) { onClick() }
        return r
    }

    /** Small white pill of a row («Aggiungi», «Segnala»). */
    fun pill(label: String, fg: Int = K5.INK, fill: Int = Color.WHITE, h: Int = 34, onClick: () -> Unit): View =
        text(label, 13.5f, fg, 700).oneLine().apply {
            gravity = Gravity.CENTER
            background = ui.bg(fill, 99)
            setPadding(dp(14), 0, dp(14), 0)
            contentDescription = label
            layoutParams = LinearLayout.LayoutParams(ui.WRAP, dp(h))
            ui.tap(this, 99, fill == K5.BLUE) { onClick() }
        }

    /** White strip at the bottom with a line on top, for the page's button. */
    fun dock(vararg v: View): LinearLayout {
        val o = ui.col()
        o.setBackgroundColor(Color.WHITE)
        o.isClickable = true
        o.addView(View(a).apply { setBackgroundColor(K5.LINE) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        val c = ui.col()
        c.setPadding(dp(16), dp(12), dp(16), dp(18))
        for (x in v) c.addView(x)
        o.addView(c)
        return o
    }

    /** Grey search field, 46 high. */
    fun search(hint: String, value: String = "", onDone: ((String) -> Unit)? = null, onType: (String) -> Unit): Pair<View, EditText> {
        val r = ui.row()
        r.background = ui.bg(K5.CARD, 14)
        r.setPadding(dp(14), 0, dp(14), 0)
        r.addView(icon(I5.SEARCH, 20, K5.FAINT))
        val e = edit(hint, value, 16f, 500)
        e.imeOptions = EditorInfo.IME_ACTION_SEARCH
        r.addView(e, ui.lp(w = 0, h = dp(46), weight = 1f, start = 10))
        val x = FrameLayout(a)
        x.addView(icon(I5.X, 18, K5.FAINT), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        x.contentDescription = "Cancella"
        x.visibility = if (value.isEmpty()) View.GONE else View.VISIBLE
        ui.tap(x, 99) { e.setText("") }
        r.addView(x, ui.fixed(36, 36, 4))
        e.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { x.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE; onType(s?.toString().orEmpty()) }
        })
        e.setOnEditorActionListener { _, _, _ -> onDone?.invoke(e.text.toString()); a.hideKeyboard(e); true }
        r.layoutParams = ui.lp(h = dp(46))
        return r to e
    }

    fun edit(hint: String, value: String = "", size: Float = 16f, weight: Int = 500): EditText = EditText(a).apply {
        setText(value)
        this.hint = hint
        setHintTextColor(0xFF8A8F99.toInt())
        setTextColor(K5.INK)
        px(size)
        typeface = face(a, weight)
        background = null
        includeFontPadding = false
        setPadding(0, 0, 0, 0)
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_DONE
        gravity = Gravity.CENTER_VERTICAL
    }

    /** Grey field with its small label on top. */
    fun field(label: String, input: View): LinearLayout {
        val c = ui.col()
        c.background = ui.bg(K5.CARD, 14)
        c.setPadding(dp(16), dp(10), dp(16), dp(10))
        c.addView(text(label, 12.5f, K5.MUT, 500).oneLine())
        c.addView(input, ui.lp(top = 4))
        if (input is EditText) c.setOnClickListener { input.requestFocus(); (a.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(input, 0) }
        return c
    }

    /** Filter chips on one line (slides sideways only if they don't fit). */
    fun chips(labels: List<String>, on: Int, keep: String? = null, top: Int = 12, onPick: (Int) -> Unit): View {
        val r = ui.row()
        r.setPadding(dp(16), dp(top), dp(16), 0)
        labels.forEachIndexed { k, l ->
            val c = text(l, 13.5f, if (k == on) Color.WHITE else K5.MUT, 600).oneLine()
            c.gravity = Gravity.CENTER
            c.background = ui.bg(if (k == on) K5.BLUE else K5.CARD, 99)
            c.setPadding(dp(14), 0, dp(14), 0)
            c.contentDescription = l
            ui.tap(c, 99, k == on) { onPick(k) }
            r.addView(c, LinearLayout.LayoutParams(ui.WRAP, dp(34)).apply { if (k > 0) marginStart = dp(8) })
        }
        val h = android.widget.HorizontalScrollView(a)
        h.isHorizontalScrollBarEnabled = false
        h.addView(r)
        if (keep != null) h.keep(keep)
        // a little too long for the screen: the chips come closer; still too long: the chosen one is always seen whole
        val room = dp(Scale5.WIDTH.toInt())
        r.measure(0, 0)
        if (r.measuredWidth > room) for (k in 0 until r.childCount) r.getChildAt(k).apply {
            setPadding(dp(10), 0, dp(10), 0)
            if (k > 0) (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        }
        h.post {
            val c = r.getChildAt(on) ?: return@post
            if (c.right + dp(16) > h.scrollX + h.width) h.scrollTo(c.right + dp(16) - h.width, 0)
            else if (c.left - dp(16) < h.scrollX) h.scrollTo(maxOf(0, c.left - dp(16)), 0)
        }
        return h
    }

    /** Two or three choices in one grey bar, the chosen one white. */
    fun seg(labels: List<String>, on: Int, onPick: (Int) -> Unit): View {
        val r = ui.row()
        r.background = ui.bg(K5.CARD, 12)
        r.setPadding(dp(3), dp(3), dp(3), dp(3))
        labels.forEachIndexed { k, l ->
            val t = text(l, 14f, if (k == on) K5.INK else K5.MUT, 600).oneLine()
            t.gravity = Gravity.CENTER
            t.setPadding(dp(4), dp(9), dp(4), dp(9))
            if (k == on) { t.background = ui.bg(Color.WHITE, 9); t.elevation = ui.dpf(1f) }
            t.contentDescription = l
            if (k != on) ui.tap(t, 9) { onPick(k) }
            r.addView(t, ui.lp(w = 0, weight = 1f))
        }
        return r
    }

    /**
     * − n + . `big` = the design's large one (44 grey keys, 26 number), else the small white one of the rows. Tap the
     * number = type it; a key held down keeps counting. `step` = what one tap adds.
     */
    fun stepper(value: Int, min: Int = 0, max: Int = 9999, big: Boolean = false, step: Int = 1, onDone: (() -> Unit)? = null, onChange: (Int) -> Unit): LinearLayout {
        var n = value
        val r = ui.row()
        if (!big) r.background = ui.bg(Color.WHITE, 12)
        val num = text("$n", if (big) 26f else 17f, K5.INK, if (big) 700 else 800)
        num.gravity = Gravity.CENTER
        num.minWidth = dp(if (big) 52 else 28)
        fun put(x: Int) { val y = x.coerceIn(min, max); if (y != n) { n = y; num.text = "$n"; num.haptic(); onChange(n) } }
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        fun key(d: Int): View {
            val k = text(if (d < 0) "−" else "+", if (big) 24f else 20f, if (big) K5.INK else K5.BLUE, 500)
            k.gravity = Gravity.CENTER
            if (big) k.background = ui.bg(K5.KEY, 14)
            k.contentDescription = if (d < 0) "Meno" else "Più"
            val again = object : Runnable { override fun run() { put(n + d * step); main.postDelayed(this, 90) } }
            var held = false
            k.setOnLongClickListener { held = true; main.post(again); true }
            ui.tap(k, if (big) 14 else 12) { put(n + d * step); onDone?.invoke() }
            k.setOnTouchListener { v, e ->
                Motion.touch(v, e)
                if (e.actionMasked == android.view.MotionEvent.ACTION_UP || e.actionMasked == android.view.MotionEvent.ACTION_CANCEL) {
                    main.removeCallbacks(again)
                    if (held) { held = false; main.post { onDone?.invoke() } }
                }
                false
            }
            k.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) { main.removeCallbacks(again) }
            })
            return k
        }
        r.addView(key(-1), if (big) ui.fixed(44, 44) else ui.fixed(36, 38))
        r.addView(num, ui.lp(w = ui.WRAP, start = if (big) 6 else 0))
        r.addView(key(1), if (big) ui.fixed(44, 44, 6) else ui.fixed(36, 38))
        num.contentDescription = "Quantità"
        num.setOnClickListener { askNumber("Quantità", null, n, min, max) { put(it); onDone?.invoke() } }
        r.layoutParams = LinearLayout.LayoutParams(ui.WRAP, ui.WRAP)
        return r
    }

    /** «Testo ⓘ»: the rest is said on tap. */
    fun info(label: CharSequence, full: String, color: Int = K5.FAINT, size: Float = 12f): View {
        val r = ui.row()
        r.addView(text(label, size, color, 500))
        val i = text("i", 10f, K5.BLUE, 700).apply { gravity = Gravity.CENTER; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(Math.round(ui.dpf(1.5f)), K5.BLUE) } }
        r.addView(i, ui.fixed(16, 16, 6))
        r.contentDescription = label
        r.setOnClickListener { notice(label.toString().trimEnd('.', ' '), full) }
        return r
    }

    fun note(s: CharSequence): TextView = text(s, 12f, K5.FAINT, 500, line = 1.3f).apply { gravity = Gravity.CENTER; setPadding(dp(24), dp(16), dp(24), dp(16)) }

    /** Nothing to show: a line in the middle of the page. */
    fun empty(s: CharSequence): TextView = text(s, 14f, K5.FAINT, 500, line = 1.4f).apply { gravity = Gravity.CENTER; setPadding(dp(36), dp(60), dp(36), dp(24)) }

    /** − [ n ] + as wide as the window, 56 high (how many boxes / pieces). */
    fun wide(value: Int, min: Int = 0, max: Int = 9999, step: Int = 1, onChange: (Int) -> Unit): LinearLayout {
        val r = stepper(value, min, max, big = true, step = step, onChange = onChange)
        for (k in listOf(0, 2)) (r.getChildAt(k) as TextView).apply { layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)); background = ui.ripple(ui.bg(K5.CARD, 16), 16); px(28f) }
        (r.getChildAt(1) as TextView).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(10); marginEnd = dp(10) }
            background = ui.bg(K5.CARD, 16); px(30f); typeface = face(a, 800)
        }
        return r
    }

    /** Thin bar of what is done. */
    fun bar(done: Int, total: Int, color: Int = K5.BLUE, h: Int = 6, track: Int = 0xFFE3E6EB.toInt()): View {
        val f = LinearLayout(a)
        f.background = ui.bg(track, 9)
        val d = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
        f.weightSum = 1f
        f.addView(View(a).apply { background = ui.bg(color, 9) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, d))
        f.layoutParams = ui.lp(h = dp(h))
        return f
    }

    /** The colour of a store (letters, soft background) by its short name: FO · MA · SM · SC · FI. */
    fun storeColor(short: String): Pair<Int, Int> = when (short.take(2).uppercase()) {
        "FO" -> 0xFF1D4ED8.toInt() to 0xFFEEF2FF.toInt()
        "MA" -> 0xFFC2410C.toInt() to 0xFFFFF1E6.toInt()
        "SM" -> 0xFF6D28D9.toInt() to 0xFFF3EEFF.toInt()
        "SC" -> 0xFF0F766E.toInt() to 0xFFE7F6F3.toInt()
        else -> 0xFF334155.toInt() to 0xFFE8ECF2.toInt()
    }

    fun storeTag(short: String, rest: String = "", done: Boolean = false): TextView {
        val (fg, bg) = storeColor(short)
        return text((short + " " + rest).trim() + (if (done) " ✓" else ""), 12f, fg, 700).oneLine().apply {
            background = ui.bg(bg, 8); setPadding(dp(8), dp(3), dp(8), dp(3))
        }
    }

    // ---------------------------------------------------------------- windows
    fun sheet(title: CharSequence?, sub: CharSequence? = null, cancelable: Boolean = true, fill: (LinearLayout, Sheet5) -> Unit): Sheet5 {
        val s = Sheet5(this, cancelable)
        if (title != null) s.body.addView(text(title, 20f, K5.INK, 800).lines(3))
        if (!sub.isNullOrEmpty()) s.body.addView(text(sub, 14f, K5.MUT, 500, line = 1.45f), ui.lp(top = 6))
        fill(s.body, s)
        return s.show()
    }

    /** Yes / no: «Annulla» grey, the action in its colour. */
    fun ask(title: CharSequence, msg: CharSequence?, ok: String, color: Int = K5.BLUE, cancel: String = "Annulla", onCancel: (() -> Unit)? = null, onOk: () -> Unit): Sheet5 =
        sheet(title, msg) { b, s ->
            s.onCancel = onCancel
            b.addView(twoButtons(cancel, { s.dialog.cancel() }, ok, color) { s.close(); onOk() }, ui.lp(top = 18))
        }

    fun twoButtons(left: String, onLeft: () -> Unit, right: String, color: Int = K5.BLUE, icon: Icons.Spec? = null, onRight: () -> Unit): View {
        val r = ui.row()
        r.addView(btn(left, K5.CARD) { onLeft() }, ui.lp(w = 0, h = dp(52), weight = 1f))
        r.addView(btn(right, color, icon) { onRight() }, ui.lp(w = 0, h = dp(52), weight = 1.3f, start = 10))
        return r
    }

    /** Same order of arguments as the old Ui.ask (the pages that only changed look). */
    fun ask(title: CharSequence, msg: CharSequence?, ok: String, color: Int, icon: Icons.Spec?, cancel: String = "Annulla", lead: View? = null, onCancel: (() -> Unit)? = null, onOk: () -> Unit): Sheet5 =
        ask(title, msg, ok, when (color) { C.RED -> K5.RED; C.GREEN -> K5.GREEN; C.AMBER -> K5.AMBER; else -> K5.BLUE }, cancel, onCancel, onOk)

    fun notice(title: CharSequence, msg: CharSequence, ok: String = "OK", then: (() -> Unit)? = null): Sheet5 =
        sheet(title, msg) { b, s ->
            s.onCancel = then
            b.addView(btn(ok, K5.CARD) { s.close(); then?.invoke() }, ui.lp(h = dp(52), top = 18))
        }

    /** A list of choices: grey card with rows. */
    fun choose(title: CharSequence, sub: CharSequence?, opts: List<Opt>, onCancel: (() -> Unit)? = null): Sheet5 =
        sheet(title, sub) { b, s ->
            s.onCancel = onCancel
            val g = grp()
            for (o in opts) {
                val col = if (o.danger) K5.RED else K5.INK
                val r = row(o.icon?.let { icon(it, 22, col) }, o.label, o.sub, onClick = { s.close(); o.go() })
                if (o.danger) ((r.getChildAt(if (o.icon != null) 1 else 0) as LinearLayout).getChildAt(0) as TextView).setTextColor(col)
                g.addView(r)
            }
            b.addView(g, ui.lp(top = 14))
        }

    fun askNumber(title: CharSequence, sub: CharSequence?, start: Int, min: Int = 0, max: Int = 9999, ok: String = "OK", then: (Int) -> Unit): Sheet5 =
        sheet(title, sub) { b, s ->
            val e = edit("", "$start", 30f, 700)
            e.inputType = android.text.InputType.TYPE_CLASS_NUMBER
            e.gravity = Gravity.CENTER
            e.background = ui.bg(K5.CARD, 14)
            e.setSelectAllOnFocus(true)
            b.addView(e, ui.lp(h = dp(64), top = 14))
            fun done() { s.close(); then((e.text.toString().toIntOrNull() ?: start).coerceIn(min, max)) }
            e.setOnEditorActionListener { _, _, _ -> done(); true }
            b.addView(twoButtons("Annulla", { s.close() }, ok) { done() }, ui.lp(top = 14))
            s.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            e.requestFocus()
        }
}

/** Letters of the design's size, whatever «font size» the scanner is set to (large letters broke every line). */
internal fun TextView.px(size: Float) = setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * resources.displayMetrics.density)

/** Soft shadow of the design (0 8 30 at 12 %): Android's own, lighter. */
internal fun View.softShadow(dpUp: Float, color: Int = 0x66000000) {
    elevation = dpUp
    if (Build.VERSION.SDK_INT >= 28) { outlineSpotShadowColor = color; outlineAmbientShadowColor = 0x1A000000 }
}

