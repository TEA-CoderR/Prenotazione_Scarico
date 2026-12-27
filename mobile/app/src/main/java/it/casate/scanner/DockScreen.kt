package it.casate.scanner

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/**
 * «Prenota scarico» and «Merce arrivata», the two quick ways in (2026-12-20), redone 2026-12-26 (the user: «预约卸货和确认收货
 * 页面还不行，看着也很乱 … 全面重做，界面和操作都不简洁»; design «扫码枪-新设计稿»). The logic is in Dock.kt.
 *
 *   Oggi / Ordini: two big buttons on top.
 *   Prenota scarico: one page — «Fornitore» (a field with its drop-down list: SAI → SAIS…; orders on their way first),
 *                    «Giorno» (a strip of the next days, 5 places a day, dots = places taken; no morning / afternoon any
 *                    more), «Colli» and «Bancali» from 0, one button «Prenota martedì 29» → «Prenotato»: the day and the
 *                    code in big letters to read to the supplier. Already booked: a green line with «Annulla».
 *                    Orders of one supplier come on one truck: booked together.
 *   Merce arrivata:  who arrived (a field with its drop-down; booked for today first) → the camera opens → the scanner
 *                    reads the note: not readable = take it again (after 3 photos: register it on the site); readable =
 *                    one card with the DDT number, date and supplier → «Com'è arrivato» (Tutto / Manca / Respinto, colli
 *                    and bancali from 0) → «Ricevuto da» (drop-down of the store's names) → Conferma.
 * SAN FILIPPO also handles the BMS orders (same dock): they carry a «BMS» chip.
 */

// ---------------------------------------------------------------- pieces
private fun MainActivity.dockFail(e: Throwable?): String =
    if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi."

/** The site's page where a delivery is registered with a photo or a scan of the note (after three unreadable photos). */
private fun MainActivity.sitePage(): String = api.baseUrl.removePrefix("https://").removePrefix("http://").trimEnd('/') + "/negozio/arrivi"

private fun MainActivity.whiteDock(): LinearLayout {
    val d = ui.col()
    d.setBackgroundColor(Color.WHITE)
    d.elevation = ui.dpf(10f)
    d.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(14))
    return d
}

/** A grey label over a part of the page, with something on the right (e.g. «5 posti al giorno»). */
private fun MainActivity.label(s: String, right: String? = null, rightColor: Int = C.TEAL): View {
    val r = ui.row()
    r.addView(ui.text(s, 13f, C.MUTED, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
    if (right != null) r.addView(ui.text(right, 13f, rightColor, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
    r.setPadding(ui.dp(2), 0, ui.dp(2), 0)
    return r
}

/** A white rounded card with a soft shadow (the cards of the new pages). */
private fun MainActivity.panel(radius: Int = 16): LinearLayout = ui.col().apply {
    background = ui.bg(C.CARD, radius)
    elevation = ui.dpf(1.5f)
}

/** The chip of the store an order is for, only when it is not this store (the BMS orders at SAN FILIPPO). */
private fun MainActivity.storeChip(o: AOrder, home: Int): View? =
    if (o.entityCode < 0 || o.entityCode == home) null
    else ui.chip(o.store.ifEmpty { "${o.entityCode}" }, C.VIOLET_INK, C.VIOLET_SOFT, 11f)

private fun MainActivity.storeName(o: AOrder) = o.store.ifEmpty { store }

/** «COLZANI» with the typed letters underlined in green. */
private fun marked(name: String, q: String): CharSequence {
    val r = Dock.hit(name, q) ?: return name
    return SpannableString(name).apply {
        setSpan(ForegroundColorSpan(C.TEAL), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(UnderlineSpan(), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

private fun MainActivity.ordersSub(g: DockGroup): String = listOfNotNull(
    if (g.orders.size == 1) g.orders[0].orderNo?.let { "Ordine $it" } ?: "1 ordine" else "${g.orders.size} ordini",
    g.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" },
).joinToString(" · ")

private fun onText(field: EditText, f: (String) -> Unit) = field.addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun afterTextChanged(s: Editable?) { f(s?.toString().orEmpty()) }
})

/** One line of a drop-down list. `add` = «+ Nuovo fornitore «SAI»» (the typed text as it is). */
internal class DropRow(val name: String, val sub: String? = null, val tag: View? = null, val add: Boolean = false, val pick: Any? = null)

/** The supplier names of the full list that fit (for the plain «Fornitore» fields). */
internal fun MainActivity.supplierRows(all: List<String>, q: String): List<DropRow> {
    if (Dock.norm(q).length < 1) return emptyList()
    val rows = Dock.suggest(all, q, 8).map { DropRow(it) }
    return if (q.trim().length >= 2 && !Dock.isExact(all, q)) rows + DropRow(q.trim().uppercase(), add = true) else rows
}

/**
 * A field with its drop-down list right under it (2026-12-26: «我需要的是那种下拉框！比如输入SAI，下面的下拉框会显示对应的供应商列表！
 * 而不是现在这样平铺开来»): a white card with a shadow, one name per line, the typed letters underlined. A tap puts the
 * name in the field and closes the list. Returns the field (rounded, icon on the left, ✕ to clear) with the list.
 */
internal fun MainActivity.dropField(field: EditText, icon: Icons.Spec, showOnFocus: Boolean = false, rows: (String) -> List<DropRow>,
                                    onPick: (DropRow) -> Unit = {}): LinearLayout {
    val wrap = ui.col()
    val box = FrameLayout(this)
    fun frame(on: Boolean) { box.background = ui.bg(C.CARD, 14, if (on) C.TEAL else C.LINE2, if (on) 2 else 1) }
    frame(false)
    box.addView(ui.icon(icon, C.MUTED, 20, 2.1f),
        FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = ui.dp(14) })
    field.apply {
        setHintTextColor(C.FAINT); setTextColor(C.INK); textSize = 17f; background = null; setSingleLine()
        if (inputType == InputType.TYPE_CLASS_TEXT || inputType == 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_DONE
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setPadding(0, 0, 0, 0)
    }
    box.addView(field, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
        marginStart = ui.dp(46); marginEnd = ui.dp(44)
    })
    val clear = ui.icon(Icons.CLOSE, C.FAINT, 36, 2.2f).apply {
        setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10)); contentDescription = "Cancella"
        visibility = if (field.text.isEmpty()) View.GONE else View.VISIBLE
    }
    ui.tap(clear, 999) { field.setText(""); field.requestFocus(); showKeyboard(field) }
    box.addView(clear, FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(6) })
    box.setOnClickListener { field.requestFocus(); showKeyboard(field) }
    wrap.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(52)))

    val list = panel(14)
    list.elevation = ui.dpf(10f)
    list.visibility = View.GONE
    wrap.addView(list, ui.lp(top = 6).apply { setMargins(ui.dp(1), ui.dp(6), ui.dp(1), ui.dp(4)) })
    var picking = false
    fun paint(q: String) {
        list.removeAllViews()
        val rs = if (!field.hasFocus() || (q.isBlank() && !showOnFocus)) emptyList() else rows(q)
        for ((k, r) in rs.withIndex()) {
            val row = ui.row()
            row.minimumHeight = ui.dp(if (r.sub != null) 58 else 50)
            row.setPadding(ui.dp(14), ui.dp(8), ui.dp(12), ui.dp(8))
            if (k > 0) list.addView(ui.divider())
            if (r.add) {
                row.addView(ui.text("+ " + (if (icon == Icons.USER) "Usa «${r.name}»" else "Nuovo fornitore «${r.name}»"), 15f, C.TEAL, ui.bold).oneLine())
            } else {
                val t = ui.col()
                t.addView(ui.text(marked(r.name, q), 16f, C.INK, ui.bold).oneLine())
                r.sub?.let { t.addView(ui.text(it, 12.5f, C.MUTED).oneLine(), ui.lp(top = 1)) }
                row.addView(t, ui.lp(w = 0, weight = 1f))
                r.tag?.let { row.addView(it, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8)) }
            }
            row.contentDescription = r.name
            ui.tap(row, 12) {
                row.haptic()
                picking = true
                field.setText(r.name); field.setSelection(r.name.length)
                picking = false
                list.visibility = View.GONE
                hideKeyboard(field)
                onPick(r)
            }
            list.addView(row)
        }
        list.visibility = if (list.childCount == 0) View.GONE else View.VISIBLE
    }
    onText(field) { if (!picking) paint(it); clear.visibility = if (it.isEmpty()) View.GONE else View.VISIBLE }
    field.setOnFocusChangeListener { _, on -> frame(on); if (on) paint(field.text.toString()) else list.visibility = View.GONE }
    return wrap
}

/** A − 0 + counter in a small white card (2026-12-26: starts at 0, «不用填数字»); a tap on the number lets you type it. */
private fun MainActivity.counter(title: String, max: Int, get: () -> Int, set: (Int) -> Unit): View {
    val c = panel(16)
    c.setPadding(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10))
    c.addView(ui.text(title, 13f, C.MUTED, ui.bold))
    val r = ui.row()
    val num = ui.text("", 24f, C.INK, ui.bold).apply { gravity = Gravity.CENTER; includeFontPadding = false }
    fun show() { val v = get(); num.text = "$v"; num.setTextColor(if (v == 0) 0xFFB7BECA.toInt() else C.INK) }
    fun key(spec: Icons.Spec, d: Int): View {
        val f = FrameLayout(this)
        f.background = ui.bg(0xFFF1F3F6.toInt(), 12)
        f.addView(ui.icon(spec, C.SLATE, 18, 2.4f), FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER))
        f.contentDescription = (if (d > 0) "Aggiungi " else "Togli ") + title.lowercase()
        ui.tap(f, 12) { val v = (get() + d).coerceIn(0, max); if (v != get()) { f.haptic(); set(v); show() } }
        return f
    }
    r.addView(key(Icons.MINUS, -1), ui.fixed(40, 40))
    r.addView(num, ui.lp(w = 0, weight = 1f))
    r.addView(key(Icons.PLUS, 1), ui.fixed(40, 40))
    ui.tap(num, 10) {
        val f = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText(if (get() > 0) "${get()}" else ""); textSize = 22f; gravity = Gravity.CENTER
            hint = "0"; background = ui.bg(C.CARD, 14, C.LINE2); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
        }
        ui.form(title, null, null, f, "OK", C.TEAL, null, keyboard = true) {
            set((f.text.toString().toIntOrNull() ?: 0).coerceIn(0, max)); show(); true
        }
        main.postDelayed({ f.requestFocus(); showKeyboard(f) }, 200)
    }
    c.addView(r, ui.lp(top = 6))
    show()
    return c
}

