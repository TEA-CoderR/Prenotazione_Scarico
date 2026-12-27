package it.casate.scanner

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

/**
 * «Prenota scarico» and «Merce arrivata» in the look of 2026-12-27; what they do is the same as before (logic in Dock.kt).
 *
 *   Prenota scarico: search · orders to book · orders booked → one month at a time with the free places of each day →
 *                    Bancali · Colli · «Prenota 29 dicembre» → «Prenotato» with the code and what to say to the supplier.
 *   Merce arrivata:  which order → the camera → one page: Bolla (photos read by the scanner, DDT / Fattura, number, amount) ·
 *                    Com'è arrivato? (Tutto / Manca / Respinto, colli, bancali, note, who received) → Conferma.
 * SAN FILIPPO also handles the BMS orders (same dock): their line says «BMS».
 */

private fun failText(e: Throwable?): String = if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi."

/** The site's page where a delivery is registered with a photo or a scan of the note (after three unreadable photos). */
private fun MainActivity.sitePage(): String = api.baseUrl.removePrefix("https://").removePrefix("http://").trimEnd('/') + "/negozio/arrivi"

/** Loads «Ordini e arrivi» if needed, then runs `then` with it (or shows why not). */
private fun MainActivity.withArrivals(then: (ArrivalsView) -> Unit) {
    arrivals?.let { if (System.currentTimeMillis() - arrivalsAt < 60_000) return then(it) }
    val wait = v5.busy("Caricamento degli ordini…")
    io.execute {
        val r = runCatching { api.fetchArrivals() }
        main.post {
            wait.close()
            val v = r.getOrNull()
            if (v == null) {
                val e = r.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                v5.notice("Ordini non disponibili", failText(e))
                return@post
            }
            arrivals = v
            arrivalsAt = System.currentTimeMillis()
            then(v)
        }
    }
}

/** «Ordine 1612 · BMS · 38 colli» */
private fun MainActivity.orderSub(o: AOrder): String = listOfNotNull(orderName(o), o.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }).joinToString(" · ")

/** The orders by when they come: today, late, the next days, without a day. */
private fun byDay(av: ArrivalsView, open: List<AOrder>): List<AOrder> = open.sortedWith(compareBy({
    val d = it.booking?.date ?: it.expected
    when { d == null -> 3; d == av.today && !it.late -> 0; it.late || d < av.today -> 1; else -> 2 }
}, { it.booking?.date ?: it.expected ?: "9999" }, { it.supplier }))

/** Names of the full list that fit what was typed and have no open order, plus the typed name as a new supplier. */
private fun MainActivity.otherNames(av: ArrivalsView, q: String): List<Pair<String, Boolean>> {
    if (Dock.norm(q).length < 2) return emptyList()
    val names = Dock.picks(Dock.singles(av.open), av.suppliers, q).filter { it.group == null }.map { it.name to false }
    val exact = (names.map { it.first } + av.open.map { it.supplier }).any { Dock.norm(it) == Dock.norm(q) }
    return if (exact) names else names + (q.trim().uppercase() to true)
}

private fun hitOrder(o: AOrder, q: String): Boolean {
    val k = Dock.norm(q)
    return k.isEmpty() || Dock.norm(o.supplier).contains(k) || Dock.norm(o.supplier).replace(" ", "").contains(k.replace(" ", "")) || Dock.norm(o.orderNo.orEmpty()).contains(k)
}

// ---------------------------------------------------------------- what else to do with an order (⋯)
internal fun MainActivity.arrivalActions(o: AOrder) {
    val b = o.booking ?: return
    v5.choose(o.supplier, orderName(o) + " · scarico " + Arrivals.bookingText(b), listOf(
        Opt("Sposta scarico", icon = I5.CAL) { showBookDay(o.supplier, listOf(o)) },
        Opt("Merce arrivata", icon = I5.CAM) { showReceive(o, autoCamera = true) },
        Opt("Annulla prenotazione", icon = I5.X, danger = true) { cancelBooking(o) },
    ))
}

private fun MainActivity.cancelBooking(o: AOrder) {
    val b = o.booking ?: return
    val same = arrivals?.open.orEmpty().count { it.booking?.id == b.id && b.id > 0 }
    v5.ask("Annullare la prenotazione?", "${o.supplier} · " + Arrivals.bookingText(b) + "\nIl posto torna libero" +
        (if (same > 1) " (vale per tutti gli ordini dello stesso camion)." else ".") + " Gli ordini restano in elenco.", "Annulla", K5.RED, "Indietro") {
        val wait = v5.busy("Annullamento…")
        io.execute {
            val r = runCatching { api.cancelArrivalBooking(o.id) }
            main.post {
                wait.close()
                if (r.isFailure) { v5.notice("Non annullato", failText(r.exceptionOrNull())); return@post }
                toast("Prenotazione annullata: ${o.supplier}")
                arrivalsAt = 0
                loadArrivals(force = true)
                render()
            }
        }
    }
}

// ---------------------------------------------------------------- Prenota scarico: which order
internal fun MainActivity.showBookSearch(typed: String = ""): Unit = withArrivals { av ->
    val lists = ui.col()
    fun draw(q: String) {
        lists.removeAllViews()
        val open = byDay(av, av.open).filter { hitOrder(it, q) }
        val toBook = open.filter { it.booking == null }
        val booked = open.filter { it.booking != null }.sortedBy { it.booking?.date }
        if (toBook.isNotEmpty()) {
            lists.addView(v5.sec("Da prenotare", "${toBook.size}"))
            val g = v5.grp()
            for (o in toBook) g.addView(v5.row(v5.mark(o.supplier), o.supplier, orderSub(o),
                v5.text(if (o.expected == av.today) "oggi" else if (o.expected == null) "—" else day5(o.expected), 13f, if (o.late) K5.RED else K5.MUT, 600).oneLine()) {
                showBookDay(o.supplier, listOf(o))
            })
            lists.addView(g, v5.grpLp())
        }
        if (booked.isNotEmpty()) {
            lists.addView(v5.sec("Già prenotati", "${booked.size}"))
            val g = v5.grp()
            for (o in booked) g.addView(v5.row(v5.mark(o.supplier), o.supplier, orderWhen(o, av.today), v5.state("Prenotato"), chevron = false) { showBookDay(o.supplier, listOf(o)) })
            lists.addView(g, v5.grpLp())
        }
        val other = otherNames(av, q)
        if (other.isNotEmpty()) {
            lists.addView(v5.sec("Senza ordine in elenco"))
            val g = v5.grp()
            for ((n, add) in other) g.addView(v5.row(if (add) v5.icon(I5.PLUS, 22, K5.BLUE, 2.2f) else v5.mark(n), if (add) "Nuovo fornitore «$n»" else n, null, size = if (add) 15f else 16f) { showBook(av, n, null) })
            lists.addView(g, v5.grpLp())
        }
        if (lists.childCount == 0) lists.addView(v5.empty("Nessun ordine da prenotare"))
    }
    val (field, edit) = v5.search("Cerca fornitore", typed) { draw(it) }
    val head = ui.col()
    head.addView(v5.hdr("Prenota scarico", right = v5.newPill { showNewOrder(1) { showBookSearch() } }) { hideKeyboard(edit); render() })
    head.addView(field, ui.lp(h = ui.dp(46), start = 16).apply { marginEnd = ui.dp(16) })
    draw(typed)
    v5.open(v5.page(head, lists, bottom = 30)) { hideKeyboard(edit); render() }
}

