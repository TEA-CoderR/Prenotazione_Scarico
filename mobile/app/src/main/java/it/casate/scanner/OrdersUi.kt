package it.casate.scanner

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView

/** The pieces of the order pages (2026-12-29): the same head, search, rows, fields and buttons on all of them. */

private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
private const val FULL = LinearLayout.LayoutParams.MATCH_PARENT

internal fun onText(field: EditText, f: (String) -> Unit) = field.addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun afterTextChanged(s: Editable?) { f(s?.toString().orEmpty()) }
})

internal fun MainActivity.orderFail(e: Throwable?): String =
    if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi."

/** The supplier's logo in a white box (two letters when there is none). */
internal fun MainActivity.logo(supplier: String, w: Int = 64, h: Int = 44): View {
    val f = FrameLayout(this)
    f.background = ui.bg(C.CARD, 12, C.LINE)
    val res = Logos.of(supplier)
    if (res != 0) f.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageResource(res); val p = ui.dp(6); setPadding(p, p, p, p) },
        FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    else f.addView(ui.text(Orders.letters(supplier), if (h > 50) 20f else 15f, C.MUTED, ui.bold).apply { gravity = Gravity.CENTER },
        FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    f.layoutParams = ui.fixed(w, h)
    f.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    return f
}

/**
 * Whose item it is, on the product card of a scan (2026-12-31, the user: easy to find): the logo without a box, at the
 * right; no logo = the name in full (two letters alone say nothing here: no name beside them).
 */
internal fun MainActivity.supplierMark(supplier: String, h: Int = 32): View {
    val res = Logos.of(supplier)
    val v: View = if (res != 0) ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_END; setImageResource(res); layoutParams = ui.fixed(84, h) }
        else ui.text(Orders.name(supplier), 15f, C.INK, ui.bold).oneLine().apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            layoutParams = LinearLayout.LayoutParams(WRAP, ui.dp(h))
        }
    v.contentDescription = "Fornitore ${Orders.name(supplier)}"
    return v
}

/** ‹ · title (and a line under it) · something on the right. `back` null = a page of the bottom bar. */
internal fun MainActivity.pageHead(title: String, back: (() -> Unit)?, right: View? = null, sub: String? = null, subFg: Int = C.MUTED, under: View? = null): LinearLayout {
    val r = ui.row()
    r.minimumHeight = ui.dp(44)
    if (back != null) {
        val b = FrameLayout(this)
        b.background = ui.bg(C.CARD, 22, C.LINE)
        b.addView(ui.icon(Icons.BACK, C.INK, 20, 2.4f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
        b.contentDescription = "Indietro"
        ui.tap(b, 22) { back() }
        r.addView(b, ui.fixed(44, 44))
    }
    val c = ui.col()
    c.addView(ui.text(title, 22f, C.INK, ui.bold).oneLine())
    if (!sub.isNullOrEmpty()) c.addView(ui.text(sub, 14f, subFg, if (subFg == C.MUTED) null else ui.medium).oneLine(), ui.lp(top = 1))
    if (under != null) c.addView(under, ui.lp(w = WRAP, top = 2))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = if (back != null) 12 else 2))
    if (right != null) r.addView(right, (right.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(WRAP, WRAP)).apply { marginStart = ui.dp(12) })
    return r
}

/** «+ Nuovo»: a small pill, 44 high to the finger. */
internal fun MainActivity.newPill(onTap: () -> Unit): View {
    val p = ui.row(Gravity.CENTER)
    p.background = ui.bg(C.BLUE_SOFT, 17)
    p.setPadding(ui.dp(9), 0, ui.dp(12), 0)
    p.addView(ui.icon(Icons.PLUS, C.BLUE_INK, 16, 2.2f))
    p.addView(ui.text("Nuovo", 14f, C.BLUE_INK, ui.medium), ui.lp(w = WRAP, start = 4))
    ui.tap(p, 17) { p.haptic(); onTap() }
    val f = FrameLayout(this)
    f.addView(p, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, ui.dp(34), Gravity.CENTER))
    f.setOnClickListener { p.performClick() }
    f.contentDescription = "Nuovo ordine"
    f.layoutParams = LinearLayout.LayoutParams(WRAP, ui.dp(44))
    return f
}