/** Two counters side by side: Colli · Bancali. */
private fun MainActivity.colliBancali(colli: () -> Int, setColli: (Int) -> Unit, pallets: () -> Int, setPallets: (Int) -> Unit): View {
    val r = ui.row(Gravity.TOP)
    r.addView(counter("Colli", 999, colli, setColli), ui.lp(w = 0, weight = 1f))
    r.addView(counter("Bancali", 33, pallets, setPallets), ui.lp(w = 0, weight = 1f, start = 10))
    return r
}

/** A white pill with three choices (Tutto · Manca · Respinto); the chosen one filled. */
private fun MainActivity.segPill(labels: List<String>, chosen: Int, colors: List<Int>, onPick: (Int) -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(C.CARD, 14)
    r.elevation = ui.dpf(1.5f)
    r.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
    val views = ArrayList<android.widget.TextView>()
    fun paint(on: Int) {
        for ((k, v) in views.withIndex()) {
            v.background = if (k == on) ui.bg(colors[k], 11) else null
            v.setTextColor(if (k == on) Color.WHITE else C.SLATE)
            v.text = (if (k == on) "✓ " else "") + labels[k]
        }
    }
    for ((k, l) in labels.withIndex()) {
        val t = ui.text(l, 15f, C.SLATE, ui.bold).apply { gravity = Gravity.CENTER; minHeight = ui.dp(44) }
        views += t
        ui.tap(t, 11) { t.haptic(); paint(k); onPick(k) }
        r.addView(t, ui.lp(w = 0, weight = 1f, start = if (k == 0) 0 else 4))
    }
    paint(chosen)
    return r
}

/** Initials in a rounded square (the supplier). */
private fun MainActivity.avatar(name: String, fg: Int = C.TEAL, fill: Int = 0xFFE3F1EF.toInt()): View {
    val ini = Dock.norm(name).split(' ').filter { it.isNotEmpty() }.let { w -> if (w.size >= 2 && w[0].length <= 2) w[0].take(1) + w[1].take(1) else w.firstOrNull()?.take(2) ?: "?" }
    return ui.text(ini, 14f, fg, ui.bold).apply { gravity = Gravity.CENTER; background = ui.bg(fill, 12) }
}

/** Loads «Ordini e arrivi» if needed, then runs `then` with it (or shows why not). */
private fun MainActivity.withArrivals(then: (ArrivalsView) -> Unit) {
    arrivals?.let { if (System.currentTimeMillis() - arrivalsAt < 60_000) return then(it) }
    val wait = ui.busy("Caricamento degli ordini…")
    io.execute {
        val r = runCatching { api.fetchArrivals() }
        main.post {
            wait.close()
            val v = r.getOrNull()
            if (v == null) {
                val e = r.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                run { ui.notice("Ordini non disponibili", dockFail(e)); return@post }
            }
            arrivals = v
            arrivalsAt = System.currentTimeMillis()
            then(v)
        }
    }
}

// ---------------------------------------------------------------- the two buttons (Oggi, Ordini)
/** «Prenota scarico» · «Merce arrivata»: the first thing on Oggi and on Ordini. */
internal fun MainActivity.dockButtons(): View {
    val r = ui.row(Gravity.TOP)
    fun big(icon: Icons.Spec, title: String, sub: String, fill: Int, onTap: () -> Unit): View {
        val c = ui.col()
        c.background = ui.bg(fill, 22)
        c.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        c.minimumHeight = ui.dp(112)
        c.addView(ui.iconBadge(icon, 0x33FFFFFF, Color.WHITE, 40, 22, 2.4f), ui.fixed(40, 40))
        c.addView(View(this), ui.lp(h = 0, weight = 1f))
        c.addView(ui.text(title, 17f, Color.WHITE, ui.bold).lines(2), ui.lp(top = 10))
        c.addView(ui.text(sub, 12f, 0xD9FFFFFF.toInt()).oneLine(), ui.lp(top = 1))
        c.contentDescription = title
        ui.tap(c, 22, onDark = true) { c.haptic(); onTap() }
        return c
    }
    r.addView(big(Icons.CALENDAR, "Prenota scarico", "Un fornitore chiama", C.TEAL) { showBookSearch() }, ui.lp(w = 0, weight = 1f))
    r.addView(big(Icons.CAMERA, "Merce arrivata", "Fotografa la bolla", C.GREEN) { showReceivePick() }, ui.lp(w = 0, weight = 1f, start = 10))
    return r
}

/** One supplier (one or more orders) in a list: initials · name · what · a trailing icon or chip. */
private fun MainActivity.groupRow(g: DockGroup, home: Int, trail: View?, sub: String, onTap: () -> Unit): View {
    val c = panel(16)
    c.setPadding(ui.dp(12), ui.dp(11), ui.dp(12), ui.dp(11))
    val r = ui.row()
    r.addView(avatar(g.supplier), ui.fixed(40, 40))
    val t = ui.col()
    t.addView(ui.text(g.supplier, 16f, C.INK, ui.bold).oneLine())
    val sr = ui.row()
    g.orders.firstNotNullOfOrNull { storeChip(it, home) }?.let { sr.addView(it, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT)); sr.addView(View(this), ui.fixed(6, 1)) }
    sr.addView(ui.text(sub, 13f, C.MUTED).oneLine(), ui.lp(w = 0, weight = 1f))
    t.addView(sr, ui.lp(top = 2))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    if (trail != null) r.addView(trail, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    c.addView(r)
    c.contentDescription = g.supplier
    ui.tap(c, 16) { c.haptic(); onTap() }
    return c
}

/** «Arrivano oggi» on Oggi: the trucks booked for today (and the orders expected today without a booking), in one card. */
internal fun MainActivity.arrivingToday(body: LinearLayout, av: ArrivalsView) {
    val today = av.arrivingToday
    if (today.isEmpty()) return
    val gs = Dock.groups(today)
    body.addView(ui.caption("Arrivano oggi").apply { textSize = 11.5f; setPadding(ui.dp(4), 0, 0, 0) }, ui.lp(top = 18))
    val card = ui.box(14)
    for ((k, g) in gs.take(5).withIndex()) {
        if (k > 0) card.addView(ui.divider(64))
        val b = g.booking
        val r = ui.row()
        r.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        r.addView(ui.initials(g.supplier, C.GREEN, C.CARD, 40).apply { (this as android.widget.TextView).textSize = 13f })
        val t = ui.col()
        t.addView(ui.text(g.supplier, 15.5f, C.INK, ui.bold).oneLine())
        val sub = listOfNotNull(g.orders.firstNotNullOfOrNull { o -> if (o.entityCode >= 0 && o.entityCode != av.home) o.store else null },
            b?.pallets?.takeIf { it > 0 }?.let { "$it " + if (it == 1) "bancale" else "bancali" }, g.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }).joinToString(" · ")
        if (sub.isNotEmpty()) t.addView(ui.text(sub, 12.5f, C.MUTED).oneLine(), ui.lp(top = 2))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        r.addView(if (b != null) ui.status("Prenotato", 1) else ui.status("Da prenotare", 2), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
        r.contentDescription = g.supplier
        ui.tap(r, 0) { r.haptic(); if (b != null) receiveGroup(g) else showBookDay(g.supplier, g.orders) }
        card.addView(r)
    }
    body.addView(card, ui.lp(top = 8))
}

/** The tag on the right of a supplier in the drop-down: to book (amber) or the day it is booked (green). */
private fun MainActivity.bookTag(g: DockGroup): View {
    val b = g.booking
    return when {
        g.toBook > 0 -> ui.chip("Da prenotare", C.AMBER_INK, C.AMBER_SOFT, 11f)
        b != null -> ui.chip(Arrivals.day(b.date), C.GREEN_INK, C.GREEN_SOFT, 11f)
        else -> ui.chip("Prenotato", C.GREEN_INK, C.GREEN_SOFT, 11f)
    }
}

private fun MainActivity.pickRows(av: ArrivalsView, groups: List<DockGroup>, q: String, tag: (DockGroup) -> View?): List<DropRow> {
    val rows = Dock.picks(groups, av.suppliers, q).map { p ->
        val g = p.group
        if (g != null) DropRow(g.supplier, listOfNotNull(storeChip(g.orders[0], av.home)?.let { g.orders[0].store }, ordersSub(g)).joinToString(" · "), tag(g), pick = g)
        else DropRow(p.name, "Nessun ordine aperto", pick = p.name)
    }
    val exact = rows.any { Dock.norm(it.name) == Dock.norm(q) }
    return if (q.trim().length >= 2 && !exact) rows + DropRow(q.trim().uppercase(), add = true) else rows
}

// ---------------------------------------------------------------- Prenota scarico
internal fun MainActivity.showBookSearch(typed: String = "") = withArrivals { av ->
    if (typed.isNotBlank()) showBook(av, null, emptyList(), typed) else showBookList(av)
}

/**
 * The first page of «Prenota scarico» (2026-12-26 «预约卸货的页面也是一样的要改»), like «Merce arrivata»: the search field
 * with its drop-down, then the orders still to book as an agenda (Previsti oggi · In ritardo · Prossimi giorni · Senza data)
 * and the ones already booked (to move or cancel). A tap opens the booking page of that supplier.
 */