internal fun MainActivity.showBookDay(supplier: String, orders: List<AOrder>): Unit = withArrivals { av ->
    // the orders as they are now (the list may have been loaded before a booking)
    val fresh = orders.map { o -> av.open.firstOrNull { it.id == o.id } ?: o }
    // one order per booking: several of the same supplier → which one first
    if (fresh.size <= 1) return@withArrivals showBook(av, supplier, fresh.firstOrNull())
    v5.choose(supplier, "Quale ordine prenoti?", fresh.map { o ->
        Opt(orderName(o), listOfNotNull(o.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }, o.booking?.let { "Prenotato " + Arrivals.bookingText(it) } ?: "Da prenotare").joinToString(" · "),
            icon = I5.CAL) { showBook(av, supplier, o) }
    })
}

// ---------------------------------------------------------------- Prenota scarico: which day
/** One month of days with their free places; ‹ › change month (up to two months ahead). */
private class Month5(private val a: MainActivity, private val today: LocalDate, private val onPick: (CalDay) -> Unit) {
    private val v = a.v5
    private val ui = a.ui
    var days: Map<String, CalDay> = emptyMap()
        set(m) {
            field = m
            months = (m.keys + today.toString()).mapNotNull { runCatching { LocalDate.parse(it).withDayOfMonth(1) }.getOrNull() }.distinct().sorted()
            paint()
        }
    var chosen: String? = null
    var here: String? = null
    private var months: List<LocalDate> = listOf(today.withDayOfMonth(1))
    private var page = 0
    val view: LinearLayout = ui.col().apply { background = ui.bg(K5.CARD, 24); setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(8)) }

    fun goTo(date: String) { page = months.indexOf(LocalDate.parse(date).withDayOfMonth(1)).coerceAtLeast(0); paint() }

    fun paint() {
        view.removeAllViews()
        val m = months.getOrNull(page) ?: return
        val h = ui.row()
        h.setPadding(ui.dp(8), 0, 0, ui.dp(4))
        h.addView(v.text(m.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALIAN)).replaceFirstChar { it.uppercase() }, 17f, K5.INK, 700), ui.lp(w = 0, weight = 1f))
        fun arrow(spec: Icons.Spec, d: Int, desc: String) {
            val ok = page + d in months.indices
            val b = v.ib(spec, desc, 22, K5.BLUE, 2.2f) { if (ok) { page += d; paint() } }
            b.alpha = if (ok) 1f else 0.25f
            b.isEnabled = ok
            h.addView(b)
        }
        arrow(I5.BACK, -1, "Mese prima")
        arrow(I5.CHEV, 1, "Mese dopo")
        view.addView(h)
        val wk = ui.row()
        wk.setPadding(0, 0, 0, ui.dp(4))
        for (w in listOf("L", "M", "M", "G", "V", "S", "D")) wk.addView(v.text(w, 11.5f, K5.GREY, 600).apply { gravity = Gravity.CENTER }, ui.lp(w = 0, weight = 1f))
        view.addView(wk)
        var row = ui.row()
        var n = 0
        fun put(x: View) {
            row.addView(x, LinearLayout.LayoutParams(0, ui.dp(54), 1f).apply { if (n % 7 > 0) marginStart = ui.dp(2) })
            if (++n % 7 == 0) { view.addView(row, ui.lp(top = if (n > 7) 2 else 0)); row = ui.row() }
        }
        repeat(m.dayOfWeek.value - 1) { put(View(a)) }
        for (k in 1..m.lengthOfMonth()) {
            val date = m.withDayOfMonth(k)
            val iso = date.toString()
            val d = days[iso]
            val free = Dock.places(d)?.first
            val on = chosen == iso
            val open = free != null && free > 0 && iso != here
            val c = ui.col()
            c.gravity = Gravity.CENTER
            if (on) c.background = ui.bg(K5.BLUE, 14)
            else if (date == today) c.background = GradientDrawable().apply { cornerRadius = ui.dpf(14f); setStroke(Math.round(ui.dpf(1.5f)), K5.BLUE) }
            val num = v.text("$k", 16f, when { on -> Color.WHITE; open || iso == here -> K5.INK; else -> K5.CHEV }, 700)
            if (free == 0 && !on && iso != here) ui.struck(num)
            c.addView(num, ui.lp(w = ui.WRAP))
            val (t, fg) = when {
                iso == here -> "ora qui" to K5.GREEN
                free == null -> "·" to Color.TRANSPARENT
                free == 0 -> "pieno" to K5.CHEV
                else -> "$free lib." to if (free <= 2) K5.AMBER else K5.GREEN
            }
            c.addView(v.text(t, 10f, if (on) Color.WHITE else fg, 600).oneLine(), ui.lp(w = ui.WRAP, top = 1))
            if (open) {
                c.contentDescription = Arrivals.longDay(iso) + ", $free posti liberi"
                ui.tap(c, 14, on) { c.haptic(); chosen = iso; paint(); onPick(d!!) }
            }
            put(c)
        }
        while (n % 7 != 0) put(View(a))
    }
}