/** S. Filippo | BMS, with how many are late under the name. */
internal fun MainActivity.storeSwitch(stores: List<Pair<Int, String>>, on: Int, late: ((Int) -> Int)?, onPick: (Int) -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(C.CARD, 18, C.LINE)
    r.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
    for ((k, s) in stores.withIndex()) {
        val (code, name) = s
        val sel = code == on
        val c = ui.col()
        c.gravity = Gravity.CENTER
        if (sel) c.background = ui.bg(C.INK, 14)
        c.addView(ui.text(name, 16f, if (sel) Color.WHITE else C.INK, ui.bold).oneLine(), ui.lp(w = WRAP))
        val n = late?.invoke(code) ?: 0
        if (n > 0) c.addView(ui.text("$n in ritardo", 13f, if (sel) 0xFFFF9A8C.toInt() else C.RED_INK, ui.bold).oneLine(), ui.lp(w = WRAP))
        c.contentDescription = name
        c.isSelected = sel
        ui.tap(c, 14, sel) { if (!sel) { c.haptic(); onPick(code) } }
        r.addView(c, LinearLayout.LayoutParams(0, ui.dp(44), 1f).apply { marginStart = if (k == 0) 0 else ui.dp(4) })
    }
    return r
}

/** In corso | Arrivati | Non arrivati, a blue line under the chosen one. */
internal fun MainActivity.lineTabs(labels: List<String>, on: Int, onPick: (Int) -> Unit): View {
    val f = FrameLayout(this)
    f.addView(View(this).apply { setBackgroundColor(C.LINE2) }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(1), Gravity.BOTTOM))
    val r = ui.row()
    for ((i, l) in labels.withIndex()) {
        val c = FrameLayout(this)
        c.addView(ui.text(l, 15f, if (i == on) C.INK else C.MUTED, ui.bold).oneLine().apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (i == on) c.addView(View(this).apply { setBackgroundColor(C.BLUE) }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(3), Gravity.BOTTOM))
        c.contentDescription = l
        c.isSelected = i == on
        ui.tap(c, 8) { if (i != on) onPick(i) }
        r.addView(c, LinearLayout.LayoutParams(0, ui.dp(44), 1f))
    }
    f.addView(r)
    return f
}

internal fun MainActivity.secTitle(title: String, right: String = "", late: Boolean = false): View {
    val r = ui.row()
    r.setPadding(ui.dp(2), 0, ui.dp(2), 0)
    r.addView(ui.text(title, 18f, if (late) C.RED_INK else C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
    if (right.isNotEmpty()) r.addView(ui.text(right, 14f, if (late) C.RED_INK else C.MUTED, ui.bold))
    return r
}

/** One order: logo · supplier · «Ordine 9 dic · 74 articoli» · the day or, late, how many days. */
internal fun MainActivity.orderRow(supplier: String, sub: String, subColor: Int = C.MUTED, right: View?, onTap: (() -> Unit)?): View {
    val r = ui.row()
    r.background = ui.bg(C.CARD, 18, C.LINE)
    r.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9))
    r.addView(logo(supplier))
    val c = ui.col()
    c.addView(ui.text(Orders.name(supplier), 16f, C.INK, ui.bold).oneLine())
    if (sub.isNotEmpty()) c.addView(ui.text(sub, 13f, subColor, if (subColor == C.MUTED) null else ui.bold).oneLine(), ui.lp(top = 2))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    if (right != null) r.addView(right, (right.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(WRAP, WRAP)).apply { marginStart = ui.dp(12) })
    r.contentDescription = Orders.name(supplier)
    if (onTap != null) ui.tap(r, 18) { r.haptic(); onTap() }
    return r
}

internal fun MainActivity.dayRight(o: AOrder, today: String): View {
    val x = Orders.right(o, today)
    return if (x.text.isEmpty()) ui.icon(Icons.NEXT, C.MUTED, 20, 2f)
    else ui.text(x.text, 15f, if (x.late) C.RED_INK else if (x.quiet) C.MUTED else C.INK, ui.bold).oneLine()
}

