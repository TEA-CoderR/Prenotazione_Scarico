package it.casate.scanner

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * «Prenota scarico» as a week (2027-01-02, the user: carriers mostly book for next week, and enough places must stay free):
 * who comes on which day, the places left under the date, «+» = choose the supplier for that day, then how much comes.
 * Nothing leaves the page: both are one window from the bottom. What is on which day: Orders.bookWeek.
 */

private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
private const val FULL = LinearLayout.LayoutParams.MATCH_PARENT
private const val CAL_FRESH = 60_000L

/** Back on the week of a day just booked, its row in blue. */
internal fun MainActivity.weekOf(date: String) {
    val today = arrivals?.today ?: LocalDate.now(rome).toString()
    val monday = { s: String -> LocalDate.parse(s).let { it.minusDays(it.dayOfWeek.value - 1L) } }
    bookAt = (java.time.temporal.ChronoUnit.DAYS.between(monday(today), monday(date)) / 7).toInt().coerceAtLeast(0)
    bookMark = date
    jump = true
    slide = -1
    showBookWeek()
}

internal fun MainActivity.showBookWeek(move: Int = 0) {
    val back = { home() }
    val av = arrivals
    val store = av?.let { dockStore(it) } ?: -1
    val cal = lastCalendar?.takeIf { it.first == api.store }?.second.orEmpty()
    val w = Orders.bookWeek(av ?: ArrivalsView(LocalDate.now(rome).toString(), emptyList(), emptyList()), store, cal, bookAt)
    val again = { showBookWeek() }
    val stay = { slide = -1; showBookWeek() }
    val head = pageHead("Prenota scarico", back, newPill { slide = 1; showNewOrder(Next.BOOK, then = { o -> showBook(o, stay) { weekOf(it) } }, back = stay) })
    var card: View? = null
    var mark: View? = null
    val page = FindPage(this, "", "bookweek", listOfNotNull(head, av?.let { switchFor(it, again = again) }), emptyList(), 24,
        beside = viewSwitch(true) { api.bookWeek = false; forget("book"); showBookList() },
        instead = weekArrows(w.head) { d -> bookAt += d; forget("bookweek"); showBookWeek(d) }) {
        if (av == null) return@FindPage waiting()
        listOfNotNull(
            if (cal.isEmpty()) calendarErr?.let { e -> PageRow(16) { ui.text(e, 15f, C.RED_INK) } } else null,
            if (cal.isEmpty() && calendarErr != null) PageRow(10) { actButton("Riprova", Icons.REFRESH, line = true) { calendarErr = null; calendarAt = 0; again() }.apply { minimumHeight = ui.dp(48) } } else null,
            PageRow(16) {
                bookCard(w, { mark = it }, onAdd = { d -> BookSheet(this, d.iso, cal.first { it.date == d.iso }).list() }) { o ->
                    slide = 1
                    showOrder(o, stay)
                }.also { card = it }
            })
    }
    showList(page, "bookweek", back, again)
    pageField = null
    if (move != 0) card?.let { Moves.side(it, move, ui.dpf(56f)) }
    if (jump) mark?.let { jump = false; showToday(page, it) }
    weekHook = arrivalsHook
    // the places: what was last seen at once, the new ones a moment later
    // (orders newer than the places: asked again too, or the two would not add up)
    if (System.currentTimeMillis() - calendarAt > CAL_FRESH || arrivalsAt > calendarAt || lastCalendar?.first != api.store && calendarErr == null) {
        val draw = { weekHook?.takeIf { it === arrivalsHook }?.invoke() }
        loadCalendar(onFail = { e -> if (cal.isEmpty()) { calendarErr = orderFail(e); draw() } }) { calendarErr = null; draw() }
    }
}
private var calendarErr: String? = null
/** The week as it is on the screen now (the calendar that comes late draws it again, whichever page is there is left alone). */
private var weekHook: (() -> Unit)? = null
/** Go down to the blue row once, after a booking. */
private var jump = false