/** The day of one order (null = a supplier without an order here: one is added first). */
private fun MainActivity.showBook(av: ArrivalsView, supplier: String, o: AOrder?) {
    val home = av.home
    var forStore = home
    var pick: CalDay? = null
    var colli = o?.booking?.parcels ?: 0
    var pallets = o?.booking?.pallets ?: 0
    val booked = o?.booking
    fun leave() = showBookSearch()

    val body = ui.col()
    val head = ui.row()
    head.setPadding(ui.dp(20), 0, ui.dp(20), 0)
    head.addView(v5.logo(supplier, 40))
    head.addView(v5.text(if (o != null) orderSub(o) else "Nessun ordine in elenco: lo aggiungo", 13.5f, K5.MUT, 400).lines(2), ui.lp(w = 0, weight = 1f, start = 12))
    val places = v5.text("", 12f, K5.GREY, 500).oneLine()
    head.addView(places, ui.lp(w = ui.WRAP, start = 10))
    body.addView(head)
    if (o == null && av.dock.size > 1) {
        val slot = ui.col()
        fun seg() { slot.removeAllViews(); slot.addView(v5.seg(av.dock.map { "Per " + it.second }, av.dock.indexOfFirst { it.first == forStore }) { forStore = av.dock[it].first; seg() }) }
        seg()
        body.addView(slot, v5.grpLp(14))
    }
    if (booked != null) {
        val g = v5.grp()
        g.addView(v5.row(v5.icon(I5.CAL, 22, K5.GREEN, 2f), "Prenotato " + Arrivals.bookingText(booked),
            listOfNotNull(booked.code.takeIf { it.isNotEmpty() }?.let { "Codice $it" }, booked.pallets.takeIf { it > 0 }?.let { "$it " + if (it == 1) "bancale" else "bancali" }).joinToString(" · "),
            v5.pill("Annulla", K5.RED) { cancelBooking(o) }.apply { contentDescription = "Annulla prenotazione" }, size = 15f))
        body.addView(g, v5.grpLp(14))
    }
    val dock = ui.col()
    lateinit var book: () -> Unit
    fun paintDock() {
        dock.removeAllViews()
        val d = pick ?: return
        val two = ui.row()
        fun small(label: String, max: Int, get: () -> Int, set: (Int) -> Unit, start: Int) {
            val c = ui.row()
            c.background = ui.bg(K5.CARD, 14)
            c.setPadding(ui.dp(10), ui.dp(6), ui.dp(4), ui.dp(6))
            c.addView(v5.text(label, 13f, K5.MUT, 600).oneLine(), ui.lp(w = 0, weight = 1f))
            c.addView(v5.keys(get(), max, 32, 18f, 28, Color.WHITE) { set(it) })
            two.addView(c, ui.lp(w = 0, weight = 1f, start = start))
        }
        small("Bancali", 33, { pallets }, { pallets = it }, 0)
        small("Colli", 999, { colli }, { colli = it }, 10)
        dock.addView(v5.dock(two, v5.btn((if (booked != null) "Sposta al " else "Prenota ") + Arrivals.longDay(d.date).substringAfter(' ')) { book() }.apply { layoutParams = ui.lp(h = ui.dp(52), top = 10) }))
    }
    val today = runCatching { LocalDate.parse(av.today) }.getOrDefault(LocalDate.now())
    val cal = Month5(this, today) { pick = it; paintDock() }
    cal.here = booked?.date
    cal.paint()
    body.addView(cal.view, v5.grpLp(14))
    val note = v5.note("Caricamento del calendario…")
    body.addView(note)

    book = fun() {
        val d = pick ?: return
        val wait = v5.busy("Prenotazione…")
        io.execute {
            val r = runCatching {
                val id = o?.id ?: api.addManualOrder(supplier, "", "Prenotato al telefono", forStore.takeIf { it != home && it >= 0 })
                api.bookArrival(id, d.date, "day", pallets, emptyList(), colli)
            }
            main.post {
                wait.close()
                val code = r.getOrNull()
                if (code == null) { v5.notice("Non prenotato", failText(r.exceptionOrNull())); return@post }
                arrivalsAt = 0
                loadArrivals(force = true)
                showBooked(supplier, d.date, CalSlot("day", d.slots.first().time, d.slots.last().endTime, 0, 0), code, pallets,
                    o?.let { x -> x.orderNo?.let { it + if (x.entityCode >= 0 && x.entityCode != home) " (${x.store})" else "" } })
            }
        }
    }

    val page = v5.page(v5.hdr("Prenota scarico") { leave() }, body, dock, bottom = 30)
    v5.open(page) { leave() }
    io.execute {
        val r = runCatching { api.fetchCalendar() }
        main.post {
            if (!fullScreen || !page.isAttachedToWindow) return@post
            val v = r.getOrNull()
            if (v == null) { note.text = failText(r.exceptionOrNull()); note.setTextColor(K5.RED); return@post }
            note.text = "Si può prenotare fino a 2 mesi da oggi"
            val first = v.firstOrNull { it.slots.isNotEmpty() }
            fun h(t: String) = t.removeSuffix(":00").trimStart('0').ifEmpty { "0" }
            if (first != null) places.text = "${Dock.places(first)?.second ?: 5} posti · ${h(first.slots.first().time)}–${h(first.slots.last().endTime)}"
            if (TestHook.open == "pick") { TestHook.open = null; pick = Dock.quickDays(v).drop(1).firstOrNull { (Dock.places(it)?.first ?: 0) > 0 }; cal.chosen = pick?.date }
            cal.days = v.associateBy { it.date }
            (pick?.date ?: booked?.date)?.let { cal.goTo(it) }
            paintDock()
        }
    }
}

/** − n + with small square keys (`fill` = their colour): 32 in the booking bar, 34 in «Merce arrivata». */
internal fun V5.keys(value: Int, max: Int, key: Int, size: Float, minW: Int, fill: Int, spread: Boolean = false, onChange: (Int) -> Unit): LinearLayout {
    val r = stepper(value, 0, max, onChange = onChange)
    r.background = null
    for (k in listOf(0, 2)) (r.getChildAt(k) as android.widget.TextView).apply {
        layoutParams = LinearLayout.LayoutParams(ui.dp(key), ui.dp(key))
        background = ui.ripple(ui.bg(fill, 10), 10)
        setTextColor(K5.INK)
        px(if (key >= 34) 20f else 18f)
    }
    (r.getChildAt(1) as android.widget.TextView).apply { px(size); minWidth = ui.dp(minW); if (spread) layoutParams = ui.lp(w = 0, weight = 1f) }
    if (spread) r.layoutParams = ui.lp()
    return r
}