/** A white card with thin line, everything inside clipped to the round corners. */
internal fun MainActivity.block(radius: Int = 22, line: Int = C.LINE): LinearLayout = ui.col().apply {
    background = ui.bg(C.CARD, radius, line)
    outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
    clipToOutline = true
}
internal fun MainActivity.hair(inset: Int = 0): View = View(this).apply {
    setBackgroundColor(C.LINE)
    layoutParams = LinearLayout.LayoutParams(FULL, ui.dp(1)).apply { marginStart = ui.dp(inset) }
}
internal fun MainActivity.vHair(): View = View(this).apply { setBackgroundColor(C.LINE); layoutParams = LinearLayout.LayoutParams(ui.dp(1), FULL) }

/** The big card on top of an order: logo, name, a line, then the numbers. */
internal fun MainActivity.bigCard(supplier: String, sub: String, cells: List<Triple<String, String, Int>>): View {
    val c = block()
    val r = ui.row()
    r.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
    r.addView(logo(supplier, 112, 76))
    val t = ui.col()
    t.addView(ui.text(Orders.name(supplier), 22f, C.INK, ui.bold).lines(2))
    if (sub.isNotEmpty()) t.addView(ui.text(sub, 15f, C.MUTED).lines(2), ui.lp(top = 3))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 14))
    c.addView(r)
    if (cells.isNotEmpty()) {
        c.addView(hair())
        val n = ui.row(Gravity.TOP)
        for ((i, x) in cells.withIndex()) {
            if (i > 0) n.addView(vHair())
            val k = ui.col()
            k.setPadding(ui.dp(16), ui.dp(13), ui.dp(8), ui.dp(12))
            k.addView(ui.text(x.first, 22f, x.third, ui.bold).oneLine())
            k.addView(ui.text(x.second, 14f, if (x.third == C.INK) C.MUTED else x.third).oneLine(), ui.lp(top = 1))
            n.addView(k, ui.lp(w = 0, weight = 1f))
        }
        c.addView(n)
    }
    return c
}

/** One article: photo, name, barcode (always, 2026-12-29), how many. */
internal fun MainActivity.articleRow(ean: String, name: String, qty: CharSequence, unit: String, pack: String = "", pieces: String = ""): View {
    val r = ui.row()
    r.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
    r.addView(ui.photo(ean, name, 52), ui.fixed(52, 52))
    val c = ui.col()
    c.addView(ui.text(name.ifEmpty { ean }, 14f, C.INK, ui.bold).lines(3))
    // the pack next to the barcode, the pieces under the boxes (2026-12-29, the user: «only the boxes, not how many pieces»)
    val code = listOf(ean, pack).filter { it.isNotEmpty() }.joinToString(" · ")
    if (code.isNotEmpty()) c.addView(ui.text(code, 12f, C.MUTED).lines(2), ui.lp(top = 3))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    if (qty.isNotEmpty()) {
        val q = ui.col()
        q.gravity = Gravity.END
        q.addView(ui.text(qty, 19f, C.INK, ui.bold).oneLine(), ui.lp(w = WRAP))
        q.addView(ui.text(unit, 12f, C.MUTED).oneLine(), ui.lp(w = WRAP))
        if (pieces.isNotEmpty()) q.addView(ui.text(pieces, 12f, C.INK, ui.bold).oneLine(), ui.lp(w = WRAP, top = 3))
        r.addView(q, ui.lp(w = WRAP, start = 12))
    }
    return r
}

/** The white bar with the page's buttons. */
internal fun MainActivity.footBar(vararg buttons: Pair<View, Float>): LinearLayout {
    val c = ui.col()
    c.setBackgroundColor(Color.WHITE)
    c.isClickable = true
    c.addView(hair())
    val r = ui.row()
    r.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
    for ((i, b) in buttons.withIndex()) r.addView(b.first, LinearLayout.LayoutParams(0, ui.dp(54), b.second).apply { marginStart = if (i == 0) 0 else ui.dp(10) })
    c.addView(r)
    return c
}