private fun MainActivity.showBookList(av: ArrivalsView) {
    val groups = Dock.singles(av.open)
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val field = EditText(this).apply { hint = "Cerca fornitore" }
    fun leave() { hideKeyboard(field); render() }
    fun open(g: DockGroup) { hideKeyboard(field); showBookDay(g.supplier, g.orders) }
    root.addView(header("Prenota scarico", null, C.MUTED) { leave() })
    val body = ui.col()
    body.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(24))
    body.addView(dropField(field, Icons.SEARCH, rows = { q -> pickRows(av, groups, q) { bookTag(it) } }) { r ->
        when (val p = r.pick) {
            is DockGroup -> open(p)
            else -> { hideKeyboard(field); showBook(av, r.name, emptyList()) }
        }
    }, ui.lp(top = 4))
    fun card(title: String, n: Int, titleColor: Int, rows: List<View>) {
        if (rows.isEmpty()) return
        body.addView(label(title, "$n", titleColor), ui.lp(top = 18))
        val c = panel(16)
        for ((k, v) in rows.withIndex()) {
            if (k > 0) c.addView(View(this).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { marginStart = ui.dp(74) })
            c.addView(v)
        }
        body.addView(c, ui.lp(top = 8))
    }
    val toBook = groups.filter { it.toBook > 0 }
    val titles = mapOf(Dock.Part.TODAY to "Da prenotare · previsti oggi", Dock.Part.LATE to "Da prenotare · in ritardo",
        Dock.Part.NEXT to "Da prenotare · prossimi giorni", Dock.Part.NONE to "Da prenotare · senza data")
    for ((part, gs) in Dock.receiveParts(toBook, emptySet(), av.today))
        card(titles.getValue(part), gs.size, if (part == Dock.Part.LATE) C.RED_INK else C.MUTED, gs.map { g -> agendaRow(g, part, av.home, register = false) { open(g) } })
    val booked = groups.filter { it.toBook == 0 && it.booking != null }.sortedBy { it.booking?.date }
    card("Già prenotati", booked.size, C.MUTED, booked.map { g -> agendaRow(g, Dock.Part.NEXT, av.home, register = false, booked = true) { open(g) } })
    if (groups.isEmpty()) body.addView(ui.text("Nessun ordine da prenotare: scrivi il nome del fornitore", 14f, C.MUTED), ui.lp(top = 20))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    showFull(root, dark = false) { leave() }
}

internal fun MainActivity.showBookDay(supplier: String, orders: List<AOrder>) = withArrivals { av ->
    // the orders as they are now (the list may have been loaded before a booking)
    val fresh = orders.map { o -> av.open.firstOrNull { it.id == o.id } ?: o }
    // one order per booking: several of the same supplier → which one first
    if (fresh.size <= 1) return@withArrivals showBook(av, supplier, fresh)
    ui.choose(supplier, "Quale ordine prenoti?", null, fresh.map { o ->
        Opt(listOfNotNull(o.orderNo?.let { "Ordine $it" } ?: "Ordine", if (o.entityCode != av.home && o.entityCode >= 0) o.store else null).joinToString(" · "),
            listOfNotNull(o.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }, o.booking?.let { "Prenotato " + Arrivals.bookingText(it) } ?: "Da prenotare").joinToString(" · "),
            icon = Icons.CALENDAR, tone = C.TEAL, soft = 0xFFE3F1EF.toInt()) { showBook(av, supplier, listOf(o)) }
    })
}

/**
 * One page: «Fornitore» → «Giorno» → «Colli · Bancali» → «Prenota». `supplier` null = the field with its drop-down,
 * the keyboard up. `orders` empty with a supplier = one without an order here (an order is added first).
 */
