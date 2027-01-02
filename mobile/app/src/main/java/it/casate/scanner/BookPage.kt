package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * «Prenota scarico», the day (2026-12-29): a normal month with the places left written in every day, colli and bancali
 * from 0, one button «Prenota martedì 29». Then «Prenotato»: the day in big, the code, the sentence to say on the phone.
 */

private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
/** The calendar as it was last seen (store to days): on the page at once, the new one comes a moment later. */
internal var lastCalendar: Pair<Int, List<CalDay>>? = null

private class DayCell(val cell: Orders.Cell, val view: View, val num: android.widget.TextView, val sub: android.widget.TextView)

/** One month: ‹ › change it, a tap chooses a day with places. */
internal class MonthView(private val a: MainActivity, private val today: String, private val booked: String?, private val onPick: (String) -> Unit) {
    private val ui = a.ui
    private var days: List<CalDay> = emptyList()
    private var months = Orders.months(days, today)
    private var at = 0
    var pick: String? = null
        private set
    val view = a.block()
    private val title = ui.text("", 19f, C.INK, ui.bold)
    private val grid = ui.col()
    /** The ONE blue square under the chosen day (2026-12-29, on the real scanner two old days stayed blue when every day had its own). */
    private val pill = View(a).apply { background = ui.bg(C.BLUE, 14); visibility = View.GONE }
    private val board = object : FrameLayout(a) {
        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(ch, l, t, r, b); place() }
    }
    private val prev = arrow(Icons.BACK, "Mese prima", -1)
    private val next = arrow(Icons.NEXT, "Mese dopo", 1)
    private val cells = HashMap<String, DayCell>()

    init {
        view.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
        val h = ui.row()
        h.setPadding(ui.dp(8), 0, ui.dp(2), ui.dp(4))
        h.addView(title.oneLine(), ui.lp(w = 0, weight = 1f))
        h.addView(prev, ui.fixed(44, 44))
        h.addView(next, ui.fixed(44, 44, 8))
        view.addView(h)
        val w = ui.row()
        for (d in listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")) w.addView(ui.text(d, 13f, C.MUTED, ui.medium).apply { gravity = Gravity.CENTER_HORIZONTAL }, LinearLayout.LayoutParams(0, ui.dp(24), 1f))
        view.addView(w)
        board.addView(pill, FrameLayout.LayoutParams(1, 1))
        board.addView(grid)
        view.addView(board)
        paint()
    }

    private fun arrow(i: Icons.Spec, name: String, d: Int): View {
        val f = FrameLayout(a)
        f.background = ui.bg(C.CANVAS, 22)
        f.addView(ui.icon(i, C.INK, 20, 2.4f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
        f.contentDescription = name
        return ui.tap(f, 22) { val to = (at + d).coerceIn(0, months.size - 1); if (to != at) { at = to; paint(); Moves.side(board, d, ui.dpf(56f)) } }
    }

    /** The places from the server. `choose` = the day to have chosen already. */
    fun set(d: List<CalDay>, choose: String?) {
        val first = days.isEmpty()
        days = d
        months = Orders.months(d, today)
        // a day chosen before the places came again and now full: nothing chosen
        val p = pick?.takeIf { x -> (Dock.places(d.firstOrNull { it.date == x })?.first ?: 0) > 0 } ?: if (first) choose else null
        pick = p
        if (first) (p ?: booked)?.let { x -> months.indexOfFirst { it.toString().take(7) == x.take(7) }.takeIf { it >= 0 }?.let { at = it } }
        at = at.coerceIn(0, months.size - 1)
        paint()
    }

    private fun paint() {
        val m = months[at]
        title.text = Orders.cap(m.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALIAN)))
        prev.alpha = if (at > 0) 1f else 0.35f
        next.alpha = if (at < months.size - 1) 1f else 0.35f
        grid.removeAllViews()
        cells.clear()
        val all = Orders.month(m, days, today)
        val h = if (all.size > 35) 44 else 52
        for ((k, week) in all.chunked(7).withIndex()) {
            val r = ui.row()
            for (c in week) r.addView(if (c == null) View(a) else cell(c), LinearLayout.LayoutParams(0, ui.dp(h), 1f))
            grid.addView(r, ui.lp(top = if (k == 0) 0 else 2))
        }
        pill.animate().cancel()
        pill.alpha = 1f; pill.scaleX = 1f; pill.scaleY = 1f
        pill.visibility = if (cells[pick] == null) View.GONE else View.VISIBLE
    }

    /** The blue square on the chosen day; nothing when that day is in another month. */
    private fun place() {
        val c = cells[pick]?.view
        val row = c?.parent as? View
        pill.visibility = if (row == null) View.GONE else View.VISIBLE
        if (c == null || row == null) return
        val x = grid.left + row.left + c.left
        val y = grid.top + row.top + c.top
        pill.layout(x, y, x + c.width, y + c.height)
    }

    private fun cell(c: Orders.Cell): View {
        val v = ui.col()
        v.gravity = Gravity.CENTER
        val here = c.iso == booked
        if (here) v.background = ui.bg(C.BLUE_SOFT, 14)
        val num = ui.text("${c.day}", 18f, C.INK, if (c.open) ui.bold else null)
        val sub = ui.text(if (here) "ora qui" else c.sub, 10f, C.MUTED, ui.medium).oneLine()
        v.addView(num, ui.lp(w = WRAP))
        v.addView(sub, LinearLayout.LayoutParams(WRAP, ui.dp(13)).apply { topMargin = ui.dp(1) })
        val d = DayCell(c, v, num, sub)
        cells[c.iso] = d
        tone(d, c.iso == pick)
        v.contentDescription = Arrivals.longDay(c.iso) + if (sub.text.isEmpty()) "" else ", " + sub.text
        if (c.open && !here) ui.tap(v, 14) {
            v.haptic()
            val old = pick
            if (old != c.iso) {
                pick = c.iso
                old?.let { cells[it] }?.let { tone(it, false) }
                tone(d, true)
                place()
                Moves.pop(pill)
                board.invalidate()
                onPick(c.iso)
            }
        }
        return v
    }

    private fun tone(d: DayCell, on: Boolean) {
        d.num.setTextColor(if (on) Color.WHITE else if (d.cell.open || d.cell.iso == booked) C.INK else 0xFF6F788A.toInt())
        d.sub.setTextColor(when { on -> Color.WHITE; d.cell.iso == booked -> C.BLUE_INK; d.cell.free == 0 -> C.RED_INK; d.cell.open -> C.GREEN_INK; else -> C.MUTED })
    }
}