/** The seven days in one card: the date and its places · who comes · «+». */
private fun MainActivity.bookCard(w: Orders.BookWeek, mark: (View) -> Unit, onAdd: (Orders.BookDay) -> Unit, onTap: (AOrder) -> Unit): View {
    val b = block(18)
    for ((i, d) in w.days.withIndex()) {
        if (i > 0) b.addView(hair())
        val r = ui.row(Gravity.NO_GRAVITY)
        if (d.holiday) r.setBackgroundColor(0xFFF6F7FA.toInt())
        if (d.iso == bookMark) { r.setBackgroundColor(0xFFF2F5FF.toInt()); mark(r) }
        val dim = d.past || d.holiday
        val n = ui.col()
        n.gravity = Gravity.CENTER_HORIZONTAL
        n.setPadding(0, ui.dp(7), 0, ui.dp(8))
        n.addView(ui.text(d.name, 12f, if (d.today) C.BLUE_INK else C.MUTED, ui.bold).oneLine(), ui.lp(w = WRAP))
        val num = ui.text("${d.day}", 18f, if (d.today) Color.WHITE else if (dim) C.MUTED else C.INK, ui.bold).apply { gravity = Gravity.CENTER }
        if (d.today) num.background = ui.bg(C.BLUE_INK, 10)
        n.addView(num, if (d.today) ui.fixed(34, 28).apply { topMargin = ui.dp(1) } else ui.lp(w = WRAP))
        if (d.free != null) n.addView(ui.text(Orders.places(d.free), 12f, if (d.free == 0) C.RED_INK else C.GREEN_INK, ui.medium).oneLine(), ui.lp(w = WRAP, top = 1))
        r.addView(n, LinearLayout.LayoutParams(ui.dp(58), WRAP))
        val c = ui.col()
        c.gravity = Gravity.CENTER_VERTICAL
        c.setPadding(0, ui.dp(4), ui.dp(8), ui.dp(4))
        // nothing of the store's own that day: the whole row says what can be done here (RONALDO, 2027-01-02); with a booking the small «+»
        val open = d.free != null && d.free > 0
        if (open && d.entries.isEmpty()) c.addView(bigAdd(d, onAdd), ui.lp(h = ui.dp(48)).apply { topMargin = ui.dp(6); bottomMargin = ui.dp(if (d.others.isEmpty()) 6 else 2); marginEnd = ui.dp(2) })
        for (e in d.entries) c.addView(bookEntry(e) { onTap(e.order) })
        for ((who, names) in d.others) {
            val o = ui.row(Gravity.TOP)
            o.setPadding(0, ui.dp(5), 0, ui.dp(6))
            // a little wider than the logos: «S. Filippo» in full
            o.addView(ui.text(who, 11f, C.MUTED, ui.bold).oneLine().apply { gravity = Gravity.CENTER }, ui.lp(w = ui.dp(58)).apply { marginStart = -ui.dp(5); topMargin = ui.dp(1) })
            o.addView(ui.text(names, 13f, C.MUTED).lines(4), ui.lp(w = 0, weight = 1f, start = 5))
            c.addView(o)
        }
        if (d.holiday && d.entries.isEmpty() && d.others.isEmpty()) c.addView(ui.text("Festivo", 13f, C.MUTED, ui.medium).apply { gravity = Gravity.END; setPadding(0, 0, ui.dp(4), 0) })
        r.addView(c, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (d.entries.isEmpty()) gravity = Gravity.CENTER_VERTICAL })
        if (open && d.entries.isNotEmpty()) {
            val p = FrameLayout(this)
            p.background = ui.bg(C.CARD, 13, C.LINE2)      // quiet: a week of empty days was a column of blue squares
            p.addView(ui.icon(Icons.PLUS, C.BLUE_INK, 20, 2.4f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
            p.contentDescription = "Prenota " + Arrivals.longDay(d.iso)
            ui.tap(p, 13) { p.haptic(); onAdd(d) }
            r.addView(p, ui.fixed(44, 40).apply { topMargin = ui.dp(9); bottomMargin = ui.dp(9); marginEnd = ui.dp(10) })
        }
        b.addView(r)
    }
    return b
}

/** «+ Aggiungi uno scarico» */
private fun MainActivity.bigAdd(d: Orders.BookDay, onAdd: (Orders.BookDay) -> Unit): View {
    val p = ui.row(Gravity.CENTER)
    p.background = ui.dashed(0xFFA9BCFB.toInt(), 0xFFF4F7FF.toInt(), 14)
    p.addView(ui.icon(Icons.PLUS, C.BLUE_INK, 18, 2.4f), ui.fixed(18, 18))
    p.addView(ui.text("Aggiungi uno scarico", 15f, C.BLUE_INK, ui.bold).oneLine(), ui.lp(w = WRAP, start = 8))
    p.contentDescription = "Aggiungi uno scarico " + Arrivals.longDay(d.iso)
    return ui.tap(p, 14) { p.haptic(); onAdd(d) }
}

private fun MainActivity.bookEntry(e: Orders.BookEntry, onTap: () -> Unit): View {
    val r = ui.row()
    r.minimumHeight = ui.dp(46)
    r.setPadding(0, ui.dp(3), 0, ui.dp(3))
    r.addView(logo(e.order.supplier, 48, 36))
    val c = ui.col()
    c.addView(ui.text(Orders.name(e.order.supplier), 16f, C.INK, ui.bold).oneLine())
    c.addView(ui.text(e.sub, 13f, if (e.late) C.RED_INK else C.MUTED).oneLine())
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 10))
    r.contentDescription = Orders.name(e.order.supplier) + ", " + e.sub
    return ui.tap(r, 10) { r.haptic(); onTap() }
}