private fun MainActivity.showBook(av: ArrivalsView, supplier0: String?, orders0: List<AOrder>, typed: String = "") {
    val home = av.home
    val dock = av.dock
    val groups = Dock.singles(av.open)
    var supplier = supplier0
    var orders = orders0
    val ticked = orders.map { it.id }.toMutableSet()
    var forStore = home
    var pick: CalDay? = null
    var days: List<CalDay> = emptyList()
    var colli = orders.mapNotNull { it.booking?.parcels }.maxOrNull() ?: 0
    var pallets = orders.mapNotNull { it.booking?.pallets }.maxOrNull() ?: 0

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val field = EditText(this).apply { hint = "Chi sta chiamando?"; setText(typed) }
    fun leave() { hideKeyboard(field); render() }
    root.addView(header("Prenota scarico", null, C.MUTED) { leave() })
    val body = ui.col()
    body.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(24))
    val supSlot = ui.col()
    val bookedSlot = ui.col()
    val dayHead = ui.col()
    val strip = ui.row(Gravity.TOP)
    val stripScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(strip) }
    body.addView(label("Fornitore"), ui.lp(top = 4))
    body.addView(supSlot, ui.lp(top = 8))
    body.addView(bookedSlot)
    body.addView(dayHead, ui.lp(top = 18))
    body.addView(stripScroll, ui.lp(top = 8))
    body.addView(label("Se il fornitore lo dice"), ui.lp(top = 18))
    body.addView(colliBancali({ colli }, { colli = it }, { pallets }, { pallets = it }), ui.lp(top = 8))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    val bar = whiteDock()
    root.addView(bar)

    lateinit var paintAll: () -> Unit
    fun wasBooked() = orders.firstOrNull { it.booking != null }
    lateinit var book: () -> Unit

    fun paintBar() {
        bar.removeAllViews()
        val p = pick
        val moving = wasBooked() != null
        val label = when {
            supplier == null -> "Scegli il fornitore"
            p == null -> if (moving) "Scegli il nuovo giorno" else "Scegli il giorno"
            else -> (if (moving) "Sposta a " else "Prenota ") + Arrivals.longDay(p.date).substringBeforeLast(' ')
        }
        bar.addView(ui.primary(label, C.TEAL, supplier != null && p != null, Icons.CHECK,
            whyDisabled = { toast(if (supplier == null) "Scrivi il fornitore" else "Tocca un giorno") }) { book() })
    }

    fun paintSupplier() {
        supSlot.removeAllViews()
        val s = supplier
        if (s == null) {
            supSlot.addView(dropField(field, Icons.TRUCK, showOnFocus = true, rows = { q -> pickRows(av, groups, q) { bookTag(it) } }) { r ->
                when (val p = r.pick) {
                    is DockGroup -> { supplier = p.supplier; orders = p.orders }
                    else -> { supplier = r.name; orders = emptyList() }
                }
                ticked.clear(); ticked += orders.map { it.id }
                colli = orders.mapNotNull { it.booking?.parcels }.maxOrNull() ?: 0
                pallets = orders.mapNotNull { it.booking?.pallets }.maxOrNull() ?: 0
                paintAll()
            })
            return
        }
        val c = panel(16)
        c.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(if (orders.size > 1 || (orders.isEmpty() && dock.size > 1)) 4 else 12))
        val r = ui.row()
        r.addView(avatar(s), ui.fixed(42, 42))
        val t = ui.col()
        t.addView(ui.text(s, 17f, C.INK, ui.bold).oneLine())
        val sub = when {
            orders.isEmpty() -> "Nessun ordine in elenco: lo aggiungo"
            orders.size == 1 -> listOfNotNull(orders[0].orderNo?.let { "Ordine $it" }, storeChip(orders[0], home)?.let { orders[0].store },
                orders[0].boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }).joinToString(" · ").ifEmpty { "1 ordine" }
            else -> "${orders.size} ordini · stesso camion"
        }
        t.addView(ui.text(sub, 12.5f, C.MUTED).oneLine(), ui.lp(top = 1))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        val change = ui.text("Cambia", 14f, C.TEAL, ui.bold).apply { setPadding(ui.dp(8), ui.dp(8), ui.dp(4), ui.dp(8)) }
        ui.tap(change, 10) { supplier = null; orders = emptyList(); field.setText(""); paintAll(); main.postDelayed({ field.requestFocus(); showKeyboard(field) }, 150) }
        r.addView(change, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
        c.addView(r)
        if (orders.size > 1) for (o in orders) {
            val or = ui.row()
            or.minimumHeight = ui.dp(46)
            c.addView(ui.divider(), ui.lp(top = if (o === orders[0]) 10 else 0))
            or.addView(ui.checkbox(o.id in ticked, 22), ui.fixed(22, 22))
            or.addView(ui.text(o.orderNo?.let { "Ordine $it" } ?: "Ordine", 15f, C.INK, ui.medium).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 10))
            storeChip(o, home)?.let { or.addView(it, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8)) }
            or.addView(View(this), ui.lp(w = 0, weight = 1f))
            or.addView(ui.text(listOfNotNull(o.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }).joinToString(), 12.5f, C.MUTED))
            ui.tap(or, 10) { if (o.id in ticked) { if (ticked.size > 1) ticked -= o.id } else ticked += o.id; paintSupplier() }
            c.addView(or)
        }
        if (orders.isEmpty() && dock.size > 1) {
            c.addView(ui.divider(), ui.lp(top = 10))
            val pr = ui.row()
            pr.minimumHeight = ui.dp(50)
            pr.addView(ui.text("Per", 14f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
            for ((code, name) in dock) pr.addView(ui.choice(name, code == forStore, C.TEAL) { forStore = code; paintSupplier() }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
            c.addView(pr)
        }
        supSlot.addView(c)
    }

    fun cancelBooking() {
        val o = wasBooked() ?: return
        val b = o.booking!!
        ui.ask("Annullare la prenotazione?", "${supplier.orEmpty()} · " + Arrivals.bookingText(b) + "\nIl posto torna libero" +
            (if (orders.count { it.booking != null } > 1) " (vale per tutti gli ordini dello stesso camion)." else ".") + " Gli ordini restano in elenco.",
            "Annulla prenotazione", C.RED, Icons.BAN, "Indietro") {
            val wait = ui.busy("Annullamento…")
            io.execute {
                val r = runCatching { api.cancelArrivalBooking(o.id) }
                main.post {
                    wait.close()
                    if (r.isFailure) { ui.notice("Non annullato", dockFail(r.exceptionOrNull())); return@post }
                    toast("Prenotazione annullata: ${supplier.orEmpty()}")
                    arrivalsAt = 0
                    loadArrivals(force = true)
                    render()
                }
            }
        }
    }

    fun paintBooked() {
        bookedSlot.removeAllViews()
        val b = wasBooked()?.booking ?: return
        val c = ui.row()
        c.background = ui.bg(0xFFECFDF5.toInt(), 14, 0xFFBCEBD6.toInt())
        c.setPadding(ui.dp(12), ui.dp(10), ui.dp(6), ui.dp(10))
        c.addView(ui.icon(Icons.CALENDAR, C.GREEN, 20, 2.2f), ui.fixed(20, 20))
        val t = ui.col()
        t.addView(ui.text("Prenotato " + Arrivals.bookingText(b), 14f, C.GREEN_INK, ui.bold).oneLine())
        t.addView(ui.text(listOfNotNull(b.code.takeIf { it.isNotEmpty() }?.let { "Codice $it" }, b.pallets.takeIf { it > 0 }?.let { "$it bancali" }).joinToString(" · "), 12.5f, 0xFF3F7F66.toInt()).oneLine(), ui.lp(top = 1))
        c.addView(t, ui.lp(w = 0, weight = 1f, start = 10))
        val x = ui.text("Annulla", 14f, C.RED_INK, ui.bold).apply { setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10)); contentDescription = "Annulla prenotazione" }
        ui.tap(x, 10) { cancelBooking() }
        c.addView(x, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
        bookedSlot.addView(c, ui.lp(top = 10))
    }

    fun paintDays() {
        dayHead.removeAllViews()
        val cap = days.firstNotNullOfOrNull { Dock.places(it) }?.second ?: 5
        dayHead.addView(label(if (wasBooked() != null) "Sposta a un altro giorno" else "Giorno", "$cap posti al giorno"))
        strip.removeAllViews()
        if (days.isEmpty()) { strip.addView(ui.text("Caricamento del calendario…", 14f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT)); return }
        val quick = Dock.quickDays(days).toMutableList()
        pick?.let { d -> if (quick.none { it.date == d.date }) quick += d }           // a day chosen in «Altro giorno»
        val booked = wasBooked()?.booking?.date
        for (d in quick) {
            val (free, capacity) = Dock.places(d) ?: continue
            val on = pick?.date == d.date
            val here = booked == d.date
            val full = free == 0 && !here
            val c = ui.col()
            c.gravity = Gravity.CENTER_HORIZONTAL
            c.setPadding(0, ui.dp(8), 0, ui.dp(9))
            c.background = when {
                on -> ui.bg(C.TEAL, 14)
                full -> ui.bg(0xFFF1F3F6.toInt(), 14)
                here -> ui.bg(C.CARD, 14, C.GREEN, 2)
                else -> ui.bg(C.CARD, 14)
            }
            if (!on && !full) c.elevation = ui.dpf(1.5f)
            val date = LocalDate.parse(d.date)
            val wd = listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")[date.dayOfWeek.value - 1]
            val fgMain = when { on -> Color.WHITE; full -> 0xFFA3ABB9.toInt(); else -> C.INK }
            val fgSub = when { on -> 0xD9FFFFFF.toInt(); full -> C.RED_INK; here -> C.GREEN_INK; else -> C.MUTED }
            c.addView(ui.text(wd.uppercase(), 11f, if (on) 0xD9FFFFFF.toInt() else if (full) 0xFFA3ABB9.toInt() else C.MUTED, ui.bold).apply { gravity = Gravity.CENTER })
            c.addView(ui.text("${date.dayOfMonth}", 22f, fgMain, ui.bold).apply { gravity = Gravity.CENTER; includeFontPadding = false }, ui.lp(top = 2))
            val dots = ui.row(Gravity.CENTER)
            val taken = capacity - free
            for (k in 0 until capacity.coerceAtMost(8)) dots.addView(View(this).apply {
                background = ui.circle(when { k < taken && on -> Color.WHITE; k < taken -> C.TEAL; on -> 0x59FFFFFF; else -> 0xFFD9DEE6.toInt() })
            }, LinearLayout.LayoutParams(ui.dp(5), ui.dp(5)).apply { setMargins(ui.dp(1), 0, ui.dp(1), 0) })
            c.addView(dots, ui.lp(top = 6))
            c.addView(ui.text(when { here && !on -> "Ora qui"; full -> "Pieno"; else -> "$free liberi" }, 11f, fgSub, if (here) ui.bold else null).apply { gravity = Gravity.CENTER }, ui.lp(top = 5))
            c.contentDescription = Arrivals.longDay(d.date) + ", " + if (full) "pieno" else "$free posti liberi"
            if (!full && !here) ui.tap(c, 14) { c.haptic(); pick = d; paintDays(); paintBar() }
            strip.addView(c, LinearLayout.LayoutParams(ui.dp(60), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(8); bottomMargin = ui.dp(4) })
        }
        val more = ui.col()
        more.gravity = Gravity.CENTER
        more.background = ui.bg(C.CARD, 14)
        more.elevation = ui.dpf(1.5f)
        more.addView(ui.icon(Icons.CALENDAR, C.TEAL, 20, 2.2f), ui.fixed(20, 20))
        more.addView(ui.text("Altro\ngiorno", 11f, C.TEAL, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
        more.contentDescription = "Altro giorno"
        ui.tap(more, 14) {
            val s = Sheet(ui, "Altro giorno", "Tocca un giorno con posti liberi")
            val cal = MonthCalendar(this, days, pick?.date ?: booked) { date -> days.firstOrNull { it.date == date }?.let { pick = it } }
            s.body.addView(cal.view)
            s.buttons("Scegli", C.TEAL, Icons.CHECK, "Annulla") { s.close(); paintDays(); paintBar() }
            s.show()
        }
        strip.addView(more, LinearLayout.LayoutParams(ui.dp(60), ui.dp(96)).apply { bottomMargin = ui.dp(4) })
    }

    paintAll = { paintSupplier(); paintBooked(); paintDays(); paintBar() }

    book = fun() {
        val d = pick ?: return
        val s = supplier ?: return
        val wait = ui.busy("Prenotazione…")
        io.execute {
            val r = runCatching {
                val ids = if (orders.isEmpty()) listOf(api.addManualOrder(s, "", "Prenotato al telefono", forStore.takeIf { it != home && it >= 0 }))
                else orders.filter { it.id in ticked }.map { it.id }
                api.bookArrival(ids.first(), d.date, "day", pallets, ids.drop(1), colli) to ids
            }
            main.post {
                wait.close()
                val v = r.getOrNull()
                if (v == null) { ui.notice("Non prenotato", dockFail(r.exceptionOrNull())); return@post }
                arrivalsAt = 0
                loadArrivals(force = true)
                val booked = orders.filter { it.id in v.second }
                val slot = d.slots.first().let { CalSlot("day", it.time, d.slots.last().endTime, 0, 0) }
                showBooked(s, d.date, slot, v.first, pallets, booked.ifEmpty { null }?.let { bs ->
                    bs.joinToString(" e ") { o -> (o.orderNo ?: "") + (storeChip(o, home)?.let { " (${o.store})" } ?: "") }.trim()
                })
            }
        }
    }

    paintAll()
    showFull(root, dark = false) { leave() }
    if (supplier == null) main.postDelayed({ field.requestFocus(); field.setSelection(field.text.length); showKeyboard(field) }, 200)
    io.execute {
        val r = runCatching { api.fetchCalendar() }
        main.post {
            if (!fullScreen) return@post
            val v = r.getOrNull()
            if (v == null) {
                strip.removeAllViews()
                strip.addView(ui.text(dockFail(r.exceptionOrNull()), 14f, C.RED_INK))
                return@post
            }
            days = v
            if (TestHook.open == "pick") { TestHook.open = null; pick = Dock.quickDays(v).drop(1).firstOrNull { (Dock.places(it)?.first ?: 0) > 0 } }
            paintDays(); paintBar()
        }
    }
}

// ---------------------------------------------------------------- Prenotato: read it to the supplier
internal fun MainActivity.showBooked(supplier: String, date: String, slot: CalSlot, code: String, pallets: Int, orders: String?) {
    // 2026-12-27 (the design the store chose): the white cards of the order pages — the tick and the code, the supplier
    // with Giorno · Orario · Bancali, then what to say on the phone (only the day and the hours: «Il codice è …» not needed)
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header("Prenota scarico", supplier, C.MUTED) { render() })
    val body = ui.col()
    body.setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(20))
    val top = ui.box(14)
    top.gravity = Gravity.CENTER_HORIZONTAL
    top.setPadding(ui.dp(16), ui.dp(20), ui.dp(16), ui.dp(18))
    top.addView(ui.iconBadge(Icons.CHECK, C.GREEN_SOFT, C.GREEN, 60, 32, 3f).also { Motion.pop(it, 180) }, ui.fixed(60, 60))
    top.addView(ui.text("Prenotato", 21f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 10))
    if (code.isNotEmpty()) {
        top.addView(ui.caption("Codice prenotazione").apply { textSize = 11.5f; gravity = Gravity.CENTER }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 16))
        top.addView(ui.text(code, 34f, C.INK, ui.mono).apply { gravity = Gravity.CENTER; letterSpacing = 0.06f }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 2))
    }
    body.addView(top)
    val card = ui.box(14)
    val r = ui.row()
    r.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
    r.addView(ui.initials(supplier, C.GREEN, C.CARD, 48).apply { (this as android.widget.TextView).textSize = 15f })
    val t = ui.col()
    t.addView(ui.text(supplier, 16f, C.INK, ui.bold).oneLine())
    orders?.takeIf { it.isNotBlank() }?.let { t.addView(ui.text("Ordine $it", 12.5f, C.MUTED).oneLine(), ui.lp(top = 2)) }
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    card.addView(r)
    card.addView(ui.divider())
    val dd = LocalDate.parse(date)
    card.addView(ui.strip(listOf(Cell("Giorno", Arrivals.day(date).substringBefore(' '), "${dd.dayOfMonth}/${dd.monthValue}"),
        Cell("Orario", listOf(slot.time, slot.endTime).joinToString("–") { it.removeSuffix(":00").trimStart('0').ifEmpty { "0" } }),
        Cell("Bancali", if (pallets > 0) "$pallets" else "—"))))
    body.addView(card, ui.lp(top = 10))
    val say = "«Va bene " + Arrivals.longDay(date).substringBefore(' ') + " ${dd.dayOfMonth}, " + Dock.sayHours(slot.time, slot.endTime).replace(":00", "") + ".»"
    val sc = ui.box(14)
    sc.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(14))
    sc.addView(ui.caption("Da dire al fornitore").apply { textSize = 11.5f })
    sc.addView(ui.text(say, 15f, C.INK).apply { setLineSpacing(0f, 1.2f) }, ui.lp(top = 6))
    body.addView(sc, ui.lp(top = 10))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    val d = whiteDock()
    val br = ui.row()
    br.addView(ui.outline("Sposta", C.INK) {
        withArrivals { av -> showBookDay(supplier, av.open.filter { Dock.norm(it.supplier) == Dock.norm(supplier) && it.booking?.code == code }.ifEmpty { av.open.filter { Dock.norm(it.supplier) == Dock.norm(supplier) } }) }
    }.apply { minimumHeight = ui.dp(56) }, ui.lp(w = 0, weight = 1f))
    br.addView(ui.primary("Fatto", C.TEAL, true, null) { render() }, ui.lp(w = 0, weight = 2f, start = 10))
    d.addView(br)
    root.addView(d)
    showFull(root, dark = false) { render() }
    beep(Kind.ORDER)
}