/** Books the day for [o] and the other orders of its truck, then «Prenotato». [done] = where «Fatto» goes. */
internal fun MainActivity.bookDay(o: AOrder, truck: List<AOrder>, date: String, day: CalDay?, colli: Int, pallets: Int, done: (String) -> Unit, ok: () -> Unit = {}, onFail: () -> Unit) {
    val wait = ui.busy("Prenotazione…")
    io.execute {
        val r = runCatching { api.bookArrival(o.id, date, "day", pallets, truck.map { it.id }, colli) }
        main.post {
            wait.close()
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            val code = r.getOrNull()
            if (code == null) { ui.notice("Non prenotato", orderFail(e)); return@post onFail() }
            val b = ABooking(date, "day", day?.slots?.firstOrNull()?.time ?: "09:00", day?.slots?.lastOrNull()?.endTime ?: "18:00", "confirmed", o.booking?.id ?: 0, code, pallets, colli)
            val new = o.copy(booking = b)
            putOrder(new)
            truck.forEach { putOrder(it.copy(booking = b)) }
            lastCalendar = lastCalendar?.let { (s, d) -> s to Orders.booked(d, date, o.booking?.date) }
            calendarAt = 0
            ok()
            slide = 1
            showBooked(new, day, done)
            loadArrivals(force = true)
        }
    }
}