// ---------------------------------------------------------------- Prenotato: read it to the supplier
internal fun MainActivity.showBooked(supplier: String, date: String, slot: CalSlot, code: String, pallets: Int, orders: String?) {
    val dd = LocalDate.parse(date)
    fun h(t: String) = t.removeSuffix(":00").trimStart('0').ifEmpty { "0" }
    val b = ui.col()
    b.setPadding(ui.dp(24), ui.dp(10), ui.dp(24), 0)
    b.gravity = Gravity.CENTER_HORIZONTAL
    val mark = FrameLayout(this)
    mark.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(ui.dp(3), K5.GREEN) }
    mark.addView(v5.icon(I5.CHECK, 44, K5.GREEN, 2.6f), FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.CENTER))
    Motion.pop(mark, 180)
    b.addView(mark, LinearLayout.LayoutParams(ui.dp(84), ui.dp(84)).apply { topMargin = ui.dp(10) })
    fun line(s: String, size: Float, color: Int, weight: Int, top: Int) = v5.text(s, size, color, weight).apply { gravity = Gravity.CENTER }.also { b.addView(it, ui.lp(top = top)) }
    line("Prenotato", 28f, K5.INK, 800, 18)
    line(listOfNotNull(supplier, "${dd.dayOfMonth} " + Arrivals.longDay(date).substringAfterLast(' '), "${h(slot.time)}–${h(slot.endTime)}",
        pallets.takeIf { it > 0 }?.let { "$it " + if (it == 1) "bancale" else "bancali" }).joinToString(" · "), 16f, K5.MUT, 500, 4)
    orders?.takeIf { it.isNotBlank() }?.let { line("Ordine $it", 14f, K5.GREY, 500, 4) }
    if (code.isNotEmpty()) {
        line("CODICE", 12.5f, K5.MUT, 600, 26).letterSpacing = 0.08f
        line(code, 40f, K5.INK, 2, 0).letterSpacing = 0.08f
    }
    val say = ui.row(Gravity.TOP)
    say.background = ui.bg(K5.CARD, 18)
    say.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
    say.addView(v5.icon(I5.PHONE, 22))
    val w = ui.col()
    w.addView(v5.text("Da dire al fornitore", 13f, K5.MUT, 600))
    w.addView(v5.text("«Va bene " + Arrivals.longDay(date).substringBefore(' ') + " ${dd.dayOfMonth}, " + Dock.sayHours(slot.time, slot.endTime).replace(":00", "") + ".»", 17f, K5.INK, 500), ui.lp(top = 4))
    say.addView(w, ui.lp(w = 0, weight = 1f, start = 12))
    b.addView(say, ui.lp(top = 26))
    val two = ui.row()
    two.addView(v5.btn("Sposta", K5.CARD) {
        withArrivals { av ->
            val same = av.open.filter { Dock.norm(it.supplier) == Dock.norm(supplier) }
            showBookDay(supplier, same.filter { it.booking?.code == code }.ifEmpty { same })
        }
    }, ui.lp(w = ui.dp(120), h = ui.dp(52)))
    two.addView(v5.btn("Fatto") { render() }, ui.lp(w = 0, h = ui.dp(52), weight = 1f, start = 10))
    val head = ui.row()
    head.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
    head.addView(v5.ib(I5.X, "Chiudi", 24) { render() })
    v5.open(v5.page(head, b, v5.dock(two))) { render() }
    beep(Kind.ORDER)
}

// ---------------------------------------------------------------- Merce arrivata: which order
internal fun MainActivity.showReceivePick(): Unit = withArrivals { av ->
    val list = ui.col()
    fun draw(q: String) {
        list.removeAllViews()
        val open = byDay(av, av.open).filter { hitOrder(it, q) }
        if (open.isNotEmpty()) {
            val g = v5.grp()
            for (o in open) {
                val (s, bad) = orderState(o, av.today)
                // our own logo says who it is; without one the name is written
                val logo = V5.logoRes(o.supplier) != 0
                g.addView(v5.row(v5.mark(o.supplier, 34), if (logo) orderName(o) else o.supplier, if (logo) s else orderName(o) + " · " + s, size = 15f, subColor = if (bad) K5.RED else K5.GREY) { showReceive(o, autoCamera = true) }
                    .apply { contentDescription = o.supplier })
            }
            list.addView(g, v5.grpLp(14))
        }
        val other = otherNames(av, q)
        if (other.isNotEmpty()) {
            list.addView(v5.sec("Senza ordine in elenco"))
            val g = v5.grp()
            for ((n, add) in other) g.addView(v5.row(if (add) v5.icon(I5.PLUS, 22, K5.BLUE, 2.2f) else v5.mark(n, 34), if (add) "Nuovo fornitore «$n»" else n, null, size = 15f) { receiveUnknown(n) })
            list.addView(g, v5.grpLp())
        }
        if (list.childCount == 0) list.addView(v5.empty("Nessun ordine in arrivo"))
    }
    val (field, edit) = v5.search("Cerca fornitore o ordine") { draw(it) }
    val head = ui.col()
    head.addView(v5.hdr("Merce arrivata", right = v5.newPill { showNewOrder(2) { showReceivePick() } }) { hideKeyboard(edit); render() })
    head.addView(v5.text("Di chi è la merce arrivata?", 14f, K5.MUT, 500), ui.lp(start = 20, bottom = 12))
    head.addView(field, ui.lp(h = ui.dp(46), start = 16).apply { marginEnd = ui.dp(16) })
    draw("")
    v5.open(v5.page(head, list, bottom = 30)) { hideKeyboard(edit); render() }
}

/** A delivery the program does not know: (SAN FILIPPO: for which store), an order is added, then the note. */
private fun MainActivity.receiveUnknown(name: String) {
    val av = arrivals
    val dock = av?.dock.orEmpty()
    val s = name.trim().uppercase()
    if (s.length < 2) return toast("Scrivi il fornitore")
    fun go(forStore: Int) {
        val wait = v5.busy("Un momento…")
        io.execute {
            val r = runCatching { api.addManualOrder(s, "", "Consegna non prevista", forStore.takeIf { it != av?.home && it >= 0 }) }
            main.post {
                wait.close()
                val id = r.getOrNull() ?: run { v5.notice("Non aggiunto", failText(r.exceptionOrNull())); return@post }
                arrivalsAt = 0
                showReceive(AOrder(id, s, null, null, "ordered", true, false, 0, 0, null, null, null, 0, manual = true,
                    entityCode = forStore, store = dock.firstOrNull { it.first == forStore }?.second.orEmpty()), autoCamera = true)
            }
        }
    }
    if (dock.size > 1) v5.choose(s, "Nessun ordine in elenco: per quale negozio è la merce?", dock.map { (code, n) -> Opt(n, null, icon = I5.STORE) { go(code) } })
    else go(av?.home ?: -1)
}