/**
 * Month grid (Monday first) of the bookable days, for «Altro giorno»: a day with places is a white tile with «n liberi»;
 * full days are red, weekends, holidays and the past faded. One tap chooses the day (a booking holds the whole day).
 */
internal class MonthCalendar(private val a: MainActivity, private val days: List<CalDay>, start: String?, private val onPick: (String) -> Unit) {
    private val ui = a.ui
    private val byDate = days.associateBy { it.date }
    private val months: List<LocalDate> = days.mapNotNull { runCatching { LocalDate.parse(it.date).withDayOfMonth(1) }.getOrNull() }.distinct()
    private var page = start?.let { s -> months.indexOfFirst { it == LocalDate.parse(s).withDayOfMonth(1) } }?.takeIf { it >= 0 } ?: 0
    private var day: String? = start
    val view: LinearLayout = ui.col()
    private val title = ui.text("", 17f, C.INK, ui.bold)
    private val grid = ui.col()
    private val prev = ui.iconBadge(Icons.BACK, C.CARD, C.INK, 38, 18, 2.4f)
    private val next = ui.iconBadge(Icons.NEXT, C.CARD, C.INK, 38, 18, 2.4f)

    init {
        val h = ui.row()
        prev.contentDescription = "Mese prima"
        next.contentDescription = "Mese dopo"
        ui.tap(prev, 999) { go(-1) }
        ui.tap(next, 999) { go(1) }
        h.addView(prev, ui.fixed(38, 38))
        h.addView(title.apply { gravity = Gravity.CENTER }, ui.lp(w = 0, weight = 1f))
        h.addView(next, ui.fixed(38, 38))
        view.addView(h)
        val wk = ui.row()
        for (w in listOf("L", "M", "M", "G", "V", "S", "D")) wk.addView(ui.text(w, 12f, C.FAINT, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(w = 0, weight = 1f))
        view.addView(wk, ui.lp(top = 10))
        view.addView(grid, ui.lp(top = 4))
        paint()
    }

    private fun go(d: Int) {
        val to = (page + d).coerceIn(0, months.size - 1)
        if (to == page) return
        page = to
        paint()
    }

    private fun paint() {
        val m = months.getOrNull(page) ?: return
        title.text = m.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ITALIAN)).replaceFirstChar { it.uppercase() }
        prev.alpha = if (page > 0) 1f else 0.3f
        next.alpha = if (page < months.size - 1) 1f else 0.3f
        grid.removeAllViews()
        var cell = 0
        var row = ui.row()
        fun push(v: View) {
            row.addView(v, LinearLayout.LayoutParams(0, ui.dp(54), 1f).apply { setMargins(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2)) })
            cell++
            if (cell % 7 == 0) { grid.addView(row); row = ui.row() }
        }
        repeat(m.dayOfWeek.value - 1) { push(View(a)) }
        for (k in 1..m.lengthOfMonth()) {
            val date = m.withDayOfMonth(k).toString()
            val p = Dock.places(byDate[date])
            val open = p != null && p.first > 0
            val sel = date == day
            val c = ui.col()
            c.gravity = Gravity.CENTER
            c.background = when { sel -> ui.bg(C.TEAL, 12); open -> ui.bg(C.CARD, 12, C.LINE2); p != null -> ui.bg(0xFFFFF6F5.toInt(), 12); else -> null }
            c.addView(ui.text("$k", 15f, when { sel -> Color.WHITE; open -> C.INK; else -> C.FAINT }, if (open) ui.bold else null).apply { gravity = Gravity.CENTER; includeFontPadding = false })
            if (p != null) c.addView(ui.text(if (p.first > 0) "${p.first} lib." else "pieno", 9.5f, when { sel -> 0xD9FFFFFF.toInt(); p.first > 0 -> C.MUTED; else -> C.RED_INK }).apply { gravity = Gravity.CENTER }, ui.lp(top = 2))
            if (open) {
                c.contentDescription = Arrivals.longDay(date) + ", ${p!!.first} posti liberi"
                ui.tap(c, 12) { c.haptic(); day = date; onPick(date); paint() }
            }
            push(c)
        }
        while (cell % 7 != 0) push(View(a))
    }
}

// ---------------------------------------------------------------- Merce arrivata: who arrived
/** One line of the «Merce arrivata» list: the day (weekday over the number) · the supplier and its orders · Registra or ›. */
private fun MainActivity.agendaRow(g: DockGroup, part: Dock.Part, home: Int, register: Boolean = part == Dock.Part.TODAY, booked: Boolean = false, onTap: () -> Unit): View {
    val r = ui.row()
    r.minimumHeight = ui.dp(68)
    r.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
    val date = Dock.dayOf(g)
    val tone = if (booked) C.GREEN_INK else when (part) { Dock.Part.TODAY -> C.GREEN_INK; Dock.Part.LATE -> C.RED_INK; Dock.Part.NEXT -> C.INK; Dock.Part.NONE -> C.FAINT }
    val d = ui.col()
    d.gravity = Gravity.CENTER
    val ld = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    d.addView(ui.text(ld?.let { listOf("LUN", "MAR", "MER", "GIO", "VEN", "SAB", "DOM")[it.dayOfWeek.value - 1] } ?: "DATA", 10.5f,
        if (part == Dock.Part.NEXT && !booked) C.MUTED else tone, ui.bold).apply { gravity = Gravity.CENTER; letterSpacing = 0.06f })
    d.addView(ui.text(ld?.dayOfMonth?.toString() ?: "—", 21f, tone, ui.bold).apply { gravity = Gravity.CENTER; includeFontPadding = false }, ui.lp(top = 1))
    r.addView(d, ui.fixed(44, 46))
    r.addView(View(this).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(1, ui.dp(34)).apply { marginStart = ui.dp(6) })
    val t = ui.col()
    t.addView(ui.text(g.supplier, 16f, C.INK, ui.bold).oneLine())
    val sr = ui.row()
    g.orders.firstNotNullOfOrNull { storeChip(it, home) }?.let { sr.addView(it, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT)); sr.addView(View(this), ui.fixed(6, 1)) }
    val sub = listOfNotNull(ordersSub(g), when {
        part == Dock.Part.LATE -> "in ritardo"
        g.booking != null && part != Dock.Part.TODAY && !booked -> "prenotato"
        else -> null
    }).joinToString(" · ")
    sr.addView(ui.text(sub, 13f, C.MUTED).oneLine(), ui.lp(w = 0, weight = 1f))
    t.addView(sr, ui.lp(top = 3))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    if (register) {
        val b = ui.row()
        b.background = ui.bg(C.GREEN, 999)
        b.setPadding(ui.dp(12), ui.dp(7), ui.dp(14), ui.dp(7))
        b.addView(ui.icon(Icons.CAMERA, Color.WHITE, 16, 2.2f), ui.fixed(16, 16))
        b.addView(ui.text("Registra", 13.5f, Color.WHITE, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
        r.addView(b, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    } else r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2.2f), ui.fixed(18, 18, start = 8))
    r.contentDescription = g.supplier
    ui.tap(r, 16) { r.haptic(); onTap() }
    return r
}