/** A button of these pages: filled, outlined (`line`) or grey (`enabled` false: a tap says what is missing). */
internal fun MainActivity.actButton(label: String, icon: Icons.Spec? = null, color: Int = C.BLUE, line: Boolean = false, enabled: Boolean = true,
                                    radius: Int = 16, size: Float = 16f, onTap: () -> Unit): View {
    val r = ui.row(Gravity.CENTER)
    val fg = when { !enabled -> C.MUTED; line -> if (color == C.BLUE) C.INK else color; else -> Color.WHITE }
    r.background = when { !enabled -> ui.bg(0xFFE6E8EE.toInt(), radius); line -> ui.bg(C.CARD, radius, C.LINE2); else -> ui.bg(color, radius) }
    r.setPadding(ui.dp(6), 0, ui.dp(6), 0)
    if (icon != null) r.addView(ui.icon(icon, fg, 20, 2.2f), ui.fixed(20, 20))
    r.addView(ui.text(label, size, fg, ui.bold).oneLine(), ui.lp(w = WRAP, start = if (icon != null) 8 else 0))
    r.contentDescription = label
    return ui.tap(r, radius, enabled && !line) { r.haptic(); onTap() }
}

// ---------------------------------------------------------------- fields
internal const val TEXT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
internal const val CAPS = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

/** A white field, a blue line around it while typing. */
internal fun MainActivity.box(hint: String, type: Int = TEXT, size: Float = 17f, name: String = hint, radius: Int = 14): EditText = EditText(this).apply {
    this.hint = hint
    inputType = type
    setSingleLine()
    textSize = size
    typeface = ui.medium
    includeFontPadding = false
    setTextColor(C.INK)
    setHintTextColor(C.MUTED)
    contentDescription = name
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    imeOptions = EditorInfo.IME_ACTION_DONE
    background = ui.bg(C.CARD, radius, C.LINE2)
    setPadding(ui.dp(14), 0, ui.dp(14), 0)
    setOnFocusChangeListener { _, on -> background = ui.bg(C.CARD, radius, if (on) C.BLUE else C.LINE2, if (on) 2 else 1) }
    setOnEditorActionListener { v, _, _ -> hideKeyboard(v); v.clearFocus(); true }
}

internal fun MainActivity.label(s: String): View = ui.text(s, 14f, C.MUTED, ui.medium).oneLine().apply { setPadding(ui.dp(2), 0, ui.dp(2), 0) }

/** The keyboard goes, the field is left. */
internal fun MainActivity.leaveFields() {
    (currentFocus as? EditText)?.let { hideKeyboard(it); it.clearFocus() }
}

/** The search field: magnifier, ✕ when something is typed. */
internal fun MainActivity.searchBox(hint: String, start: String, onType: (String) -> Unit): Pair<View, EditText> {
    val f = FrameLayout(this)
    val e = box(hint, TEXT, 16f, radius = 16)
    e.setPadding(ui.dp(43), 0, ui.dp(44), 0)
    e.imeOptions = EditorInfo.IME_ACTION_SEARCH
    e.setText(start)
    f.addView(e, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    f.addView(ui.icon(Icons.SEARCH, C.MUTED, 20, 2.2f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = ui.dp(14) })
    val x = ui.icon(Icons.CLOSE, C.MUTED, 44, 2.2f).apply { val p = ui.dp(13); setPadding(p, p, p, p); contentDescription = "Cancella"; visibility = if (start.isEmpty()) View.GONE else View.VISIBLE }
    ui.tap(x, 16) { e.setText("") }
    f.addView(x, FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.END))
    onText(e) { x.visibility = if (it.isEmpty()) View.GONE else View.VISIBLE; onType(it) }
    return f to e
}

// ---------------------------------------------------------------- a long page where only the search stays
/** A row still to be made and the room above it. */
internal class PageRow(val top: Int, val make: () -> View)