// ---------------------------------------------------------------- Merce arrivata: one page
private val REFUSE_WHY = listOf("damaged" to "Imballo danneggiato", "wrong_goods" to "Merce sbagliata", "wrong_qty" to "Quantità sbagliata",
    "no_ddt" to "Senza DDT", "other" to "Altro motivo")

/** One photo of the note and what the scanner read on it. */
private class Page(val jpeg: ByteArray, val read: BollaRead)

/** White field of the grey boxes, 42 high. */
private fun V5.white(hint: String, weight: Int = 500): EditText = edit(hint, size = 15f, weight = weight).apply {
    background = ui.bg(Color.WHITE, 12)
    setPadding(ui.dp(12), 0, ui.dp(12), 0)
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
}

/**
 * Registers a delivery on one page: Bolla (the camera opens at once; the note must be read (Dock.read) before Conferma, or
 * be registered on the site after [Dock.TRIES_FOR_SITE] photos) · Com'è arrivato? (Tutto / Manca / Respinto) · who received.
 */
internal fun MainActivity.showReceive(o: AOrder, autoCamera: Boolean = false, test: Boolean? = null) {
    val key = UUID.randomUUID().toString()
    val av = arrivals
    val home = av?.home ?: -1
    val pages = mutableListOf<Page>()
    var failed: Page? = null                          // the last photo that could not be read
    var tries = 0
    var checking = false
    var result = 0                                    // 0 all · 1 something missing · 2 refused
    var reason = ""
    var pallets = 0
    var colli = 0
    var docType = "ddt"
    val names = av?.receivers.orEmpty()
    var receiver = Dock.receiver(api.lastReceiver, names) ?: names.firstOrNull().orEmpty()
    val tones = listOf(K5.GREEN, K5.AMBER, K5.RED)

    val num = v5.white("Numero *", 600).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
    val amount = v5.white("Importo € (facoltativo)").apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
    val note = v5.white("").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
    fun filled() = result != 0 || pallets > 0 || colli > 0 || reason.isNotEmpty() || listOf(num, note, amount).any { it.text.isNotBlank() }
    fun leave() {
        if (pages.isEmpty() && failed == null && !filled()) return render()
        v5.ask("Uscire senza registrare?", "La foto della bolla e quello che hai inserito si perdono.", "Esci", K5.RED, "Resta") { render() }
    }

    val body = ui.col()
    val top = ui.row()
    top.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(4))
    top.addView(v5.logo(o.supplier, 36))
    top.addView(v5.text(orderName(o), 13.5f, K5.MUT, 400).lines(2), ui.lp(w = 0, weight = 1f, start = 12))
    if (o.boxes > 0) {
        val c = ui.col()
        c.gravity = Gravity.END
        c.addView(v5.text("${o.boxes}", 20f, K5.INK, 800), ui.lp(w = ui.WRAP))
        c.addView(v5.text(if (o.boxes == 1) "collo ordinato" else "colli ordinati", 11f, K5.GREY, 500), ui.lp(w = ui.WRAP))
        top.addView(c, ui.lp(w = ui.WRAP, start = 12))
    }
    body.addView(top)
    fun box(title: String): LinearLayout {
        val c = ui.col()
        c.background = ui.bg(K5.CARD, 22)
        c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
        c.addView(v5.text(title, 13f, K5.GREY, 700), ui.lp(bottom = 10))
        body.addView(c, v5.grpLp(10))
        return c
    }

    // ---- Bolla
    val bolla = box("Bolla *")
    val shots = ui.col()
    bolla.addView(shots)
    val docRow = ui.row()
    val docSeg = FrameLayout(this)
    fun paintDoc() {
        docSeg.removeAllViews()
        docSeg.addView(v5.seg(listOf("DDT", "Fattura"), if (docType == "ddt") 0 else 1) { docType = if (it == 0) "ddt" else "fattura"; paintDoc() }.apply { background = ui.bg(K5.KEY, 12) })
    }
    paintDoc()
    docRow.addView(docSeg, ui.lp(w = ui.dp(150)))
    docRow.addView(num, LinearLayout.LayoutParams(0, ui.dp(42), 1f).apply { marginStart = ui.dp(8) })
    bolla.addView(docRow, ui.lp(top = 12))
    bolla.addView(amount, ui.lp(h = ui.dp(42), top = 8))

    // ---- Com'è arrivato?
    val how = box("Com'è arrivato?")
    val seg = ui.row()
    how.addView(seg)
    val goods = ui.row()
    fun count(label: String, max: Int, set: (Int) -> Unit, start: Int) {
        val c = ui.col()
        c.background = ui.bg(Color.WHITE, 14)
        c.setPadding(ui.dp(12), ui.dp(8), ui.dp(8), ui.dp(8))
        c.addView(v5.text(label, 12f, K5.GREY, 600))
        c.addView(v5.keys(0, max, 34, 22f, 30, K5.CARD, spread = true) { set(it) }, ui.lp(top = 2))
        goods.addView(c, ui.lp(w = 0, weight = 1f, start = start))
    }
    val hints = FlowLayout(this, ui.dp(6), ui.dp(6))
    fun paintHints() {
        hints.removeAllViews()
        if (note.hasFocus()) for (h in Dock.noteHints(note.text.toString(), pallets)) hints.addView(v5.pill(h, K5.BLUE, Color.WHITE, 32) { note.setText(h); note.setSelection(h.length); hideKeyboard(note); hints.removeAllViews() })
        hints.visibility = if (hints.childCount > 0) View.VISIBLE else View.GONE
    }
    count("Colli", 999, { colli = it }, 0)
    count("Bancali", 33, { pallets = it; paintHints() }, 10)
    how.addView(goods, ui.lp(top = 12))
    val why = FlowLayout(this, ui.dp(8), ui.dp(8))
    how.addView(why, ui.lp(top = 12))
    how.addView(note, ui.lp(h = ui.dp(42), top = 10))
    how.addView(hints, ui.lp(top = 8))
    note.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) = paintHints()
    })
    note.setOnFocusChangeListener { _, _ -> paintHints() }
    paintHints()
    val by = ui.row()
    fun paintBy() {
        by.removeAllViews()
        by.addView(v5.icon(I5.USER, 18, K5.FAINT))
        by.addView(v5.text("Ricevuto da", 14f, K5.MUT, 500), ui.lp(w = ui.WRAP, start = 10))
        by.addView(v5.text(receiver.ifEmpty { "—" }, 14f, K5.INK, 700).oneLine(), ui.lp(w = 0, weight = 1f, start = 4))
        by.addView(v5.text(if (receiver.isEmpty()) "Scegli" else "Cambia", 14f, K5.BLUE, 600), ui.lp(w = ui.WRAP, start = 8))
    }
    fun chooseReceiver(typed: String = "") = v5.askName("Chi ha ricevuto?", names, typed) { receiver = it; paintBy() }
    by.contentDescription = "Ricevuto da"
    ui.tap(by, 10) { chooseReceiver() }
    how.addView(by, ui.lp(top = 10))
    paintBy()

    lateinit var paintDock: () -> Unit
    lateinit var paintShots: () -> Unit
    fun paintWhy() {
        why.removeAllViews()
        for ((k, l) in REFUSE_WHY) why.addView(v5.pill(l, if (reason == k) Color.WHITE else K5.MUT, if (reason == k) K5.RED else Color.WHITE, 36) { reason = k; paintWhy(); paintDock() })
    }
    fun paintHow() {
        seg.removeAllViews()
        listOf("Tutto" to I5.CHECK, "Manca" to I5.BOX, "Respinto" to I5.X).forEachIndexed { k, (l, i) ->
            val on = result == k
            val c = ui.row(Gravity.CENTER)
            c.background = ui.bg(if (on) tones[k] else Color.WHITE, 12)
            c.addView(v5.icon(i, 17, if (on) Color.WHITE else K5.FAINT, 2.4f))
            c.addView(v5.text(l, 14f, if (on) Color.WHITE else K5.MUT, 700).oneLine(), ui.lp(w = ui.WRAP, start = 6))
            c.contentDescription = l
            ui.tap(c, 12, on) { c.haptic(); result = k; paintHow(); paintDock() }
            seg.addView(c, LinearLayout.LayoutParams(0, ui.dp(44), 1f).apply { if (k > 0) marginStart = ui.dp(6) })
        }
        goods.visibility = if (result == 2) View.GONE else View.VISIBLE
        why.visibility = if (result == 2) View.VISIBLE else View.GONE
        note.hint = when (result) { 1 -> "Cosa manca? *"; 2 -> "Nota (facoltativa)"; else -> "Nota (facoltativa) · es. 3 EPAL" }
    }
    paintWhy()

    val bar = ui.col()

    // ---- the photos
    fun noDdt() = result == 2 && reason == "no_ddt"
    // the check (Ocr + Dock.read) runs on its own thread: the recognition takes a second or two
    fun runCheck(jpeg: ByteArray, page: Int) {
        checking = true
        if (page == 1) tries++
        paintShots(); paintDock()
        Thread {
            val read = runCatching { val r = Ocr.read(jpeg); Dock.read(r.lines, o.supplier, r.look, r.width, r.height, page) }
                .getOrElse { BollaRead(false, listOf("Non sono riuscito a leggere la foto: rifalla"), 0, 0, null, null, null, "ddt", "") }
            main.post {
                checking = false
                if (!fullScreen) return@post
                val p = Page(jpeg, read)
                if (read.readable) { pages += p; failed = null; beep(Kind.ORDER) } else failed = p
                paintShots(); paintDock()
            }
        }.start()
    }
    fun takePhoto() {
        if (checking) return
        if (pages.size >= Dock.MAX_PAGES) return toast("Al massimo ${Dock.MAX_PAGES} pagine")
        val page = pages.size + 1
        onPhoto = { b -> if (b != null) runCheck(b, page) else paintDock() }
        // page 1 bigger (it must stay readable for the office), the others smaller: all together stay under the upload limit
        if (!Photos.take(this, 1600, if (page == 1) 600_000 else 330_000)) { onPhoto = null; toast("Fotocamera non disponibile su questo scanner") }
    }
    fun thumb(p: Page, bad: Boolean): View {
        val f = FrameLayout(this)
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = ui.bg(Color.WHITE, 10) }
        BitmapFactory.decodeByteArray(p.jpeg, 0, p.jpeg.size)?.let { b -> iv.setImageBitmap(b) }
        f.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        f.foreground = ui.bg(Color.TRANSPARENT, 10, if (bad) K5.RED else 0xFFD8D8D0.toInt(), if (bad) 2 else 1)
        val lens = FrameLayout(this)
        lens.background = ui.circle(0xBF0B1220.toInt())
        lens.addView(v5.icon(I5.ZOOM, 13, Color.WHITE, 2.2f), FrameLayout.LayoutParams(ui.dp(13), ui.dp(13), Gravity.CENTER))
        f.addView(lens, FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, ui.dp(4), ui.dp(4)) })
        f.contentDescription = "Foto della bolla"
        f.setOnClickListener { val all = pages.map { it.jpeg } + listOfNotNull(failed?.jpeg); PhotoViewer.show(this, "Bolla", all, all.indexOfFirst { it === p.jpeg }.coerceAtLeast(0)) }
        f.layoutParams = LinearLayout.LayoutParams(ui.dp(64), ui.dp(84))
        return f
    }
    paintShots = {
        shots.removeAllViews()
        val bad = failed
        val r = ui.row(Gravity.TOP)
        for ((k, p) in pages.withIndex()) r.addView(thumb(p, false).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = if (k > 0) ui.dp(8) else 0 })
        if (bad != null) r.addView(thumb(bad, true).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = if (pages.isNotEmpty()) ui.dp(8) else 0 })
        if (pages.size < Dock.MAX_PAGES || checking) {
            val add = ui.row(Gravity.CENTER)
            val c = if (bad != null) K5.RED else K5.BLUE
            add.background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = ui.dpf(12f); setStroke(ui.dp(2), if (checking) K5.CHEV else c, ui.dpf(6f), ui.dpf(4f)) }
            if (checking) add.addView(ProgressBar(this), ui.fixed(24, 24)) else add.addView(v5.icon(I5.CAM, 22, c))
            add.addView(v5.text(when {
                checking -> "Leggo la bolla…"
                bad != null -> if (pages.isEmpty()) "Rifai la foto" else "Rifai pagina ${pages.size + 1}"
                pages.isEmpty() -> "Fotografa la bolla"
                else -> "Pagina ${pages.size + 1}"
            }, 15f, if (checking) K5.MUT else c, 700).lines(2), ui.lp(w = ui.WRAP, start = 8))
            add.contentDescription = "Fotografa la bolla"
            if (!checking) ui.tap(add, 12) { takePhoto() }
            r.addView(add, LinearLayout.LayoutParams(0, ui.dp(84), 1f).apply { if (r.childCount > 0) marginStart = ui.dp(8) })
        }
        shots.addView(r)
        fun say(s: String, color: Int, weight: Int = 600) = shots.addView(v5.text(s, 13f, color, weight, line = 1.35f), ui.lp(top = 8))
        val first = pages.firstOrNull()
        if (first?.read?.supplierMatch == false) say("Non trovo il nome di ${o.supplier}: è la bolla giusta?", K5.AMBER)
        if (bad != null) {
            say("Non si legge" + if (pages.isEmpty()) " · foto $tries" + (if (tries < Dock.TRIES_FOR_SITE) " di ${Dock.TRIES_FOR_SITE}" else "") else "", K5.RED, 700)
            say(bad.read.reasons.take(2).joinToString("\n") + "\nBolla sul piano, scanner fermo, tutta la pagina nella foto.", K5.MUT, 500)
            if (pages.isNotEmpty()) shots.addView(v5.pill("Lascia stare") { failed = null; paintShots(); paintDock() }, LinearLayout.LayoutParams(ui.WRAP, ui.dp(34)).apply { topMargin = ui.dp(8) })
            else if (tries >= Dock.TRIES_FOR_SITE) {
                say("$tries foto su $tries non leggibili: registra l'arrivo dal sito, con la foto o la scansione della bolla.", K5.INK)
                shots.addView(v5.mono(sitePage(), 13f, K5.BLUE), ui.lp(top = 6))
            }
        }
    }
    paintDock = {
        bar.removeAllViews()
        if (failed != null && pages.isEmpty() && tries >= Dock.TRIES_FOR_SITE && !noDdt()) bar.addView(v5.dock(
            v5.btn("Riprova la foto", K5.RED, I5.CAM) { takePhoto() },
            v5.btn("Registra dal sito", K5.CARD) {
                v5.notice("Registra dal sito", "Dal computer apri ${sitePage()}, cerca ${o.supplier} e tocca «Registra arrivo»: " +
                    "carica la foto o la scansione della bolla.\nL'ufficio acquisti la controlla.")
            }.apply { layoutParams = ui.lp(h = ui.dp(52), top = 10) }))
        else bar.addView(v5.dock(v5.btn(listOf("Conferma · arrivato tutto", "Conferma · manca qualcosa", "Conferma · respinto")[result], tones[result], I5.CHECK, enabled = !checking) {
            if (pages.isEmpty() && !noDdt()) { toast("Prima fotografa la bolla"); takePhoto() } else confirmReceive()
        }))
    }

    // ---- send
    fun amountValue() = amount.text.toString().replace(",", ".").trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    fun send() {
        val refused = result == 2
        val b = JSONObject().put("key", key).put("result", listOf("full", "partial", "refused")[result]).put("receiver", receiver).put("docType", docType)
            .put("pallets", if (refused) 0 else pallets).put("colli", if (refused) 0 else colli)
        if (num.text.isNotBlank()) b.put("ddt", num.text.toString().trim())
        if (refused) b.put("reason", reason)
        amountValue()?.let { if (!refused) b.put("amount", it) }
        note.text.toString().trim().takeIf { it.isNotEmpty() }?.let { b.put("note", it) }
        val first = pages.firstOrNull()?.read
        val photo = pages.firstOrNull()?.jpeg
        if (first != null) b.put("bolla", JSONObject().put("readable", true).put("damaged", false).put("tries", tries.coerceAtLeast(1))
            .put("lines", first.lines).put("chars", first.chars).put("ddtNo", first.ddtNo ?: JSONObject.NULL).put("ddtDate", first.ddtDate ?: JSONObject.NULL)
            .put("supplierMatch", first.supplierMatch ?: JSONObject.NULL).put("text", pages.joinToString("\n\n") { it.read.text }.ifEmpty { first.text }.take(8000)))
        val wait = v5.busy("Registrazione…")
        io.execute {
            val r = runCatching { api.registerArrival(o.id, b, photo, pages.drop(1).map { it.jpeg }) }
            main.post {
                wait.close()
                val e = r.exceptionOrNull()
                when {
                    e == null -> {
                        beep(Kind.ORDER)
                        api.lastReceiver = receiver
                        arrivalsAt = 0
                        loadArrivals(force = true)
                        // the other orders of the same supplier (one truck): register them next
                        val next = av?.open?.filter { it.id != o.id && Dock.norm(it.supplier) == Dock.norm(o.supplier) }.orEmpty()
                        showRegistered(o.supplier, next.firstOrNull())
                    }
                    e is ApiError && e.status == 401 -> unpaired()
                    else -> v5.notice("Non registrato", failText(e) + if (e !is ApiError) "\nRiprova: non verrà registrato due volte." else "")
                }
            }
        }
    }
    confirmReceive = fun() {
        val noteText = note.text.toString().trim()
        val miss = when {
            pages.isEmpty() && !noDdt() -> "Prima fotografa la bolla"
            num.text.isBlank() && !noDdt() -> "Scrivi il numero della bolla"
            result != 2 && amount.text.isNotBlank() && amountValue() == null -> "Controlla l'importo"
            result == 1 && noteText.isEmpty() -> "Scrivi cosa manca"
            result == 2 && reason.isEmpty() -> "Scegli perché è respinto"
            result == 2 && reason == "other" && noteText.isEmpty() -> "Scrivi il motivo"
            receiver.length < 2 -> "Scegli chi ha ricevuto la merce"
            else -> null
        }
        if (miss != null) {
            toast(miss)
            if (miss.contains("numero")) { num.requestFocus(); showKeyboard(num) }
            else if (miss.contains("importo")) { amount.requestFocus(); showKeyboard(amount) }
            else if (noteText.isEmpty() && (result == 1 || reason == "other")) { note.requestFocus(); showKeyboard(note) }
            else if (receiver.length < 2) chooseReceiver()
            return
        }
        // said once more before it is saved
        val rows = listOfNotNull("Fornitore" to o.supplier, "Esito" to listOf("Arrivato tutto", "Manca qualcosa", "Respinto")[result],
            if (pages.isEmpty() && num.text.isBlank()) null else "Bolla" to (if (docType == "fattura") "Fattura " else "DDT ") + num.text.toString().trim() + " · ${pages.size} " + if (pages.size == 1) "pagina" else "pagine",
            if (result == 2) "Motivo" to (REFUSE_WHY.firstOrNull { it.first == reason }?.second ?: "") else "Colli · bancali" to "$colli · $pallets",
            amountValue()?.takeIf { result != 2 }?.let { "Importo" to "€ " + String.format(Locale.ITALY, "%,.2f", it) },
            noteText.takeIf { it.isNotEmpty() }?.let { (if (result == 1) "Cosa manca" else "Nota") to it }, "Ricevuto da" to receiver)
        v5.summary("Confermi?", "Dopo la conferma non si modifica.", rows, 1, tones[result]) { send() }
    }

    paintHow(); paintShots(); paintDock()
    v5.open(v5.page(v5.hdr("Merce arrivata") { leave() }, body, bar)) { leave() }
    testRetake = { if (fullScreen) runCheck(Ocr.testNote(false), 1) }
    testReceiver = { t -> if (fullScreen) chooseReceiver(t) }
    if (test != null) runCheck(Ocr.testNote(test), 1)
    else if (autoCamera) main.postDelayed({ if (fullScreen) takePhoto() }, 250)
}