/** The window of a day: who comes ([list]) → how much ([confirm]) → booked. Back goes from the second to the first. */
internal class BookSheet(private val a: MainActivity, private val iso: String, private val day: CalDay) {
    private val ui = a.ui
    private val av = a.arrivals
    private val today = av?.today ?: LocalDate.now(a.rome).toString()
    private val store = av?.let { a.dockStore(it) } ?: -1
    private val say = LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN))
    private val free = Dock.places(day)?.first ?: 0
    private var query = ""
    private var onBack: (() -> Unit)? = null
    private val dialog = object : Dialog(a) {
        @Deprecated("Deprecated in Java") override fun onBackPressed() { onBack?.invoke() ?: close() }
    }
    private val panel = ui.col()
    private val inside = FrameLayout(a)

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = ui.dpf(24f)
        panel.background = GradientDrawable().apply { setColor(C.CANVAS); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        panel.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        panel.clipToOutline = true
        panel.isClickable = true
        panel.addView(View(a).apply { background = ui.bg(C.LINE2, 2) }, LinearLayout.LayoutParams(ui.dp(40), ui.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(8) })
        panel.addView(inside, LinearLayout.LayoutParams(FULL, 0, 1f))
        val root = FrameLayout(a)
        root.setOnClickListener { close() }
        root.addView(panel, FrameLayout.LayoutParams(FULL, FULL, Gravity.BOTTOM))
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.5f)
            @Suppress("DEPRECATION") setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
            attributes = attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
    }

    private fun close() { hideKeys(); dialog.dismiss() }
    private fun hideKeys() { dialog.currentFocus?.let { a.hideKeyboard(it); it.clearFocus() } }

    /** [tall] = almost the whole screen (the list), else as high as what is in it. */
    private fun put(v: View, tall: Boolean, dir: Int) {
        inside.removeAllViews()
        inside.addView(v, FrameLayout.LayoutParams(FULL, if (tall) FULL else WRAP))
        inside.layoutParams = LinearLayout.LayoutParams(FULL, if (tall) 0 else WRAP, if (tall) 1f else 0f)
        panel.layoutParams = FrameLayout.LayoutParams(FULL, if (tall) FULL else WRAP, Gravity.BOTTOM).apply { topMargin = if (tall) ui.dp(64) else 0 }
        if (dialog.isShowing) Moves.side(v, dir, ui.dpf(56f)) else if (!a.isFinishing) dialog.show()
    }

    private fun stay() { a.slide = -1; a.showBookWeek() }

    fun list(dir: Int = -1) {
        onBack = null
        val mine = av?.let { Orders.of(it.open, it, store) }.orEmpty()
        val root = ui.col()
        val h = ui.row()
        h.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), 0)
        val t = ui.col()
        t.addView(ui.text(Orders.cap(say), 20f, C.INK, ui.bold).oneLine())
        t.addView(ui.text(Orders.placesLong(free), 14f, C.MUTED).oneLine(), ui.lp(top = 1))
        h.addView(t, ui.lp(w = 0, weight = 1f))
        h.addView(a.newPill {
            close()
            a.slide = 1
            // the new order is booked for the day that was chosen
            a.showNewOrder(Next.BOOK, then = { o -> a.slide = -1; a.showBookWeek(); BookSheet(a, iso, day).confirm(o) }) { stay() }
        })
        root.addView(h)
        val rows = ui.col()
        rows.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(24))
        val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(rows) }
        var wait: List<() -> Unit> = emptyList()
        var made = 0
        fun make(n: Int) { val to = minOf(wait.size, made + n); while (made < to) wait[made++]() }
        fun fill() {
            rows.removeAllViews(); made = 0
            val secs = Orders.toPick(mine, today, query)
            wait = if (secs.isEmpty()) listOf({ rows.addView(ui.text(if (query.isBlank()) "Nessun ordine da prenotare. Con «+ Nuovo» ne aggiungi uno per $say." else "Nessun ordine trovato. Con «+ Nuovo» lo aggiungi per $say.", 15f, C.MUTED).lines(4), ui.lp(top = 20)) })
            else secs.flatMap { s ->
                val c = a.block(18)
                listOf({ rows.addView(a.secTitle(s.title, "${s.orders.size}", s.late), ui.lp(top = 16)); rows.addView(c, ui.lp(top = 8)) }) +
                    s.orders.mapIndexed { i, o -> { if (i > 0) c.addView(a.hair(76)); c.addView(row(o, s, mine)) } }
            }
            make(18)
        }
        val (box, _) = a.searchBox("Cerca fornitore", query) { query = it; fill(); scroll.scrollTo(0, 0) }
        root.addView(box, ui.lp(h = ui.dp(44), top = 12).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16); bottomMargin = ui.dp(4) })
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> if (made < wait.size && y + scroll.height > rows.height - ui.dp(700)) scroll.post { make(18) } }
        root.addView(scroll, LinearLayout.LayoutParams(FULL, 0, 1f))
        root.isFocusableInTouchMode = true
        fill()
        put(root, true, dir)
    }

    private fun row(o: AOrder, s: Orders.Section, among: List<AOrder>): View {
        val r = ui.row()
        r.minimumHeight = ui.dp(60)
        r.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
        r.addView(a.logo(o.supplier, 56, 40))
        val c = ui.col()
        c.addView(ui.text(Orders.name(o.supplier), 16f, C.INK, ui.bold).oneLine())
        c.addView(ui.text(Orders.sub(o, among), 13f, C.MUTED).oneLine(), ui.lp(top = 1))
        r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
        val booked = Orders.isBooked(o, today)
        if (s.late || booked) r.addView(a.dayRight(o, today), ui.lp(w = WRAP, start = 12))
        r.contentDescription = Orders.name(o.supplier)
        return ui.tap(r, 14) {
            r.haptic()
            if (booked && o.booking?.date == iso) a.toast("È già prenotato per $say") else confirm(o)
        }
    }

    fun confirm(o: AOrder) {
        hideKeys()
        onBack = { hideKeys(); list(-1) }
        val moved = Orders.isBooked(o, today)
        val truck = Orders.sameTruck(o, av?.open.orEmpty())
        val root = ui.col()
        val body = ui.col()
        body.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(16))
        body.addView(a.pageHead(Orders.name(o.supplier), { onBack?.invoke() }, a.logo(o.supplier, 68, 46), Orders.line(o, null)))
        val c = a.block()
        val r = ui.row()
        r.setPadding(ui.dp(14), ui.dp(12), ui.dp(6), ui.dp(12))
        val t = ui.col()
        t.addView(ui.text(Orders.cap(say), 17f, C.INK, ui.bold).oneLine())
        t.addView(ui.text(Orders.hours(day) + " · " + Orders.placesLong(free), 14f, C.MUTED).lines(2), ui.lp(top = 1))
        r.addView(t, ui.lp(w = 0, weight = 1f))
        val change = ui.text("Cambia", 15f, C.BLUE_INK, ui.bold).apply { gravity = Gravity.CENTER; setPadding(ui.dp(10), 0, ui.dp(10), 0); contentDescription = "Cambia giorno" }
        ui.tap(change, 12) { change.haptic(); close() }
        r.addView(change, ui.lp(w = WRAP, h = ui.dp(44)))
        c.addView(r)
        c.addView(a.hair())
        val colli = QtyBox(a, "Colli", "", 999, o.booking?.parcels ?: 0) {}
        val pallets = QtyBox(a, "Bancali", "", 33, o.booking?.pallets ?: 0) {}
        val q = ui.row(Gravity.TOP)
        q.addView(colli.view, ui.lp(w = 0, weight = 1f))
        q.addView(a.vHair())
        q.addView(pallets.view, ui.lp(w = 0, weight = 1f))
        c.addView(q)
        body.addView(c, ui.lp(top = 14))
        if (truck.isNotEmpty()) body.addView(ui.text(if (truck.size == 1) "Con questo si sposta anche l'altro ordine dello stesso camion." else "Con questo si spostano anche gli altri ${truck.size} ordini dello stesso camion.", 14f, C.MUTED).lines(3),
            ui.lp(top = 10))
        root.addView(body)
        root.addView(a.footBar(a.actButton((if (moved) "Sposta a " else "Prenota ") + say) {
            hideKeys()
            a.bookDay(o, truck, iso, day, colli.value, pallets.value, { a.weekOf(it) }, ok = { close() }) {
                a.loadCalendar { a.arrivalsHook?.invoke() }
            }
        } to 1f))
        root.isFocusableInTouchMode = true
        put(root, false, 1)
    }
}