internal fun MainActivity.showReceivePick() {
    withArrivals { av ->
        val groups = Dock.groups(av.open)
        val today = Dock.groups(av.arrivingToday.filter { it.booking?.date == av.today })
        val root = ui.col()
        root.setBackgroundColor(C.CANVAS)
        val field = EditText(this).apply { hint = "Cerca fornitore" }
        fun leave() { hideKeyboard(field); render() }
        root.addView(header("Merce arrivata", null, C.MUTED) { leave() })
        val body = ui.col()
        body.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(24))
        body.addView(dropField(field, Icons.SEARCH, rows = { q -> pickRows(av, groups, q) { null } }) { r ->
            when (val p = r.pick) {
                is DockGroup -> receiveGroup(p)
                else -> receiveUnknown(r.name)
            }
        }, ui.lp(top = 4))
        // 2026-12-26 «这个列表我还是不喜欢，很丑»: an agenda — one white card per part (Oggi · In ritardo · Prossimi giorni ·
        // Senza data), one line per supplier with its day on the left; today's lines carry the «Registra» button
        val todayKeys = today.map { Dock.norm(it.supplier) }.toSet()
        val byPart = Dock.receiveParts(groups + today.filter { t -> groups.none { it.supplier == t.supplier } }, todayKeys, av.today)
        for ((part, gs) in byPart) {
            if (gs.isEmpty()) continue
            body.addView(label(part.title, "${gs.size}", if (part == Dock.Part.LATE) C.RED_INK else C.MUTED), ui.lp(top = 18))
            val card = panel(16)
            for ((k, g) in gs.withIndex()) {
                if (k > 0) card.addView(View(this).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { marginStart = ui.dp(74) })
                card.addView(agendaRow(g, part, av.home) { hideKeyboard(field); receiveGroup(g) })
            }
            body.addView(card, ui.lp(top = 8))
        }
        if (groups.isEmpty()) body.addView(ui.text("Nessun ordine in arrivo: scrivi il nome del fornitore", 14f, C.MUTED), ui.lp(top = 20))
        root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
        showFull(root, dark = false) { leave() }
    }
}

/** A supplier tapped: one order = straight to the note; several = which one first. */
private fun MainActivity.receiveGroup(g: DockGroup) {
    if (g.orders.size == 1) return showReceive(g.orders[0], autoCamera = true)
    val home = arrivals?.home ?: -1
    ui.choose(g.supplier, "Quale ordine registri? Poi ti chiedo l'altro", null, g.orders.map { o ->
        Opt(listOfNotNull(o.orderNo?.let { "Ordine $it" } ?: "Ordine", if (o.entityCode != home && o.entityCode >= 0) o.store else null).joinToString(" · "),
            listOfNotNull(o.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }, o.booking?.let { Arrivals.bookingText(it) }).joinToString(" · ").ifEmpty { null },
            icon = Icons.CAMERA, tone = C.GREEN_INK, soft = C.GREEN_SOFT) { showReceive(o, autoCamera = true) }
    })
}

/** A delivery the program does not know: (SAN FILIPPO: for which store), an order is added, then the note. */
private fun MainActivity.receiveUnknown(name: String) {
    val av = arrivals
    val dock = av?.dock.orEmpty()
    val s = name.trim().uppercase()
    if (s.length < 2) return toast("Scrivi il fornitore")
    fun go(forStore: Int) {
        val wait = ui.busy("Un momento…")
        io.execute {
            val r = runCatching { api.addManualOrder(s, "", "Consegna non prevista", forStore.takeIf { it != av?.home && it >= 0 }) }
            main.post {
                wait.close()
                val id = r.getOrNull() ?: run { ui.notice("Non aggiunto", dockFail(r.exceptionOrNull())); return@post }
                arrivalsAt = 0
                val o = AOrder(id, s, null, null, "ordered", true, false, 0, 0, null, null, null, 0, manual = true,
                    entityCode = forStore, store = dock.firstOrNull { it.first == forStore }?.second.orEmpty())
                showReceive(o, autoCamera = true)
            }
        }
    }
    if (dock.size > 1) ui.choose(s, "Nessun ordine in elenco: per quale negozio è la merce?", null, dock.map { (code, n) ->
        Opt(n, null, icon = Icons.STORE, tone = C.GREEN_INK, soft = C.GREEN_SOFT) { go(code) }
    })
    else go(av?.home ?: -1)
}

// ---------------------------------------------------------------- Merce arrivata: the note, then how it came
private val REFUSE_WHY = listOf("damaged" to "Imballo danneggiato", "wrong_goods" to "Merce sbagliata", "wrong_qty" to "Quantità sbagliata",
    "no_ddt" to "Senza DDT", "other" to "Altro motivo")

/** One photo of the note and what the scanner read on it. */
private class Page(val jpeg: ByteArray, val read: BollaRead)

/**
 * Registers a delivery on one page: 1 · Bolla (the camera opens at once; the note must be read (Dock.read) before
 * Conferma, or be registered on the site after [Dock.TRIES_FOR_SITE] photos) · 2 · Com'è arrivato (Tutto / Manca /
 * Respinto, colli and bancali from 0) · 3 · Ricevuto da (drop-down of the store's names).
 */