/** «Confermi?» with a short table (label · value; the row `lit` in the colour of the button). */
internal fun V5.summary(title: String, sub: String?, rows: List<Pair<String, String>>, lit: Int, color: Int, ok: String = "Conferma", onOk: () -> Unit): Sheet5 =
    sheet(null) { b, s ->
        b.addView(text(title, 22f, K5.INK, 800))
        if (sub != null) b.addView(text(sub, 13.5f, K5.MUT, 400).lines(3), ui.lp(top = 2))
        val g = ui.col()
        g.background = ui.bg(0xFFF6F7F9.toInt(), 16)
        g.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4))
        rows.forEachIndexed { k, (l, v) ->
            if (k > 0) g.addView(View(ui.ctx()).apply { setBackgroundColor(K5.LINE) }, ui.lp(h = ui.dp(1)))
            val r = ui.row(Gravity.TOP)
            r.setPadding(0, ui.dp(11), 0, ui.dp(11))
            r.addView(text(l, 14.5f, K5.MUT, 500).oneLine())
            r.addView(text(v, 14.5f, if (k == lit) color else K5.INK, 600).lines(4).apply { gravity = Gravity.END }, ui.lp(w = 0, weight = 1f, start = 16))
            g.addView(r)
        }
        b.addView(g, ui.lp(top = 16))
        val two = ui.row()
        two.addView(btn("Indietro", K5.CARD) { s.close() }, ui.lp(w = ui.dp(110), h = ui.dp(52)))
        two.addView(btn(ok, color) { s.close(); onOk() }, ui.lp(w = 0, h = ui.dp(52), weight = 1f, start = 10))
        b.addView(two, ui.lp(top = 18))
    }