internal fun MainActivity.showBook(o: AOrder, back: () -> Unit, done: (String) -> Unit = { home() }) {
    val av = arrivals
    val today = av?.today ?: LocalDate.now(rome).toString()
    val was = o.booking?.takeIf { it.date >= today }
    val truck = Orders.sameTruck(o, av?.open.orEmpty())
    val leave = { leaveFields(); back() }
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
    body.addView(pageHead(Orders.name(o.supplier), leave, logo(o.supplier, 68, 46), Orders.line(o, av)))
    val foot = FrameLayout(this)
    lateinit var paintFoot: () -> Unit
    val cal = MonthView(this, today, was?.date) { paintFoot() }
    val err = ui.col()
    body.addView(cal.view, ui.lp(top = 12))
    body.addView(err)
    val colli = QtyBox(this, "Colli", "", 999, o.booking?.parcels ?: 0) {}
    val pallets = QtyBox(this, "Bancali", "", 33, o.booking?.pallets ?: 0) {}
    body.addView(qtyPair(colli, pallets), ui.lp(top = 12))
    if (truck.isNotEmpty()) body.addView(ui.text(if (truck.size == 1) "Con questo si sposta anche l'altro ordine dello stesso camion." else "Con questo si spostano anche gli altri ${truck.size} ordini dello stesso camion.",
        14f, C.MUTED).apply { setPadding(ui.dp(4), 0, ui.dp(4), 0) }, ui.lp(top = 10))
    val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }
    root.addView(scroll, ui.lp(h = 0, weight = 1f))
    root.addView(foot)
    var days: List<CalDay> = emptyList()

    fun book() {
        val date = cal.pick ?: return
        bookDay(o, truck, date, days.firstOrNull { it.date == date }, colli.value, pallets.value, done) {
            loadCalendar { d -> days = d; cal.set(d, null); paintFoot() }
        }
    }
    paintFoot = {
        foot.removeAllViews()
        val d = cal.pick
        val label = if (d == null) (if (was != null) "Scegli il nuovo giorno" else "Scegli il giorno") else (if (was != null) "Sposta a " else "Prenota ") + Orders.sayDay(d, today)
        foot.addView(footBar(actButton(label, enabled = d != null) { leaveFields(); if (d == null) toast("Tocca un giorno con posti liberi") else book() } to 1f))
    }
    fun load() {
        err.removeAllViews()
        loadCalendar(onFail = { e ->
            if (days.isEmpty()) {
                err.removeAllViews()
                err.addView(ui.text(orderFail(e), 15f, C.RED_INK), ui.lp(top = 12))
                err.addView(actButton("Riprova", Icons.REFRESH, line = true) { load() }, ui.lp(h = ui.dp(48), top = 10))
            }
        }) { d -> days = d; cal.set(d, if (was == null) Orders.firstFree(d, today) else null); paintFoot() }
    }
    lastCalendar?.takeIf { it.first == api.store }?.let { days = it.second; cal.set(days, if (was == null) Orders.firstFree(days, today) else null) }
    paintFoot()
    showFull(root, dark = false, back = leave)
    imeHook = { up -> foot.visibility = if (up) View.GONE else View.VISIBLE; if (up) scroll.post { scroll.smoothScrollTo(0, body.height) } }
    load()
}

/** When the calendar was last asked for (the week asks again after a minute). */
internal var calendarAt = 0L

internal fun MainActivity.loadCalendar(onFail: (Throwable?) -> Unit = {}, then: (List<CalDay>) -> Unit) {
    val at = api.store
    calendarAt = System.currentTimeMillis()
    io.execute {
        val r = runCatching { api.fetchCalendar() }
        main.post {
            if (api.store != at) return@post
            val v = r.getOrNull() ?: return@post onFail(r.exceptionOrNull())
            lastCalendar = at to v
            then(v)
        }
    }
}