internal fun MainActivity.showReceive(o: AOrder, autoCamera: Boolean = false, test: Boolean? = null) {
    val key = UUID.randomUUID().toString()
    val av = arrivals
    val home = av?.home ?: -1
    val pages = mutableListOf<Page>()
    var failed: Page? = null                          // the last photo that could not be read
    var tries = 0
    var checking = false
    var result = "full"
    var reason = ""
    var pallets = 0
    var colli = 0
    val names = av?.receivers.orEmpty()
    val receiver = Dock.receiver(api.lastReceiver, names) ?: names.firstOrNull().orEmpty()

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    var filled: () -> Boolean = { false }
    fun leave() {
        if (pages.isEmpty() && failed == null && !filled()) return render()
        ui.ask("Uscire senza registrare?", "La foto della bolla e quello che hai inserito si perdono.", "Esci", C.RED, cancel = "Resta") { render() }
    }
    val sub = listOfNotNull(o.orderNo?.let { "Ordine $it" }, if (o.entityCode != home && o.entityCode >= 0) o.store else null,
        o.booking?.let { if (it.date == av?.today) "prenotato oggi" else "prenotato " + Arrivals.day(it.date) }).joinToString(" · ")
    // 2026-12-27 (the design the store chose): the order card on top (letters · supplier · order · Ordinati · Scarico),
    // then one card «Bolla» (photos, a big «Aggiungi pagina», DDT / Fattura, number, amount) and one «Com'è arrivato?»
    root.addView(header("Merce arrivata", "Controlla e conferma", C.MUTED) { leave() })
    val body = ui.col()
    body.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(24))
    val oc = ui.box(14)
    val oRow = ui.row()
    oRow.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
    oRow.addView(ui.initials(o.supplier, C.GREEN, C.CARD, 48).apply { (this as android.widget.TextView).textSize = 15f })
    val ot = ui.col()
    val on = ui.row()
    on.addView(ui.text(o.supplier, 16f, C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
    on.addView(if (o.booking != null) ui.status("Prenotato", 1) else ui.status("Da prenotare", 2), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    ot.addView(on)
    ot.addView(ui.text(listOfNotNull(o.orderNo?.let { "Ordine $it" }, if (o.entityCode != home && o.entityCode >= 0) o.store else null).joinToString(" · ").ifEmpty { "Ordine" }, 12.5f, C.MUTED).oneLine(), ui.lp(top = 3))
    oRow.addView(ot, ui.lp(w = 0, weight = 1f, start = 12))
    oc.addView(oRow)
    oc.addView(ui.divider())
    oc.addView(ui.strip(listOf(Cell("Ordinati", if (o.boxes > 0) "${o.boxes}" else "—", if (o.boxes > 0) colli(o.boxes) else ""),
        Cell("Articoli", if (o.lines > 0) "${o.lines}" else "—"),
        o.booking?.let { b -> if (b.date == av?.today) Cell("Scarico", "oggi", "", C.GREEN_INK) else Cell("Scarico", Arrivals.day(b.date)) } ?: Cell("Scarico", "—"))))
    body.addView(oc, ui.lp(top = 2))

    // the note: one card
    val bc = ui.box(14)
    val bhead = ui.cardHead("Bolla")
    bc.addView(bhead)
    val bolla = ui.col()
    bolla.setPadding(ui.dp(12), ui.dp(2), ui.dp(12), 0)
    bc.addView(bolla)
    body.addView(bc, ui.lp(top = 10))
    // the number is typed by hand, always (2026-12-26: «BOLLA的号码…一定要手动输，现在没法自动识别…全是错的»)
    val num = EditText(this).apply {
        hint = "Numero bolla"; setSingleLine(); textSize = 17f; setTextColor(C.INK); setHintTextColor(C.FAINT)
        typeface = Typeface.DEFAULT_BOLD
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        imeOptions = EditorInfo.IME_ACTION_DONE
        background = ui.bg(C.CARD, 14, C.LINE2)
        setPadding(ui.dp(16), 0, ui.dp(16), 0)
        setOnFocusChangeListener { _, on -> background = ui.bg(C.CARD, 14, if (on) C.TEAL else C.LINE2, if (on) 2 else 1) }
    }
    // DDT or Fattura chosen by hand too (the reading of the photo gets it wrong), as on the page before 2026-12-20
    var docType = "ddt"
    val docRow = ui.row()
    docRow.addView(segPill(listOf("DDT", "Fattura"), 0, listOf(C.SLATE, C.SLATE)) { k -> docType = if (k == 0) "ddt" else "fattura" }, ui.lp(w = ui.dp(156)))
    docRow.addView(num, LinearLayout.LayoutParams(0, ui.dp(52), 1f).apply { marginStart = ui.dp(10) })
    docRow.setPadding(ui.dp(12), 0, ui.dp(12), 0)
    bc.addView(docRow, ui.lp(top = 12))

    // 2 · how it came
    val rest = ui.box(14)
    rest.addView(ui.cardHead("Com'è arrivato?"))
    val inner = ui.col()
    inner.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(14))
    val goods = ui.col()
    val refusedBox = ui.col()
    // the note is always there (2026-12-26: «备注呢？被你删掉了？»); «3» → «3 EPAL» in the drop-down
    val note = EditText(this).apply {
        hint = "Nota (facoltativa)"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    lateinit var paintDock: () -> Unit
    inner.addView(segPill(listOf("Tutto", "Manca", "Respinto"), 0, listOf(C.GREEN, C.AMBER_INK, C.RED)) { k ->
        result = listOf("full", "partial", "refused")[k]
        goods.visibility = if (result == "refused") View.GONE else View.VISIBLE
        refusedBox.visibility = if (result == "refused") View.VISIBLE else View.GONE
        note.hint = if (result == "partial") "Cosa manca? (obbligatorio)" else "Nota (facoltativa)"
        paintDock()
    }, ui.lp(top = 2))
    goods.addView(colliBancali({ colli }, { colli = it }, { pallets }, { pallets = it }), ui.lp(top = 10))
    // the amount of the bolla, optional (it was on the page before 2026-12-20: «还少了一个importo»)
    val amount = EditText(this).apply {
        hint = "Importo € (facoltativo)"; setSingleLine(); textSize = 16f; setTextColor(C.INK); setHintTextColor(C.FAINT)
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        background = ui.bg(C.CARD, 14, C.LINE2)
        setPadding(ui.dp(16), 0, ui.dp(16), 0)
        setOnFocusChangeListener { _, on -> background = ui.bg(C.CARD, 14, if (on) C.TEAL else C.LINE2, if (on) 2 else 1) }
    }
    bc.addView(amount, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(52)).apply { setMargins(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(14)) })
    fun amountValue() = amount.text.toString().replace(",", ".").trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    inner.addView(goods)
    refusedBox.visibility = View.GONE
    val why = FlowLayout(this, ui.dp(8), ui.dp(8))
    fun paintWhy() {
        why.removeAllViews()
        for ((k, l) in REFUSE_WHY) why.addView(ui.choice(l, reason == k, C.RED) { reason = k; paintWhy(); paintDock() })
    }
    paintWhy()
    refusedBox.addView(ui.text("Perché è respinto?", 13f, C.RED_INK, ui.bold), ui.lp(top = 12))
    refusedBox.addView(why, ui.lp(top = 8))
    inner.addView(refusedBox)
    inner.addView(dropField(note, Icons.EDIT, showOnFocus = true, rows = { q -> Dock.noteHints(q, pallets).map { DropRow(it) } }), ui.lp(top = 10))

    // who received: the store's names in a drop-down (2026-12-26: «RONA» → RONALDO); the last one is filled in
    inner.addView(ui.caption("Ricevuto da").apply { textSize = 11.5f; setPadding(ui.dp(2), 0, 0, 0) }, ui.lp(top = 16))
    val other = EditText(this).apply {
        hint = "Nome di chi riceve"; setText(receiver); setSelectAllOnFocus(true)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    inner.addView(dropField(other, Icons.USER, rows = { q ->
        val k = Dock.norm(q)
        if (k.isEmpty()) emptyList() else Dock.suggest(names, q, 8).filter { Dock.norm(it) != k }.map { DropRow(it) } +
            (if (q.trim().length >= 2 && !Dock.isExact(names, q)) listOf(DropRow(q.trim(), add = true)) else emptyList())
    }), ui.lp(top = 8))
    rest.addView(inner)
    body.addView(rest, ui.lp(top = 10))

    val scroll = ScrollView(this).apply { addView(body) }
    root.addView(scroll, ui.lp(h = 0, weight = 1f))
    val bar = whiteDock()
    root.addView(bar)

    fun ok() = pages.isNotEmpty()
    lateinit var paintBolla: () -> Unit
    fun accept(p: Page) {
        pages += p
        failed = null
    }
    // the check (Ocr + Dock.read) runs on its own thread: the recognition takes a second or two
    fun runCheck(jpeg: ByteArray, page: Int) {
        checking = true
        if (page == 1) tries++
        paintBolla(); paintDock()
        Thread {
            val read = runCatching { val r = Ocr.read(jpeg); Dock.read(r.lines, o.supplier, r.look, r.width, r.height, page) }
                .getOrElse { BollaRead(false, listOf("Non sono riuscito a leggere la foto: rifalla"), 0, 0, null, null, null, "ddt", "") }
            main.post {
                checking = false
                if (!fullScreen) return@post
                val p = Page(jpeg, read)
                if (read.readable) { accept(p); beep(Kind.ORDER) } else failed = p
                paintBolla(); paintDock()
            }
        }.start()
    }
    fun takePhoto() {
        if (pages.size >= Dock.MAX_PAGES) return toast("Al massimo ${Dock.MAX_PAGES} pagine")
        val page = pages.size + 1
        onPhoto = { b -> if (b != null) runCheck(b, page) else paintDock() }
        // page 1 bigger (it must stay readable for the office), the others smaller: all together stay under the upload limit
        if (!Photos.take(this, 1600, if (page == 1) 600_000 else 330_000)) { onPhoto = null; toast("Fotocamera non disponibile su questo scanner") }
    }

    fun thumb(p: Page, bad: Boolean): View {
        val f = FrameLayout(this)
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = ui.bg(C.CARD, 10) }
        BitmapFactory.decodeByteArray(p.jpeg, 0, p.jpeg.size)?.let { b -> iv.setImageBitmap(b) }
        f.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        f.foreground = ui.bg(Color.TRANSPARENT, 10, if (bad) C.RED else C.GREEN, 2)
        f.contentDescription = "Foto della bolla"
        ui.tap(f, 10) { val all = pages.map { it.jpeg } + listOfNotNull(failed?.jpeg); showNote(all, all.indexOfFirst { it === p.jpeg }.coerceAtLeast(0)) }
        return f
    }

    paintBolla = {
        bolla.removeAllViews()
        val first = pages.firstOrNull()
        val bad = failed
        when {
            // nothing yet: the big dashed «Fotografa la bolla»
            first == null && bad == null && !checking -> {
                val c = ui.col()
                c.gravity = Gravity.CENTER
                c.background = ui.dashed(0xFFB8C1CE.toInt(), C.CARD, 16)
                c.minimumHeight = ui.dp(170)
                c.addView(ui.iconBadge(Icons.CAMERA, C.GREEN_SOFT, C.GREEN_INK, 56, 28, 2.2f), ui.fixed(56, 56))
                c.addView(ui.text("Fotografa la bolla", 16f, C.INK, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 10))
                c.addView(ui.text("Obbligatoria · tutta la pagina, ben ferma", 12.5f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 2))
                c.contentDescription = "Fotografa la bolla"
                ui.tap(c, 16) { takePhoto() }
                bolla.addView(c)
            }
            // reading the first photo
            first == null && checking -> {
                val c = panel(16)
                c.gravity = Gravity.CENTER
                c.minimumHeight = ui.dp(120)
                c.addView(ProgressBar(this), ui.fixed(36, 36))
                c.addView(ui.text("Leggo la bolla…", 14f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 8))
                bolla.addView(c)
            }
            // the first photo could not be read
            first == null && bad != null -> {
                val c = panel(16)
                c.setPadding(ui.dp(12), ui.dp(12), ui.dp(14), ui.dp(12))
                val r = ui.row(Gravity.TOP)
                r.addView(thumb(bad, true), ui.fixed(64, 84))
                val t = ui.col()
                t.addView(ui.text("Non si legge", 15f, C.RED_INK, ui.bold))
                for (w in bad.read.reasons.take(2)) t.addView(ui.text(w, 13f, C.INK).lines(2), ui.lp(top = 4))
                t.addView(ui.text("Bolla sul piano, scanner fermo, tutta la pagina nella foto.", 12f, C.MUTED).lines(2), ui.lp(top = 6))
                r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
                c.addView(r)
                bolla.addView(c)
                if (tries >= Dock.TRIES_FOR_SITE) {
                    val e = ui.col()
                    e.background = ui.bg(C.RED_BG, 16, 0xFFF7C9C3.toInt())
                    e.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                    e.addView(ui.text("$tries foto su $tries non leggibili", 15f, C.RED_INK, ui.bold))
                    e.addView(ui.text("Così non si può confermare. Registra l'arrivo dal sito con la foto o la scansione della bolla:", 13f, C.INK), ui.lp(top = 5))
                    e.addView(ui.text(sitePage(), 13.5f, C.INK, ui.bold).apply {
                        background = ui.bg(C.CARD, 10, 0xFFF0D8D4.toInt()); setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
                    }, ui.lp(top = 10))
                    bolla.addView(e, ui.lp(top = 10))
                } else bolla.addView(ui.text("Tentativo $tries di ${Dock.TRIES_FOR_SITE} · la bolla è obbligatoria", 12f, C.FAINT).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
            }
            // read (2026-12-27): what was read on one line, then the pages (tap = full screen, two fingers to zoom) and a
            // big dashed «Aggiungi pagina n» («+Pag. 2不明显»)
            first != null -> {
                val c = ui.col()
                val head = ui.row()
                head.addView(ui.icon(Icons.CHECK, C.GREEN, 16, 2.8f), ui.fixed(16, 16))
                head.addView(ui.text(listOfNotNull("Bolla leggibile", first.read.ddtDate).joinToString(" · ") + if (pages.size > 1) " · ${pages.size} pagine" else "",
                    13.5f, C.GREEN_INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f, start = 6))
                c.addView(head)
                if (first.read.supplierMatch == false) c.addView(ui.text("Non trovo il nome di ${o.supplier}: è la bolla giusta?", 13f, C.AMBER_INK, ui.bold).lines(2), ui.lp(top = 4))
                val strip = ui.row(Gravity.TOP)
                for ((k, p) in pages.withIndex()) {
                    val f = FrameLayout(this)
                    f.addView(thumb(p, false), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                    val lens = FrameLayout(this)
                    lens.background = ui.circle(0xB30B1220.toInt())
                    lens.addView(ui.icon(Icons.SEARCH, Color.WHITE, 13, 2.6f), FrameLayout.LayoutParams(ui.dp(13), ui.dp(13), Gravity.CENTER))
                    f.addView(lens, FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, ui.dp(5), ui.dp(5)) })
                    lens.isClickable = false
                    val big = k == 0
                    strip.addView(f, LinearLayout.LayoutParams(ui.dp(if (big) 80 else 60), ui.dp(if (big) 104 else 78)).apply { marginEnd = ui.dp(8) })
                }
                if (pages.size < Dock.MAX_PAGES && !checking && bad == null) {
                    val add = ui.col()
                    add.gravity = Gravity.CENTER
                    add.background = GradientDrawable().apply { setColor(0xFFF3F6FF.toInt()); cornerRadius = ui.dpf(12f); setStroke(ui.dp(2), C.BLUE, ui.dpf(7f), ui.dpf(5f)) }
                    add.addView(ui.icon(Icons.CAMERA, C.BLUE, 24, 2.2f), ui.fixed(24, 24))
                    add.addView(ui.text("Aggiungi pagina ${pages.size + 1}", 14f, C.BLUE, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 4))
                    add.addView(ui.text("se la bolla ha più fogli", 11.5f, C.MUTED).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 1))
                    add.contentDescription = "Aggiungi pagina ${pages.size + 1}"
                    ui.tap(add, 12) { takePhoto() }
                    strip.addView(add, LinearLayout.LayoutParams(0, ui.dp(104), 1f))
                }
                c.addView(strip, ui.lp(top = 10))
                if (checking) c.addView(ui.text("Leggo la pagina ${pages.size + 1}…", 12.5f, C.MUTED), ui.lp(top = 8))
                if (bad != null) {
                    val w = ui.row()
                    w.addView(ui.text("Pagina ${pages.size + 1} non leggibile", 13f, C.RED_INK, ui.bold), ui.lp(w = 0, weight = 1f))
                    val skip = ui.text("Lascia stare", 13f, C.MUTED, ui.bold).apply { setPadding(ui.dp(8), ui.dp(6), ui.dp(4), ui.dp(6)) }
                    ui.tap(skip, 8) { failed = null; paintBolla(); paintDock() }
                    w.addView(skip, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
                    c.addView(w, ui.lp(top = 8))
                }
                bolla.addView(c)
            }
        }
    }
    paintDock = {
        bar.removeAllViews()
        val bad = failed
        when {
            checking -> bar.addView(ui.primary("Leggo la bolla…", C.GREEN, false, null) {})
            !ok() && bad == null && !(result == "refused" && reason == "no_ddt") ->
                bar.addView(ui.primary("Fotografa la bolla", C.GREEN, true, Icons.CAMERA) { takePhoto() })
            bad != null && pages.isEmpty() -> {
                bar.addView(ui.primary(if (tries >= Dock.TRIES_FOR_SITE) "Riprova la foto" else "Rifai la foto", C.RED, true, Icons.CAMERA) { failed = null; takePhoto() })
                if (tries >= Dock.TRIES_FOR_SITE) bar.addView(ui.ghost("Registra dal sito", C.NAVY) {
                    ui.notice("Registra dal sito", "Dal computer apri ${sitePage()}, cerca ${o.supplier} e tocca «Registra arrivo»: " +
                        "carica la foto o la scansione della bolla.\nL'ufficio acquisti la controlla.")
                })
            }
            bad != null -> bar.addView(ui.primary("Rifai la pagina ${pages.size + 1}", C.RED, true, Icons.CAMERA) { takePhoto() })
            else -> {
                val (label, color) = when (result) {
                    "partial" -> "Conferma · manca qualcosa" to C.AMBER_INK
                    "refused" -> "Conferma · respinto" to C.RED
                    else -> "Conferma · arrivato tutto" to C.GREEN
                }
                bar.addView(ui.primary(label, color, true, Icons.CHECK) { confirmReceive() })
            }
        }
    }

    filled = { result != "full" || pallets > 0 || colli > 0 || reason.isNotEmpty() || listOf(num, note, amount).any { it.text.isNotBlank() } }

    // ---- send
    fun send() {
        val name = other.text.toString().trim()
        val b = JSONObject().put("key", key).put("result", result).put("receiver", name).put("docType", docType)
            .put("pallets", if (result == "refused") 0 else pallets).put("colli", if (result == "refused") 0 else colli)
        if (num.text.isNotBlank()) b.put("ddt", num.text.toString().trim())
        if (result == "refused") b.put("reason", reason)
        amountValue()?.let { if (result != "refused") b.put("amount", it) }
        note.text.toString().trim().takeIf { it.isNotEmpty() }?.let { b.put("note", it) }
        val first = pages.firstOrNull()?.read
        val photo = pages.firstOrNull()?.jpeg
        if (first != null) b.put("bolla", JSONObject().put("readable", true).put("damaged", false).put("tries", tries.coerceAtLeast(1))
            .put("lines", first.lines).put("chars", first.chars).put("ddtNo", first.ddtNo ?: JSONObject.NULL).put("ddtDate", first.ddtDate ?: JSONObject.NULL)
            .put("supplierMatch", first.supplierMatch ?: JSONObject.NULL).put("text", pages.joinToString("\n\n") { it.read.text }.ifEmpty { first.text }.take(8000)))
        val wait = ui.busy("Registrazione…")
        io.execute {
            val r = runCatching { api.registerArrival(o.id, b, photo, pages.drop(1).map { it.jpeg }) }
            main.post {
                wait.close()
                val e = r.exceptionOrNull()
                when {
                    e == null -> {
                        beep(Kind.ORDER)
                        api.lastReceiver = name
                        toast("${o.supplier}: registrato")
                        arrivalsAt = 0
                        loadArrivals(force = true)
                        // the other orders of the same supplier (one truck): register them next
                        val next = av?.open?.filter { it.id != o.id && Dock.norm(it.supplier) == Dock.norm(o.supplier) }.orEmpty()
                        render()
                        if (next.isNotEmpty()) main.postDelayed({
                            val n = next.first()
                            ui.ask("Registra anche l'altro ordine?", "${o.supplier} · " + listOfNotNull(n.orderNo?.let { "ordine $it" }, if (n.entityCode != home && n.entityCode >= 0) n.store else null).joinToString(" · "),
                                "Registra", C.GREEN, Icons.CAMERA, "Non ora") { showReceive(n, autoCamera = true) }
                        }, 300)
                    }
                    e is ApiError && e.status == 401 -> unpaired()
                    else -> ui.notice("Non registrato", dockFail(e) + if (e !is ApiError) "\nRiprova: non verrà registrato due volte." else "")
                }
            }
        }
    }
    confirmReceive = fun() {
        val name = other.text.toString().trim()
        val noteText = note.text.toString().trim()
        val miss = when {
            !ok() && !(result == "refused" && reason == "no_ddt") -> "Prima fotografa la bolla"
            num.text.isBlank() && !(result == "refused" && reason == "no_ddt") -> "Scrivi il numero della bolla"
            result != "refused" && amount.text.isNotBlank() && amountValue() == null -> "Controlla l'importo"
            result == "partial" && noteText.isEmpty() -> "Scrivi cosa manca"
            result == "refused" && reason.isEmpty() -> "Scegli perché è respinto"
            result == "refused" && reason == "other" && noteText.isEmpty() -> "Scrivi il motivo"
            name.length < 2 -> "Scegli chi ha ricevuto la merce"
            else -> null
        }
        if (miss != null) {
            toast(miss)
            if (num.text.isBlank() && miss.contains("numero")) { num.requestFocus(); showKeyboard(num) }
            else if (result != "full" && noteText.isEmpty() && (result == "partial" || reason == "other")) { note.requestFocus(); showKeyboard(note) }
            else if (name.length < 2) { other.requestFocus(); showKeyboard(other) }
            return
        }
        // said once more before it is saved, «Tutto» too (as on the page before 2026-12-20)
        val what = listOfNotNull(pallets.takeIf { it > 0 }?.let { "$it " + if (it == 1) "bancale" else "bancali" }, colli.takeIf { it > 0 }?.let { "$it " + (if (it == 1) "collo" else "colli") }).joinToString(" e ")
        val doc = (if (docType == "fattura") "Fattura " else "DDT ") + num.text.toString().trim()
        val text = if (result == "full") "Arrivato tutto" + (if (what.isNotEmpty()) ": $what" else "") + ". $doc, ricevuto da $name."
        else if (result == "partial") "Arrivato in parte. Manca: $noteText"
        else "Respinto: " + (REFUSE_WHY.firstOrNull { it.first == reason }?.second ?: "") + ". L'ufficio acquisti chiederà una nuova consegna."
        ui.ask("Confermi?", "$text\nDopo la conferma non si modifica.", "Conferma", when (result) { "refused" -> C.RED; "partial" -> C.AMBER_INK; else -> C.GREEN }, Icons.CHECK, "Indietro") { send() }
    }

    paintBolla(); paintDock()
    showFull(root, dark = false) { leave() }
    testRetake = { if (fullScreen) runCheck(Ocr.testNote(false), 1) }
    testReceiver = { t -> if (fullScreen) { scroll.post { scroll.smoothScrollTo(0, rest.bottom) }; other.requestFocus(); other.setText(t); other.setSelection(t.length) } }
    if (test != null) runCheck(Ocr.testNote(test), 1)
    else if (autoCamera) main.postDelayed({ if (fullScreen) takePhoto() }, 250)
}

/** The Conferma of the page on screen (set by showReceive). */
private var confirmReceive: () -> Unit = {}
/** TEST app: another unreadable photo on the page on screen (screenshots of «Registra dal sito»). */
private var testRetake: () -> Unit = {}
internal fun testRetakeBad() = testRetake()
/** TEST app: letters typed in «Ricevuto da» (screenshot of the names offered). */
private var testReceiver: (String) -> Unit = {}
internal fun testTypeReceiver(t: String) = testReceiver(t)

/** The photos of the note, full screen (2026-12-27: «点开已拍的bolla照片，要可以用手指放大看»): see PhotoViewer. */
private fun MainActivity.showNote(pages: List<ByteArray>, start: Int) = PhotoViewer.show(this, "Bolla", pages, start)