/** Who: the names the store used before (filtered while typing) or a new one. */
internal fun V5.askName(title: String, names: List<String>, typed: String = "", then: (String) -> Unit): Sheet5 = sheet(title) { b, s ->
    val list = ui.col()
    fun draw(q: String) {
        list.removeAllViews()
        val hit = if (Dock.norm(q).isEmpty()) names.take(8) else Dock.suggest(names, q, 8)
        val g = grp()
        for (n in hit) g.addView(row(icon(I5.USER, 22, K5.FAINT), n, size = 15.5f, chevron = false) { s.close(); then(n) })
        if (q.trim().length >= 2 && !Dock.isExact(names, q)) g.addView(row(icon(I5.PLUS, 22, K5.BLUE, 2.2f), "Usa «${q.trim()}»", size = 15.5f, chevron = false) { s.close(); then(q.trim()) })
        if (g.childCount > 0) list.addView(g)
    }
    val (f, e) = search("Nome", typed, onDone = { q -> if (q.trim().length >= 2) { s.close(); then(names.firstOrNull { Dock.norm(it) == Dock.norm(q) } ?: q.trim()) } }) { draw(it) }
    e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    b.addView(f, ui.lp(h = ui.dp(46), top = 14))
    draw(typed)
    b.addView(list, ui.lp(top = 10))
}