/**
 * Title, store switch and tabs scroll away with the list, the search stays at the top (2026-12-29, the user: «只留搜索框就行了»).
 * The rows are made as they are needed: a store can have a hundred orders, the supplier list has hundreds of names.
 */
internal class FindPage(private val a: MainActivity, hint: String, private val key: String, above: List<View>, below: List<View>, bottom: Int,
                        /** Next to the search · in place of the search (then nothing is typed on this page). */
                        beside: View? = null, instead: View? = null,
                        private val items: (String) -> List<PageRow>) {
    private val ui = a.ui
    private val body = ui.col()
    private val list = ui.col()
    private val scroll = ScrollView(a).keep(key)
    private val gap = View(a)
    private val bar = FrameLayout(a)
    private val line = View(a)
    private var wait: List<PageRow> = emptyList()
    private var made = 0
    val view = FrameLayout(a)
    val field: EditText

    init {
        body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(bottom))
        for ((i, v) in above.withIndex()) body.addView(v, ui.lp(top = if (i == 0) 0 else 16))
        body.addView(gap, ui.lp(h = ui.dp(44), top = 16))
        for (v in below) body.addView(v, ui.lp(top = 16))
        body.addView(list)
        scroll.isVerticalScrollBarEnabled = false
        scroll.isFillViewport = true
        scroll.addView(body)
        view.addView(scroll, FrameLayout.LayoutParams(FULL, FULL))
        val (sv, e) = a.searchBox(hint, Lists.query[key].orEmpty()) { q -> Lists.query[key] = q; fill(q); scroll.scrollTo(0, minOf(scroll.scrollY, pin())) }
        field = e
        view.setBackgroundColor(C.CANVAS)
        bar.setBackgroundColor(C.CANVAS)
        bar.isClickable = true
        bar.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
        val top = ui.row()
        top.addView(instead ?: sv, LinearLayout.LayoutParams(0, FULL, 1f))
        if (beside != null) top.addView(beside, LinearLayout.LayoutParams(WRAP, FULL).apply { marginStart = ui.dp(8) })
        bar.addView(top, FrameLayout.LayoutParams(FULL, ui.dp(44)))
        line.setBackgroundColor(C.LINE2)
        line.visibility = View.INVISIBLE
        bar.addView(line, FrameLayout.LayoutParams(FULL, ui.dp(1), Gravity.BOTTOM).apply { bottomMargin = -ui.dp(8); marginStart = -ui.dp(16); marginEnd = -ui.dp(16) })
        bar.clipToPadding = false
        view.addView(bar, FrameLayout.LayoutParams(FULL, WRAP))
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> place(); more() }
        body.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        fill(Lists.query[key].orEmpty())
    }

    private fun pin() = (gap.top - ui.dp(8)).coerceAtLeast(0)
    private fun place() {
        bar.translationY = (pin() - scroll.scrollY).coerceAtLeast(0).toFloat()
        line.visibility = if (scroll.scrollY > pin()) View.VISIBLE else View.INVISIBLE
    }

    /** Goes down until [v] is under the pinned bar, when it is not all on the screen. */
    fun reveal(v: View) {
        var y = 0; var p: View? = v
        while (p != null && p !== body) { y += p.top; p = p.parent as? View }
        if (p != null && y + v.height > scroll.scrollY + scroll.height) scroll.scrollTo(0, (y - ui.dp(68)).coerceAtLeast(0))
    }

    fun refresh() = fill(field.text.toString())

    private fun fill(q: String) {
        list.removeAllViews()
        wait = items(q)
        made = 0
        // back on a list that was scrolled: enough rows to go back to the same place
        make(16 + (Lists.scroll[Lists.TAG + key] ?: 0) / ui.dp(50))
    }
    private fun make(n: Int) {
        val to = minOf(wait.size, made + n)
        while (made < to) { val i = wait[made++]; list.addView(i.make(), ui.lp(top = i.top)) }
    }
    private fun more() {
        if (made < wait.size && scroll.scrollY + scroll.height > body.height - ui.dp(700)) scroll.post { make(16) }
    }
}

