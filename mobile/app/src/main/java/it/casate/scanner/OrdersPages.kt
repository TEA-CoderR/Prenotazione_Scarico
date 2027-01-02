package it.casate.scanner

import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * The order pages of 2026-12-29 (the user's design «扫码枪-新设计稿», after the rounds of the same day):
 *
 *   Oggi             four tiles, nothing else: DETERSIVI · TRASFERIMENTI · PRENOTA SCARICO · MERCE ARRIVATA (ModulesScreen.homeTab)
 *   Prenota scarico  who is calling → the day (BookPage.kt) → «Prenotato»
 *   Merce arrivata   who arrived → one page with everything (ReceivePage.kt) → «Registrato»
 *   Ordini           In corso · Arrivati · Non arrivati, a tap opens the order with its articles
 *   + Nuovo          an order the program does not know, then straight on to the booking or to the delivery
 *
 * SAN FILIPPO also handles the BMS (same dock): the two are never mixed, a switch on top. The other stores have no switch.
 */

private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

/** The store chosen on the switch, the store's own otherwise. */
internal fun MainActivity.dockStore(av: ArrivalsView): Int = ordersStore?.takeIf { s -> av.dock.any { it.first == s } } ?: av.home

/** Loads the orders again when they are older than a minute (what is on the page stays until they come). */
internal fun MainActivity.freshArrivals() = loadArrivals(force = System.currentTimeMillis() - arrivalsAt > 60_000)

/** Puts a changed order in the lists at once (the server's answer comes a moment later). */
internal fun MainActivity.putOrder(o: AOrder) {
    val av = arrivals ?: return
    arrivals = av.copy(open = if (av.open.any { it.id == o.id }) av.open.map { if (it.id == o.id) o else it } else av.open + o)
}

internal fun MainActivity.home() { slide = -1; if (tab == MainActivity.Tab.HOME) render() else go(MainActivity.Tab.HOME) }

internal fun MainActivity.switchFor(av: ArrivalsView, missed: Boolean = false, again: () -> Unit): View? {
    val st = Orders.stores(av)
    if (st.isEmpty()) return null
    return storeSwitch(st, dockStore(av), { s -> Orders.of(av.open, av, s).let { l -> if (missed) Orders.missed(l, av.today).size else l.count { Orders.isLate(it, av.today) } } }) { ordersStore = it; again() }
}

/** The sections of a list as rows; what is typed leaves only the suppliers that fit. */
private fun MainActivity.sectionItems(secs: List<Orders.Section>, empty: String, row: (AOrder, Orders.Section) -> View): List<PageRow> {
    if (secs.isEmpty()) return listOf(note(empty))
    val out = ArrayList<PageRow>()
    for (s in secs) {
        out += PageRow(16) { secTitle(s.title, "${s.orders.size}", s.late) }
        for (o in s.orders) out += PageRow(8) { row(o, s) }
    }
    return out
}
private fun MainActivity.note(s: String, top: Int = 24) = PageRow(top) { ui.text(s, 15f, C.MUTED, ui.medium).apply { setPadding(ui.dp(4), 0, ui.dp(4), 0) } }
internal fun MainActivity.waiting(): List<PageRow> = listOfNotNull(note(arrivalsErr ?: "Caricamento…"),
    arrivalsErr?.let { PageRow(12) { actButton("Riprova", Icons.REFRESH, line = true) { loadArrivals(force = true) }.apply { minimumHeight = ui.dp(48) } } })

/** The page is drawn again when new data comes, never under someone who is typing or while it still slides in. */
private fun MainActivity.redrawWhenNew(again: () -> Unit) {
    lateinit var hook: () -> Unit
    hook = {
        when {
            pageMoving -> main.postDelayed({ if (arrivalsHook === hook) hook() }, 120)
            typing || sheet.isOpen -> {}
            else -> again()
        }
    }
    arrivalsHook = hook
}

internal fun MainActivity.showList(page: FindPage, key: String, back: () -> Unit, again: () -> Unit) {
    showFull(page.view, dark = false, back = back)
    restoreScrolls(page.view)
    pageField = page.field
    redrawWhenNew(again)
    freshArrivals()
}

internal fun forget(key: String) { Lists.query.remove(key); Lists.scroll.remove(Lists.TAG + key) }

// ---------------------------------------------------------------- Prenota scarico: who is calling
internal fun MainActivity.openBook() { forget("book"); forget("bookweek"); bookAt = 1; bookMark = null; slide = 1; if (api.bookWeek) showBookWeek() else showBookList() }

internal fun MainActivity.showBookList() {
    val back = { leaveFields(); home() }
    val again = { showBookList() }
    val av = arrivals
    val head = pageHead("Prenota scarico", back, newPill { slide = 1; showNewOrder(Next.BOOK) { slide = -1; showBookList() } })
    val page = FindPage(this, "Cerca fornitore", "book", listOfNotNull(head, av?.let { switchFor(it, again = again) }), emptyList(), 24,
        beside = viewSwitch(false) { api.bookWeek = true; leaveFields(); forget("bookweek"); showBookWeek() }) { q ->
        if (av == null) return@FindPage waiting()
        val mine = Orders.of(av.open, av, dockStore(av))
        sectionItems(Orders.toBookList(Orders.find(mine, q), av.today), if (q.isBlank()) "Nessun ordine da prenotare" else "Nessun ordine trovato") { o, _ ->
            orderRow(o.supplier, Orders.sub(o, mine), right = dayRight(o, av.today)) {
                leaveFields(); slide = 1
                val b = { slide = -1; showBookList() }
                if (Orders.isBooked(o, av.today)) showOrder(o, b) else showBook(o, b)
            }
        }
    }
    showList(page, "book", back, again)
}

// ---------------------------------------------------------------- Merce arrivata: who arrived
internal fun MainActivity.openReceive() { forget("receive"); forget("receiveweek"); weekAt = 0; weekToday = true; weekLate = false; slide = 1; showReceive() }

/** The view this scanner used last. */
internal fun MainActivity.showReceive() { if (api.receiveWeek && !weekLate) showReceiveWeek() else showReceiveList() }

/** Seven days: who comes on which day, who came. */
internal fun MainActivity.showReceiveWeek(move: Int = 0) {
    val back = { home() }
    val av = arrivals
    val mine = av?.let { Orders.of(it.open, it, dockStore(it)) }.orEmpty()
    val w = Orders.week(mine, av?.let { Orders.of(it.recent, it, dockStore(it)) }.orEmpty(), av?.today ?: java.time.LocalDate.now(rome).toString(), weekAt)
    val again = { showReceiveWeek() }
    val head = pageHead("Merce arrivata", back, newPill { slide = 1; showNewOrder(Next.RECEIVE) { slide = -1; showReceive() } })
    var today: View? = null
    var card: View? = null
    fun toList(toBook: Boolean) { weekLate = true; weekToBook = toBook; forget("receive"); slide = 1; showReceiveList() }
    val page = FindPage(this, "", "receiveweek", listOfNotNull(head, av?.let { switchFor(it, missed = true, again = again) }), emptyList(), 24,
        beside = viewSwitch(true) { api.receiveWeek = false; forget("receive"); showReceiveList() },
        instead = weekArrows(w) { d -> weekAt += d; weekToday = false; forget("receiveweek"); showReceiveWeek(d) }) {
        if (av == null) return@FindPage waiting()
        listOfNotNull(
            if (w.late > 0) PageRow(16) { weekRest("In ritardo, non arrivati", w.late, true) { toList(false) } } else null,
            PageRow(16) {
                weekCard(w, { today = it }) { o, done ->
                    slide = 1
                    val b = { slide = -1; showReceive() }
                    if (done) showOrder(o, b) else showReceive(o, back = b)
                }.also { card = it }
            },
            if (w.toBook > 0) PageRow(16) { weekRest("Da prenotare", w.toBook, false) { toList(true) } } else null)
    }
    showList(page, "receiveweek", back, again)
    pageField = null
    if (move != 0) card?.let { Moves.side(it, move, ui.dpf(56f)) }
    if (weekToday) today?.let { weekToday = false; showToday(page, it) }
}

internal fun MainActivity.showReceiveList() {
    // opened from a row of the week: only those orders, and back to the week
    val late = weekLate
    val back = { leaveFields(); if (late) { weekLate = false; slide = -1; showReceive() } else home() }
    val again = { showReceiveList() }
    val av = arrivals
    val head = pageHead("Merce arrivata", back, newPill { slide = 1; showNewOrder(Next.RECEIVE) { slide = -1; showReceiveList() } })
    val page = FindPage(this, "Cerca fornitore", "receive", listOfNotNull(head, av?.let { switchFor(it, missed = late, again = again) }), emptyList(), 24,
        beside = viewSwitch(false) { weekLate = false; api.receiveWeek = true; leaveFields(); forget("receiveweek"); showReceiveWeek() }) { q ->
        if (av == null) return@FindPage waiting()
        val mine = Orders.of(av.open, av, dockStore(av))
        // what is typed is looked for everywhere
        val secs = if (!late || q.isNotBlank()) Orders.comingList(Orders.find(mine, q), av.today)
            else if (weekToBook) Orders.toBookList(Orders.onlyToBook(mine), av.today)
            else Orders.comingList(Orders.missed(mine, av.today), av.today)
        sectionItems(secs, if (q.isBlank()) "Nessun ordine in arrivo" else "Nessun ordine trovato") { o, s ->
            orderRow(o.supplier, Orders.sub(o, mine), right = if (s.title == "Oggi") ui.icon(Icons.NEXT, C.MUTED, 20, 2f) else dayRight(o, av.today)) {
                leaveFields(); slide = 1
                showReceive(o) { slide = -1; showReceiveList() }
            }
        }
    }
    showList(page, "receive", back, again)
}

// ---------------------------------------------------------------- Ordini (bottom bar)
internal fun MainActivity.ordersPage(): View {
    loadArrivals()
    val av = arrivals
    val head = pageHead("Ordini", null, newPill { slide = 1; showNewOrder(Next.BOOK) { slide = -1; render() } })
    val tabs = lineTabs(listOf("In corso", "Arrivati", "Non arrivati"), ordersSeg) { ordersSeg = it; leaveFields(); render() }
    val page = FindPage(this, "Cerca fornitore", "orders$ordersSeg", listOf(head), listOfNotNull(av?.let { switchFor(it) { leaveFields(); render() } }, tabs), NAV_RAISE + 24) { q ->
        if (av == null) return@FindPage waiting()
        val st = dockStore(av)
        val none = "Nessun ordine trovato"
        val open = { o: AOrder -> leaveFields(); slide = 1; showOrder(o) { slide = -1; render() } }
        when (ordersSeg) {
            0 -> {
                val mine = Orders.of(av.open, av, st)
                sectionItems(Orders.comingList(Orders.find(mine, q), av.today), if (q.isBlank()) "Nessun ordine in arrivo" else none) { o, s ->
                    orderRow(o.supplier, Orders.sub(o, mine), right = if (s.title == "Oggi") ui.icon(Icons.NEXT, C.MUTED, 20, 2f) else dayRight(o, av.today)) { open(o) }
                }
            }
            1 -> sectionItems(Orders.arrivedList(Orders.find(Orders.of(av.recent, av, st), q), av.today), if (q.isBlank()) "Niente arrivato negli ultimi 14 giorni" else none) { o, _ ->
                val (s, level) = Orders.arrivedSub(o)
                orderRow(o.supplier, s, when (level) { 2 -> C.AMBER_INK; 3 -> C.RED_INK; else -> C.MUTED }, ui.icon(Icons.NEXT, C.MUTED, 20, 2f)) { open(o) }
            }
            else -> {
                val k = Dock.norm(q).replace(" ", "")
                val l = Orders.notArrived(av, st).filter { k.isEmpty() || Dock.norm(it.supplier).replace(" ", "").contains(k) }
                if (l.isEmpty()) listOf(note(if (k.isEmpty()) "Negli ultimi 14 giorni è arrivato tutto" else none))
                else l.mapIndexed { i, n -> PageRow(if (i == 0) 16 else 12) { shortCard(n, av.today) } } + note("L'ufficio li chiede al fornitore.", 14)
            }
        }
    }
    pageFieldNext = page.field
    return page.view
}

/** An order loaded with something missing: the supplier, then each article with its photo and barcode, «1 su 3 colli». */
private fun MainActivity.shortCard(n: ANotArrived, today: String): View {
    val c = block()
    val r = ui.row()
    r.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    r.addView(logo(n.supplier))
    val t = ui.col()
    t.addView(ui.text(Orders.name(n.supplier), 18f, C.INK, ui.bold).oneLine())
    t.addView(ui.text(listOfNotNull(n.on?.let { "Arrivato " + Orders.shortDay(it, today) }, Orders.articles(n.lines.size)).joinToString(" · "), 14f, C.MUTED).oneLine(), ui.lp(top = 1))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    c.addView(r)
    for ((i, l) in n.lines.withIndex()) {
        c.addView(hair(if (i == 0) 0 else 78))
        c.addView(articleRow(l.ean, l.name, gotOf(l), "colli"))
    }
    return c
}

/** «1 su 3», the number that came in amber. */
private fun MainActivity.gotOf(l: AGoodsLine): CharSequence {
    val a = n(l.got)
    return SpannableString("$a su ${n(l.ordered)}").apply {
        setSpan(ForegroundColorSpan(C.AMBER_INK), 0, a.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(C.MUTED), a.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

// ---------------------------------------------------------------- one order
internal fun MainActivity.showOrder(o0: AOrder, back: () -> Unit) {
    val av = arrivals ?: return back()
    val o = (av.open + av.recent).firstOrNull { it.id == o0.id } ?: o0
    val today = av.today
    val booked = Orders.isBooked(o, today)
    val late = Orders.isLate(o, today)
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(20))
    val again = { showOrder(o, back) }
    body.addView(pageHead("Ordine", back))

    val cells = ArrayList<Triple<String, String, Int>>()
    if (o.isOpen) {
        if (o.boxes > 0) cells += Triple("${o.boxes}", colli(o.boxes), C.INK)
        if (o.lines > 0) cells += Triple("${o.lines}", if (o.lines == 1) "articolo" else "articoli", C.INK)
        Orders.dayOf(o)?.let { cells += Triple(Orders.shortDay(it, today), when { late -> "in ritardo"; booked -> "prenotato"; else -> "previsto" }, if (late) C.RED_INK else C.INK) }
    } else {
        val short = o.boxes > 0 && o.lastColli in 1 until o.boxes
        if (o.lastColli > 0) cells += Triple("${o.lastColli}", if (short) "colli su ${o.boxes}" else colli(o.lastColli), if (short) C.AMBER_INK else C.INK)
        o.lastDdt?.let { cells += Triple(it, "bolla", C.INK) }
        Orders.arrivedOn(o)?.let { cells += Triple(Orders.shortDay(it, today), if (o.lastResult == "refused") "respinta" else "arrivato", if (o.lastResult == "refused") C.RED_INK else C.INK) }
    }
    val sub = listOfNotNull(Orders.storeOfName(o, av), Orders.dayMonth(o.orderedOn)?.let { "ordine $it" } ?: o.orderNo?.let { "ordine $it" }).joinToString(" · ")
    body.addView(bigCard(o.supplier, Orders.cap(sub), cells), ui.lp(top = 16))

    val b = o.booking
    if (o.isOpen && b != null && booked) {
        val c = block()
        val t = ui.col()
        t.setPadding(ui.dp(16), ui.dp(15), ui.dp(16), ui.dp(15))
        t.addView(ui.text("Scarico prenotato", 14f, C.MUTED, ui.medium))
        t.addView(ui.text(Dock.sayDay(b.date), 20f, C.INK, ui.bold), ui.lp(top = 3))
        t.addView(ui.text(listOfNotNull(b.time.takeIf { it.isNotEmpty() }?.let { Dock.sayHours(it, b.endTime) }, b.code.takeIf { it.isNotEmpty() }?.let { "codice $it" }).joinToString(" · "), 15f, C.MUTED).lines(2), ui.lp(top = 3))
        c.addView(t)
        c.addView(hair())
        val r = ui.row()
        r.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
        r.addView(actButton("Sposta", line = true, radius = 13, size = 15f) { slide = 1; showBook(o, { slide = -1; showOrder(o, back) }) }, LinearLayout.LayoutParams(0, ui.dp(46), 1f))
        r.addView(actButton("Annulla", color = C.RED_INK, line = true, radius = 13, size = 15f) { cancelBooking(o, again) }.apply { contentDescription = "Annulla prenotazione" },
            LinearLayout.LayoutParams(0, ui.dp(46), 1f).apply { marginStart = ui.dp(10) })
        c.addView(r)
        body.addView(c, ui.lp(top = 16))
    }
    // what the store wrote when it came
    val why = if (o.lastResult == "refused") Orders.reason(o.lastReason) else null
    val said = listOfNotNull(why, o.lastNote).joinToString(" · ")
    if (o.lastResult != null && said.isNotEmpty()) body.addView(sayCard(when (o.lastResult) { "partial" -> "Manca"; "refused" -> "Motivo"; else -> "Nota" }, said, Orders.who(o)), ui.lp(top = 16))
    else if (o.isOpen && !o.note.isNullOrBlank()) body.addView(sayCard("Nota", o.note, null), ui.lp(top = 16))

    val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
    val goods = o.goodsIn?.takeIf { it.state != "waiting" }?.lines.orEmpty().sortedBy { it.missing <= 0 }
    val packs = o.items.filter { it.pack > 0 && it.ean.isNotBlank() }.associate { it.ean to it.pack }
    val rows: List<() -> View> = if (goods.isNotEmpty()) goods.map { l -> { val p = packs[l.ean] ?: 0.0
            articleRow(l.ean, l.name, if (l.missing > 0) gotOf(l) else n(l.got), if (l.missing <= 0 && l.got == 1.0) "collo" else "colli", Arrivals.packText(p), Arrivals.piecesText(l.got, p)) } }
        else o.items.filter { it.name.isNotBlank() || it.ean.isNotBlank() }.map { l -> { articleRow(l.ean, l.name, if (l.boxes > 0) n(l.boxes) else "", if (l.boxes == 1.0) "collo" else "colli", Arrivals.packText(l.pack), Arrivals.piecesText(l.boxes, l.pack)) } }
    if (rows.isNotEmpty()) {
        val bad = goods.count { it.missing > 0 }
        body.addView(secTitle("Articoli", if (bad > 0) Orders.missing(bad) else "${rows.size}").also { if (bad > 0) ((it as LinearLayout).getChildAt(1) as android.widget.TextView).setTextColor(C.AMBER_INK) }, ui.lp(top = 16))
        val c = block()
        growing(scroll, c, 14, rows.mapIndexed { i, r -> { if (i == 0) r() else ui.col().apply { addView(hair(78)); addView(r()) } } })
        body.addView(c, ui.lp(top = 8))
    }
    scroll.addView(body)
    root.addView(scroll, ui.lp(h = 0, weight = 1f))
    if (o.isOpen) {
        val recv = { slide = 1; showReceive(o) { slide = -1; showOrder(o, back) } }
        root.addView(if (booked) footBar(actButton("Merce arrivata", Icons.CAMERA) { recv() } to 1f)
        else footBar(actButton("Merce arrivata", line = true) { recv() } to 1f,
            actButton("Prenota", Icons.CALENDAR) { slide = 1; showBook(o, { slide = -1; showOrder(o, back) }) } to 1f))
    }
    showFull(root, dark = false, back = back)
}

internal fun MainActivity.sayCard(label: String, text: String, who: String?): View {
    val c = block()
    c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
    c.addView(ui.text(label, 14f, C.MUTED, ui.medium))
    c.addView(ui.text(text, 17f, C.INK, ui.bold), ui.lp(top = 2))
    if (who != null) c.addView(ui.text("Ricevuto da $who", 14f, C.MUTED), ui.lp(top = 3))
    return c
}

private fun MainActivity.cancelBooking(o: AOrder, then: () -> Unit) {
    val b = o.booking ?: return
    val also = Orders.sameTruck(o, arrivals?.open.orEmpty())
    ui.ask("Annullare la prenotazione?", Orders.name(o.supplier) + ", " + Arrivals.longDay(b.date) + "." +
        (if (also.isNotEmpty()) "\nVale anche per ${if (also.size == 1) "l'altro ordine" else "gli altri ${also.size} ordini"} dello stesso camion." else ""),
        "Annulla scarico", C.RED, null, "Indietro") {
        val wait = ui.busy("Annullamento…")
        io.execute {
            val r = runCatching { api.cancelArrivalBooking(o.id) }
            main.post {
                wait.close()
                val e = r.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                if (e != null) { ui.notice("Non annullato", orderFail(e)); return@post }
                toast("Prenotazione annullata")
                putOrder(o.copy(booking = null))
                also.forEach { putOrder(it.copy(booking = null)) }
                // its place is free again (2027-01-02, real scanner: the old places read as «Altri 2 prenotazioni»)
                lastCalendar = lastCalendar?.let { (s, d) -> s to Orders.booked(d, null, b.date) }
                calendarAt = 0
                then()
                loadArrivals(force = true)
            }
        }
    }
}

// ---------------------------------------------------------------- Nuovo ordine
/** What comes after the order is added. */
internal enum class Next(val label: String) { BOOK("Aggiungi e prenota"), RECEIVE("Aggiungi e registra arrivo") }

/** [then] = what comes after the order is added, in place of the page of [next]. */
internal fun MainActivity.showNewOrder(next: Next, pick: Boolean = false, then: ((AOrder) -> Unit)? = null, back: () -> Unit) {
    val av = arrivals
    val stores = av?.let { Orders.stores(it) }.orEmpty()
    var store = av?.let { dockStore(it) } ?: -1
    var supplier = ""
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(20))
    val leave = { leaveFields(); back() }
    body.addView(pageHead("Nuovo ordine", leave))
    if (stores.isNotEmpty()) {
        body.addView(secTitle("Per"), ui.lp(top = 18))
        val slot = FrameLayout(this)
        fun paint() { slot.removeAllViews(); slot.addView(storeSwitch(stores, store, null) { store = it; paint() }) }
        paint()
        body.addView(slot, ui.lp(top = 8))
    }
    body.addView(label("Fornitore"), ui.lp(top = 18))
    val sup = ui.row()
    sup.background = ui.bg(C.CARD, 16, C.LINE2)
    sup.contentDescription = "Scegli il fornitore"
    body.addView(sup, ui.lp(h = ui.dp(60), top = 6))
    val no = box("", CAPS, name = "Numero ordine")
    val note = box("", TEXT, name = "Nota")
    body.addView(label("Numero ordine (facoltativo)"), ui.lp(top = 16))
    body.addView(no, ui.lp(h = ui.dp(50), top = 6))
    body.addView(label("Nota (facoltativa)"), ui.lp(top = 16))
    body.addView(note, ui.lp(h = ui.dp(50), top = 6))
    val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }
    root.addView(scroll, ui.lp(h = 0, weight = 1f))
    val foot = FrameLayout(this)
    root.addView(foot)

    lateinit var choose: () -> Unit
    fun add() {
        val wait = ui.busy("Un momento…")
        val home = av?.home ?: -1
        io.execute {
            val r = runCatching { api.addManualOrder(supplier, no.text.toString(), note.text.toString(), store.takeIf { stores.isNotEmpty() && it != home && it >= 0 }) }
            main.post {
                wait.close()
                val e = r.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                val id = r.getOrNull() ?: run { ui.notice("Non aggiunto", orderFail(e)); return@post }
                val o = AOrder(id, supplier, null, null, "ordered", true, false, 0, 0, note.text.toString().trim().ifEmpty { null }, null, null, 0,
                    orderNo = no.text.toString().trim().ifEmpty { null }, manual = true, entityCode = if (stores.isEmpty()) -1 else store,
                    store = av?.dock?.firstOrNull { it.first == store }?.second.orEmpty())
                putOrder(o)
                arrivalsAt = 0
                slide = 1
                if (then != null) then(o) else if (next == Next.BOOK) showBook(o, back) else showReceive(o, back = back)
            }
        }
    }
    fun paint() {
        sup.removeAllViews()
        if (supplier.isEmpty()) {
            sup.setPadding(ui.dp(16), 0, ui.dp(14), 0)
            sup.addView(ui.text("Scegli il fornitore", 17f, C.MUTED, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
        } else {
            sup.setPadding(ui.dp(8), 0, ui.dp(14), 0)
            sup.addView(logo(supplier))
            sup.addView(ui.text(Orders.name(supplier), 17f, C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f, start = 12))
        }
        sup.addView(ui.icon(Icons.NEXT, C.MUTED, 20, 2.2f))
        foot.removeAllViews()
        foot.addView(footBar(actButton(if (supplier.isEmpty()) "Scegli il fornitore" else next.label, enabled = supplier.isNotEmpty()) {
            leaveFields()
            if (supplier.isEmpty()) choose() else add()
        } to 1f))
    }
    fun open() { showFull(root, dark = false, back = leave); imeHook = { up -> foot.visibility = if (up) View.GONE else View.VISIBLE } }
    choose = {
        leaveFields(); slide = 1
        showSuppliers({ slide = -1; open() }) { s -> supplier = s; paint(); slide = -1; open() }
    }
    ui.tap(sup, 16) { choose() }
    paint()
    open()
    if (pick) choose()
}

/** The full list of suppliers with their logos; a name that is not there can be used as it is typed. */
private fun MainActivity.showSuppliers(back: () -> Unit, onPick: (String) -> Unit) {
    forget("suppliers")
    val av = arrivals
    val each = Suppliers.list((av?.suppliers.orEmpty() + av?.open.orEmpty().map { it.supplier }).filter { it.isNotBlank() })
    val all = each.map { it.name to Orders.name(it.name) }.sortedBy { Dock.norm(it.second) }
    val leave = { leaveFields(); back() }
    val pick = { s: String -> leaveFields(); onPick(s) }
    val page = FindPage(this, "Cerca fornitore", "suppliers", listOf(pageHead("Fornitore", leave)), emptyList(), 24) { q ->
        val k = Dock.norm(q)
        val l = if (k.isEmpty()) all else Suppliers.find(each, q).map { it.name to Orders.name(it.name) }
        val typed = q.trim().uppercase()
        val rows = l.mapIndexed { i, (s, n) -> PageRow(if (i == 0) 16 else 0) {
            val c = ui.col()
            val r = ui.row()
            r.minimumHeight = ui.dp(60)
            r.setPadding(ui.dp(10), ui.dp(8), ui.dp(14), ui.dp(8))
            r.addView(logo(s))
            r.addView(ui.text(n, 16f, C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f, start = 12))
            r.contentDescription = n
            // one white card, made of rows
            c.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(C.CARD)
                val a = if (i == 0) ui.dpf(22f) else 0f
                val b = if (i == l.size - 1) ui.dpf(22f) else 0f
                cornerRadii = floatArrayOf(a, a, a, a, b, b, b, b)
            }
            c.addView(ui.tap(r, 18) { r.haptic(); pick(s) })
            if (i < l.size - 1) c.addView(hair(86))
            c
        } }
        if (typed.length < 2 || Dock.isExact(each.flatMap { it.spellings } + all.map { it.second }, q)) rows
        else rows + PageRow(if (rows.isEmpty()) 16 else 12) {
            val r = ui.row()
            r.background = ui.bg(C.CARD, 18, C.LINE)
            r.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            r.addView(ui.icon(Icons.PLUS, C.BLUE_INK, 22, 2.2f))
            val t = ui.col()
            t.addView(ui.text("Usa «$typed»", 16f, C.BLUE_INK, ui.bold).lines(2))
            t.addView(ui.text("Non è in elenco", 13f, C.MUTED), ui.lp(top = 1))
            r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
            r.contentDescription = "Usa $typed"
            ui.tap(r, 18) { r.haptic(); pick(typed) }
        }
    }
    showFull(page.view, dark = false, back = leave)
    pageField = page.field
}