// ---------------------------------------------------------------- Prenotato
internal fun MainActivity.showBooked(o: AOrder, day: CalDay?, then: (String) -> Unit = { home() }) {
    val b = o.booking ?: return home()
    val d = runCatching { LocalDate.parse(b.date) }.getOrNull() ?: return home()
    val hours = Orders.hours(day)
    fun word(p: String) = d.format(DateTimeFormatter.ofPattern(p, Locale.ITALIAN))
    val done = { then(b.date) }
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(20))
    body.addView(pageHead("Prenotato", done, TickView(this, C.GREEN_INK).apply { layoutParams = ui.fixed(44, 44) }))
    val c = block()
    val t = ui.col()
    t.gravity = Gravity.CENTER_HORIZONTAL
    t.setPadding(ui.dp(16), ui.dp(24), ui.dp(16), ui.dp(22))
    t.addView(ui.text(word("EEEE"), 20f, C.BLUE_INK, ui.bold), ui.lp(w = WRAP))
    t.addView(ui.text("${d.dayOfMonth}", 112f, C.INK, ui.bold).apply { letterSpacing = -0.05f; setLineSpacing(0f, 1f) }, ui.lp(w = WRAP).apply { topMargin = -ui.dp(8); bottomMargin = -ui.dp(10) })
    t.addView(ui.text(word("MMMM") + ", " + hours, 18f, C.INK, ui.medium), ui.lp(w = WRAP))
    c.addView(t)
    c.addView(hair())
    if (b.code.isNotEmpty()) {
        val k = ui.col()
        k.gravity = Gravity.CENTER_HORIZONTAL
        k.setPadding(ui.dp(12), ui.dp(16), ui.dp(12), ui.dp(16))
        k.addView(ui.text("Codice", 14f, C.MUTED, ui.medium), ui.lp(w = WRAP))
        k.addView(ui.text(b.code, 38f, C.INK, ui.bold).apply { letterSpacing = 0.08f; setLineSpacing(0f, 1f) }.oneLine(), ui.lp(w = WRAP, top = 2))
        c.addView(k)
        c.addView(hair())
    }
    val r = ui.row()
    r.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    r.addView(logo(o.supplier))
    val n = ui.col()
    n.addView(ui.text(Orders.name(o.supplier), 17f, C.INK, ui.bold).oneLine())
    n.addView(ui.text(Orders.line(o, arrivals), 14f, C.MUTED).oneLine(), ui.lp(top = 2))
    r.addView(n, ui.lp(w = 0, weight = 1f, start = 12))
    c.addView(r)
    body.addView(c, ui.lp(top = 18))
    body.addView(ui.text("Da dire al fornitore", 14f, C.MUTED, ui.medium).apply { setPadding(ui.dp(4), 0, 0, 0) }, ui.lp(top = 18))
    body.addView(ui.text("«Va bene " + word("EEEE d MMMM") + ", " + hours + "." + (if (b.code.isNotEmpty()) " Il codice è ${b.code}." else "") + "»", 18f, C.INK, ui.medium).apply {
        setPadding(ui.dp(4), 0, ui.dp(4), 0); setLineSpacing(0f, 1.2f)
    }, ui.lp(top = 5))
    root.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }, ui.lp(h = 0, weight = 1f))
    root.addView(footBar(actButton("Sposta", line = true) {
        // the order as the server has it now (the booking's id, the other orders of the truck)
        val now = arrivals?.open?.firstOrNull { it.id == o.id } ?: o
        slide = 1
        showBook(now, { slide = -1; showBooked(now, day, then) }, then)
    } to 1f, actButton("Fatto") { done() } to 1.6f))
    showFull(root, dark = false, back = done)
    buzz(30)
}