/** The rows of an ordinary scrolling part (the articles of an order) made as they are needed. */
internal fun MainActivity.growing(scroll: ScrollView, into: LinearLayout, first: Int, rows: List<() -> View>) {
    var made = 0
    fun make(n: Int) { val to = minOf(rows.size, made + n); while (made < to) into.addView(rows[made++]()) }
    make(first)
    scroll.setOnScrollChangeListener { _, _, y, _, _ ->
        if (made < rows.size && y + scroll.height > scroll.getChildAt(0).height - ui.dp(700)) scroll.post { make(first) }
    }
}

// ---------------------------------------------------------------- colli and bancali
/** − 0 +: the number can be typed too; it jumps a little at every step. */
internal class QtyBox(private val a: MainActivity, title: String, hint: String, private val max: Int, start: Int, private val onChange: (Int) -> Unit) {
    private val ui = a.ui
    var value = start.coerceIn(0, max)
        private set
    val view = ui.col()
    val field: EditText = EditText(a).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        setSingleLine()
        background = null
        gravity = Gravity.CENTER
        textSize = 22f
        typeface = ui.bold
        includeFontPadding = false
        setPadding(0, 0, 0, 0)
        setSelectAllOnFocus(true)
        filters = arrayOf(android.text.InputFilter.LengthFilter(4))
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        imeOptions = EditorInfo.IME_ACTION_DONE
        contentDescription = title
    }
    private var quiet = false

    init {
        view.setPadding(ui.dp(10), ui.dp(9), ui.dp(10), ui.dp(10))
        val h = ui.row()
        h.setPadding(ui.dp(2), 0, ui.dp(2), 0)
        h.addView(ui.text(title, 15f, C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
        if (hint.isNotEmpty()) h.addView(ui.text(hint, 13f, C.MUTED, ui.medium).oneLine())
        view.addView(h)
        val r = ui.row()
        r.addView(key(Icons.MINUS, -1, title), ui.fixed(46, 46))
        r.addView(field, LinearLayout.LayoutParams(0, ui.dp(46), 1f))
        r.addView(key(Icons.PLUS, 1, title), ui.fixed(46, 46))
        view.addView(r, ui.lp(top = 6))
        show()
        onText(field) { s -> if (!quiet) { value = (s.toIntOrNull() ?: 0).coerceIn(0, max); if ((s.toIntOrNull() ?: 0) > max) show(); tone(); onChange(value) } }
        field.setOnFocusChangeListener { _, on -> if (!on && field.text.isEmpty()) show() }
        field.setOnEditorActionListener { v, _, _ -> a.hideKeyboard(v); v.clearFocus(); true }
    }

    private fun tone() = field.setTextColor(if (value == 0) C.MUTED else C.INK)
    private fun show() { quiet = true; field.setText("$value"); if (field.hasFocus()) field.setSelection(field.text.length); quiet = false; tone() }

    fun put(v: Int) { value = v.coerceIn(0, max); show(); onChange(value) }

    private fun step(d: Int) {
        val v = (value + d).coerceIn(0, max)
        if (v == value) return
        value = v
        show(); Moves.bounce(field); onChange(v)
    }

    @Suppress("ClickableViewAccessibility")
    private fun key(spec: Icons.Spec, d: Int, title: String): View {
        val f = FrameLayout(a)
        f.background = ui.bg(C.CANVAS, 13)
        f.addView(ui.icon(spec, C.INK, 20, 2.4f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
        f.contentDescription = title + if (d > 0) ", più" else ", meno"
        ui.tap(f, 13) { f.haptic(); step(d) }
        // held down: keeps counting, faster after a while
        var n = 0
        val again = object : Runnable { override fun run() { n++; step(if (n > 20) d * 5 else d); a.main.postDelayed(this, 90) } }
        f.setOnLongClickListener { n = 0; f.haptic(true); again.run(); true }
        f.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) a.main.removeCallbacks(again); false }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { a.main.removeCallbacks(again) }
        })
        return f
    }
}