/** «Registrato»: done, and the other order of the same truck if there is one. */
private fun MainActivity.showRegistered(supplier: String, next: AOrder?) {
    val b = ui.col()
    b.gravity = Gravity.CENTER
    b.setPadding(ui.dp(30), 0, ui.dp(30), 0)
    val mark = FrameLayout(this)
    mark.background = ui.circle(K5.GREEN)
    mark.addView(v5.icon(I5.CHECK, 52, Color.WHITE, 2.8f), FrameLayout.LayoutParams(ui.dp(52), ui.dp(52), Gravity.CENTER))
    Motion.pop(mark, 120)
    b.addView(mark, LinearLayout.LayoutParams(ui.dp(96), ui.dp(96)))
    b.addView(v5.text("Registrato", 28f, K5.INK, 800).apply { gravity = Gravity.CENTER }, ui.lp(top = 20))
    b.addView(v5.text("$supplier · l'ufficio acquisti lo vede subito", 16f, K5.MUT, 500, line = 1.3f).apply { gravity = Gravity.CENTER }, ui.lp(top = 6))
    val done = v5.btn("Fatto", if (next != null) K5.CARD else K5.BLUE) { render() }
    val dock = if (next == null) v5.dock(done) else v5.dock(
        v5.btn("Registra anche " + orderName(next).replaceFirstChar { it.lowercase() }, K5.BLUE, I5.CAM) { showReceive(next, autoCamera = true) },
        done.apply { layoutParams = ui.lp(h = ui.dp(52), top = 10) })
    v5.open(v5.page(null, b, dock)) { render() }
}

/** The Conferma of the page on screen (set by showReceive). */
private var confirmReceive: () -> Unit = {}
/** TEST app: another unreadable photo on the page on screen (screenshots of «Registra dal sito»). */
private var testRetake: () -> Unit = {}
internal fun testRetakeBad() = testRetake()
/** TEST app: letters typed in «Ricevuto da» (screenshot of the names offered). */
private var testReceiver: (String) -> Unit = {}
internal fun testTypeReceiver(t: String) = testReceiver(t)