internal fun MainActivity.qtyPair(x: QtyBox, y: QtyBox): View {
    val c = block()
    val r = ui.row(Gravity.TOP)
    r.addView(x.view, ui.lp(w = 0, weight = 1f))
    r.addView(vHair())
    r.addView(y.view, ui.lp(w = 0, weight = 1f))
    c.addView(r)
    return c
}

// ---------------------------------------------------------------- a drop-down
/** A field that opens a white list: over itself, or `up` above it (near the bottom of the page). `extra` = «+ Altro nome». */
internal class DropBox(private val a: MainActivity, private val name: String, private val up: Boolean, private val items: () -> List<String>,
                       private val extra: Pair<String, () -> Unit>? = null, private val onPick: (Int, String) -> Unit) {
    private val ui = a.ui
    private val word = ui.text("Scegli", 17f, C.MUTED, ui.bold).oneLine()
    private val arrow = ui.icon(Icons.NEXT, C.MUTED, 20, 2.2f).apply { rotation = 90f }
    val view = ui.row()

    init {
        frame(false)
        view.setPadding(ui.dp(14), 0, ui.dp(12), 0)
        view.addView(word, ui.lp(w = 0, weight = 1f))
        view.addView(arrow)
        view.contentDescription = "$name: scegli"
        view.setOnClickListener { view.haptic(); open() }
    }
    private fun frame(on: Boolean) { view.background = ui.ripple(ui.bg(C.CARD, 14, if (on) C.BLUE else C.LINE2, if (on) 2 else 1), 14) }
    fun set(s: String) { word.text = s.ifEmpty { "Scegli" }; word.setTextColor(if (s.isEmpty()) C.MUTED else C.INK); view.contentDescription = name + ": " + s.ifEmpty { "scegli" } }

    fun open() {
        a.leaveFields()
        val rowH = ui.dp(if (up) 48 else 44)
        val rows = ui.col()
        lateinit var pop: PopupWindow
        val names = items()
        for ((i, s) in names.withIndex()) {
            if (i > 0) rows.addView(a.hair())
            rows.addView(ui.tap(ui.text(s, 16f, C.INK, ui.bold).oneLine().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(14), 0, ui.dp(14), 0); contentDescription = s }, 8) {
                pop.dismiss(); set(s); onPick(i, s)
            }, LinearLayout.LayoutParams(FULL, rowH))
        }
        extra?.let { (l, go) ->
            if (names.isNotEmpty()) rows.addView(a.hair())
            val r = ui.row()
            r.setPadding(ui.dp(12), 0, ui.dp(14), 0)
            r.addView(ui.icon(Icons.PLUS, C.BLUE_INK, 18, 2.2f))
            r.addView(ui.text(l, 16f, C.BLUE_INK, ui.bold).oneLine(), ui.lp(w = WRAP, start = 8))
            r.contentDescription = l
            rows.addView(ui.tap(r, 8) { pop.dismiss(); go() }, LinearLayout.LayoutParams(FULL, rowH))
        }
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val room = if (up) at[1] - ui.dp(40) else a.root.height - at[1] - ui.dp(12)
        val n = names.size + if (extra != null) 1 else 0
        val h = minOf(n * rowH + (n - 1) * ui.dp(1), room)
        val card = FrameLayout(a)
        card.background = ui.bg(C.CARD, 16, C.LINE2)
        card.clipToOutline = true
        card.addView(ScrollView(a).apply { isVerticalScrollBarEnabled = h < n * rowH; addView(rows) })
        pop = PopupWindow(card, view.width, h, true)
        pop.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        pop.elevation = ui.dpf(12f)
        pop.animationStyle = 0
        pop.setOnDismissListener { frame(false); if (Moves.on()) arrow.animate().rotation(90f).setDuration(160).start() else arrow.rotation = 90f }
        frame(true)
        if (Moves.on()) arrow.animate().rotation(270f).setDuration(160).start() else arrow.rotation = 270f
        pop.showAtLocation(view, Gravity.NO_GRAVITY, at[0], if (up) at[1] - ui.dp(6) - h else at[1])
        Moves.fadeIn(card, 140, ui.dpf(if (up) 8f else -8f))
    }
}
